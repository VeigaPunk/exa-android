package com.exaapk.app

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * Fixture build type: every request aimed at an Exa host is sent to the local
 * fixture server instead. The Android emulator reaches the host machine at
 * 10.0.2.2; the port is the Gradle property `fixturePort` (default 8787).
 * Method, headers, query and body are preserved; requests to any other host
 * pass through untouched.
 */
object BuildHooks {

    fun configure(builder: OkHttpClient.Builder) {
        builder.addInterceptor(ExaFixtureInterceptor)
    }

    private object ExaFixtureInterceptor : Interceptor {
        private val base = BuildConfig.FIXTURE_BASE_URL.toHttpUrl()

        /** Exa host -> path prefix served by tools/fixture-server. */
        private val routePrefixes = mapOf(
            "api.exa.ai" to "/api",
            "mcp.exa.ai" to "/mcp-host",
            "auth.exa.ai" to "/auth",
        )

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val prefix = routePrefixes[request.url.host] ?: return chain.proceed(request)

            val fixtureUrl = base.newBuilder()
                .encodedPath(prefix + request.url.encodedPath)
                .encodedQuery(request.url.encodedQuery)
                .build()

            // Host is derived from the new URL; keep authorization and body headers as-is.
            val redirected = request.newBuilder()
                .url(fixtureUrl)
                .removeHeader("Host")
                .build()
            return chain.proceed(redirected)
        }
    }
}
