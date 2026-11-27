package com.exaapk.app.data.auth

import kotlinx.serialization.Serializable

/**
 * Everything the auth layer persists, stored as one encrypted record (see [KeystoreAuthStore]).
 * At most one of [apiKey] and [tokens] is set; [client] survives sign-out so the app registers
 * with Exa's authorization server only once per install.
 */
@Serializable
internal data class AuthRecord(
    val apiKey: String? = null,
    val tokens: StoredTokens? = null,
    val profile: Profile? = null,
    val client: RegisteredClient? = null,
    val pending: PendingAuthorization? = null,
)

/** OAuth tokens plus the endpoints and client they belong to, so refresh and revoke need no discovery. */
@Serializable
internal data class StoredTokens(
    val accessToken: String,
    val refreshToken: String?,
    /** Epoch millis; [Long.MAX_VALUE] when the server did not say. */
    val expiresAt: Long,
    val clientId: String,
    val tokenEndpoint: String,
    val revocationEndpoint: String?,
    /** Epoch millis when these tokens arrived; 0 in records saved before it was kept. */
    val receivedAt: Long = 0,
)

/** Account details found in the token response; any of them may be missing. */
@Serializable
internal data class Profile(
    val displayName: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
)

/** A dynamically registered public client, tied to the registration endpoint that issued it. */
@Serializable
internal data class RegisteredClient(
    val clientId: String,
    val registrationEndpoint: String,
)

/**
 * An authorization request waiting for its redirect. Persisted so a redirect that arrives after the
 * process was killed can still be exchanged for tokens.
 */
@Serializable
internal data class PendingAuthorization(
    val state: String,
    val codeVerifier: String,
    val clientId: String,
    val tokenEndpoint: String,
    val revocationEndpoint: String?,
    /** Epoch millis. */
    val createdAt: Long,
)

/** Synchronous persistence for [AuthRecord]; callers run it off the main thread. */
internal interface AuthStore {
    /** The stored record, or an empty one when nothing (readable) is stored. */
    fun load(): AuthRecord

    /** Replaces the stored record. Throws on I/O or crypto failure. */
    fun save(record: AuthRecord)
}
