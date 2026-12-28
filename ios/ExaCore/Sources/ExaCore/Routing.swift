import Foundation

extension AskRequest {
    /// `history` as `provider` may receive it. Its own turns go whole. Every other turn (another
    /// provider's, or one stored before turns recorded their provider) goes as the user's question
    /// only: one provider's answer, sources and follow-up questions never reach another.
    public func history(for provider: Provider) -> [Turn] {
        history.map { turn in
            guard turn.provider != provider else { return turn }
            var stripped = turn
            stripped.answer = ""
            stripped.sources = []
            stripped.related = []
            stripped.statusMessage = nil
            stripped.error = nil
            return stripped
        }
    }
}

/// Sends each call to its provider's backend: a question to `AskRequest.provider` (fixed when its
/// turn was created), Discover to the active provider. Exa has two routes: `exaApi` for an API key
/// and `exaMcp` for an account token.
public final class RoutingBackend: SearchBackend, @unchecked Sendable {
    private let credentials: CredentialSource
    private let exaApi: SearchBackend
    private let exaMcp: SearchBackend

    public init(credentials: CredentialSource, exaApi: SearchBackend, exaMcp: SearchBackend) {
        self.credentials = credentials
        self.exaApi = exaApi
        self.exaMcp = exaMcp
    }

    public func ask(_ request: AskRequest) -> AsyncThrowingStream<AnswerEvent, Error> {
        let credentials = self.credentials
        return answerStream { [self] emit in
            guard let provider = request.provider else { throw SearchError.signedOut() }
            let credential = try await credentials.credential(for: provider, forceRefresh: false)
            for try await event in backend(for: credential).ask(request) { emit(event) }
        }
    }

    public func discover(_ topic: DiscoverTopic) async throws -> [DiscoverItem] {
        let credential = try await credentials.credential(forceRefresh: false)
        return try await backend(for: credential).discover(topic)
    }

    private func backend(for credential: Credential) -> SearchBackend {
        switch credential {
        case .apiKey(.exa, _): return exaApi
        case .bearer(.exa, _): return exaMcp
        }
    }
}
