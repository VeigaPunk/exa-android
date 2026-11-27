package com.exaapk.app.data.auth

import com.exaapk.app.core.ExaException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OAuthClientTest {

    private val exa = FakeExa()
    private val client = OAuthClient(testHttp, testJson, exa.issuer)

    @After
    fun tearDown() = exa.close()

    @Test
    fun pkceChallengeMatchesRfc7636Vector() {
        // RFC 7636 Appendix B.
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Pkce.challengeFor("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
        val a = Pkce.generate()
        val b = Pkce.generate()
        assertEquals(43, a.verifier.length) // 32 random bytes, base64url without padding
        assertTrue(a.verifier.matches(Regex("[A-Za-z0-9_-]+")))
        assertEquals(Pkce.challengeFor(a.verifier), a.challenge)
        assertNotEquals(a.verifier, b.verifier)
    }

    @Test
    fun metadataEndpointsWinOverDefaults() = runTest {
        val metadata = client.metadata()
        assertEquals("${exa.issuer}/oauth/authorize", metadata.authorizationEndpoint)
        assertEquals("${exa.issuer}/oauth/token", metadata.tokenEndpoint)
        assertEquals("${exa.issuer}/oauth/register", metadata.registrationEndpoint)
        assertEquals("${exa.issuer}/oauth/revoke", metadata.revocationEndpoint)
    }

    @Test
    fun missingMetadataFallsBackToExaPaths() = runTest {
        val unknownIssuer = OAuthClient(testHttp, testJson, "${exa.issuer}/elsewhere")
        val metadata = unknownIssuer.metadata()
        assertEquals("${exa.issuer}/elsewhere/oauth/authorize", metadata.authorizationEndpoint)
        assertEquals("${exa.issuer}/elsewhere/api/oauth/token", metadata.tokenEndpoint)
        assertEquals("${exa.issuer}/elsewhere/api/oauth/register", metadata.registrationEndpoint)
    }

    @Test
    fun authorizeUrlCarriesEveryRequiredParameter() = runTest {
        val url = client.authorizeUrl(client.metadata(), "mcp_abc", "challenge-123", "state-xyz")
        assertEquals("${exa.issuer}/oauth/authorize".toHttpUrl().encodedPath, url.encodedPath)
        val expected = mapOf(
            "response_type" to "code",
            "client_id" to "mcp_abc",
            "redirect_uri" to "com.exaapk.app:/oauth2redirect",
            "scope" to "mcp:tools",
            "state" to "state-xyz",
            "code_challenge" to "challenge-123",
            "code_challenge_method" to "S256",
            "resource" to "https://mcp.exa.ai/mcp",
        )
        expected.forEach { (name, value) -> assertEquals(name, value, url.queryParameter(name)) }
        assertEquals(expected.keys, url.queryParameterNames)
    }

    @Test
    fun registrationSendsNativePublicClientBody() = runTest {
        val clientId = client.register("${exa.issuer}/oauth/register")

        assertEquals("mcp_test_1", clientId)
        val request = exa.requestsTo("/oauth/register").single()
        assertEquals("POST", request.method)
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        val body = testJson.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals(
            buildJsonObject {
                put("client_name", JsonPrimitive("Exa for Android (unofficial)"))
                put("redirect_uris", JsonArray(listOf(JsonPrimitive("com.exaapk.app:/oauth2redirect"))))
                put("grant_types", JsonArray(listOf(JsonPrimitive("authorization_code"), JsonPrimitive("refresh_token"))))
                put("response_types", JsonArray(listOf(JsonPrimitive("code"))))
                put("token_endpoint_auth_method", JsonPrimitive("none"))
                put("scope", JsonPrimitive("mcp:tools"))
                put("application_type", JsonPrimitive("native"))
            },
            body,
        )
    }

    @Test
    fun tokenExchangeSendsFormAndParsesResponse() = runTest {
        exa.token = { jsonResponse(200, tokenJson("at-9", "rt-9", expiresIn = 1800)) }

        val tokens = client.exchangeCode("${exa.issuer}/oauth/token", "mcp_abc", "code-1", "verifier-1")

        assertEquals("at-9", tokens.accessToken)
        assertEquals("rt-9", tokens.refreshToken)
        assertEquals(1800L, tokens.expiresIn)
        val request = exa.requestsTo("/oauth/token").single()
        assertEquals("POST", request.method)
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/x-www-form-urlencoded"))
        assertEquals(
            mapOf(
                "grant_type" to "authorization_code",
                "code" to "code-1",
                "redirect_uri" to "com.exaapk.app:/oauth2redirect",
                "client_id" to "mcp_abc",
                "code_verifier" to "verifier-1",
                "resource" to "https://mcp.exa.ai/mcp",
            ),
            request.form(),
        )
        assertNull(request.headers["Authorization"]) // public client: no secret, no basic auth
    }

    @Test
    fun tokenErrorsAreClassified() = runTest {
        exa.token = { jsonResponse(400, """{"error":"invalid_grant","error_description":"Invalid refresh token"}""") }
        try {
            client.refresh("${exa.issuer}/oauth/token", "mcp_abc", "rt")
            fail("expected OAuthProtocolException")
        } catch (e: OAuthProtocolException) {
            assertEquals("invalid_grant", e.error)
            assertEquals("Invalid refresh token", e.description)
        }

        exa.token = { jsonResponse(503, """{"error":"unavailable"}""") }
        try {
            client.refresh("${exa.issuer}/oauth/token", "mcp_abc", "rt")
            fail("expected ExaException")
        } catch (e: ExaException) {
            assertEquals(ExaException.Kind.SERVER, e.kind)
        }
    }

    @Test
    fun authorizePreflightTellsKnownFromUnknownClients() = runTest {
        val metadata = client.metadata()
        exa.rejectedClients = setOf("mcp_gone")
        assertTrue(client.acceptsAuthorization(client.authorizeUrl(metadata, "mcp_ok", "c", "s")))
        assertFalse(client.acceptsAuthorization(client.authorizeUrl(metadata, "mcp_gone", "c", "s")))
    }

    @Test
    fun malformedEndpointIsAnUnexpectedResponse() = runTest {
        val metadata = ServerMetadata("javascript:alert(1)", "not a url", "ftp://example.com/register", "mailto:x")
        val calls = listOf<suspend () -> Unit>(
            { client.authorizeUrl(metadata, "mcp_abc", "c", "s") },
            { client.register(metadata.registrationEndpoint) },
            { client.exchangeCode(metadata.tokenEndpoint, "mcp_abc", "code-1", "verifier-1") },
            { client.refresh(metadata.tokenEndpoint, "mcp_abc", "rt") },
            { client.revoke(metadata.revocationEndpoint!!, "mcp_abc", "rt", "refresh_token") },
        )
        calls.forEachIndexed { i, call ->
            try {
                call()
                fail("call $i: expected ExaException")
            } catch (e: ExaException) {
                assertEquals(ExaException.Kind.SERVER, e.kind)
            }
        }
    }

    @Test
    fun tokenSecretsAreNotResentToARedirectTarget() = runTest {
        val elsewhere = MockWebServer()
        elsewhere.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = jsonResponse(200, tokenJson("at-x", "rt-x"))
        }
        elsewhere.start()
        try {
            val moved = MockResponse.Builder().code(307).setHeader("Location", elsewhere.url("/token").toString()).build()
            exa.token = { moved }
            val calls = listOf<suspend () -> Unit>(
                { client.exchangeCode("${exa.issuer}/oauth/token", "mcp_abc", "code-1", "verifier-1") },
                { client.refresh("${exa.issuer}/oauth/token", "mcp_abc", "rt") },
            )
            calls.forEachIndexed { i, call ->
                try {
                    call()
                    fail("call $i: expected ExaException")
                } catch (e: ExaException) {
                    assertEquals(ExaException.Kind.SERVER, e.kind)
                }
            }
            // The fake answers the token path with the redirect; revocation is best effort and stops there.
            client.revoke("${exa.issuer}/oauth/token", "mcp_abc", "rt", "refresh_token")
            assertEquals(0, elsewhere.requestCount)
        } finally {
            elsewhere.close()
        }
    }

    @Test
    fun profileComesFromJwtClaimsAndToleratesOpaqueTokens() {
        val fromJwt = TokenClaims.profile(
            testJson,
            TokenResponse(
                accessToken = jwt("""{"sub":"u1","name":"Ada Lovelace","email":"ada@example.com","picture":"https://img.example/ada.png"}"""),
                refreshToken = null,
                expiresIn = null,
                raw = JsonObject(emptyMap()),
            ),
        )
        assertEquals(Profile("Ada Lovelace", "ada@example.com", "https://img.example/ada.png"), fromJwt)

        val opaque = TokenClaims.profile(
            testJson,
            TokenResponse("opaque-token-value", null, null, testJson.parseToJsonElement(tokenJson("opaque", null)).jsonObject),
        )
        assertEquals(Profile(), opaque)
        assertNull(TokenClaims.jwtPayload(testJson, "a.b"))
        assertEquals("u1", TokenClaims.jwtPayload(testJson, jwt("""{"sub":"u1"}"""))!!["sub"]!!.jsonPrimitive.content)
    }
}
