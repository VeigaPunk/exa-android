package com.exaapk.app.data.exa

import java.time.Duration

/**
 * Read timeout for calls that stay open while Exa works: the streamed `/answer` and MCP `agent_run`.
 * It bounds the silence between two reads, not the whole call, so a silently dropped connection
 * still fails as a network error instead of hanging the turn.
 *
 * Five minutes is a safety margin, not a documented figure (Exa docs checked 2026-11-26):
 * - `/answer` (https://exa.ai/docs/reference/answer) gives no latency or keep-alive figure for its
 *   stream ("will return tokens as they are generated") or for the `exa-research` model; the
 *   slowest documented search mode, legacy `deep-reasoning`, takes 12–40 s for a search
 *   (https://exa.ai/docs/admin/pricing). A research answer may stay silent longer than any of
 *   these, so the margin is minutes rather than seconds.
 * - `agent_run`: the published exa-mcp-server (src/tools/agentRun.ts) defaults to a 45 s call
 *   window (`DEFAULT_CALL_WINDOW_MS`, overridable), and a new run with a progress token attempts a
 *   heartbeat on a 15 s tick while idle (`DEFAULT_HEARTBEAT_MS`); a resumed run reports poll
 *   progress instead. Neither is a guaranteed maximum silence, for the deployed server or the network.
 */
internal val LONG_CALL_READ_TIMEOUT: Duration = Duration.ofMinutes(5)
