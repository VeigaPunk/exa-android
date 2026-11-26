package com.exaapk.app.ui.thread

import app.cash.turbine.test
import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.ui.home.FakeEngine
import com.exaapk.app.ui.home.FakeThreads
import com.exaapk.app.ui.home.MainDispatcherRule
import kotlinx.coroutines.test.runTest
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
}
