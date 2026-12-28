import Foundation
import XCTest
@testable import ExaCore

final class AuthRepositoryImplTests: XCTestCase {
    private let providers = AuthFakeProviders()
    private let clock = AuthTestClock()
    private var store = AuthMemoryStore()

    private let exaKey = "exa-key-0123456789abcdef"
    private let exaClient = RegisteredClient(clientId: "mcp_test", registrationEndpoint: "https://auth.exa.ai/oauth/register")
    private let exaAccount = Session.account(provider: .exa, displayName: "Ada Lovelace", email: "ada@example.com", avatarURL: nil)
    private func repo(_ persisted: AuthMemoryStore? = nil) async -> AuthRepositoryImpl {
        let clock = self.clock
        let repo = AuthRepositoryImpl(
            transport: providers.transport,
            store: persisted ?? store,
            now: { clock.now() },
            isTrustedEndpoint: { $0.scheme == "https" },
            configs: OAuthConfig.defaults,
            sleep: { try await clock.sleep($0) }
        )
        await repo.load()
        return repo
    }

    private func signedIn(expiresAt: Int64, tokenEndpoint: String = "https://auth.exa.ai/oauth/token") -> AuthRecord {
        AuthRecord(
            sessions: [
                .exa: StoredSession(
                    tokens: StoredTokens(
                        provider: .exa,
                        accessToken: "access-0",
                        refreshToken: "refresh-0",
                        expiresAt: expiresAt,
                        clientId: "mcp_test",
                        tokenEndpoint: tokenEndpoint,
                        revocationEndpoint: "https://auth.exa.ai/oauth/revoke"
                    ),
                    profile: StoredProfile(displayName: "Ada Lovelace", email: "ada@example.com")
                ),
            ],
            active: .exa,
            clients: [.exa: exaClient]
        )
    }

    private func keySession(_ provider: Provider, _ key: String) -> StoredSession {
        StoredSession(apiKey: StoredApiKey(provider: provider, key: key))
    }

    private func revocation() async -> [String: String]? {
        await authEventually("revocation") { !providers.requests("auth.exa.ai", "/oauth/revoke").isEmpty }
        return providers.requests("auth.exa.ai", "/oauth/revoke").first.map(authForm)
    }

    // MARK: Loading

    func testStateIsLoadingUntilTheStoredSessionsAreRestored() async {
        store = AuthMemoryStore(signedIn(expiresAt: authNow - 1)) // expired access tokens still mean signed in
        let repo = AuthRepositoryImpl(transport: providers.transport, store: store, now: { Date() })
        XCTAssertEqual(repo.state.value, .loading)

        await repo.load()

        XCTAssertEqual(repo.state.value, .signedIn(active: exaAccount, sessions: [exaAccount]))
    }

    func testAnUnreadableRecordStartsSignedOut() async {
        try? store.write(Data("not json".utf8))
        let repo = await repo()
        XCTAssertEqual(repo.state.value, .signedOut)
    }

    // MARK: Exa account

    func testTheClientIsRegisteredOnceAndAgainOnlyWhenExaForgetsIt() async throws {
        let repo = await repo()
        let backingOut = AuthFakePresenter(respond: AuthFakePresenter.backOut)

        for _ in 0..<2 { _ = await authError { _ = try await repo.signInWithAccount(.exa, presenter: backingOut) } }
        XCTAssertEqual(backingOut.authenticated.map { authQuery($0)["client_id"] }, ["mcp_test_1", "mcp_test_1"])
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/register").count, 1)

        // Exa no longer knows the cached client: its authorize page refuses it.
        providers.exaRejectedClients = ["mcp_test_1"]
        _ = await authError { _ = try await repo.signInWithAccount(.exa, presenter: backingOut) }
        XCTAssertEqual(authQuery(try XCTUnwrap(backingOut.authenticated.last))["client_id"], "mcp_test_2")
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/register").count, 2)
        XCTAssertEqual(store.record.clients[.exa]?.clientId, "mcp_test_2")
    }

    func testClosingTheSheetCancelsAndKeepsTheClient() async {
        let repo = await repo()

        let error = await authError { _ = try await repo.signInWithAccount(.exa, presenter: AuthFakePresenter(respond: AuthFakePresenter.backOut)) }

        XCTAssertEqual(error, SearchError(.cancelled, "Sign-in was cancelled."))
        XCTAssertEqual(repo.state.value, .signedOut)
        XCTAssertTrue(providers.requests("auth.exa.ai", "/oauth/token").isEmpty)
        // Exa's pre-flight vouched for the client, so a cancel keeps it.
        XCTAssertEqual(store.record.clients[.exa]?.clientId, "mcp_test_1")
    }

