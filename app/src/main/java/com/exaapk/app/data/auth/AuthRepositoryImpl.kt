package com.exaapk.app.data.auth

import android.app.Activity
import android.content.Context
import com.exaapk.app.core.AuthRepository
import com.exaapk.app.core.AuthState
import com.exaapk.app.core.Credential
import com.exaapk.app.core.ExaException
import com.exaapk.app.core.Session
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/**
 * Exa sign-in: OAuth 2.1 (authorization code + PKCE, Custom Tab, dynamic client registration) or a
 * bring-your-own API key. Credentials live encrypted in [AuthStore]; [state] mirrors what is stored.
 */
class AuthRepositoryImpl internal constructor(
    private val store: AuthStore,
    private val oauth: OAuthClient,
    private val keys: ApiKeyValidator,
    private val json: Json,
    private val browserFor: (Activity) -> BrowserSession,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) : AuthRepository {

    constructor(context: Context, http: OkHttpClient, json: Json, appScope: CoroutineScope) : this(
        store = KeystoreAuthStore(context.applicationContext, json),
        oauth = OAuthClient(http, json),
        keys = ApiKeyValidator(http),
        json = json,
        browserFor = ::CustomTabsBrowserSession,
        scope = appScope,
    )

    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    override val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _redirect = MutableStateFlow<RedirectState>(RedirectState.Idle)

    /**
     * A redirect being completed with no sign-in call waiting for it (the process was killed while
     * the browser was open). The sign-in screen shows its progress and failure.
     */
    internal val redirectState: StateFlow<RedirectState> = _redirect.asStateFlow()

    private val writeLock = Mutex()
    private val refreshLock = Mutex()
    private val redirectLock = Mutex()
    private val sessionEndLock = Mutex()

    /** In-memory copy of the stored record; replaced only under [writeLock] after a successful save. */
    @Volatile private var record = AuthRecord()

    /** Guarded by [refreshLock]. Runs in [scope] so a cancelled caller cannot lose a rotated refresh token. */
    private var refreshJob: Deferred<Credential>? = null

    private val attempt = AtomicReference<Attempt?>(null)

    private val restored: Job = scope.launch(io) {
        // A record that cannot be read at all means starting signed out, never a crash at launch.
        record = runCatching { store.load() }.getOrElse { AuthRecord() }
        _state.value = record.toState()
    }

    override suspend fun signInWithApiKey(key: String): Session.ApiKey {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) throw ExaException(ExaException.Kind.UNAUTHORIZED, "Enter your Exa API key.")
        restored.join()
        keys.validate(trimmed)
        update { AuthRecord(apiKey = trimmed, client = it.client) }
        return Session.ApiKey(keyPreview(trimmed)).also { _state.value = AuthState.SignedIn(it) }
    }

    override suspend fun signInWithExaAccount(activity: Activity): Session.ExaAccount {
        val browser = browserFor(activity)
        try {
            return authorize(browser)
        } finally {
            browser.close()
        }
    }

    /** The OAuth flow behind [signInWithExaAccount], with the browser abstracted for tests. */
    internal suspend fun authorize(browser: BrowserSession): Session.ExaAccount {
        restored.join()
        val metadata = oauth.metadata()
        val pkce = Pkce.generate()
        val stateToken = Pkce.randomToken(16)
        var clientId = clientFor(metadata, renew = false)
        var url = oauth.authorizeUrl(metadata, clientId, pkce.challenge, stateToken)
        if (!oauth.acceptsAuthorization(url)) {
            // Exa no longer knows the cached client: register once more. If the request is still
            // refused, Exa's own page tells the user why.
            clientId = clientFor(metadata, renew = true)
            url = oauth.authorizeUrl(metadata, clientId, pkce.challenge, stateToken)
        }

        val current = Attempt()
        attempt.getAndSet(current)?.result?.completeExceptionally(cancelled())
        try {
            update {
                it.copy(
                    pending = PendingAuthorization(
                        state = stateToken,
                        codeVerifier = pkce.verifier,
                        clientId = clientId,
                        tokenEndpoint = metadata.tokenEndpoint,
                        revocationEndpoint = metadata.revocationEndpoint,
                        createdAt = clock(),
                    ),
                )
            }
            browser.open(url.toString())
            return coroutineScope {
                // Back in the app without a redirect (tab closed, back pressed): the user cancelled.
                val watcher = launch {
                    browser.awaitReturn()
                    withTimeoutOrNull(RETURN_GRACE_MS) { current.redirected.await() }
                        ?: current.result.completeExceptionally(cancelled())
                }
                try {
                    current.result.await()
                } finally {
                    watcher.cancel()
                }
            }
        } finally {
            attempt.compareAndSet(current, null)
        }
    }

    /**
     * Receives `com.exaapk.app:/oauth2redirect?…` from [OAuthRedirectActivity]. Marks the waiting
     * attempt as answered at once for its own state (so returning to the app is not read as a
     * cancel) and ignores a mismatched or missing state, then finishes the token exchange in the
     * app scope, which also works when no caller is waiting any more.
     */
    internal fun handleRedirect(uri: String?) {
        val params = RedirectParams.parse(uri) ?: return
        // Undispatched so a matching redirect completes `redirected` before OAuthRedirectActivity
        // returns to the app; `restored.join()` only suspends during the initial record load.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            restored.join()
            val waiting = attempt.get()?.takeUnless { it.result.isCompleted }
            if (waiting != null && (params.state == null || params.state != record.pending?.state)) return@launch
            waiting?.redirected?.complete(Unit)
            if (waiting == null) _redirect.value = RedirectState.InProgress
            val outcome = try {
                Result.success(redirectLock.withLock { completeAuthorization(params) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExaException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(ExaException(ExaException.Kind.UNKNOWN, "Sign-in failed. Try again.", e))
            }
            if (waiting != null && waiting.result.completeWith(outcome)) return@launch
            _redirect.value = outcome.exceptionOrNull()
                ?.takeIf { _state.value !is AuthState.SignedIn }
                ?.let { RedirectState.Failed(it.message ?: "Sign-in failed. Try again.") }
                ?: RedirectState.Idle
        }
    }

    /** Clears a shown [RedirectState.Failed]. */
    internal fun dismissRedirectFailure() {
        _redirect.update { if (it is RedirectState.Failed) RedirectState.Idle else it }
    }

    override suspend fun signOut() {
        val tokens = sessionEndLock.withLock {
            restored.join()
            val tokens = record.tokens
            update { AuthRecord(client = it.client) }
            _redirect.value = RedirectState.Idle
            _state.value = AuthState.SignedOut
            tokens
        }
        scope.launch {
            val endpoint = tokens?.revocationEndpoint ?: return@launch
            val (token, hint) = tokens.refreshToken?.let { it to "refresh_token" } ?: (tokens.accessToken to "access_token")
            runCatching { withContext(NonCancellable) { oauth.revoke(endpoint, tokens.clientId, token, hint) } }
        }
    }

    override suspend fun credential(forceRefresh: Boolean): Credential {
        restored.join()
        val seen = record
        seen.apiKey?.let { return Credential.ApiKey(it) }
        val tokens = seen.tokens ?: throw signedOut()
        if (!forceRefresh && tokens.isFresh()) return Credential.Bearer(tokens.accessToken)

        val job = refreshLock.withLock {
            val latest = record.tokens ?: throw signedOut()
            // Another caller refreshed while this one waited: its token is the fresh one.
            if (latest.accessToken != tokens.accessToken && latest.isFresh()) return Credential.Bearer(latest.accessToken)
            if (!forceRefresh && latest.isFresh()) return Credential.Bearer(latest.accessToken)
            refreshJob?.takeIf { it.isActive } ?: scope.async(io) { refresh(latest) }.also { refreshJob = it }
        }
        return job.await()
    }

    private suspend fun refresh(latest: StoredTokens): Credential {
        val refreshToken = latest.refreshToken ?: run {
            endSession(latest, clearClient = false)
            throw sessionExpired()
        }
        val response = try {
            oauth.refresh(latest.tokenEndpoint, latest.clientId, refreshToken)
        } catch (e: OAuthProtocolException) {
            if (e.error in SESSION_ENDING_ERRORS || e.status == 401) {
                endSession(latest, clearClient = e.error == "invalid_client")
                throw sessionExpired()
            }
            throw ExaException(
                ExaException.Kind.SERVER,
                "Exa couldn't renew your session. Try again in a moment, or sign in again if this keeps happening.",
            )
        }
        val receivedAt = clock()
        val renewed = latest.copy(
            accessToken = response.accessToken,
            refreshToken = response.refreshToken ?: refreshToken,
            expiresAt = expiresAt(response, receivedAt),
            receivedAt = receivedAt,
        )
        val claims = TokenClaims.profile(json, response)
        var applied = false
        val saved = update { current ->
            // Signed out (or signed in afresh) while the refresh was in flight: drop the result.
            if (current.tokens?.refreshToken != latest.refreshToken) {
                current
            } else {
                applied = true
                current.copy(tokens = renewed, profile = (current.profile ?: Profile()).mergedWith(claims))
            }
        }
        if (!applied) throw signedOut()
        saved.session()?.let { _state.value = AuthState.SignedIn(it) }
        return Credential.Bearer(renewed.accessToken)
    }

    private suspend fun completeAuthorization(params: RedirectParams): Session.ExaAccount {
        restored.join()
        val pending = record.pending
            ?: throw ExaException(ExaException.Kind.UNKNOWN, "This sign-in has expired. Start again.")
        // Any app or web page can open the redirect URI, so one with another state is refused without
        // consuming the request: a forged redirect must not cancel the real sign-in.
        if (params.state != pending.state) {
            throw ExaException(
                ExaException.Kind.UNKNOWN,
                "Sign-in couldn't be verified, so it was stopped to keep your account safe. Try again.",
            )
        }
        // Every outcome below consumes the request: a code or state is never accepted twice.
        update { it.copy(pending = null) }
        params.error?.let { error ->
            if (error == "access_denied") {
                throw ExaException(ExaException.Kind.UNAUTHORIZED, "Access to your Exa account wasn't granted.")
            }
            val detail = params.errorDescription ?: error
            throw ExaException(ExaException.Kind.UNKNOWN, "Exa couldn't sign you in ($detail). Try again.")
        }
        if (clock() - pending.createdAt > PENDING_TTL_MS) {
            throw ExaException(ExaException.Kind.UNKNOWN, "This sign-in has expired. Start again.")
        }
        val code = params.code
            ?: throw ExaException(ExaException.Kind.UNKNOWN, "Exa didn't return a sign-in code. Try again.")
        val response = try {
            oauth.exchangeCode(pending.tokenEndpoint, pending.clientId, code, pending.codeVerifier)
        } catch (e: OAuthProtocolException) {
            if (e.error == "invalid_client") update { it.copy(client = null) }
            val detail = e.description ?: e.error
            throw ExaException(ExaException.Kind.UNKNOWN, "Exa couldn't finish signing you in ($detail). Try again.")
        }
        val receivedAt = clock()
        val tokens = StoredTokens(
            accessToken = response.accessToken,
            refreshToken = response.refreshToken,
            expiresAt = expiresAt(response, receivedAt),
            clientId = pending.clientId,
            tokenEndpoint = pending.tokenEndpoint,
            revocationEndpoint = pending.revocationEndpoint,
            receivedAt = receivedAt,
        )
        val saved = update { AuthRecord(tokens = tokens, profile = TokenClaims.profile(json, response), client = it.client) }
        val session = saved.session() as Session.ExaAccount
        _state.value = AuthState.SignedIn(session)
        return session
    }

    private suspend fun clientFor(metadata: ServerMetadata, renew: Boolean): String {
        val cached = record.client
        if (!renew && cached != null && cached.registrationEndpoint == metadata.registrationEndpoint) return cached.clientId
        val clientId = try {
            oauth.register(metadata.registrationEndpoint)
        } catch (e: OAuthProtocolException) {
            val detail = e.description ?: e.error
            throw ExaException(ExaException.Kind.UNKNOWN, "Exa sign-in isn't available for this app right now ($detail).")
        }
        update { it.copy(client = RegisteredClient(clientId, metadata.registrationEndpoint)) }
        return clientId
    }

    /** Drops the OAuth session if it is still the one that failed to refresh. */
    private suspend fun endSession(failed: StoredTokens, clearClient: Boolean) {
        sessionEndLock.withLock {
            var ended = false
            update { current ->
                if (current.tokens == null || current.tokens?.refreshToken != failed.refreshToken) {
                    current
                } else {
                    ended = true
                    AuthRecord(client = current.client.takeUnless { clearClient })
                }
            }
            if (ended) {
                _redirect.value = RedirectState.Failed(
                    sessionExpired().message ?: "Your Exa session has expired. Sign in again.",
                )
                _state.value = AuthState.SignedOut
            }
        }
    }

    /** Persists `transform(record)` and then publishes it in memory; the save itself is not cancellable. */
    private suspend fun update(transform: (AuthRecord) -> AuthRecord): AuthRecord = writeLock.withLock {
        val next = transform(record)
        if (next != record) {
            try {
                withContext(io + NonCancellable) { store.save(next) }
            } catch (e: Exception) {
                throw ExaException(ExaException.Kind.UNKNOWN, "Couldn't save your sign-in on this device.", e)
            }
            record = next
        }
        next
    }

    /** A token that lives under twice the margin is still reused for the first half of its life. */
    private fun StoredTokens.isFresh(): Boolean =
        expiresAt - clock() > minOf(REFRESH_MARGIN_MS, (expiresAt - receivedAt) / 2)

    /** The lifetime is capped so an absurd `expires_in` cannot overflow into a token that is always stale. */
    private fun expiresAt(response: TokenResponse, receivedAt: Long): Long =
        response.expiresIn?.takeIf { it > 0 }?.let { receivedAt + it.coerceAtMost(MAX_LIFETIME_S) * 1_000 } ?: Long.MAX_VALUE

    private fun AuthRecord.toState(): AuthState = session()?.let { AuthState.SignedIn(it) } ?: AuthState.SignedOut

    private fun AuthRecord.session(): Session? = when {
        apiKey != null -> Session.ApiKey(keyPreview(apiKey))
        tokens != null -> (profile ?: Profile()).let { Session.ExaAccount(it.displayName, it.email, it.avatarUrl) }
        else -> null
    }

    private fun Profile.mergedWith(newer: Profile) = Profile(
        displayName = newer.displayName ?: displayName,
        email = newer.email ?: email,
        avatarUrl = newer.avatarUrl ?: avatarUrl,
    )

    private fun cancelled() = ExaException(ExaException.Kind.CANCELLED, "Sign-in was cancelled.")

    private fun signedOut() = ExaException(ExaException.Kind.UNAUTHORIZED, "You're signed out. Sign in to continue.")

    private fun sessionExpired() =
        ExaException(ExaException.Kind.UNAUTHORIZED, "Your Exa session has expired. Sign in again.")

    private class Attempt {
        /** Completed as soon as a redirect for this attempt's state arrives. */
        val redirected = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Session.ExaAccount>()
    }

    internal companion object {
        /** Refresh when the access token has less than this left. */
        const val REFRESH_MARGIN_MS = 60_000L

        /** Longest token lifetime taken at face value (one year), in seconds. */
        const val MAX_LIFETIME_S = 365 * 24 * 3_600L

        /** How long after the app resumes a redirect may still arrive before the attempt counts as cancelled. */
        const val RETURN_GRACE_MS = 1_000L

        /** An authorization request older than this is not exchanged. */
        const val PENDING_TTL_MS = 15 * 60_000L

        val SESSION_ENDING_ERRORS = setOf("invalid_grant", "invalid_client", "unauthorized_client", "invalid_scope")
    }
}

/** Progress of a redirect that no sign-in call is waiting for. */
internal sealed interface RedirectState {
    data object Idle : RedirectState
    data object InProgress : RedirectState
    data class Failed(val message: String) : RedirectState
}

/** Query parameters of `com.exaapk.app:/oauth2redirect`. */
internal data class RedirectParams(
    val code: String?,
    val state: String?,
    val error: String?,
    val errorDescription: String?,
) {
    companion object {
        /** Parses a redirect URI; null for anything that is not this app's redirect. */
        fun parse(uri: String?): RedirectParams? {
            val parsed = try {
                URI(uri ?: return null)
            } catch (_: Exception) {
                return null
            }
            if (!parsed.scheme.equals("com.exaapk.app", ignoreCase = true) || parsed.path != "/oauth2redirect") return null
            val query = try {
                parsed.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate { part ->
                    URLDecoder.decode(part.substringBefore('='), "UTF-8") to
                        URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
                }
            } catch (_: IllegalArgumentException) {
                return null
            }
            fun value(name: String) = query[name]?.takeIf { it.isNotEmpty() }
            return RedirectParams(value("code"), value("state"), value("error"), value("error_description"))
        }
    }
}
