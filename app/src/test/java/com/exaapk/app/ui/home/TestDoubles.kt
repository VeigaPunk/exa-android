package com.exaapk.app.ui.home

import com.exaapk.app.core.AnswerEvent
import com.exaapk.app.core.AppSettings
import com.exaapk.app.core.AskRequest
import com.exaapk.app.core.DiscoverItem
import com.exaapk.app.core.DiscoverTopic
import com.exaapk.app.core.ExaBackend
import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.core.SearchThread
import com.exaapk.app.core.SettingsRepository
import com.exaapk.app.core.ThreadEngine
import com.exaapk.app.core.ThreadRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Runs `viewModelScope` (Dispatchers.Main) on a test dispatcher that `runTest` shares. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

class FakeSettings(initial: AppSettings = AppSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(initial)
    override suspend fun update(transform: (AppSettings) -> AppSettings) = settings.update(transform)
}

data class AskCall(val threadId: String?, val query: String, val mode: SearchMode, val focus: Focus)

/** Records asks; [answer] decides each outcome (return an id, throw, or suspend). */
class FakeEngine(var answer: suspend (AskCall) -> String = { "thread-1" }) : ThreadEngine {
    val asks = mutableListOf<AskCall>()
    val stopped = mutableListOf<String>()

    override suspend fun ask(threadId: String?, query: String, mode: SearchMode, focus: Focus): String {
        val call = AskCall(threadId, query, mode, focus)
        asks += call
        return answer(call)
    }

    override fun stop(threadId: String) {
        stopped += threadId
    }

    override suspend fun retry(threadId: String, turnId: String) = Unit
}

/**
 * In-memory repository; most recently updated first, including the real tombstone rule.
 * [loaded] starts true unless a test plays the store still being read.
 */
class FakeThreads(initial: List<SearchThread> = emptyList(), loaded: Boolean = true) : ThreadRepository {
    private val store = MutableStateFlow(initial.sortedByDescending { it.updatedAt })
    private val deleted = mutableSetOf<String>()
    override val threads: StateFlow<List<SearchThread>> = store
    override val loaded = MutableStateFlow(loaded)

    override fun thread(id: String): Flow<SearchThread?> = store.map { all -> all.firstOrNull { it.id == id } }

    override suspend fun upsert(thread: SearchThread) {
        if (thread.id in deleted) return
        store.update { all -> (all.filterNot { it.id == thread.id } + thread).sortedByDescending { it.updatedAt } }
    }

    override suspend fun delete(id: String) {
        deleted += id
        store.update { all -> all.filterNot { it.id == id } }
    }

    override suspend fun clear() {
        deleted += store.value.map { it.id }
        store.value = emptyList()
    }
}

/** Counts discover calls per topic; [stories] decides each outcome. */
class FakeBackend(var stories: suspend (DiscoverTopic) -> List<DiscoverItem> = { emptyList() }) : ExaBackend {
    val discoverCalls = mutableListOf<DiscoverTopic>()

    override fun ask(request: AskRequest): Flow<AnswerEvent> = emptyFlow()

    override suspend fun discover(topic: DiscoverTopic): List<DiscoverItem> {
        discoverCalls += topic
        return stories(topic)
    }
}
