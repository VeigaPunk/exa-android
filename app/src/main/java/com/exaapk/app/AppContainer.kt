package com.exaapk.app

import android.content.Context
import com.exaapk.app.core.AuthRepository
import com.exaapk.app.core.ExaBackend
import com.exaapk.app.core.SettingsRepository
import com.exaapk.app.core.ThreadEngine
import com.exaapk.app.core.ThreadRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/** Manual DI: one instance per process, created in [ExaApp.onCreate]. */
class AppContainer(context: Context) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Shared client. Callers that stream (SSE) derive a client with a longer read timeout via `newBuilder()`. */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .also { BuildHooks.configure(it) }
        .build()

    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    val settings: SettingsRepository = com.exaapk.app.data.settings.SettingsRepositoryImpl(context, appScope)
    val auth: AuthRepository = com.exaapk.app.data.auth.AuthRepositoryImpl(context, http, json, appScope)
    val backend: ExaBackend = com.exaapk.app.data.exa.RoutingBackend(
        auth,
        api = com.exaapk.app.data.exa.api.ApiExaBackend(http, json, auth),
        mcp = com.exaapk.app.data.exa.mcp.McpExaBackend(http, json, auth),
    )
    val threads: ThreadRepository = com.exaapk.app.data.threads.ThreadRepositoryImpl(context, json, appScope)
    val engine: ThreadEngine = com.exaapk.app.data.threads.ThreadEngineImpl(threads, backend, appScope)
}
