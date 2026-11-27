package com.exaapk.app.data.threads

import android.content.Context
import android.util.Log
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.ThreadRepository
import com.exaapk.app.core.TurnStatus
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * All threads live in memory as a [StateFlow] and are mirrored to one JSON file in app-private
 * storage.
 *
 * Writes are coalesced: [upsert] updates memory at once and signals a writer that saves the latest
 * snapshot, then waits [writeIntervalMs] before saving again, so a streaming answer costs a few
 * writes per second at most and the last change is always written. Each save goes to a temp file
 * that is fsynced and renamed over the real one, so a crash never leaves a half-written file.
 */
class ThreadRepositoryImpl internal constructor(
    private val file: File,
    private val json: Json,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val writeIntervalMs: Long = WRITE_INTERVAL_MS,
) : ThreadRepository {

    constructor(context: Context, json: Json, appScope: CoroutineScope) :
        this(File(context.filesDir, FILE_NAME), json, appScope)

    private val state = MutableStateFlow<List<SearchThread>>(emptyList())
    override val threads: StateFlow<List<SearchThread>> = state.asStateFlow()

    /** True once the file has been read; every mutation waits for it so nothing is overwritten. */
    private val read = MutableStateFlow(false)
    override val loaded: StateFlow<Boolean> = read.asStateFlow()
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val fileLock = Mutex()

    /**
     * Ids deleted in this process. Deletion is final: an upsert racing a delete (a turn finishing
     * as the user deletes its thread) must never bring the thread back. Guarded by [mutationLock].
     */
    private val deleted = HashSet<String>()
    private val mutationLock = Any()

    init {
        scope.launch(io) {
            val (restored, repaired) = load()
            state.value = sorted(restored)
            // After the threads, so no reader sees "loaded" with the list still empty.
            read.value = true
            if (repaired) dirty.trySend(Unit)
            while (true) {
                dirty.receive()
                write(state.value)
                delay(writeIntervalMs)
            }
        }
    }

    override fun thread(id: String): Flow<SearchThread?> = flow {
        awaitRead()
        emitAll(state.map { list -> list.firstOrNull { it.id == id } })
    }.distinctUntilChanged()

    override suspend fun upsert(thread: SearchThread) {
        awaitRead()
        synchronized(mutationLock) {
            if (thread.id in deleted) return
            state.update { list -> sorted(list.filterNot { it.id == thread.id } + thread) }
        }
        dirty.trySend(Unit)
    }

    override suspend fun delete(id: String) {
        awaitRead()
        synchronized(mutationLock) {
            deleted += id
            state.update { list -> list.filterNot { it.id == id } }
        }
        dirty.trySend(Unit)
    }

    override suspend fun clear() {
        awaitRead()
        synchronized(mutationLock) {
            state.value.mapTo(deleted) { it.id }
            state.value = emptyList()
        }
        dirty.trySend(Unit)
    }

    /** Writes the current snapshot now, bypassing the coalescing delay. */
    internal suspend fun flush() {
        awaitRead()
        write(state.value)
    }

    private suspend fun awaitRead() {
        read.first { it }
    }

    /** Stored threads, and whether loading changed them (interrupted turns) so they need saving. */
    private suspend fun load(): Pair<List<SearchThread>, Boolean> = fileLock.withLock {
        tempFile().delete()
        if (!file.exists()) return emptyList<SearchThread>() to false
        try {
            val stored = json.decodeFromString(Store.serializer(), file.readText()).threads
            val repaired = stored.map { it.withoutStreamingTurns() }
            repaired to (repaired != stored)
        } catch (e: IllegalArgumentException) {
            // kotlinx.serialization's SerializationException is an IllegalArgumentException.
            quarantine(e)
            emptyList<SearchThread>() to false
        } catch (e: IOException) {
            quarantine(e)
            emptyList<SearchThread>() to false
        }
    }

    /** Keeps an unreadable file aside for inspection; the app starts with no threads. */
    private fun quarantine(cause: Exception) {
        val aside = File(file.parentFile, "${file.nameWithoutExtension}.corrupt-${System.currentTimeMillis()}.json")
        val moved = runCatching { Files.move(file.toPath(), aside.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isSuccess
        if (!moved) file.delete()
        // Only the exception type is logged: a JSON decoding message quotes the input, the user's own questions and answers.
        Log.w(TAG, "Thread store unreadable (${cause.javaClass.name}); ${if (moved) "kept as ${aside.name}" else "deleted"}")
    }

    private suspend fun write(threads: List<SearchThread>) = withContext(io) {
        fileLock.withLock {
            try {
                file.parentFile?.mkdirs()
                val tmp = tempFile()
                FileOutputStream(tmp).use { out ->
                    out.write(json.encodeToString(Store.serializer(), Store(threads = threads)).toByteArray())
                    out.fd.sync()
                }
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: IOException) {
                // Memory stays authoritative; the next change retries the write.
                Log.w(TAG, "Could not save threads", e)
            }
        }
    }

    private fun tempFile() = File(file.parentFile, "${file.name}.tmp")

    @Serializable
    private data class Store(val version: Int = 1, val threads: List<SearchThread>)

    internal companion object {
        const val FILE_NAME = "threads.json"
        private const val TAG = "ThreadRepository"
        private const val WRITE_INTERVAL_MS = 400L

        private fun sorted(threads: List<SearchThread>) = threads.sortedByDescending { it.updatedAt }

        /** A turn still streaming when the process died can never finish: show it as stopped. */
        private fun SearchThread.withoutStreamingTurns(): SearchThread =
            if (turns.none { it.status == TurnStatus.STREAMING }) {
                this
            } else {
                copy(
                    turns = turns.map {
                        if (it.status == TurnStatus.STREAMING) it.copy(status = TurnStatus.STOPPED, statusMessage = null) else it
                    },
                )
            }
    }
}
