package com.exaapk.app.data.auth

import com.exaapk.app.core.ExaException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val EXA_ISSUER = "https://auth.exa.ai"
internal const val REDIRECT_URI = "com.exaapk.app:/oauth2redirect"
internal const val MCP_RESOURCE = "https://mcp.exa.ai/mcp"
internal const val OAUTH_SCOPE = "mcp:tools"
internal const val CLIENT_NAME = "Exa for Android (unofficial)"

/** Endpoints of the authorization server; metadata values win over the issuer-derived defaults. */
internal data class ServerMetadata(
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String,
    val revocationEndpoint: String?,
)

/** A successful token endpoint response. [raw] keeps every field for profile extraction. */
internal data class TokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    /** Seconds, when the server sent it. */
    val expiresIn: Long?,
    val raw: JsonObject,
)

/** An OAuth error response (RFC 6749 §5.2) from a 4xx status. Never leaves the auth package. */
internal class OAuthProtocolException(
    val error: String,
    val description: String?,
    val status: Int,
) : Exception("$status $error${description?.let { ": $it" }.orEmpty()}")

/**
 * Talks to Exa's OAuth 2.1 authorization server: discovery (RFC 8414), dynamic client
 * registration (RFC 7591), authorization code + PKCE, refresh and revocation (RFC 7009).
 *
 * Transport failures surface as [ExaException] (NETWORK, SERVER, RATE_LIMITED); OAuth error
 * bodies as [OAuthProtocolException] so the caller can decide what they mean for the session.
 */
