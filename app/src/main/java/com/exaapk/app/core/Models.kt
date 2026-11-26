package com.exaapk.app.core

import kotlinx.serialization.Serializable

/** Who is using the app. Raw secrets never appear here. */
sealed interface Session {
    /** Bring-your-own Exa API key; requests go to https://api.exa.ai. */
    data class ApiKey(val keyPreview: String) : Session
    /** Signed in to an Exa account through Exa OAuth; requests go to https://mcp.exa.ai/mcp. */
    data class ExaAccount(val displayName: String?, val email: String?, val avatarUrl: String?) : Session
}

sealed interface AuthState {
    data object Loading : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val session: Session) : AuthState
}

sealed interface Credential {
    data class ApiKey(val key: String) : Credential
    data class Bearer(val accessToken: String) : Credential
}

@Serializable
enum class SearchMode(val label: String, val description: String) {
    FAST("Fast", "Quick answers"),
    SEARCH("Search", "Balanced answers with sources"),
    PRO("Pro", "More sources, more reasoning"),
    RESEARCH("Research", "In-depth multi-step report"),
}

@Serializable
enum class Focus(val label: String) {
    WEB("Web"), ACADEMIC("Academic"), NEWS("News"), SOCIAL("Social"), CODE("Code"),
}

@Serializable
data class Source(
    val url: String,
    val title: String,
    val favicon: String? = null,
    val image: String? = null,
    val publishedDate: String? = null,
    val author: String? = null,
    val snippet: String? = null,
) {
    /** Host without a leading "www."; the raw url when it has no host. */
    val domain: String
        get() = runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.") ?: url
}

@Serializable
enum class TurnStatus { STREAMING, COMPLETE, FAILED, STOPPED }

@Serializable
data class Turn(
    val id: String,
    val query: String,
    val mode: SearchMode,
    val focus: Focus,
    val createdAt: Long,
    val answer: String = "",
    val sources: List<Source> = emptyList(),
    val related: List<String> = emptyList(),
    val status: TurnStatus = TurnStatus.STREAMING,
    /** Progress line shown while STREAMING, e.g. "Searching the web". */
    val statusMessage: String? = null,
    /** User-facing message when status is FAILED. */
    val error: String? = null,
)

@Serializable
data class SearchThread(
    val id: String,
    val title: String,
    val turns: List<Turn>,
    val createdAt: Long,
    val updatedAt: Long,
)

data class AskRequest(
    val query: String,
    /** Earlier turns of the same thread, oldest first; empty for a new thread. */
    val history: List<Turn>,
    val mode: SearchMode,
    val focus: Focus,
)

sealed interface AnswerEvent {
    /** Progress line, e.g. "Searching the web", "Reading 8 sources". */
    data class Status(val message: String) : AnswerEvent
    /** Complete source list so far; replaces any earlier list. Index + 1 is the citation number. */
    data class Sources(val sources: List<Source>) : AnswerEvent
    /** Markdown to append to the answer. */
    data class TextDelta(val text: String) : AnswerEvent
    /** Suggested follow-up questions (0 to 5). */
    data class Related(val questions: List<String>) : AnswerEvent
}

@Serializable
enum class DiscoverTopic(val label: String) {
    TOP("Top"), TECH("Tech & Science"), BUSINESS("Finance"), CULTURE("Arts & Culture"), SPORTS("Sports"),
}

@Serializable
data class DiscoverItem(
    val title: String,
    val url: String,
    val summary: String? = null,
    val image: String? = null,
    val favicon: String? = null,
    val publishedDate: String? = null,
) {
    val domain: String
        get() = runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.") ?: url
}

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val defaultMode: SearchMode = SearchMode.SEARCH,
)

/** The only exception type that crosses the data layer boundary. `message` is user-presentable. */
class ExaException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Kind { UNAUTHORIZED, OUT_OF_CREDITS, RATE_LIMITED, NETWORK, SERVER, CANCELLED, UNKNOWN }
}
