package com.exaapk.app.data.auth

import com.exaapk.app.core.ExaException
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Checks an Exa API key with `GET /websets/v0/teams/me` ("Get team info" in Exa's published
 * spec), a read that spends no credits. Only 401/403 reject the key: any other answer means the
 * key authenticated (or the check itself could not judge it), so it is accepted.
 */
internal class ApiKeyValidator(
    private val http: OkHttpClient,
    private val baseUrl: String = "https://api.exa.ai",
) {
    suspend fun validate(key: String) {
        if (key.any { it <= ' ' || it > '~' }) {
            throw ExaException(ExaException.Kind.UNAUTHORIZED, "That doesn't look like an Exa API key.")
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/websets/v0/teams/me")
            .header("x-api-key", key)
            .header("Accept", "application/json")
            .get()
            .build()
        val code = try {
            http.send(request).code
        } catch (e: IOException) {
            throw ExaException(ExaException.Kind.NETWORK, "Couldn't reach Exa. Check your connection and try again.", e)
        }
        when (code) {
            401 -> throw ExaException(
                ExaException.Kind.UNAUTHORIZED,
                "Exa didn't accept that API key. Check it at dashboard.exa.ai/api-keys.",
            )
            403 -> throw ExaException(
                ExaException.Kind.UNAUTHORIZED,
                "This API key isn't allowed to use Exa's API. Check its team at dashboard.exa.ai.",
            )
        }
    }
}

/** Masked form of [key] for display: never more than its last 4 characters, fewer for short keys. */
internal fun keyPreview(key: String): String = "••••" + key.takeLast(minOf(4, key.length / 4))
