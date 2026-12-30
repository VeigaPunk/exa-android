package com.exaapk.app.ui.thread

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.exaapk.app.core.ExaException
import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.ThreadEngine
import com.exaapk.app.core.ThreadRepository
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the thread screen shows: nothing yet, the thread, or a not-found state (e.g. deleted). */
internal sealed interface ThreadLoad {
    data object Loading : ThreadLoad
    data object Missing : ThreadLoad
    data class Loaded(val thread: SearchThread) : ThreadLoad
}

/**
 * Screen state for one thread. Asking, retrying and deleting run in the application scope so
 * they finish even if the user leaves the screen mid-tap; the answers themselves stream in the
 * engine. The ask field's draft lives here, in [savedState], so it survives process death too.
 */
internal class ThreadViewModel(
    private val threadId: String,
    private val threads: ThreadRepository,
    private val engine: ThreadEngine,
    private val appScope: CoroutineScope,
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    /** The follow-up field's text. Compose state so the text field never lags behind the keyboard. */
    var draft by mutableStateOf(savedState.get<String>(DRAFT_KEY).orEmpty())
        private set

    val thread: StateFlow<ThreadLoad> = threads.thread(threadId)
        .map { if (it == null) ThreadLoad.Missing else ThreadLoad.Loaded(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThreadLoad.Loading)

    /** True from tapping until engine.ask returns, before a STREAMING turn makes the screen busy. */
    private val submitting = AtomicBoolean(false)

    private val messageChannel = Channel<String>(Channel.BUFFERED)

    /** One-off messages for the snackbar (failures that have no place in the thread itself). */
    val messages: Flow<String> = messageChannel.receiveAsFlow()

    fun onDraftChange(value: String) {
        draft = value
        savedState[DRAFT_KEY] = value
    }

    /** Sends the field's text. The field clears right away and gets the text back if the ask fails. */
    fun submitDraft(mode: SearchMode, focus: Focus) {
        val question = draft
        if (question.isBlank() || submitting.get()) return
        onDraftChange("")
        ask(question, mode, focus)
    }

    /** Asks [query] in this thread; if it cannot start, it comes back to an empty field. */
    fun ask(query: String, mode: SearchMode, focus: Focus) {
        if (query.isBlank() || !submitting.compareAndSet(false, true)) return
        launchReporting(onFailure = { if (draft.isBlank()) onDraftChange(query.trim()) }) {
            try {
                engine.ask(threadId, query, mode, focus)
            } finally {
                submitting.set(false)
            }
        }
    }

    fun retry(turnId: String) = launchReporting { engine.retry(threadId, turnId) }

    fun stop() = engine.stop(threadId)

    fun delete() = launchReporting {
        engine.stop(threadId)
        threads.delete(threadId)
    }

    fun showMessage(message: String) {
        messageChannel.trySend(message)
    }

    /** [onFailure] runs on the main thread: it may write the draft to [savedState], which is main-thread only. */
    private fun launchReporting(onFailure: () -> Unit = {}, block: suspend () -> Unit) {
        appScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExaException) {
                withContext(Dispatchers.Main) { onFailure() }
                messageChannel.trySend(e.message ?: GENERIC_ERROR)
            } catch (_: Exception) {
                withContext(Dispatchers.Main) { onFailure() }
                messageChannel.trySend(GENERIC_ERROR)
            }
        }
    }

    private companion object {
        const val GENERIC_ERROR = "Something went wrong."
        const val DRAFT_KEY = "draft"
    }
}
