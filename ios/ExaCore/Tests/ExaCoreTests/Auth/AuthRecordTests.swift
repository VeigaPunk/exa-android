import Foundation
import XCTest
@testable import ExaCore

final class AuthRecordTests: XCTestCase {
    private let exaClient = RegisteredClient(clientId: "mcp_test", registrationEndpoint: "https://auth.exa.ai/oauth/register")
    private let exaKey = StoredSession(apiKey: StoredApiKey(provider: .exa, key: "exa-key"))

    private func decode(_ stored: String) throws -> AuthRecord {
        try JSONDecoder().decode(AuthRecord.self, from: Data(stored.utf8))
    }

    func testASignedOutRecordFromVersion040KeepsItsClients() throws {
        let stored = #"{"clients":{"EXA":{"clientId":"mcp_test","registrationEndpoint":"https://auth.exa.ai/oauth/register"}}}"#
        XCTAssertEqual(try decode(stored), AuthRecord(clients: [.exa: exaClient]))
    }

    // MARK: Records this version only partly understands

    func testEmptySessionsWinOverATopLevelSessionBesideThem() throws {
        let staleKey = #"{"sessions":{},"apiKey":{"provider":"EXA","key":"obsolete"}}"#
        let staleTokens = """
            {"sessions":{},"tokens":{"provider":"EXA","accessToken":"access-0","refreshToken":"refresh-0","expiresAt":1800003600000,
            "clientId":"mcp_test","tokenEndpoint":"https://auth.exa.ai/oauth/token"},"profile":{"displayName":"Ada Lovelace"},
            "clients":{"EXA":{"clientId":"mcp_test","registrationEndpoint":"https://auth.exa.ai/oauth/register"}}}
            """

        XCTAssertEqual(try decode(staleKey), AuthRecord(), "signed out stays signed out")
        XCTAssertEqual(try decode(staleTokens), AuthRecord(clients: [.exa: exaClient]))
    }

    func testACredentialStoredAsNullDoesNotCountAsASecondOne() throws {
        let record = try decode(#"{"sessions":{"EXA":{"apiKey":{"provider":"EXA","key":"exa-key"},"tokens":null,"profile":null}},"active":"EXA"}"#)
        XCTAssertEqual(record, AuthRecord(sessions: [.exa: exaKey], active: .exa))
    }

}
