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
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream

/**
 * All threads live in memory as a [StateFlow] and are mirrored to one JSON file in app-private
 * storage.
 *
 * Writes are coalesced: [upsert] updates memory at once and signals a writer that saves the latest
 * snapshot, then waits [writeIntervalMs] before saving again, so a streaming answer costs a few
 * writes per second at most and the last change is always written. A failed save is retried with a
 * delay that doubles up to [WRITE_RETRY_MAX_DELAY_MS]. Each save goes to a temp file that is fsynced
 * and renamed over the real one, so a crash never leaves a half-written file.
 */
class ThreadRepositoryImpl internal constructor(
    private val file: File,
    private val json: Json,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val writeIntervalMs: Long = WRITE_INTERVAL_MS,
    // Malformed bytes decode to replacement characters and then fail as JSON, so a damaged file is quarantined.
    private val readStore: (File) -> String = { String(Files.readAllBytes(it.toPath())) },
) : ThreadRepository {

    constructor(context: Context, json: Json, appScope: CoroutineScope) :
        this(File(context.filesDir, FILE_NAME), json, appScope)

    private val state = MutableStateFlow<List<SearchThread>>(emptyList())
    override val threads: StateFlow<List<SearchThread>> = state.asStateFlow()

    /** Completes after the initial load attempt, even if storage is temporarily unreadable. */
    private val loadAttempted = CompletableDeferred<Unit>()

    /** True after the initial attempt, so an unreadable store cannot leave the UI loading forever. */
    private val read = MutableStateFlow(false)
    override val loaded: StateFlow<Boolean> = read.asStateFlow()
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val fileLock = Mutex()
    @Volatile private var needsReload = true

    /**
     * Ids deleted in this process. Deletion is final: an upsert racing a delete (a turn finishing
     * as the user deletes its thread) must never bring the thread back. Guarded by [mutationLock].
     */
    private val deleted = HashSet<String>()
    private val mutationLock = Any()

    init {
        scope.launch(io) {
            try {
                fileLock.withLock { load() }
            } catch (e: IOException) {
                Log.w(TAG, "Could not load threads; retaining the original store", e)
            }
            loadAttempted.complete(Unit)
            // The initial attempt has settled even if an I/O error left writes blocked.
            read.value = true
            var failures = 0
            while (true) {
                dirty.receive()
                failures = if (write()) 0 else failures + 1
                delay(if (failures == 0) writeIntervalMs else minOf(writeIntervalMs shl minOf(failures, 6), WRITE_RETRY_MAX_DELAY_MS))
            }
        }
    }

    override fun thread(id: String): Flow<SearchThread?> = flow {
        loadAttempted.await()
        emitAll(state.map { list -> list.firstOrNull { it.id == id } })
    }.distinctUntilChanged()

    override suspend fun upsert(thread: SearchThread) {
        awaitWritable()
        synchronized(mutationLock) {
            if (thread.id in deleted) return
            state.update { list -> sorted(list.filterNot { it.id == thread.id } + thread) }
        }
        dirty.trySend(Unit)
    }

    override suspend fun delete(id: String) {
        awaitWritable()
        synchronized(mutationLock) {
            deleted += id
            state.update { list -> list.filterNot { it.id == id } }
        }
        dirty.trySend(Unit)
    }

    override suspend fun clear() {
        awaitWritable()
        synchronized(mutationLock) {
            state.value.mapTo(deleted) { it.id }
            state.value = emptyList()
        }
        dirty.trySend(Unit)
    }

    /** Writes the current snapshot now, bypassing the coalescing delay. */
    internal suspend fun flush() {
        awaitWritable()
        write()
    }

    /** Memory-only changes made while storage is unreadable are kept and merged after a reload. */
    private suspend fun awaitWritable() {
        loadAttempted.await()
        if (needsReload) withContext(io) {
            fileLock.withLock {
                if (needsReload) {
                    try {
                        load()
                    } catch (e: IOException) {
                        Log.w(TAG, "Thread store still unreadable; keeping changes in memory", e)
                    }
                }
            }
        }
    }

    /** Called under [fileLock]. Only a successful read enables writes. */
    private suspend fun load() {
        var lastFailure: IOException? = null
        for (attempt in 1..READ_ATTEMPTS) {
            val text = if (!file.exists()) null else try {
                readStore(file)
            } catch (e: IOException) {
                lastFailure = e
                if (attempt < READ_ATTEMPTS) delay(READ_RETRY_DELAY_MS)
                continue
            }
            val stored: List<SearchThread> = if (text == null) emptyList() else try {
                json.decodeFromString(Store.serializer(), text).threads
            } catch (e: IllegalArgumentException) {
                // kotlinx.serialization's SerializationException is an IllegalArgumentException.
                quarantine(e)
                emptyList()
            }
            val repaired = stored.map { it.withoutStreamingTurns() }
            val merged = synchronized(mutationLock) {
                val memory = state.value
                val next = sorted(memory + repaired.filter { kept -> kept.id !in deleted && memory.none { it.id == kept.id } })
                state.value = next
                next
            }
            needsReload = false
            if (merged != stored) dirty.trySend(Unit)
            return
        }
        throw lastFailure!!
    }

    /** Keeps malformed content aside for inspection. The caller holds [fileLock]. */
    private fun quarantine(cause: IllegalArgumentException) {
        val aside = File(file.parentFile, "${file.nameWithoutExtension}.corrupt-${System.currentTimeMillis()}.json")
        val moved = runCatching { Files.move(file.toPath(), aside.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isSuccess
        if (!moved) file.delete()
        // Only the exception type is logged: a JSON decoding message quotes the input, the user's own questions and answers.
        Log.w(TAG, "Malformed thread store (${cause.javaClass.name}); ${if (moved) "kept as ${aside.name}" else "deleted"}")
    }

    @OptIn(ExperimentalSerializationApi::class) // encodeToStream: the library is never held in memory as one JSON string.
    private suspend fun write(): Boolean = withContext(io) {
        fileLock.withLock {
            // No snapshot may replace a library whose content has never been read successfully.
            if (needsReload) return@withLock true
            try {
                file.parentFile?.mkdirs()
                val tmp = tempFile()
                FileOutputStream(tmp).use { out ->
                    json.encodeToStream(Store.serializer(), Store(threads = state.value), out)
                    out.fd.sync()
                }
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                true
            } catch (e: IOException) {
                // Memory stays authoritative; retry instead of waiting for another change.
                Log.w(TAG, "Could not save threads", e)
                dirty.trySend(Unit)
                false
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
        private const val WRITE_RETRY_MAX_DELAY_MS = 30_000L
        private const val READ_ATTEMPTS = 3
        private const val READ_RETRY_DELAY_MS = 100L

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
