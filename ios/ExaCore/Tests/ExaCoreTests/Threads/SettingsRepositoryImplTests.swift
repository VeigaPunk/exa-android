import Foundation
import XCTest
@testable import ExaCore

final class SettingsRepositoryImplTests: XCTestCase {
    func testDamagedFileReadsAsDefaults() throws {
        let dir = try makeTempDirectory(self)
        let url = dir.appendingPathComponent("settings.json")
        try Data("{\"theme\":".utf8).write(to: url)
        XCTAssertEqual(SettingsRepositoryImpl(fileURL: url).settings.value, AppSettings())
    }

    func testConcurrentUpdatesAreAppliedOneAtATime() async throws {
        let dir = try makeTempDirectory(self)
        let url = dir.appendingPathComponent("settings.json")
        let repo = SettingsRepositoryImpl(fileURL: url)
        await withTaskGroup(of: Void.self) { group in
            for provider in Provider.allCases {
                group.addTask { await repo.update { var s = $0; s.unsavedProviders.insert(provider); return s } }
            }
        }
        XCTAssertEqual(repo.settings.value.unsavedProviders, Set(Provider.allCases))
        XCTAssertEqual(SettingsRepositoryImpl(fileURL: url).settings.value.unsavedProviders, Set(Provider.allCases))
    }
}