    func testACallbackForAnotherRequestIsNeverExchanged() async {
        let repo = await repo()
        let forged = AuthFakePresenter(respond: { _ in authRedirect("code=stolen&state=forged") })

        let error = await authError { _ = try await repo.signInWithAccount(.exa, presenter: forged) }

        XCTAssertEqual(error, SearchError(.unknown, "Sign-in failed. Try again."))
        XCTAssertTrue(providers.requests("auth.exa.ai", "/oauth/token").isEmpty)
        XCTAssertEqual(repo.state.value, .signedOut)
    }

    func testAnErrorRedirectFailsWithAClearMessage() async {
        let repo = await repo()

        let denied = AuthFakePresenter(respond: { authRedirect("error=access_denied&state=\(authQuery($0)["state"] ?? "")") })
        let e1 = await authError { _ = try await repo.signInWithAccount(.exa, presenter: denied) }
        XCTAssertEqual(e1, SearchError(.unauthorized, "Access to your Exa account wasn't granted."))

        let broken = AuthFakePresenter(respond: {
            authRedirect("error=server_error&error_description=Login%20is%20down&state=\(authQuery($0)["state"] ?? "")")
        })
        let e2 = await authError { _ = try await repo.signInWithAccount(.exa, presenter: broken) }
        XCTAssertEqual(e2, SearchError(.unknown, "Exa couldn't sign you in (Login is down). Try again."))

        let noCode = AuthFakePresenter(respond: { authRedirect("state=\(authQuery($0)["state"] ?? "")") })
        let e3 = await authError { _ = try await repo.signInWithAccount(.exa, presenter: noCode) }
        XCTAssertEqual(e3, SearchError(.unknown, "Exa didn't return a sign-in code. Try again."))

        XCTAssertTrue(providers.requests("auth.exa.ai", "/oauth/token").isEmpty)
        XCTAssertEqual(repo.state.value, .signedOut)
    }

    func testAnUnknownClientAtTheExchangeIsForgotten() async {
        providers.exaToken = { _ in authOAuthError("invalid_client", "Unknown client", status: 401) }
        let repo = await repo()

        let error = await authError { _ = try await repo.signInWithAccount(.exa, presenter: AuthFakePresenter()) }

        XCTAssertEqual(error, SearchError(.unknown, "Exa couldn't finish signing you in (Unknown client). Try again."))
        XCTAssertNil(store.record.clients[.exa])
    }

    // MARK: Client cache

    // MARK: Tokens

