package com.exaapk.app.data.exa

import java.time.Duration

/**
 * Read timeout for calls that stay open while Exa works: the streamed `/answer` and MCP `agent_run`.
 * Generous for slow answers, yet a silently dropped connection still fails as a network error
 * instead of hanging the turn.
 */
internal val LONG_CALL_READ_TIMEOUT: Duration = Duration.ofMinutes(5)
