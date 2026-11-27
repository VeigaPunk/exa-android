package com.exaapk.app.ui.auth

import android.app.Activity
import com.exaapk.app.core.AuthRepository
import com.exaapk.app.core.AuthState
import com.exaapk.app.core.Credential
import com.exaapk.app.core.ExaException
import com.exaapk.app.core.Session
import com.exaapk.app.ui.home.MainDispatcherRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SignInViewModelTest {

    @get:Rule val main = MainDispatcherRule()

    private class FakeAuth(private val accepts: String) : AuthRepository {
        val tried = mutableListOf<String>()
        override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
        override suspend fun signInWithExaAccount(activity: Activity): Session.ExaAccount =
            throw ExaException(ExaException.Kind.NETWORK, "No internet connection.")
        override suspend fun signInWithApiKey(key: String): Session.ApiKey {
            tried += key
            if (key != accepts) throw ExaException(ExaException.Kind.UNAUTHORIZED, "Exa didn't accept that API key.")
            return Session.ApiKey("…$key")
        }
        override suspend fun signOut() = Unit
        override suspend fun credential(forceRefresh: Boolean): Credential = error("unused")
    }

    @Test
    fun typedKeyStaysWithTheViewModelUntilTheSheetCloses() {
        val vm = SignInViewModel(FakeAuth(accepts = "good"))
        vm.openKeySheet()
        vm.onKeyChange("half-typed")
        assertTrue(vm.keySheetOpen)
        assertEquals("half-typed", vm.key)

        vm.closeKeySheet()
        assertFalse(vm.keySheetOpen)
        assertEquals("", vm.key)
    }

    @Test
    fun rejectedKeyStaysForEditingAndEditingClearsTheError() = runTest {
        val auth = FakeAuth(accepts = "good")
        val vm = SignInViewModel(auth)
        vm.openKeySheet()
        vm.onKeyChange("bad")
        vm.signInWithKey()

        assertEquals(listOf("bad"), auth.tried)
        assertEquals("Exa didn't accept that API key.", vm.keyError)
        assertEquals("bad", vm.key)
        vm.onKeyChange("good")
        assertNull(vm.keyError)

        vm.signInWithKey()
        assertFalse(vm.keySheetOpen)
        assertEquals("", vm.key)
    }

    @Test
    fun aKeySignInClearsAnEarlierAccountSignInError() = runTest {
        val vm = SignInViewModel(FakeAuth(accepts = "good"))
        vm.signInWithExa(Activity(), SignInMethod.GOOGLE)
        assertEquals("No internet connection.", vm.error)

        vm.openKeySheet()
        vm.onKeyChange("good")
        vm.signInWithKey()
        assertFalse(vm.keySheetOpen)
        // The ViewModel outlives the sign-in; after a later sign-out the old error must not return.
        assertNull(vm.error)
    }
}