    func testARefreshRotatesAndStoresTokens() async throws {
        store = AuthMemoryStore(signedIn(expiresAt: authNow + 30_000)) // inside the 60 s margin
        providers.exaToken = { _ in authJSON(200, authTokenJSON("access-2", "refresh-2", expiresIn: 3600)) }
        let repo = await repo()

        let first = try await repo.credential(forceRefresh: false)
        let second = try await repo.credential(forceRefresh: false)

        XCTAssertEqual(first, .bearer(provider: .exa, accessToken: "access-2"))
        XCTAssertEqual(second, first)
        let request = try XCTUnwrap(providers.requests("auth.exa.ai", "/oauth/token").first)
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 1)
        XCTAssertEqual(authForm(request), [
            "grant_type": "refresh_token",
            "refresh_token": "refresh-0",
            "client_id": "mcp_test",
            "resource": "https://mcp.exa.ai/mcp",
        ])
        let tokens = try XCTUnwrap(store.record.sessions[.exa]?.tokens)
        XCTAssertEqual(tokens.accessToken, "access-2")
        XCTAssertEqual(tokens.refreshToken, "refresh-2")
        XCTAssertEqual(tokens.expiresAt, authNow + 3_600_000)
        XCTAssertEqual(repo.state.value, .signedIn(active: exaAccount, sessions: [exaAccount]))
    }

    func testAFreshTokenIsReusedUntilForced() async throws {
        store = AuthMemoryStore(signedIn(expiresAt: authNow + 3_600_000))
        let repo = await repo()

        let fresh = try await repo.credential(forceRefresh: false)
        XCTAssertEqual(fresh, .bearer(provider: .exa, accessToken: "access-0"))
        XCTAssertTrue(providers.requests("auth.exa.ai", "/oauth/token").isEmpty)

        let forced = try await repo.credential(forceRefresh: true)
        XCTAssertEqual(forced, .bearer(provider: .exa, accessToken: "access-1"))
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 1)
        // A refresh token the server did not rotate is kept.
        providers.exaToken = { _ in authJSON(200, authTokenJSON("access-3", nil)) }
        let again = try await repo.credential(forceRefresh: true)
        XCTAssertEqual(again, .bearer(provider: .exa, accessToken: "access-3"))
        XCTAssertEqual(store.record.sessions[.exa]?.tokens?.refreshToken, "refresh-1")
    }

    private func refreshesForLifetime(_ expiresIn: Int64) async throws -> AuthRepositoryImpl {
        store = AuthMemoryStore(signedIn(expiresAt: authNow - 1))
        providers.exaToken = { _ in authJSON(200, authTokenJSON("access-1", "refresh-1", expiresIn: expiresIn)) }
        let repo = await repo()
        let first = try await repo.credential(forceRefresh: false)
        // The token just issued is used, not refreshed (and its refresh token rotated) on the next call.
        let second = try await repo.credential(forceRefresh: false)
        XCTAssertEqual(first, .bearer(provider: .exa, accessToken: "access-1"))
        XCTAssertEqual(second, first)
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 1)
        return repo
    }

    func testAThirtySecondTokenIsUsedForHalfItsLifetime() async throws {
        let repo = try await refreshesForLifetime(30)
        clock.advance(16_000)
        _ = try await repo.credential(forceRefresh: false)
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 2)
    }

    func testASixtySecondTokenIsUsedForHalfItsLifetime() async throws {
        let repo = try await refreshesForLifetime(60)
        clock.advance(29_000)
        _ = try await repo.credential(forceRefresh: false)
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 1)
        clock.advance(2_000)
        _ = try await repo.credential(forceRefresh: false)
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 2)
    }

    func testAnAbsurdLifetimeSaturatesInsteadOfOverflowing() async throws {
        _ = try await refreshesForLifetime(.max)
        XCTAssertEqual(store.record.sessions[.exa]?.tokens?.expiresAt, .max)
        XCTAssertEqual(store.record.sessions[.exa]?.tokens?.lifetimeMs, .max)
    }

    func testConcurrentCredentialCallsRefreshOnce() async throws {
        store = AuthMemoryStore(signedIn(expiresAt: authNow - 1))
        providers.exaToken = { _ in
            Thread.sleep(forTimeInterval: 0.2)
            return authJSON(200, authTokenJSON("access-1", "refresh-1"))
        }
        let repo = await repo()

        let results = try await withThrowingTaskGroup(of: Credential.self) { group in
            for _ in 0..<8 { group.addTask { try await repo.credential(forceRefresh: false) } }
            return try await group.reduce(into: [Credential]()) { $0.append($1) }
        }

        XCTAssertEqual(results, Array(repeating: .bearer(provider: .exa, accessToken: "access-1"), count: 8))
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 1)
    }

    func testConcurrentForcedRefreshesAfterA401RefreshOnce() async throws {
        store = AuthMemoryStore(signedIn(expiresAt: authNow + 3_600_000))
        providers.exaToken = { _ in
            Thread.sleep(forTimeInterval: 0.2)
            return authJSON(200, authTokenJSON("access-1", "refresh-1"))
        }
        let repo = await repo()

        let results = try await withThrowingTaskGroup(of: Credential.self) { group in
            for _ in 0..<5 { group.addTask { try await repo.credential(forceRefresh: true) } }
            return try await group.reduce(into: [Credential]()) { $0.append($1) }
        }

        XCTAssertEqual(results, Array(repeating: .bearer(provider: .exa, accessToken: "access-1"), count: 5))
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 1)
    }

    func testALate401ForAnAlreadyReplacedTokenDoesNotRefreshAgain() async throws {
        store = AuthMemoryStore(signedIn(expiresAt: authNow + 3_600_000))
        let repo = await repo()
        let refused = Credential.bearer(provider: .exa, accessToken: "access-0")

        // Requests A and B both went out with access-0 and both got 401. A's 401 lands first.
        let a = try await repo.credential(rejected: refused)
        // B's 401 (also for access-0) lands after A's refresh finished; access-1 is current and fresh.
        let b = try await repo.credential(rejected: refused)

        XCTAssertEqual(a, .bearer(provider: .exa, accessToken: "access-1"))
        XCTAssertEqual(b, a)
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 1)
    }

    func testA401ForTheCurrentTokenStillRefreshes() async throws {
        store = AuthMemoryStore(signedIn(expiresAt: authNow + 3_600_000))
        let repo = await repo()
        _ = try await repo.credential(rejected: .bearer(provider: .exa, accessToken: "access-0"))
        providers.exaToken = { _ in authJSON(200, authTokenJSON("access-2", "refresh-2")) }

        let renewed = try await repo.credential(rejected: .bearer(provider: .exa, accessToken: "access-1"))

        XCTAssertEqual(renewed, .bearer(provider: .exa, accessToken: "access-2"))
        XCTAssertEqual(providers.requests("auth.exa.ai", "/oauth/token").count, 2)
    }

    func testInvalidGrantSignsOutAndKeepsTheClient() async {
        store = AuthMemoryStore(signedIn(expiresAt: authNow - 1))
        providers.exaToken = { _ in authOAuthError("invalid_grant", "Invalid refresh token") }
        let repo = await repo()

        let error = await authError { _ = try await repo.credential(forceRefresh: false) }

        XCTAssertEqual(error, SearchError(.unauthorized, "Your Exa session has expired. Sign in again."))
        XCTAssertEqual(repo.state.value, .signedOut)
        XCTAssertEqual(store.record, AuthRecord(clients: [.exa: exaClient]))
        let after = await authError { _ = try await repo.credential(forceRefresh: false) }
        XCTAssertEqual(after, SearchError.signedOut())
    }

    func testAnotherRefusalKeepsTheSessionAndNamesTheError() async {
        store = AuthMemoryStore(signedIn(expiresAt: authNow - 1))
        providers.exaToken = { _ in authOAuthError("temporarily_unavailable", "Try later") }
        let repo = await repo()

        let error = await authError { _ = try await repo.credential(forceRefresh: false) }

        XCTAssertEqual(error, SearchError(.server, "Exa couldn't renew your session (temporarily_unavailable). Try again in a moment."))
        XCTAssertEqual(repo.state.value, .signedIn(active: exaAccount, sessions: [exaAccount]))
    }

    func testANetworkFailureDuringRefreshKeepsTheSession() async {
        store = AuthMemoryStore(signedIn(expiresAt: authNow - 1))
        providers.offline = ["auth.exa.ai"]
        let repo = await repo()

        let error = await authError { _ = try await repo.credential(forceRefresh: false) }

        XCTAssertEqual(error, SearchError(.network, "Couldn't reach Exa. Check your connection and try again."))
        XCTAssertEqual(repo.state.value, .signedIn(active: exaAccount, sessions: [exaAccount]))
        XCTAssertEqual(store.record.sessions[.exa]?.tokens?.refreshToken, "refresh-0")
    }

    func testSignOutRevokesTheRefreshTokenAndKeepsTheClient() async {
        store = AuthMemoryStore(signedIn(expiresAt: authNow + 3_600_000))
        let repo = await repo()

        await repo.signOut(.exa)

        let revoked = await revocation()
        XCTAssertEqual(revoked, ["token": "refresh-0", "token_type_hint": "refresh_token", "client_id": "mcp_test"])
        XCTAssertEqual(repo.state.value, .signedOut)
        XCTAssertEqual(store.record, AuthRecord(clients: [.exa: exaClient]))
        let after = await authError { _ = try await repo.credential(forceRefresh: false) }
        XCTAssertEqual(after?.kind, .unauthorized)
    }

    func testAHangingRevocationCannotDelayTheLocalSignOut() async {
        store = AuthMemoryStore(signedIn(expiresAt: authNow + 3_600_000))
        providers.transport.setHandler { _ in
            Thread.sleep(forTimeInterval: 1)
            return HTTPResponse(status: 200)
        }
        let repo = await repo()
        let started = Date()

        await repo.signOut(.exa)

        XCTAssertLessThan(Date().timeIntervalSince(started), 0.5)
        XCTAssertEqual(repo.state.value, .signedOut)
        XCTAssertNil(store.record.sessions[.exa])
    }

    // MARK: API key

    func testAnApiKeyIsTrimmedValidatedAndStored() async throws {
        let repo = await repo()

        let session = try await repo.signInWithApiKey(.exa, key: "  exa-key-0123456789abcdef \n")

        XCTAssertEqual(session, .apiKey(provider: .exa, keyPreview: "••••cdef"))
        XCTAssertEqual(repo.state.value, .signedIn(active: session, sessions: [session]))
        XCTAssertEqual(providers.requests("api.exa.ai", "/websets/v0/teams/me").first?.header("x-api-key"), exaKey)
        let credential = try await repo.credential(forceRefresh: false)
        XCTAssertEqual(credential, .apiKey(provider: .exa, key: exaKey))
        XCTAssertEqual(store.record.sessions[.exa], keySession(.exa, exaKey))
    }

    func testARejectedOrBlankKeyIsNotStored() async {
        let repo = await repo()

        let blank = await authError { _ = try await repo.signInWithApiKey(.exa, key: "   ") }
        XCTAssertEqual(blank, SearchError(.unauthorized, "Enter your Exa API key."))
        XCTAssertTrue(providers.transport.requests.isEmpty)

        providers.exaApiKeyStatus = 401
        let rejected = await authError { _ = try await repo.signInWithApiKey(.exa, key: "bad-key-000000000") }
        XCTAssertEqual(rejected?.kind, .unauthorized)

        XCTAssertNil(store.raw)
        XCTAssertEqual(repo.state.value, .signedOut)
    }
}
