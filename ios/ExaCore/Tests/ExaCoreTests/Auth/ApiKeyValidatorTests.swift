import Foundation
import XCTest
@testable import ExaCore

final class ApiKeyValidatorTests: XCTestCase {
    private let providers = AuthFakeProviders()
    private lazy var validator = ApiKeyValidator(transport: providers.transport)

    private func failure(_ provider: Provider, _ key: String) async -> SearchError? {
        do {
            try await validator.validate(provider, key: key)
            return nil
        } catch {
            return error as? SearchError
        }
    }

    private func kind(forExaStatus status: Int) async -> SearchError.Kind? {
        providers.exaApiKeyStatus = status
        return await failure(.exa, "exa-key-0123456789")?.kind
    }

    func testExaUnauthorizedStatusesRejectTheKey() async {
        providers.exaApiKeyStatus = 401
        let unauthorized = await failure(.exa, "exa-key-0123456789")
        XCTAssertEqual(unauthorized?.kind, .unauthorized)
        XCTAssertEqual(unauthorized?.message, "Exa didn't accept that API key. Check it at dashboard.exa.ai/api-keys.")
        providers.exaApiKeyStatus = 403
        let forbidden = await failure(.exa, "exa-key-0123456789")
        XCTAssertEqual(forbidden?.kind, .unauthorized)
        XCTAssertEqual(forbidden?.message, "This API key isn't allowed to use Exa's API. Check its team at dashboard.exa.ai.")
    }

    func testOtherNonRedirectAnswersAcceptTheKey() async throws {
        for status in [200, 400, 402, 500] {
            let kind = await kind(forExaStatus: status)
            XCTAssertNil(kind, "status \(status)")
        }
        // The check is a free read with the key in x-api-key.
        let request = try XCTUnwrap(providers.requests("api.exa.ai", "/websets/v0/teams/me").first)
        XCTAssertEqual(request.method, "GET")
        XCTAssertEqual(request.url.absoluteString, "https://api.exa.ai/websets/v0/teams/me")
        XCTAssertEqual(request.header("x-api-key"), "exa-key-0123456789")
        XCTAssertEqual(request.header("Accept"), "application/json")
        XCTAssertNil(request.body)
    }

    func testAKeyWithCharactersHeadersCannotCarryIsRejectedWithoutARequest() async {
        for provider in Provider.allCases {
            for key in ["a key", "kéy-0123456789", "key\t0123456789"] {
                let error = await failure(provider, key)
                XCTAssertEqual(error?.kind, .unauthorized)
                XCTAssertEqual(error?.message, "That doesn't look like a valid \(provider.label) API key.")
            }
        }
        XCTAssertTrue(providers.transport.requests.isEmpty)
    }

    func testThePreviewNeverShowsMoreThanTheLastFourCharacters() {
        XCTAssertEqual(ApiKeyValidator.keyPreview("3f9c2b7e-1d4a-4c8e-9b2f-7a6d5e4c2a3b"), "••••2a3b")
        XCTAssertEqual(ApiKeyValidator.keyPreview("exa-key-0123456789abcdef"), "••••cdef")
        for length in 0...40 {
            let key = String((0..<length).map { Character(UnicodeScalar(UInt8(97 + ($0 + 1) % 26))) })
            let preview = ApiKeyValidator.keyPreview(key)
            XCTAssertTrue(preview.hasPrefix("••••"))
            let revealed = String(preview.dropFirst(4))
            XCTAssertLessThanOrEqual(revealed.count, 4, "length \(length): \(preview)")
            XCTAssertTrue(key.hasSuffix(revealed))
            if length > 0 { XCTAssertNotEqual(revealed, key) }
        }
    }
}
