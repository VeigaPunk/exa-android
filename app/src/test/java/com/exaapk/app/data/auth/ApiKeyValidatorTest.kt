package com.exaapk.app.data.auth

import com.exaapk.app.core.ExaException
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ApiKeyValidatorTest {

    private val exa = FakeExa()
    private val validator = ApiKeyValidator(testHttp, exa.issuer)

    @After
    fun tearDown() = exa.close()

    private suspend fun kindFor(status: Int): ExaException.Kind? {
        exa.apiKeyStatus = status
        return try {
            validator.validate("exa-key-0123456789")
            null
        } catch (e: ExaException) {
            e.kind
        }
    }

    @Test
    fun unauthorizedStatusesRejectTheKey() = runTest {
        assertEquals(ExaException.Kind.UNAUTHORIZED, kindFor(401))
        assertEquals(ExaException.Kind.UNAUTHORIZED, kindFor(403))
    }

    @Test
    fun anyOtherAnswerAcceptsTheKey() = runTest {
        assertEquals(null, kindFor(200))
        assertEquals(null, kindFor(400))
        assertEquals(null, kindFor(402))
        assertEquals(null, kindFor(500))
        // The check is a free read with the key in x-api-key.
        val request = exa.requestsTo("/websets/v0/teams/me").first()
        assertEquals("GET", request.method)
        assertEquals("exa-key-0123456789", request.headers["x-api-key"])
    }

    @Test
    fun redirectIsNotFollowedWithTheKey() = runTest {
        val elsewhere = MockWebServer().apply { start() }
        val api = MockWebServer().apply { start() }
        try {
            elsewhere.enqueue(jsonResponse(200, "{}"))
            api.enqueue(MockResponse.Builder().code(307).setHeader("Location", elsewhere.url("/steal").toString()).build())
            try {
                ApiKeyValidator(testHttp, api.url("/").toString()).validate("exa-key-0123456789")
                fail("expected ExaException")
            } catch (e: ExaException) {
                assertEquals(ExaException.Kind.NETWORK, e.kind)
            }
            assertEquals(0, elsewhere.requestCount)
        } finally {
            elsewhere.close()
            api.close()
        }
    }

    @Test
    fun networkFailureIsNetworkError() = runTest {
        val dead = MockWebServer().apply { start() }
        val url = dead.url("/").toString()
        dead.close()
        try {
            ApiKeyValidator(testHttp, url).validate("exa-key-0123456789")
            fail("expected ExaException")
        } catch (e: ExaException) {
            assertEquals(ExaException.Kind.NETWORK, e.kind)
        }
    }

    @Test
    fun keyWithCharactersHeadersCannotCarryIsRejectedWithoutARequest() = runTest {
        try {
            validator.validate("exa key")
            fail("expected ExaException")
        } catch (e: ExaException) {
            assertEquals(ExaException.Kind.UNAUTHORIZED, e.kind)
        }
        assertTrue(exa.requests.isEmpty())
    }

    @Test
    fun previewNeverShowsMoreThanTheLastFourCharacters() {
        assertEquals("••••2a3b", keyPreview("3f9c2b7e-1d4a-4c8e-9b2f-7a6d5e4c2a3b"))
        for (length in 0..40) {
            val key = (1..length).joinToString("") { ('a' + (it % 26)).toString() }
            val preview = keyPreview(key)
            val revealed = preview.removePrefix("••••")
            assertTrue("length $length: $preview", revealed.length <= 4)
            assertTrue(key.endsWith(revealed))
            if (length > 0) assertFalse(revealed == key)
        }
    }
}
