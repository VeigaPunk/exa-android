package com.exaapk.app.data.exa

import android.app.Activity
import app.cash.turbine.test
import com.exaapk.app.core.AnswerEvent
import com.exaapk.app.core.AskRequest
import com.exaapk.app.core.AuthRepository
import com.exaapk.app.core.AuthState
import com.exaapk.app.core.Credential
import com.exaapk.app.core.DiscoverItem
import com.exaapk.app.core.DiscoverTopic
import com.exaapk.app.core.ExaBackend
import com.exaapk.app.core.ExaException
import com.exaapk.app.core.Focus
import com.exaapk.app.core.SearchMode
import com.exaapk.app.core.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class RoutingBackendTest {

    private class FakeAuth(var credential: Credential?) : AuthRepository {
        override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
        override suspend fun signInWithExaAccount(activity: Activity): Session.ExaAccount = error("unused")
        override suspend fun signInWithApiKey(key: String): Session.ApiKey = error("unused")
        override suspend fun signOut() = Unit
        override suspend fun credential(forceRefresh: Boolean): Credential =
            credential ?: throw ExaException(ExaException.Kind.UNAUTHORIZED, "Signed out")
    }

    private class FakeBackend(private val name: String) : ExaBackend {
        override fun ask(request: AskRequest): Flow<AnswerEvent> = flowOf(AnswerEvent.TextDelta(name))
        override suspend fun discover(topic: DiscoverTopic) = listOf(DiscoverItem(title = name, url = "https://$name.test"))
    }

    private val request = AskRequest("q", emptyList(), SearchMode.SEARCH, Focus.WEB)
    private val api = FakeBackend("api")
    private val mcp = FakeBackend("mcp")

    @Test
    fun apiKeyRoutesToApi() = runTest {
        val routing = RoutingBackend(FakeAuth(Credential.ApiKey("k")), api = api, mcp = mcp)
        routing.ask(request).test {
            assertEquals(AnswerEvent.TextDelta("api"), awaitItem())
            awaitComplete()
        }
        assertEquals("api", routing.discover(DiscoverTopic.TOP).single().title)
    }

    @Test
    fun bearerRoutesToMcp() = runTest {
        val routing = RoutingBackend(FakeAuth(Credential.Bearer("t")), api = api, mcp = mcp)
        routing.ask(request).test {
            assertEquals(AnswerEvent.TextDelta("mcp"), awaitItem())
            awaitComplete()
        }
        assertEquals("mcp", routing.discover(DiscoverTopic.TECH).single().title)
    }

    @Test
    fun routeIsChosenPerCall() = runTest {
        val auth = FakeAuth(Credential.ApiKey("k"))
        val routing = RoutingBackend(auth, api = api, mcp = mcp)
        val flow = routing.ask(request) // cold: nothing is chosen until collected
        auth.credential = Credential.Bearer("t")
        flow.test {
            assertEquals(AnswerEvent.TextDelta("mcp"), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun signedOutFailsWithUnauthorized() = runTest {
        val routing = RoutingBackend(FakeAuth(null), api = api, mcp = mcp)
        routing.ask(request).test {
            val error = awaitError()
            assertSame(ExaException.Kind.UNAUTHORIZED, (error as ExaException).kind)
        }
        try {
            routing.discover(DiscoverTopic.TOP)
            fail("expected ExaException")
        } catch (e: ExaException) {
            assertSame(ExaException.Kind.UNAUTHORIZED, e.kind)
        }
    }
}
