import Foundation

/// How the user grants this app access in the browser; every flow is a public client with dynamic registration.
enum OAuthFlow: Equatable, Sendable {
    /// Authorization code + PKCE S256: the provider's page answers through `redirectURI`, which the
    /// web authentication session catches. The authorization endpoint falls back to `authorizationPath`.
    case authorizationCode(redirectURI: String, authorizationPath: String)

}

/// How the app uses one provider's OAuth authorization server. With `discovery`, endpoints come from
/// `<issuer>/.well-known/oauth-authorization-server` first and the paths here are the fallback;
/// without it, the paths here are the endpoints.
struct OAuthConfig: Equatable, Sendable {
    var provider: Provider
    var issuer: String
    /// Whether the issuer's metadata document describes the server these paths belong to.
    var discovery: Bool
    var scope: String
    /// RFC 8707 resource indicator for authorization, token and refresh requests; nil when the server takes none.
    var resource: String?
    var flow: OAuthFlow
    var tokenPath: String
    var registrationPath: String
    /// Nil when the provider has no revocation endpoint; one named in the metadata still wins.
    var revocationPath: String?
    /// Whether the server issues refresh tokens; decides the grant types the app registers for.
    var refreshes: Bool

    /// `client_name` this app registers under with every provider.
    static let clientName = "Exa for iOS (unofficial)"

    /// Scheme of the redirect URI; the web authentication session returns when it sees it.
    static let callbackScheme = "com.exaapk.app"

    /// Exa: token bound to the Exa MCP server, refreshable and revocable. An unauthenticated GET of
    /// its authorization URL tells a client it knows from one it does not (`OAuthClient.acceptsAuthorization`).
    static let exa = OAuthConfig(
        provider: .exa,
        issuer: "https://auth.exa.ai",
        discovery: true,
        scope: "mcp:tools",
        resource: "https://mcp.exa.ai/mcp",
        flow: .authorizationCode(redirectURI: "com.exaapk.app:/oauth2redirect", authorizationPath: "/oauth/authorize"),
        tokenPath: "/api/oauth/token",
        registrationPath: "/api/oauth/register",
        revocationPath: "/api/oauth/revoke",
        refreshes: true
    )

    /// Every provider with account sign-in; exactly those with `Provider.supportsAccountSignIn`.
    static let defaults: [Provider: OAuthConfig] = [.exa: exa]
}
