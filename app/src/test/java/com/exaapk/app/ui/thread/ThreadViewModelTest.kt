package com.exaapk.app.ui.thread

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.exaapk.app.core.ExaException
import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.ui.home.AskCall
import com.exaapk.app.ui.home.FakeEngine
import com.exaapk.app.ui.home.FakeThreads
import com.exaapk.app.ui.home.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ThreadViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    @Test
    fun unexpectedAskFailureIsShownInsteadOfEscapingTheAppScope() = runTest {
        val engine = FakeEngine { error("database closed") }
        val vm = ThreadViewModel("thread-1", FakeThreads(), engine, this)

        vm.messages.test {
            vm.ask("Why is the sky blue?", SearchMode.SEARCH, Focus.WEB)
            assertEquals("Something went wrong.", awaitItem())
        }
    }

    @Test
    fun failedFollowUpComesBackToTheFieldWithTheError() = runTest {
        val engine = FakeEngine { throw ExaException(ExaException.Kind.OUT_OF_CREDITS, "You're out of Exa credits.") }
        val vm = ThreadViewModel("thread-1", FakeThreads(), engine, this)
        vm.onDraftChange("And in Porto?")

        vm.messages.test {
            vm.submitDraft(SearchMode.PRO, Focus.WEB)
            assertEquals("", vm.draft)
            assertEquals("You're out of Exa credits.", awaitItem())
        }
        assertEquals("And in Porto?", vm.draft)
        assertEquals(listOf(AskCall("thread-1", "And in Porto?", SearchMode.PRO, Focus.WEB)), engine.asks)
    }

    @Test
    fun failedAskDoesNotOverwriteTextTypedSince() = runTest {
        val engine = FakeEngine { error("database closed") }
        val vm = ThreadViewModel("thread-1", FakeThreads(), engine, this)
        vm.onDraftChange("First question")

        vm.messages.test {
            vm.submitDraft(SearchMode.SEARCH, Focus.WEB)
            vm.onDraftChange("Second question")
            assertEquals("Something went wrong.", awaitItem())
        }
        assertEquals("Second question", vm.draft)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun failedAskRestoresTheDraftOnTheMainDispatcher() {
        // SavedStateHandle is main-thread only, and asks fail on the app scope's background thread.
        val mainScheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(mainScheduler))
        val appScope = CoroutineScope(UnconfinedTestDispatcher(TestCoroutineScheduler()))
        val vm = ThreadViewModel("thread-1", FakeThreads(), FakeEngine { error("database closed") }, appScope)
        vm.onDraftChange("And in Porto?")

        vm.submitDraft(SearchMode.SEARCH, Focus.WEB)
        assertEquals("", vm.draft)

        mainScheduler.advanceUntilIdle()
        assertEquals("And in Porto?", vm.draft)
    }

    @Test
    fun rapidRelatedAsksBeforeTheFirstTurnStreamsOnlyStartOne() = runTest {
        val release = CompletableDeferred<String>()
        val engine = FakeEngine { release.await() }
        val vm = ThreadViewModel("thread-1", FakeThreads(), engine, this)

        vm.ask("First related?", SearchMode.SEARCH, Focus.WEB)
        vm.ask("Second related?", SearchMode.SEARCH, Focus.WEB)
        runCurrent()

        assertEquals(listOf("First related?"), engine.asks.map { it.query })

        release.complete("thread-1")
        advanceUntilIdle()
        vm.ask("Second related?", SearchMode.SEARCH, Focus.WEB)
        runCurrent()

        assertEquals(listOf("First related?", "Second related?"), engine.asks.map { it.query })
    }

    @Test
    fun failedRelatedAskClearsTheInFlightGuardAndCanBeAskedAgain() = runTest {
        var fail = true
        val engine = FakeEngine {
            if (fail) throw ExaException(ExaException.Kind.NETWORK, "Offline")
            "thread-1"
        }
        val vm = ThreadViewModel("thread-1", FakeThreads(), engine, this)

        vm.messages.test {
            vm.ask("First related?", SearchMode.SEARCH, Focus.WEB)
            assertEquals("Offline", awaitItem())
        }
        assertEquals("First related?", vm.draft)

        fail = false
        vm.ask("Next related?", SearchMode.SEARCH, Focus.WEB)
        advanceUntilIdle()
        assertEquals(listOf("First related?", "Next related?"), engine.asks.map { it.query })
    }

    @Test
    fun submitDraftWhileAnotherAskIsStartingKeepsTheTypedDraft() = runTest {
        val release = CompletableDeferred<String>()
        val engine = FakeEngine { release.await() }
        val vm = ThreadViewModel("thread-1", FakeThreads(), engine, this)
        vm.ask("Related", SearchMode.SEARCH, Focus.WEB)
        vm.onDraftChange("Typed follow-up")

        vm.submitDraft(SearchMode.SEARCH, Focus.WEB)
        assertEquals("Typed follow-up", vm.draft)

        release.complete("thread-1")
        advanceUntilIdle()
        assertEquals(listOf("Related"), engine.asks.map { it.query })
    }

    @Test
    fun draftIsRestoredFromSavedState() {
        val saved = SavedStateHandle()
        ThreadViewModel("thread-1", FakeThreads(), FakeEngine(), CoroutineScope(Job()), saved).onDraftChange("Half a question")

        val restored = ThreadViewModel("thread-1", FakeThreads(), FakeEngine(), CoroutineScope(Job()), saved)
        assertEquals("Half a question", restored.draft)
    }
}
