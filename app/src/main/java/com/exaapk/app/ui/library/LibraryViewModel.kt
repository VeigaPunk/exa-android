package com.exaapk.app.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.ThreadEngine
import com.exaapk.app.core.ThreadRepository
import com.exaapk.app.core.TurnStatus
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Library: saved threads grouped by recency, a title, question and answer filter, and delete with undo.
 * A delete hides the thread immediately but only touches the repository when Undo expires.
 */
class LibraryViewModel(
    private val threads: ThreadRepository,
    private val engine: ThreadEngine,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** Where rows are built; previews run regexes over every answer, so not on the main thread. */
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Unlike viewModelScope, this must survive the screen until committed deletes are written. */
    private val deleteScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Keeps the search text, and deletes still waiting for Undo, across process death. */
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    /** The search field's text. Compose state so the text field never lags behind the keyboard. */
    var query by mutableStateOf(savedState.get<String>(QUERY_KEY).orEmpty())
        private set

    private val queryFlow = MutableStateFlow(query)
    private val tick = MutableStateFlow(0)

    /** Deleted ids hidden right away; the repository copy stays until the undo window closes. */
    private val hidden = MutableStateFlow(savedState.get<List<String>>(PENDING_KEY).orEmpty().toSet())
    private val pending = MutableStateFlow(savedState.get<List<String>>(PENDING_KEY).orEmpty())

    /**
     * Deletes still offering Undo, oldest first. Kept here rather than in the snackbar's coroutine,
     * so a rotation or process death inside the undo window offers Undo again instead of deciding.
     */
    val pendingDeletes: StateFlow<List<String>> = pending.asStateFlow()

    private val deleteJobs = mutableMapOf<String, Job>()
    /**
     * Per-thread row content, valid while the repository still holds the same thread object. Not
     * keyed by `updatedAt`: two saves of a turn can land in the same millisecond, and the second
     * (the one that ends the turn) must not reuse the row built for the first.
     * Only touched from the sequential flow below.
     */
    private val rowCache = HashMap<String, Pair<SearchThread, RowContent>>()

    val state: StateFlow<LibraryUiState> =
        combine(threads.threads, threads.loaded, queryFlow, hidden, tick) { all, ready, q, gone, _ ->
            // An empty list before the store has been read is not an empty library.
            if (!ready) return@combine LibraryUiState(empty = all.isEmpty(), loaded = false)
            val visible = if (gone.isEmpty()) all else all.filterNot { it.id in gone }
            rowCache.keys.retainAll(visible.mapTo(HashSet()) { it.id })
            buildLibrary(visible, q, clock(), zone, ::cachedContent)
        }
            .flowOn(computeDispatcher)
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                LibraryUiState(empty = threads.threads.value.isEmpty(), loaded = false),
            )

    private fun cachedContent(thread: SearchThread): RowContent {
        rowCache[thread.id]?.let { (cached, content) -> if (cached === thread) return content }
        return rowContent(thread).also { rowCache[thread.id] = thread to it }
    }

    fun onQueryChange(value: String) {
        query = value
        queryFlow.value = value
        savedState[QUERY_KEY] = value
    }

    /** Recomputes relative times and day groups; the screen calls this on entry and every minute. */
    fun refreshTime() = tick.update { it + 1 }

    /** Stops an active answer and hides its thread; the repository delete waits for the undo window. */
    fun delete(id: String): Boolean {
        val thread = threads.threads.value.firstOrNull { it.id == id } ?: return false
        if (thread.turns.lastOrNull()?.status == TurnStatus.STREAMING) engine.stop(id)
        hidden.update { it + id }
        setPending(pending.value - id + id)
        return true
    }

    /** Undo only has to un-hide: the original was never removed from the repository. */
    fun undoDelete(id: String) {
        deleteJobs.remove(id)?.cancel()
        hidden.update { it - id }
        setPending(pending.value - id)
    }

    /** The undo window for [id] closed; run the real delete independently of [viewModelScope]. */
    fun forgetDeleted(id: String) {
        if (id !in hidden.value || deleteJobs.containsKey(id)) return
        setPending(pending.value - id)
        deleteJobs[id] = deleteScope.launch {
            withContext(NonCancellable) { threads.delete(id) }
        }
    }

    private fun setPending(ids: List<String>) {
        pending.value = ids
        savedState[PENDING_KEY] = ArrayList(ids)
    }

    override fun onCleared() {
        hidden.value.toList().forEach(::forgetDeleted)
        super.onCleared()
    }

    private companion object {
        const val QUERY_KEY = "query"
        const val PENDING_KEY = "pendingDeletes"
    }
}
