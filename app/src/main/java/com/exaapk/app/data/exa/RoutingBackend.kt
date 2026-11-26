package com.exaapk.app.data.exa

import com.exaapk.app.core.AnswerEvent
import com.exaapk.app.core.AskRequest
import com.exaapk.app.core.AuthRepository
import com.exaapk.app.core.Credential
import com.exaapk.app.core.DiscoverItem
import com.exaapk.app.core.DiscoverTopic
import com.exaapk.app.core.ExaBackend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Sends each call to the backend that matches the signed-in credential:
 * [api] (api.exa.ai) for an API key, [mcp] (mcp.exa.ai) for an Exa account token.
 * The choice is made per call, so signing in with the other route takes effect immediately.
 */
class RoutingBackend(
    private val auth: AuthRepository,
    private val api: ExaBackend,
    private val mcp: ExaBackend,
) : ExaBackend {

    override fun ask(request: AskRequest): Flow<AnswerEvent> = flow {
        emitAll(select().ask(request))
    }

    override suspend fun discover(topic: DiscoverTopic): List<DiscoverItem> = select().discover(topic)

    /** Throws ExaException(UNAUTHORIZED) from [AuthRepository.credential] when signed out. */
    private suspend fun select(): ExaBackend = when (auth.credential()) {
        is Credential.ApiKey -> api
        is Credential.Bearer -> mcp
    }
}
