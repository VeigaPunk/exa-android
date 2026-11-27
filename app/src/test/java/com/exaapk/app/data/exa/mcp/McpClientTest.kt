package com.exaapk.app.data.exa.mcp

import com.exaapk.app.core.ExaException
import com.exaapk.app.data.exa.MAX_RESPONSE_BYTES
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** `notifications/cancelled` goes out only for a request that was sent and is still unanswered. */
class McpClientTest {
    private val server = FakeMcpServer()
    private val arguments = buildJsonObject { put("query", "lithium-ion battery degradation") }

    private fun client(http: OkHttpClient = OkHttpClient()) =
        McpClient(http, testJson, server.endpoint.toHttpUrl(), AccessTokens { "token-1" })

    @After
    fun tearDown() = server.close()

    @Test
    fun cancellingAfterTheReplyWasReadSendsNoNotice() = runBlocking {
        server.onTool(WEB_SEARCH, { server.result(it, McpFixtures.WEB_SEARCH_RESULT) })
        val caller = AtomicReference<Job>()
        val armed = AtomicBoolean(false)
        val http = OkHttpClient.Builder()
            .eventListener(object : EventListener() {
                // On the IO thread as the response closes, after its reply was read: the caller stops
                // while the finished call is handed back.
                override fun callEnd(call: Call) {
                    if (armed.get()) caller.get()?.cancel()
                }
            })
            .build()
        val client = client(http)
        client.tools() // opens the session

        armed.set(true)
        val job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) { client.callTool(WEB_SEARCH, arguments) }
        caller.set(job)
        job.start()
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(1, server.toolCalls(WEB_SEARCH).size)
        delay(300)
        assertTrue(server.calls("notifications/cancelled").isEmpty())
    }

    @Test
    fun cancellingBeforeTheRequestIsSentSendsNoNotice() = runBlocking {
        server.onTool(WEB_SEARCH, { server.result(it, McpFixtures.WEB_SEARCH_RESULT) })
        val client = client()
        client.tools() // opens the session, so nothing suspends before the call would be sent

        val job = launch(Dispatchers.Default) {
            coroutineContext.job.cancel()
            client.callTool(WEB_SEARCH, arguments)
        }
        job.join()

        assertTrue(job.isCancelled)
        delay(300)
        assertTrue(server.toolCalls(WEB_SEARCH).isEmpty())
        assertTrue(server.calls("notifications/cancelled").isEmpty())
    }

    @Test
    fun late401ForAnAlreadyReplacedTokenDoesNotRefreshAgain() = runBlocking {
        val forcedRefreshes = mutableListOf<Boolean>()
        var current = "token-1"
        var rotations = 1
        val client = McpClient(OkHttpClient(), testJson, server.endpoint.toHttpUrl(), AccessTokens { force ->
            forcedRefreshes += force
            if (force) current = "token-${++rotations}"
            current
        })
        server.onTool(WEB_SEARCH, { server.result(it, McpFixtures.WEB_SEARCH_RESULT) })
        server.intercept = { rpc ->
            if (rpc.toolName == WEB_SEARCH && rpc.headers["Authorization"] == "Bearer token-1") {
                // Another request that used token-1 has already replaced it before this 401 is handled.
                current = "token-2"
                MockResponse.Builder().code(401).body(McpFixtures.INVALID_TOKEN_401_BODY).build()
            } else {
                null
            }
        }
        client.tools()

        client.callTool(WEB_SEARCH, arguments)
        client.callTool(WEB_SEARCH, arguments)

        assertEquals(
            listOf("Bearer token-1", "Bearer token-2", "Bearer token-2"),
            server.toolCalls(WEB_SEARCH).map { it.headers["Authorization"] },
        )
        assertFalse("forced refreshes: $forcedRefreshes", forcedRefreshes.any { it })
    }

    @Test
    fun aRedirectDoesNotCarryTheBearerTokenToAnotherHost() = runBlocking {
        val elsewhere = MockWebServer().apply { start() }
        try {
            elsewhere.enqueue(MockResponse.Builder().code(200).body("{}").build())
            server.intercept = { MockResponse.Builder().code(307).setHeader("Location", elsewhere.url("/steal").toString()).build() }

            val failure = runCatching { client().tools() }.exceptionOrNull() as ExaException

            assertEquals(ExaException.Kind.SERVER, failure.kind)
            assertEquals(0, elsewhere.requestCount)
        } finally {
            elsewhere.close()
        }
    }

    @Test
    fun anOversizedSseEventFailsAsAServerError() = runBlocking {
        server.intercept = { rpc ->
            val payload = """{"result":{"tools":[],"padding":"${"x".repeat((MAX_RESPONSE_BYTES + 1).toInt())}"},"jsonrpc":"2.0","id":${rpc.id}}"""
            MockResponse.Builder().setHeader("Content-Type", "text/event-stream").body("event: message\ndata: $payload\n\n").build()
        }

        val failure = runCatching { client().tools() }.exceptionOrNull() as ExaException

        assertEquals(ExaException.Kind.SERVER, failure.kind)
    }
}
