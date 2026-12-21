package com.exaapk.app.ui.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.Source
import com.exaapk.app.core.Turn
import com.exaapk.app.core.TurnStatus
import com.exaapk.app.ui.home.FakeEngine
import com.exaapk.app.ui.home.FakeThreads
import com.exaapk.app.ui.home.MainDispatcherRule
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private val zone = ZoneId.of("America/New_York")
    private val now = at(2025, 11, 21, 10, 0)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0) =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun thread(
        id: String,
        title: String,
        updatedAt: Long,
        query: String = title,
        answer: String = "An answer about $title.",
        status: TurnStatus = TurnStatus.COMPLETE,
        sources: List<Source> = emptyList(),
    ) = SearchThread(
        id = id,
        title = title,
        turns = listOf(
            Turn(id = "$id-1", query = query, mode = SearchMode.SEARCH, focus = Focus.WEB, createdAt = updatedAt, answer = answer, sources = sources, status = status),
        ),
        createdAt = updatedAt,
        updatedAt = updatedAt,
    )

    private fun TestScope.viewModel(threads: FakeThreads, engine: FakeEngine = FakeEngine(), saved: SavedStateHandle = SavedStateHandle()) =
        LibraryViewModel(
            threads,
            engine,
            clock = { now },
            zone = zone,
            computeDispatcher = main.dispatcher,
            deleteScope = CoroutineScope(Job() + main.dispatcher),
            savedState = saved,
        )

    @Test
    fun threadsAreGroupedByCalendarDayNewestFirst() = runTest {
        val vm = viewModel(
            FakeThreads(
                listOf(
                    thread("old", "Fall of Rome", at(2025, 10, 2, 9)),
                    thread("today-early", "Tides", at(2025, 11, 21, 0, 30)),
                    thread("yesterday-late", "Lisbon trip", at(2025, 11, 20, 23, 55)),
                    thread("week", "Index funds", at(2025, 11, 15, 12)),
                    thread("today", "Coroutines", at(2025, 11, 21, 9, 15)),
                    thread("eight-days", "Webb telescope", at(2025, 11, 13, 12)),
                ),
            ),
        )
        val sections = vm.state.value.sections
        assertEquals(
            listOf(RecencyGroup.TODAY, RecencyGroup.YESTERDAY, RecencyGroup.PREVIOUS_7_DAYS, RecencyGroup.OLDER),
            sections.map { it.group },
        )
        assertEquals(listOf("today", "today-early"), sections[0].rows.map { it.id })
        assertEquals(listOf("yesterday-late"), sections[1].rows.map { it.id })
        assertEquals(listOf("week"), sections[2].rows.map { it.id })
        assertEquals(listOf("eight-days", "old"), sections[3].rows.map { it.id })
        assertEquals("45m ago", sections[0].rows[0].timeLabel)
    }

    @Test
    fun rowsShowSourceCountAndStreamingState() = runTest {
        val sources = listOf(Source("https://a.test/1", "A"), Source("https://b.test/2", "B"), Source("https://a.test/1", "A again"))
        val vm = viewModel(
            FakeThreads(
                listOf(
                    thread("done", "Done", at(2025, 11, 21, 8), sources = sources),
                    thread("live", "Live", at(2025, 11, 21, 9), answer = "", status = TurnStatus.STREAMING),
                ),
            ),
        )
        val rows = vm.state.value.sections.single().rows.associateBy { it.id }
        assertEquals(2, rows.getValue("done").sourceCount)
        assertFalse(rows.getValue("done").streaming)
        assertTrue(rows.getValue("live").streaming)
    }

    @Test
    fun aTurnThatEndsInTheSameMillisecondStopsShowingAsStreaming() = runTest {
        val live = thread("fast", "Fast failure", at(2025, 11, 21, 9), answer = "", status = TurnStatus.STREAMING)
        val repo = FakeThreads(listOf(live))
        val vm = viewModel(repo)
        assertTrue(vm.state.value.sections.single().rows.single().streaming)

        // The engine stamps both saves with the clock, so a turn that fails at once keeps its updatedAt.
        repo.upsert(live.copy(turns = live.turns.map { it.copy(status = TurnStatus.FAILED, error = "Upstream model failed") }))

        assertFalse(vm.state.value.sections.single().rows.single().streaming)
    }

    @Test
    fun searchMatchesTitlesAndQuestionsCaseInsensitively() = runTest {
        val vm = viewModel(
            FakeThreads(
                listOf(
                    thread("a", "Ocean salinity", at(2025, 11, 21, 8), query = "Why is the sea salty?"),
                    thread("b", "Rust vs Go", at(2025, 11, 21, 7), query = "Rust or Go for a backend?"),
                ),
            ),
        )
        vm.onQueryChange("  SEA ")
        assertEquals(listOf("a"), vm.state.value.sections.flatMap { s -> s.rows.map { it.id } })
        vm.onQueryChange("rust")
        assertEquals(listOf("b"), vm.state.value.sections.flatMap { s -> s.rows.map { it.id } })

        vm.onQueryChange("quantum")
        assertTrue(vm.state.value.noMatches)
        assertFalse(vm.state.value.empty)

        vm.onQueryChange("")
        assertEquals(2, vm.state.value.sections.sumOf { it.rows.size })
    }

    @Test
    fun searchFindsTextInAnswersAndShowsWhereItWas() = runTest {
        val answer = "## Overview\n\nCities differ in many small ways that matter to visitors.\n\n" +
            "The **Monserrate** loop near [Sintra](https://a.test/hidden) is the standout [1].\n\n```kotlin\nval trail = 1\n```\n"
        val vm = viewModel(FakeThreads(listOf(thread("a", "Day trips", at(2025, 11, 21, 8), answer = answer))))
        fun preview(query: String): String? {
            vm.onQueryChange(query)
            return vm.state.value.sections.singleOrNull()?.rows?.single()?.preview
        }

        // Markup inside the phrase does not hide it.
        assertEquals("…visitors. The Monserrate loop near Sintra is the standout. val trail = 1", preview(" monserrate  LOOP "))
        assertTrue(preview("val trail")!!.contains("val trail = 1"))
        assertEquals("Overview Cities differ", preview("cities")!!.take(22))
        // A title match keeps the usual preview, and text the reader never sees does not match.
        assertTrue(preview("day trips")!!.startsWith("Overview Cities"))
        assertEquals(null, preview("hidden"))
    }

    @Test
    fun searchIsRestoredFromSavedState() = runTest {
        val repo = FakeThreads(listOf(thread("a", "Tides", at(2025, 11, 21, 8)), thread("b", "Rust traits", at(2025, 11, 21, 7))))
        val saved = SavedStateHandle()
        viewModel(repo, saved = saved).onQueryChange("rust")

        val restored = viewModel(repo, saved = saved)
        assertEquals("rust", restored.query)
        assertEquals(listOf("b"), restored.state.value.sections.flatMap { s -> s.rows.map { it.id } })
    }

    @Test
    fun noThreadsIsTheEmptyStateNotNoMatches() = runTest {
        val vm = viewModel(FakeThreads())
        assertTrue(vm.state.value.empty)
        assertFalse(vm.state.value.noMatches)
    }

    @Test
    fun libraryStaysLoadingUntilTheStoreHasBeenRead() = runTest {
        val repo = FakeThreads(loaded = false)
        val vm = viewModel(repo)
        // Not "Your library is empty": nothing is known yet.
        assertFalse(vm.state.value.loaded)

        repo.upsert(thread("a", "Tides", at(2025, 11, 21, 8)))
        repo.loaded.value = true
        assertTrue(vm.state.value.loaded)
        assertFalse(vm.state.value.empty)
        assertEquals(listOf("a"), vm.state.value.sections.flatMap { s -> s.rows.map { it.id } })
    }

    @Test
    fun deleteHidesTheThreadAndUndoDoesNotNeedAResurrectionUpsert() = runTest {
        val repo = FakeThreads(listOf(thread("a", "Tides", at(2025, 11, 21, 8)), thread("b", "Rome", at(2025, 11, 21, 7))))
        val vm = viewModel(repo)

        assertTrue(vm.delete("a"))
        assertEquals(listOf("a", "b"), repo.threads.value.map { it.id })
        assertEquals(listOf("b"), vm.state.value.sections.flatMap { s -> s.rows.map { it.id } })

        vm.undoDelete("a")
        assertEquals(listOf("a", "b"), vm.state.value.sections.flatMap { s -> s.rows.map { it.id } })
    }

    @Test
    fun deleteStandsOnceTheUndoWindowCloses() = runTest {
        val repo = FakeThreads(listOf(thread("a", "Tides", at(2025, 11, 21, 8))))
        val vm = viewModel(repo)
        vm.delete("a")
        vm.forgetDeleted("a")
        testScheduler.advanceUntilIdle()
        vm.undoDelete("a")
        assertTrue(repo.threads.value.isEmpty())
        assertTrue(vm.state.value.empty)
        assertFalse(vm.delete("a"))
    }

    @Test
    fun aDeleteInTheUndoWindowSurvivesProcessDeathAndCanStillBeUndone() = runTest {
        val repo = FakeThreads(listOf(thread("a", "Tides", at(2025, 11, 21, 8)), thread("b", "Rome", at(2025, 11, 21, 7))))
        val saved = SavedStateHandle()
        viewModel(repo, saved = saved).delete("a")

        val restored = viewModel(repo, saved = saved)
        assertEquals(listOf("b"), restored.state.value.sections.flatMap { s -> s.rows.map { it.id } })

        restored.undoDelete("a")
        assertEquals(listOf("a", "b"), restored.state.value.sections.flatMap { s -> s.rows.map { it.id } })
        assertEquals(listOf("a", "b"), repo.threads.value.map { it.id })
    }

    @Test
    fun deletesStayPendingUntilUndoneOrCommitted() = runTest {
        val repo = FakeThreads(listOf(thread("a", "Tides", at(2025, 11, 21, 8)), thread("b", "Rome", at(2025, 11, 21, 7))))
        val saved = SavedStateHandle()
        val vm = viewModel(repo, saved = saved)
        vm.delete("a")
        vm.delete("b")
        assertEquals(listOf("a", "b"), vm.pendingDeletes.value)
        // After process death the restored screen sees the same offers.
        assertEquals(listOf("a", "b"), viewModel(repo, saved = saved).pendingDeletes.value)

        vm.undoDelete("a")
        vm.forgetDeleted("b")
        testScheduler.advanceUntilIdle()
        assertTrue(vm.pendingDeletes.value.isEmpty())
        assertEquals(listOf("a"), repo.threads.value.map { it.id })
    }

    @Test
    fun clearingTheScreenCommitsAPendingDelete() = runTest {
        val repo = FakeThreads(listOf(thread("a", "Tides", at(2025, 11, 21, 8))))
        val store = ViewModelStore()
        val provider = ViewModelProvider(store, object : ViewModelProvider.Factory {
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>) = viewModel(repo) as T
        })
        provider[LibraryViewModel::class.java].delete("a")

        store.clear()
        testScheduler.advanceUntilIdle()

        assertTrue(repo.threads.value.isEmpty())
    }

    @Test
    fun deletingAStreamingThreadStopsItAndUndoKeepsThePersistedTurn() = runTest {
        val repo = FakeThreads(listOf(thread("live", "Live", at(2025, 11, 21, 9), status = TurnStatus.STREAMING)))
        val engine = FakeEngine()
        val vm = viewModel(repo, engine)

        vm.delete("live")
        assertEquals(listOf("live"), engine.stopped)

        vm.undoDelete("live")
        assertEquals(listOf("live"), repo.threads.value.map { it.id })
    }
}
