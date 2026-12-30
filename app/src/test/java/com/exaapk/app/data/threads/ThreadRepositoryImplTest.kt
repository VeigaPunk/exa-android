package com.exaapk.app.data.threads

import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.Source
import com.exaapk.app.core.Turn
import com.exaapk.app.core.TurnStatus
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThreadRepositoryImplTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    private val file: File get() = File(folder.root, ThreadRepositoryImpl.FILE_NAME)
    private val liveFile: File get() = File(folder.root, ThreadRepositoryImpl.LIVE_FILE_NAME)
    /** The writer loop runs on the test scheduler as foreground work, so advanceUntilIdle drives it. */
    private fun TestScope.repository(): ThreadRepositoryImpl = repository(File::readText)

    private fun TestScope.repositoryWithReadFailure(failing: () -> Boolean): ThreadRepositoryImpl =
        repository { if (failing()) throw IOException("Injected read failure") else it.readText() }

    private fun TestScope.repository(readStore: (File) -> String): ThreadRepositoryImpl {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return ThreadRepositoryImpl(
            file, json, CoroutineScope(SupervisorJob() + dispatcher), io = dispatcher, readStore = readStore,
        )
    }

    private fun turn(id: String, status: TurnStatus = TurnStatus.COMPLETE, answer: String = "Answer $id") = Turn(
        id = id,
        query = "Question $id",
        mode = SearchMode.SEARCH,
        focus = Focus.WEB,
        createdAt = 1L,
        answer = answer,
        sources = listOf(Source(url = "https://example.com/$id", title = "Source $id", publishedDate = "2025-01-02")),
        related = listOf("Follow-up $id"),
        status = status,
        statusMessage = if (status == TurnStatus.STREAMING) "Writing" else null,
    )

    private fun thread(id: String, updatedAt: Long, vararg turns: Turn) =
        SearchThread(id = id, title = "Thread $id", turns = turns.toList(), createdAt = 1L, updatedAt = updatedAt)

    @Test
    fun `threads survive a restart`() = runTest {
        val first = repository()
        val a = thread("a", 100, turn("a1"), turn("a2", TurnStatus.FAILED).copy(error = "No internet connection."))
        val b = thread("b", 200, turn("b1"))
        first.upsert(a)
        first.upsert(b)
        advanceUntilIdle()

        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf(b, a), reopened.threads.value)
        assertEquals(a, reopened.thread("a").first())
    }

    @Test
    fun `a failed save is retried without another change`() = runTest {
        val streaming = thread("a", 1, turn("a1", TurnStatus.STREAMING, answer = "Half"))
        val repo = repository()
        repo.upsert(streaming)
        advanceUntilIdle()

        val temp = File(folder.root, "${ThreadRepositoryImpl.FILE_NAME}.tmp")
        assertTrue(temp.mkdir())
        repo.upsert(streaming.copy(turns = listOf(turn("a1", answer = "final"))))
        runCurrent()
        assertTrue(temp.isDirectory)

        assertTrue(temp.delete())
        advanceUntilIdle()

        assertTrue(file.isFile)
        val reopened = repository()
        advanceUntilIdle()
        assertEquals(TurnStatus.COMPLETE, reopened.threads.value.single().turns.single().status)
        assertEquals("final", reopened.threads.value.single().turns.single().answer)
    }

    @Test
    fun `a read failure preserves the store and blocks an empty snapshot`() = runTest {
        val saved = thread("saved", 1, turn("s"))
        repository().upsert(saved)
        advanceUntilIdle()
        val original = file.readBytes()
        var failing = true
        val repo = repositoryWithReadFailure { failing }
        val added = thread("added", 2, turn("a"))

        advanceUntilIdle()
        assertTrue(repo.loaded.value)
        repo.upsert(added)
        repo.flush()
        advanceUntilIdle()

        assertEquals(listOf(added), repo.threads.value)
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
        assertArrayEquals(original, file.readBytes())

        failing = false
        repo.upsert(added)
        advanceUntilIdle()
        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf(added, saved), reopened.threads.value)
    }

    @Test
    fun `a non-io load failure does not wedge the store or overwrite the file`() = runTest {
        val saved = thread("saved", 1, turn("s"))
        repository().upsert(saved)
        advanceUntilIdle()
        val original = file.readBytes()
        var failing = true
        val repo = repository { if (failing) throw StackOverflowError("Injected decode failure") else it.readText() }
        val added = thread("added", 2, turn("a"))

        advanceUntilIdle()
        assertTrue(repo.loaded.value)
        // Both the initial load and the retries from awaitWritable survive the non-I/O failure.
        repo.upsert(added)
        repo.flush()
        advanceUntilIdle()

        assertEquals(listOf(added), repo.threads.value)
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
        assertArrayEquals(original, file.readBytes())

        failing = false
        repo.upsert(added)
        advanceUntilIdle()
        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf(added, saved), reopened.threads.value)
    }

    @Test
    fun `a turn that was streaming when the app died comes back stopped`() = runTest {
        val first = repository()
        first.upsert(thread("a", 100, turn("a1"), turn("a2", TurnStatus.STREAMING, answer = "Half")))
        advanceUntilIdle()

        val reopened = repository()
        advanceUntilIdle()
        val turns = reopened.thread("a").first()!!.turns
        assertEquals(listOf(TurnStatus.COMPLETE, TurnStatus.STOPPED), turns.map { it.status })
        assertEquals("Half", turns[1].answer)
        assertNull(turns[1].statusMessage)
    }

    @Test
    fun `a streaming answer is saved without rewriting the library`() = runTest {
        val repo = repository()
        val done = thread("done", 1, turn("d"))
        repo.upsert(done)
        advanceUntilIdle()
        val library = file.readBytes()

        repo.upsert(thread("a", 2, turn("a1", TurnStatus.STREAMING, answer = "Half")))
        advanceUntilIdle()
        repo.upsert(thread("a", 3, turn("a1", TurnStatus.STREAMING, answer = "Half an answer")))
        advanceUntilIdle()
        assertArrayEquals(library, file.readBytes())

        // Killed here: the text saved so far is back, and the side file is folded into the library.
        val reopened = repository()
        advanceUntilIdle()
        val expected = listOf(thread("a", 3, turn("a1", TurnStatus.STOPPED, answer = "Half an answer")), done)
        assertEquals(expected, reopened.threads.value)
        assertFalse(liveFile.exists())
        val again = repository()
        advanceUntilIdle()
        assertEquals(expected, again.threads.value)
    }

    @Test
    fun `the end of an answer moves it into the library`() = runTest {
        val repo = repository()
        repo.upsert(thread("a", 1, turn("a1", TurnStatus.STREAMING)))
        repo.upsert(thread("b", 2, turn("b1", TurnStatus.STREAMING, answer = "Half")))
        advanceUntilIdle()
        assertTrue(liveFile.exists())

        repo.upsert(thread("a", 3, turn("a1", answer = "final")))
        advanceUntilIdle()
        assertFalse(liveFile.exists())
        repo.upsert(thread("b", 4, turn("b1", TurnStatus.STREAMING, answer = "Half and more")))
        advanceUntilIdle()

        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf("Half and more", "final"), reopened.threads.value.map { it.turns.single().answer })
    }

    @Test
    fun `a thread deleted while it streams leaves nothing on disk`() = runTest {
        val repo = repository()
        repo.upsert(thread("kept", 1, turn("k")))
        advanceUntilIdle()
        repo.upsert(thread("a", 2, turn("a1", TurnStatus.STREAMING, answer = "Secret")))
        advanceUntilIdle()
        assertTrue(liveFile.readText().contains("Secret"))
        repo.delete("a")
        advanceUntilIdle()

        assertTrue(folder.root.listFiles()!!.none { it.readText().contains("Secret") })
        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf("kept"), reopened.threads.value.map { it.id })
    }

    @Test
    fun `an outdated side file is ignored`() = runTest {
        val repo = repository()
        repo.upsert(thread("a", 1, turn("a1", TurnStatus.STREAMING, answer = "Half")))
        advanceUntilIdle()
        val outdated = liveFile.readBytes()
        repo.upsert(thread("a", 2, turn("a1", answer = "final")))
        advanceUntilIdle()
        // As after a crash between saving the library and deleting the side file.
        liveFile.writeBytes(outdated)

        val reopened = repository()
        advanceUntilIdle()
        assertEquals("final", reopened.threads.value.single().turns.single().answer)
        assertFalse(liveFile.exists())
    }

    @Test
    fun `a damaged side file does not cost the library`() = runTest {
        val repo = repository()
        repo.upsert(thread("a", 1, turn("a1")))
        advanceUntilIdle()
        liveFile.writeText("{\"revision\":1,")

        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf("a"), reopened.threads.value.map { it.id })
    }

    @Test
    fun `a library saved before side files existed is read`() = runTest {
        val saved = thread("a", 1, turn("a1"))
        file.writeText("{\"version\":1,\"threads\":[${json.encodeToString(SearchThread.serializer(), saved)}]}")
        val repo = repository()
        advanceUntilIdle()
        assertEquals(listOf(saved), repo.threads.value)
    }

    @Test
    fun `a corrupt file is kept aside and the app starts empty`() = runTest {
        file.writeText("""{"version":1,"threads":[{"id":"a","title":""")
        val repo = repository()
        advanceUntilIdle()

        assertTrue(repo.threads.value.isEmpty())
        val aside = folder.root.listFiles()!!.filter { it.name.startsWith("threads.corrupt-") }
        assertEquals(1, aside.size)
        assertTrue(aside.single().readText().startsWith("""{"version":1"""))

        // The repository keeps working and writes a valid file again.
        repo.upsert(thread("b", 1, turn("b1")))
        advanceUntilIdle()
        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf("b"), reopened.threads.value.map { it.id })
    }

    @Test
    fun `threads are ordered by most recent update`() = runTest {
        val repo = repository()
        repo.upsert(thread("old", 100, turn("o")))
        repo.upsert(thread("new", 300, turn("n")))
        repo.upsert(thread("mid", 200, turn("m")))
        assertEquals(listOf("new", "mid", "old"), repo.threads.value.map { it.id })

        repo.upsert(thread("old", 400, turn("o"), turn("o2")))
        assertEquals(listOf("old", "new", "mid"), repo.threads.value.map { it.id })
    }

    @Test
    fun `rapid upserts end with the latest state on disk`() = runTest {
        val repo = repository()
        repeat(200) { i -> repo.upsert(thread("a", i.toLong(), turn("a1", TurnStatus.STREAMING, answer = "x".repeat(i)))) }
        repo.upsert(thread("a", 999, turn("a1", answer = "final")))
        advanceUntilIdle()

        val reopened = repository()
        advanceUntilIdle()
        assertEquals("final", reopened.threads.value.single().turns.single().answer)
        assertTrue(folder.root.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `a deleted thread stays deleted even if a late write arrives`() = runTest {
        val repo = repository()
        repo.upsert(thread("a", 1, turn("a1", TurnStatus.STREAMING)))
        repo.upsert(thread("b", 2, turn("b1")))
        repo.delete("a")
        repo.upsert(thread("a", 3, turn("a1", TurnStatus.STOPPED)))
        advanceUntilIdle()

        assertEquals(listOf("b"), repo.threads.value.map { it.id })
        assertNull(repo.thread("a").first())
        val reopened = repository()
        advanceUntilIdle()
        assertEquals(listOf("b"), reopened.threads.value.map { it.id })
    }

    @Test
    fun `loaded turns true only once the stored threads are in memory`() = runTest {
        val first = repository()
        first.upsert(thread("a", 100, turn("a1")))
        advanceUntilIdle()

        val reopened = repository()
        assertFalse(reopened.loaded.value)
        assertTrue(reopened.threads.value.isEmpty())
        val seen = mutableListOf<Pair<Int, Boolean>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            combine(reopened.threads, reopened.loaded) { threads, loaded -> threads.size to loaded }.collect { seen += it }
        }
        advanceUntilIdle()

        assertTrue(reopened.loaded.value)
        assertEquals(listOf("a"), reopened.threads.value.map { it.id })
        // Readers never see "loaded" with the list still empty.
        assertFalse(seen.toString(), (0 to true) in seen)
    }

    @Test
    fun `clear removes everything from memory and disk`() = runTest {
        val repo = repository()
        repo.upsert(thread("a", 1, turn("a1")))
        repo.clear()
        advanceUntilIdle()

        assertTrue(repo.threads.value.isEmpty())
        val reopened = repository()
        advanceUntilIdle()
        assertTrue(reopened.threads.value.isEmpty())
    }
}
