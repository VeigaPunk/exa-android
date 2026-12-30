package com.exaapk.app.data.auth

import com.exaapk.app.core.AuthState
import com.exaapk.app.core.Credential
import com.exaapk.app.core.ExaException
import com.exaapk.app.core.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponseBody
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthRepositoryImplTest {

    private val exa = FakeExa()
    private val store = InMemoryAuthStore()
    private val scopes = mutableListOf<CoroutineScope>()
    private val now = 1_800_000_000_000L

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        exa.close()
    }

    private fun TestScope.repo(): AuthRepositoryImpl {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val appScope = CoroutineScope(SupervisorJob() + dispatcher).also { scopes += it }
        return AuthRepositoryImpl(
            store = store,
            oauth = OAuthClient(testHttp, testJson, exa.issuer),
            keys = ApiKeyValidator(testHttp, exa.issuer),
            json = testJson,
            browserFor = { error("tests drive authorize() directly") },
            scope = appScope,
            io = dispatcher,
            clock = { now },
        )
    }

    private fun redirect(query: String) = "com.exaapk.app:/oauth2redirect?$query"

    private suspend fun failure(block: suspend () -> Unit): ExaException {
        try {
            block()
        } catch (e: ExaException) {
            return e
        }
        fail("expected ExaException")
        error("unreachable")
    }

    private fun signedIn(expiresAt: Long, tokenEndpoint: String = "${exa.issuer}/oauth/token") = AuthRecord(
        tokens = StoredTokens(
            accessToken = "access-0",
            refreshToken = "refresh-0",
            expiresAt = expiresAt,
            clientId = "mcp_test",
            tokenEndpoint = tokenEndpoint,
            revocationEndpoint = "${exa.issuer}/oauth/revoke",
        ),
        profile = Profile("Ada Lovelace", "ada@example.com", null),
        client = RegisteredClient("mcp_test", "${exa.issuer}/oauth/register"),
    )

    // --- Exa account sign-in -------------------------------------------------------------

    @Test
    fun exaSignInCompletesThroughRedirect() = runTest {
        val access = jwt("""{"sub":"u1","name":"Ada Lovelace","email":"ada@example.com"}""")
        exa.token = { jsonResponse(200, tokenJson(access, "refresh-1")) }
        val repo = repo()
        val browser = FakeBrowser()

        val signIn = async { repo.authorize(browser) }
        val url = browser.opened.await().toHttpUrl()
        repo.handleRedirect(redirect("code=code-1&state=${url.queryParameter("state")}"))
        val session = signIn.await()

        assertEquals(Session.ExaAccount("Ada Lovelace", "ada@example.com", null), session)
        assertEquals(AuthState.SignedIn(session), repo.state.value)
        assertEquals(Credential.Bearer(access), repo.credential())
        val form = exa.requestsTo("/oauth/token").single().form()
        assertEquals("code-1", form["code"])
        assertEquals(url.queryParameter("code_challenge"), Pkce.challengeFor(form.getValue("code_verifier")))
        assertEquals(url.queryParameter("client_id"), form["client_id"])
        assertTrue(url.queryParameter("state")!!.length >= 22)
        assertNull(store.record.pending)
        assertEquals("refresh-1", store.record.tokens?.refreshToken)
        assertEquals(now + 3_600_000, store.record.tokens?.expiresAt)
    }

    @Test
    fun clientIsRegisteredOnceAndAgainOnlyWhenExaForgetsIt() = runTest {
        val repo = repo()
        val first = FakeBrowser()
        val attempt1 = async { runCatching { repo.authorize(first) } }
        assertEquals("mcp_test_1", first.opened.await().toHttpUrl().queryParameter("client_id"))
        attempt1.cancel()

        val second = FakeBrowser()
        val attempt2 = async { runCatching { repo.authorize(second) } }
        assertEquals("mcp_test_1", second.opened.await().toHttpUrl().queryParameter("client_id"))
        assertEquals(1, exa.requestsTo("/oauth/register").size)
        attempt2.cancel()

        // Exa no longer knows the cached client: its authorize page refuses it.
        exa.rejectedClients = setOf("mcp_test_1")
        val third = FakeBrowser()
        val attempt3 = async { runCatching { repo.authorize(third) } }
        assertEquals("mcp_test_2", third.opened.await().toHttpUrl().queryParameter("client_id"))
        assertEquals(2, exa.requestsTo("/oauth/register").size)
        assertEquals("mcp_test_2", store.record.client?.clientId)
        attempt3.cancel()
    }

    @Test
    fun returningWithoutRedirectCancels() = runTest {
        val repo = repo()
        val browser = FakeBrowser().apply { returned.complete(Unit) } // user closed the tab

        val e = failure { repo.authorize(browser) }

        assertEquals(ExaException.Kind.CANCELLED, e.kind)
        assertEquals(AuthState.SignedOut, repo.state.value)
        assertTrue(exa.requestsTo("/oauth/token").isEmpty())
    }

    @Test
    fun stateMismatchIsRejected() = runTest {
        val repo = repo()
        val browser = FakeBrowser()
        val signIn = async { repo.authorize(browser) }
        val state = browser.opened.await().toHttpUrl().queryParameter("state")

        // Any app or page can open the redirect URI: a wrong or missing state leaves the real request alone.
        repo.handleRedirect(redirect("code=stolen&state=forged"))
        repo.handleRedirect(redirect("error=access_denied&state=forged"))
        repo.handleRedirect(redirect("code=stolen"))
        runCurrent()

        assertFalse(signIn.isCompleted)
        assertTrue(exa.requestsTo("/oauth/token").isEmpty())
        assertEquals(AuthState.SignedOut, repo.state.value)
        assertEquals(RedirectState.Idle, repo.redirectState.value)
        assertEquals(state, store.record.pending?.state)

        // The real redirect still completes the sign-in it belongs to.
        repo.handleRedirect(redirect("code=code-1&state=$state"))
        val session = signIn.await()
        assertEquals(AuthState.SignedIn(session), repo.state.value)
        assertEquals("code-1", exa.requestsTo("/oauth/token").single().form()["code"])
        assertNull(store.record.pending)
    }

    @Test
    fun wrongStateRedirectKeepsTheReturnWatcherAlive() = runTest {
        val repo = repo()
        val browser = FakeBrowser()
        val signIn = async { runCatching { repo.authorize(browser) } }
        val state = browser.opened.await().toHttpUrl().queryParameter("state")

        repo.handleRedirect(redirect("code=stolen&state=forged"))
        browser.returned.complete(Unit)
        runCurrent()
        assertFalse(signIn.isCompleted) // still inside the grace period for a real redirect

        advanceTimeBy(AuthRepositoryImpl.RETURN_GRACE_MS + 1)
        runCurrent()
        val e = signIn.await().exceptionOrNull() as ExaException
        assertEquals(ExaException.Kind.CANCELLED, e.kind)
        assertEquals(state, store.record.pending?.state)
        assertTrue(exa.requestsTo("/oauth/token").isEmpty())
    }

    @Test
    fun errorRedirectFailsWithClearMessage() = runTest {
        val repo = repo()

        val denied = FakeBrowser()
        val first = async { runCatching { repo.authorize(denied) } }
        val state1 = denied.opened.await().toHttpUrl().queryParameter("state")
        repo.handleRedirect(redirect("error=access_denied&state=$state1"))
        val e1 = first.await().exceptionOrNull() as ExaException
        assertEquals("Access to your Exa account wasn't granted.", e1.message)

        val broken = FakeBrowser()
        val second = async { runCatching { repo.authorize(broken) } }
        val state2 = broken.opened.await().toHttpUrl().queryParameter("state")
        repo.handleRedirect(redirect("error=server_error&error_description=Login%20is%20down&state=$state2"))
        val e2 = second.await().exceptionOrNull() as ExaException
        assertTrue(e2.message, e2.message!!.contains("Login is down"))

        assertTrue(exa.requestsTo("/oauth/token").isEmpty())
        assertEquals(AuthState.SignedOut, repo.state.value)
    }

    @Test
    fun redirectAfterProcessDeathStillSignsIn() = runTest {
        val beforeDeath = repo()
        val browser = FakeBrowser()
        val attempt = async { runCatching { beforeDeath.authorize(browser) } }
        val state = browser.opened.await().toHttpUrl().queryParameter("state")
        attempt.cancel()
        scopes.forEach { it.cancel() } // the process is killed while the browser is open

        val restarted = repo()
        assertEquals(AuthState.SignedOut, restarted.state.value)
        restarted.handleRedirect(redirect("code=code-1&state=$state"))
        val signedIn = restarted.state.first { it is AuthState.SignedIn }

        assertTrue((signedIn as AuthState.SignedIn).session is Session.ExaAccount)
        assertEquals("code-1", exa.requestsTo("/oauth/token").single().form()["code"])
        assertEquals(RedirectState.Idle, restarted.redirectState.value)
        assertEquals(Credential.Bearer("access-1"), restarted.credential())
    }

    // --- Tokens --------------------------------------------------------------------------

    @Test
    fun refreshRotatesAndStoresTokens() = runTest {
        store.record = signedIn(expiresAt = now + 30_000) // inside the 60 s margin
        exa.token = { jsonResponse(200, tokenJson("access-2", "refresh-2", expiresIn = 3600)) }
        val repo = repo()

        assertEquals(Credential.Bearer("access-2"), repo.credential())
        assertEquals(Credential.Bearer("access-2"), repo.credential())

        val request = exa.requestsTo("/oauth/token").single()
        assertEquals(
            mapOf(
                "grant_type" to "refresh_token",
                "refresh_token" to "refresh-0",
                "client_id" to "mcp_test",
                "resource" to "https://mcp.exa.ai/mcp",
            ),
            request.form(),
        )
        val tokens = store.record.tokens!!
        assertEquals("access-2", tokens.accessToken)
        assertEquals("refresh-2", tokens.refreshToken)
        assertEquals(now + 3_600_000, tokens.expiresAt)
        assertTrue(repo.state.value is AuthState.SignedIn)
    }

    @Test
    fun freshTokenIsReusedUntilForced() = runTest {
        store.record = signedIn(expiresAt = now + 3_600_000)
        val repo = repo()

        assertEquals(Credential.Bearer("access-0"), repo.credential())
        assertTrue(exa.requestsTo("/oauth/token").isEmpty())

        assertEquals(Credential.Bearer("access-1"), repo.credential(forceRefresh = true))
        assertEquals(1, exa.requestsTo("/oauth/token").size)
        // A refresh token the server did not rotate is kept.
        exa.token = { jsonResponse(200, tokenJson("access-3", refresh = null)) }
        assertEquals(Credential.Bearer("access-3"), repo.credential(forceRefresh = true))
        assertEquals("refresh-1", store.record.tokens?.refreshToken)
    }

    @Test
    fun concurrentCredentialCallsRefreshOnce() = runTest {
        store.record = signedIn(expiresAt = now - 1)
        exa.tokenDelayMs = 300
        val repo = repo()

        val results = List(8) { async { repo.credential() } }.awaitAll()

        assertTrue(results.all { it == Credential.Bearer("access-1") })
        assertEquals(1, exa.requestsTo("/oauth/token").size)
    }

    @Test
    fun shortLivedTokenIsReusedForPartOfItsLife() = runTest {
        store.record = signedIn(expiresAt = now - 1)
        exa.token = { jsonResponse(200, tokenJson("access-1", "refresh-1", expiresIn = 45)) }
        val repo = repo()

        repeat(4) { assertEquals(Credential.Bearer("access-1"), repo.credential()) }

        assertEquals(1, exa.requestsTo("/oauth/token").size)
    }

    @Test
    fun absurdLifetimeIsCappedInsteadOfOverflowing() = runTest {
        store.record = signedIn(expiresAt = now - 1)
        exa.token = { jsonResponse(200, tokenJson("access-1", "refresh-1", expiresIn = 9_300_000_000_000_000L)) }
        val repo = repo()

        repeat(3) { assertEquals(Credential.Bearer("access-1"), repo.credential()) }

        assertEquals(1, exa.requestsTo("/oauth/token").size)
        assertEquals(now + 365 * 24 * 3_600_000L, store.record.tokens?.expiresAt)
    }

    @Test
    fun concurrentForcedRefreshAfter401RefreshesOnce() = runTest {
        store.record = signedIn(expiresAt = now + 3_600_000)
        exa.tokenDelayMs = 300
        val repo = repo()

        val results = List(5) { async { repo.credential(forceRefresh = true) } }.awaitAll()

        assertTrue(results.all { it == Credential.Bearer("access-1") })
        assertEquals(1, exa.requestsTo("/oauth/token").size)
    }

    @Test
    fun invalidGrantSignsOut() = runTest {
        store.record = signedIn(expiresAt = now - 1)
        exa.token = { jsonResponse(400, """{"error":"invalid_grant","error_description":"Invalid refresh token"}""") }
        val repo = repo()
        assertTrue(repo.state.value is AuthState.SignedIn)

        val e = failure { repo.credential() }

        assertEquals(ExaException.Kind.UNAUTHORIZED, e.kind)
        assertEquals(AuthState.SignedOut, repo.state.value)
        assertEquals(
            RedirectState.Failed("Your Exa session has expired. Sign in again."),
            repo.redirectState.value,
        )
        assertNull(store.record.tokens)
        assertEquals("mcp_test", store.record.client?.clientId)
        assertEquals(ExaException.Kind.UNAUTHORIZED, failure { repo.credential() }.kind)
        assertEquals(
            RedirectState.Failed("Your Exa session has expired. Sign in again."),
            repo.redirectState.value,
        )
    }

    @Test
    fun missingRefreshTokenSignsOutWithExpiryMessage() = runTest {
        store.record = signedIn(expiresAt = now - 1).let { record ->
            record.copy(tokens = record.tokens!!.copy(refreshToken = null))
        }
        val repo = repo()

        val e = failure { repo.credential() }

        assertEquals(ExaException.Kind.UNAUTHORIZED, e.kind)
        assertEquals("Your Exa session has expired. Sign in again.", e.message)
        assertEquals(AuthState.SignedOut, repo.state.value)
        assertEquals(RedirectState.Failed("Your Exa session has expired. Sign in again."), repo.redirectState.value)
        assertNull(store.record.tokens)
    }

    @Test
    fun networkFailureDuringRefreshKeepsSession() = runTest {
        val dead = MockWebServer().apply { start() }
        val deadUrl = dead.url("/oauth/token").toString()
        dead.close()
        store.record = signedIn(expiresAt = now - 1, tokenEndpoint = deadUrl)
        val repo = repo()

        val e = failure { repo.credential() }

        assertEquals(ExaException.Kind.NETWORK, e.kind)
        assertTrue(repo.state.value is AuthState.SignedIn)
        assertEquals("refresh-0", store.record.tokens?.refreshToken)
    }

    @Test
    fun refreshRefusedForAnotherReasonKeepsSessionWithoutTechnicalCode() = runTest {
        store.record = signedIn(expiresAt = now - 1)
        exa.token = { jsonResponse(400, "Bad Request") }
        val repo = repo()

        val e = failure { repo.credential() }

        assertEquals(ExaException.Kind.SERVER, e.kind)
        assertEquals("Exa couldn't renew your session. Try again in a moment, or sign in again if this keeps happening.", e.message)
        assertTrue(repo.state.value is AuthState.SignedIn)
        assertEquals("refresh-0", store.record.tokens?.refreshToken)
    }

    @Test
    fun signOutRevokesRefreshTokenAndKeepsClient() = runTest {
        store.record = signedIn(expiresAt = now + 3_600_000)
        val repo = repo()

        repo.signOut()
        withTimeout(2_000) { while (exa.requestsTo("/oauth/revoke").isEmpty()) delay(5) }

        assertEquals(
            mapOf("token" to "refresh-0", "token_type_hint" to "refresh_token", "client_id" to "mcp_test"),
            exa.requestsTo("/oauth/revoke").single().form(),
        )
        assertEquals(AuthState.SignedOut, repo.state.value)
        assertEquals(RedirectState.Idle, repo.redirectState.value)
        assertEquals(AuthRecord(client = RegisteredClient("mcp_test", "${exa.issuer}/oauth/register")), store.record)
        assertEquals(ExaException.Kind.UNAUTHORIZED, failure { repo.credential() }.kind)
    }

    @Test
    fun signOutClearsAnEarlierRedirectFailure() = runTest {
        val repo = repo()
        repo.handleRedirect(redirect("error=access_denied"))
        withTimeout(2_000) { repo.redirectState.first { it is RedirectState.Failed } }
        repo.signInWithApiKey("exa-key-0123456789abcdef")
        assertTrue(repo.state.value is AuthState.SignedIn)
        assertTrue(repo.redirectState.value is RedirectState.Failed)

        repo.signOut()

        assertEquals(AuthState.SignedOut, repo.state.value)
        assertEquals(RedirectState.Idle, repo.redirectState.value)
    }

    @Test
    fun hangingRevokeCannotPreventLocalSignOut() = runTest {
        val hanging = MockWebServer().apply { start() }
        try {
            hanging.enqueue(MockResponse.Builder().code(200).body(object : MockResponseBody {
                override val contentLength: Long = -1
                override fun writeTo(sink: okio.BufferedSink) {
                    Thread.sleep(20_000)
                }
            }).build())
            store.record = signedIn(expiresAt = now + 3_600_000).let {
                it.copy(tokens = it.tokens!!.copy(revocationEndpoint = hanging.url("/revoke").toString()))
            }
            val repo = repo()

            val signOut = launch { repo.signOut() }
            signOut.join()
            signOut.cancel()

            assertEquals(AuthState.SignedOut, repo.state.value)
            assertNull(store.record.tokens)
            assertNull(store.record.apiKey)
            assertEquals(ExaException.Kind.UNAUTHORIZED, failure { repo.credential() }.kind)
        } finally {
            hanging.close()
        }
    }

    @Test
    fun storedSessionIsRestored() = runTest {
        store.record = signedIn(expiresAt = now - 1) // expired access tokens still mean signed in
        assertEquals(
            AuthState.SignedIn(Session.ExaAccount("Ada Lovelace", "ada@example.com", null)),
            repo().state.value,
        )
    }

    // --- API key -------------------------------------------------------------------------

    @Test
    fun apiKeyIsTrimmedValidatedAndStored() = runTest {
        val repo = repo()

        val session = repo.signInWithApiKey("  exa-key-0123456789abcdef \n")

        assertEquals(Session.ApiKey("••••cdef"), session)
        assertEquals(AuthState.SignedIn(session), repo.state.value)
        assertEquals("exa-key-0123456789abcdef", exa.requestsTo("/websets/v0/teams/me").single().headers["x-api-key"])
        assertEquals(Credential.ApiKey("exa-key-0123456789abcdef"), repo.credential())
        assertEquals("exa-key-0123456789abcdef", store.record.apiKey)
    }

    @Test
    fun rejectedOrBlankKeyIsNotStored() = runTest {
        val repo = repo()

        assertEquals(ExaException.Kind.UNAUTHORIZED, failure { repo.signInWithApiKey("   ") }.kind)
        assertTrue(exa.requestsTo("/websets/v0/teams/me").isEmpty())

        exa.apiKeyStatus = 401
        assertEquals(ExaException.Kind.UNAUTHORIZED, failure { repo.signInWithApiKey("bad-key-000000000") }.kind)

        assertNull(store.record.apiKey)
        assertEquals(AuthState.SignedOut, repo.state.value)
    }
}
