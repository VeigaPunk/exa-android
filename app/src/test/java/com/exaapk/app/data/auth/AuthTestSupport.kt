package com.exaapk.app.data.auth

import java.io.Closeable
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient

internal val testJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

internal val testHttp = OkHttpClient()

internal class InMemoryAuthStore(@Volatile var record: AuthRecord = AuthRecord()) : AuthStore {
    override fun load(): AuthRecord = record
    override fun save(record: AuthRecord) {
        this.record = record
    }
}

/** Browser double: records the opened URL and lets the test decide when the user comes back. */
internal class FakeBrowser(private val onOpen: (String) -> Unit = {}) : BrowserSession {
    val opened = CompletableDeferred<String>()
    val returned = CompletableDeferred<Unit>()

    override suspend fun open(url: String) {
        opened.complete(url)
        onOpen(url)
    }

    override suspend fun awaitReturn() = returned.await()

    override fun close() = Unit
}

internal fun jsonResponse(code: Int, body: String): MockResponse =
    MockResponse.Builder().code(code).setHeader("Content-Type", "application/json").body(body).build()

internal fun tokenJson(access: String, refresh: String?, expiresIn: Long? = 3600): String = buildString {
    append("""{"access_token":"$access","token_type":"Bearer","scope":"mcp:tools"""")
    if (refresh != null) append(""","refresh_token":"$refresh"""")
    if (expiresIn != null) append(""","expires_in":$expiresIn""")
    append("}")
}

/** A JWT-shaped token whose payload is [payloadJson]; the signature is not meaningful. */
internal fun jwt(payloadJson: String): String {
    val enc = Base64.getUrlEncoder().withoutPadding()
    return listOf("""{"alg":"RS256","kid":"prod-1"}""", payloadJson, "sig")
        .joinToString(".") { enc.encodeToString(it.encodeToByteArray()) }
}

internal fun RecordedRequest.form(): Map<String, String> =
    body?.utf8().orEmpty().split('&').filter { it.isNotEmpty() }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

/**
 * Exa's authorization server and API as seen by the app. Metadata deliberately points at paths
 * that differ from the built-in defaults, so tests prove the metadata is what gets used.
 */
internal class FakeExa : Closeable {
    val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val registrations = AtomicInteger()

    @Volatile var rejectedClients: Set<String> = emptySet()
    @Volatile var tokenDelayMs = 0L
    @Volatile var token: (RecordedRequest) -> MockResponse = { jsonResponse(200, tokenJson("access-1", "refresh-1")) }
    @Volatile var apiKeyStatus = 200

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return route(request)
            }
        }
        server.start()
    }

    val issuer: String get() = server.url("/").toString().trimEnd('/')

    fun requestsTo(path: String) = requests.filter { it.url.encodedPath == path }

    private fun route(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
        "/.well-known/oauth-authorization-server" -> jsonResponse(
            200,
            """
            {"issuer":"$issuer","authorization_endpoint":"$issuer/oauth/authorize",
             "token_endpoint":"$issuer/oauth/token","registration_endpoint":"$issuer/oauth/register",
             "revocation_endpoint":"$issuer/oauth/revoke","code_challenge_methods_supported":["S256"],
             "token_endpoint_auth_methods_supported":["none"],"scopes_supported":["mcp:tools"]}
            """.trimIndent(),
        )
        "/oauth/register" -> jsonResponse(
            201,
            """{"client_id":"mcp_test_${registrations.incrementAndGet()}","token_endpoint_auth_method":"none"}""",
        )
        "/oauth/authorize" ->
            if (request.url.queryParameter("client_id") in rejectedClients) {
                MockResponse.Builder().code(200).body("<h1>Invalid authorization request</h1>").build()
            } else {
                MockResponse.Builder().code(307).setHeader("Location", "/?callbackUrl=x").build()
            }
        "/oauth/token" -> {
            if (tokenDelayMs > 0) Thread.sleep(tokenDelayMs)
            token(request)
        }
        "/oauth/revoke" -> MockResponse.Builder().code(200).build()
        "/websets/v0/teams/me" -> jsonResponse(apiKeyStatus, """{"object":"team","id":"t","name":"Team"}""")
        else -> MockResponse.Builder().code(404).build()
    }

    override fun close() = server.close()
}