internal class OAuthClient(
    private val http: OkHttpClient,
    private val json: Json,
    private val issuer: String = EXA_ISSUER,
) {
    private val noRedirects: OkHttpClient by lazy {
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    /**
     * Revocation is best effort during sign-out, so it may not hold the user up for long. Like the
     * token requests it carries a token in its body, which a 307/308 would resend to another host.
     */
    private val revoker: OkHttpClient by lazy {
        noRedirects.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
    }

    /** The server's metadata document; fields it omits (or an unusable document) fall back to Exa's known paths. */
    suspend fun metadata(): ServerMetadata {
        val base = issuer.trimEnd('/')
        val doc = try {
            val result = http.send(Request.Builder().url("$base/.well-known/oauth-authorization-server").get().build())
            if (result.code in 200..299) json.parseToJsonElement(result.body).jsonObject else null
        } catch (e: IOException) {
            throw networkError(e)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        return ServerMetadata(
            authorizationEndpoint = doc.string("authorization_endpoint") ?: "$base/oauth/authorize",
            tokenEndpoint = doc.string("token_endpoint") ?: "$base/api/oauth/token",
            registrationEndpoint = doc.string("registration_endpoint") ?: "$base/api/oauth/register",
            revocationEndpoint = doc.string("revocation_endpoint") ?: "$base/api/oauth/revoke",
        )
    }

    /** Registers this app as a native public client and returns its `client_id`. */
    suspend fun register(registrationEndpoint: String): String {
        val body = buildJsonObject {
            put("client_name", CLIENT_NAME)
            put("redirect_uris", JsonArray(listOf(JsonPrimitive(REDIRECT_URI))))
            put("grant_types", JsonArray(listOf(JsonPrimitive("authorization_code"), JsonPrimitive("refresh_token"))))
            put("response_types", JsonArray(listOf(JsonPrimitive("code"))))
            put("token_endpoint_auth_method", "none")
            put("scope", OAUTH_SCOPE)
            put("application_type", "native")
        }
        val request = Request.Builder()
            .url(endpoint(registrationEndpoint))
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        val response = execute(request)
        return response.string("client_id") ?: throw unexpectedResponse()
    }

    /** The authorization request URL (code flow, PKCE S256, scope and resource bound to Exa MCP). */
    fun authorizeUrl(metadata: ServerMetadata, clientId: String, codeChallenge: String, state: String): HttpUrl =
        endpoint(metadata.authorizationEndpoint).newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", REDIRECT_URI)
            .addQueryParameter("scope", OAUTH_SCOPE)
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", codeChallenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("resource", MCP_RESOURCE)
            .build()

    /**
     * Whether the server accepts this authorization request. Exa answers a valid request with a
     * redirect to its sign-in page and renders an "Invalid authorization request" page (2xx/4xx)
     * when it does not know the client or its redirect URI.
     */
    suspend fun acceptsAuthorization(url: HttpUrl): Boolean {
        val result = try {
            noRedirects.send(Request.Builder().url(url).get().build())
        } catch (e: IOException) {
            throw networkError(e)
        }
        return when (result.code) {
            in 300..399 -> true
            in 500..599 -> throw serverError()
            else -> false
        }
    }

    /** Exchanges an authorization code for tokens. */
    suspend fun exchangeCode(tokenEndpoint: String, clientId: String, code: String, codeVerifier: String): TokenResponse =
        tokenRequest(
            tokenEndpoint,
            FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", REDIRECT_URI)
                .add("client_id", clientId)
                .add("code_verifier", codeVerifier)
                .add("resource", MCP_RESOURCE)
                .build(),
        )

    /** Uses a refresh token; the response may carry a rotated refresh token. */
    suspend fun refresh(tokenEndpoint: String, clientId: String, refreshToken: String): TokenResponse =
        tokenRequest(
            tokenEndpoint,
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("refresh_token", refreshToken)
                .add("client_id", clientId)
                .add("resource", MCP_RESOURCE)
                .build(),
        )

    /** Revokes [token]. Best effort: transport errors and a slow server (over 5 s) are ignored. */
    suspend fun revoke(revocationEndpoint: String, clientId: String, token: String, tokenTypeHint: String) {
        val form = FormBody.Builder()
            .add("token", token)
            .add("token_type_hint", tokenTypeHint)
            .add("client_id", clientId)
            .build()
        try {
            revoker.send(Request.Builder().url(endpoint(revocationEndpoint)).post(form).build())
        } catch (_: IOException) {
            // Signing out must not depend on the network; the token expires on its own.
        }
    }

    private suspend fun tokenRequest(tokenEndpoint: String, form: FormBody): TokenResponse {
        val request = Request.Builder()
            .url(endpoint(tokenEndpoint))
            .header("Accept", "application/json")
            .post(form)
            .build()
        // The form carries the code and verifier or the refresh token: never resend it to a redirect target.
        val body = execute(request, noRedirects)
        val accessToken = body.string("access_token") ?: throw unexpectedResponse()
        return TokenResponse(
            accessToken = accessToken,
            refreshToken = body.string("refresh_token"),
            expiresIn = (body["expires_in"] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() },
            raw = body,
        )
    }

    /** Sends [request] and returns its JSON object body, mapping every failure to the documented exceptions. */
    private suspend fun execute(request: Request, client: OkHttpClient = http): JsonObject {
        val result = try {
            client.send(request)
        } catch (e: IOException) {
            throw networkError(e)
        }
        val body = try {
            json.parseToJsonElement(result.body) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        return when (result.code) {
            in 200..299 -> body ?: throw unexpectedResponse()
            429 -> throw ExaException(ExaException.Kind.RATE_LIMITED, "Too many sign-in attempts. Wait a moment and try again.")
            in 400..499 -> throw OAuthProtocolException(
                error = body.string("error") ?: "http_${result.code}",
                description = body.string("error_description"),
                status = result.code,
            )
            else -> throw serverError()
        }
    }

    private fun JsonObject?.string(name: String): String? =
        (this?.get(name) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    /** Endpoints come from the server's metadata, so one that is not an http(s) URL is a bad response, not a crash. */
    private fun endpoint(url: String): HttpUrl = url.toHttpUrlOrNull() ?: throw unexpectedResponse()

    private fun networkError(cause: IOException) =
        ExaException(ExaException.Kind.NETWORK, "Couldn't reach Exa. Check your connection and try again.", cause)

    private fun serverError() =
        ExaException(ExaException.Kind.SERVER, "Exa's sign-in service is having trouble. Try again in a moment.")

    private fun unexpectedResponse() =
        ExaException(ExaException.Kind.SERVER, "Exa's sign-in service sent an unexpected response. Try again.")

    private companion object {
        val JSON_MEDIA = "application/json".toMediaType()
    }
}
