import Foundation

/// Checks a pasted API key with the cheapest authenticated read each provider offers, and rejects it
/// only on that provider's invalid-key answer. A redirect leaves the check unverified; other answers
/// are accepted because a valid key may not have access to the check's endpoint.
///
/// - Exa: `GET /websets/v0/teams/me` ("Get team info"), no credits; 401/403 reject.
struct ApiKeyValidator: Sendable {
    let transport: HTTPTransport

    func validate(_ provider: Provider, key: String) async throws {
        if key.unicodeScalars.contains(where: { $0.value <= 0x20 || $0.value > 0x7E }) {
            throw SearchError(.unauthorized, "That doesn't look like a valid \(provider.label) API key.")
        }
        let request: HTTPRequest
        switch provider {
        case .exa:
            request = HTTPRequest(url: URL(string: "https://api.exa.ai/websets/v0/teams/me")!, headers: ["x-api-key": key])
        }
        var checked = request
        checked.headers["Accept"] = "application/json"
        let response: HTTPResponse
        do {
            response = try await transport.send(checked)
        } catch let error as SearchError where error.kind == .network {
            throw SearchError(.network, "Couldn't reach \(provider.label). Check your connection and try again.")
        }
        if response.isRedirect {
            throw SearchError(.network, "\(provider.label) redirected the key check. Try again later.")
        }
        if let message = Self.rejection(provider, response) {
            throw SearchError(.unauthorized, message)
        }
    }

    /// The message for a refused key, or nil when `response` does not say the key is invalid.
    private static func rejection(_ provider: Provider, _ response: HTTPResponse) -> String? {
        switch provider {
        case .exa:
            switch response.status {
            case 401: return "Exa didn't accept that API key. Check it at dashboard.exa.ai/api-keys."
            case 403: return "This API key isn't allowed to use Exa's API. Check its team at dashboard.exa.ai."
            default: return nil
            }
        }
    }

    /// Masked form of `key` for display: never more than its last 4 characters, fewer for short keys.
    static func keyPreview(_ key: String) -> String {
        "••••" + key.suffix(min(4, key.count / 4))
    }
}
