package com.exaapk.app.ui.settings

import android.app.Activity
import com.exaapk.app.core.AppSettings
import com.exaapk.app.core.AuthRepository
import com.exaapk.app.core.AuthState
import com.exaapk.app.core.Credential
import com.exaapk.app.core.SearchMode
import com.exaapk.app.core.Session
import com.exaapk.app.core.SettingsRepository
import com.exaapk.app.core.ThemeMode
import com.exaapk.app.ui.home.FakeThreads
import com.exaapk.app.ui.home.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    @Test
    fun failedSettingsWritesShowANoticeAndKeepTheOldValues() = runTest {
        val settings = ScriptedSettings(IOException("disk full"))
        val vm = SettingsViewModel(UnusedAuth, settings, FakeThreads())

        vm.setTheme(ThemeMode.DARK)
        assertEquals("Couldn't save settings. Try again.", vm.notice)
        assertEquals(ThemeMode.SYSTEM, vm.settings.value.theme)

        vm.noticeShown()
        assertNull(vm.notice)
        vm.setDefaultMode(SearchMode.PRO)
        assertEquals("Couldn't save settings. Try again.", vm.notice)
        assertEquals(SearchMode.SEARCH, vm.settings.value.defaultMode)
    }

    @Test
    fun cancelledSettingsWritesDoNotShowAFailureNotice() = runTest {
        val vm = SettingsViewModel(UnusedAuth, ScriptedSettings(CancellationException("cancelled")), FakeThreads())

        vm.setTheme(ThemeMode.DARK)
        vm.setDefaultMode(SearchMode.PRO)

        assertNull(vm.notice)
        assertEquals(AppSettings(), vm.settings.value)
    }
}

private class ScriptedSettings(private val failure: Exception? = null) : SettingsRepository {
    override val settings = MutableStateFlow(AppSettings())

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        val error = failure
        if (error != null) throw error
        settings.update { transform(it) }
    }
}

private object UnusedAuth : AuthRepository {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    override suspend fun signInWithExaAccount(activity: Activity): Session.ExaAccount = error("unused")
    override suspend fun signInWithApiKey(key: String): Session.ApiKey = error("unused")
    override suspend fun signOut() = Unit
    override suspend fun credential(forceRefresh: Boolean): Credential = error("unused")
}
