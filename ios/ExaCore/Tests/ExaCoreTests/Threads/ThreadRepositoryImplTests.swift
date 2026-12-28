import Foundation
import XCTest
@testable import ExaCore

final class ThreadRepositoryImplTests: XCTestCase {
    private var dir: URL!
    private var file: URL { dir.appendingPathComponent("threads.json") }

    override func setUpWithError() throws {
        dir = try makeTempDirectory(self)
    }

    private func repository(_ settings: SettingsRepository = MemorySettings(),
                            readFile: (@Sendable (URL) throws -> Data?)? = nil) -> ThreadRepositoryImpl {
        ThreadRepositoryImpl(fileURL: file, settings: settings, now: { fixedNow }, writeInterval: 0.01,
                             readFile: readFile ?? { try? Data(contentsOf: $0) })
    }

    private func loaded(_ settings: SettingsRepository = MemorySettings()) async -> ThreadRepositoryImpl {
        let repo = repository(settings)
        await repo.load()
        return repo
    }

    /// Thread id → turn ids, as stored in the file; empty when no file was ever written.
    private func storedTurnIds() throws -> [String: [String]] {
        guard FileManager.default.fileExists(atPath: file.path) else { return [:] }
        let store = try JSONSerialization.jsonObject(with: Data(contentsOf: file)) as! [String: Any]
        XCTAssertEqual(store["version"] as? Int, 1)
        var out: [String: [String]] = [:]
        for thread in store["threads"] as! [[String: Any]] {
            out[thread["id"] as! String] = (thread["turns"] as! [[String: Any]]).map { $0["id"] as! String }
        }
        return out
    }

    func testThreadsSurviveARestart() async throws {
        let a = makeThread("a", updatedAt: 1, makeTurn("a1"))
        let repo = await loaded()
        await repo.upsert(a)
        await repo.flush()

        let reopened = await loaded()
        XCTAssertEqual(reopened.threads.value, [a])
        XCTAssertEqual(reopened.thread("a"), a)
    }

    func testATurnThatWasStreamingWhenTheAppDiedComesBackStopped() async throws {
        try Data(try fixture("Threads/threads-v1.json").utf8).write(to: file)
        let repo = await loaded()

        XCTAssertEqual(repo.threads.value.map(\.id), ["s", "legacy"])
        let turn = repo.threads.value[0].turns[0]
        XCTAssertEqual(turn.status, .stopped)
        XCTAssertNil(turn.statusMessage)
        XCTAssertEqual(turn.answer, "Half an ans")
        XCTAssertNil(repo.threads.value[1].turns[0].provider)

        // The repaired turn replaces the stored streaming one.
        await repo.flush()
        let stored = try String(contentsOf: file, encoding: .utf8)
        XCTAssertFalse(stored.contains("STREAMING"))
        XCTAssertEqual(try storedTurnIds(), ["s": ["s1"], "legacy": ["l1"]])
    }

    func testAStoreThatIsNotJSONStartsEmptyAndIsReplacedByTheNextSave() async throws {
        try Data("{\"version\":1,\"threads\":[{\"id\":\"a\",\"title\":".utf8).write(to: file)
        let repo = await loaded()
        XCTAssertTrue(repo.threads.value.isEmpty)

        await repo.upsert(makeThread("b", updatedAt: 1, makeTurn("b1")))
        await repo.flush()
        let reopened = await loaded()
        XCTAssertEqual(reopened.threads.value.map(\.id), ["b"])
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: dir.path), ["threads.json"])
    }

    func testAnUnreadableStoreIsNeverOverwrittenAndChangesStayInMemoryUntilItCanBeRead() async throws {
        let original = Data("{\"version\":1,\"threads\":[]}".utf8)
        try original.write(to: file)
        let failing = FailingReader()
        let repo = repository(readFile: { url in try failing.read(url) })
        await repo.load()
        XCTAssertTrue(repo.threads.value.isEmpty)

        let b = makeThread("b", updatedAt: 1, makeTurn("b1"))
        await repo.upsert(b)
        let saved = await repo.flush()
        XCTAssertFalse(saved)
        XCTAssertEqual(try Data(contentsOf: file), original, "the store is not overwritten unread")
        XCTAssertEqual(repo.threads.value, [b])

        failing.failing = false
        let recovered = await repo.flush()
        XCTAssertTrue(recovered)
        XCTAssertEqual(try storedTurnIds(), ["b": ["b1"]])
    }

    func testThreadsAreOrderedByMostRecentUpdate() async throws {
        let repo = await loaded()
        await repo.upsert(makeThread("old", updatedAt: 1, makeTurn("o")))
        await repo.upsert(makeThread("new", updatedAt: 5, makeTurn("n")))
        await repo.upsert(makeThread("mid", updatedAt: 3, makeTurn("m")))
        XCTAssertEqual(repo.threads.value.map(\.id), ["new", "mid", "old"])
        await repo.upsert(makeThread("old", updatedAt: 9, makeTurn("o")))
        XCTAssertEqual(repo.threads.value.map(\.id), ["old", "new", "mid"])
    }

    func testRapidUpsertsEndWithTheLatestStateOnDiskWithoutAnExplicitFlush() async throws {
        let repo = await loaded()
        for i in 1...30 {
            await repo.upsert(makeThread("a", updatedAt: Int64(i), makeTurn("a1", answer: "Answer \(i)")))
        }
        await eventually {
            (try? JSONDecoder().decode(StoredStore.self, from: Data(contentsOf: self.file)))?.threads.first?.turns.first?.answer == "Answer 30"
        }
    }

    func testADeletedThreadStaysDeletedEvenIfALateWriteArrives() async throws {
        let repo = await loaded()
        let a = makeThread("a", updatedAt: 1, makeTurn("a1"))
        await repo.upsert(a)
        await repo.delete("a")
        await repo.upsert(a)
        XCTAssertTrue(repo.threads.value.isEmpty)
        await repo.flush()
        XCTAssertEqual(try storedTurnIds(), [:])
    }

    func testClearRemovesEverythingFromMemoryAndDisk() async throws {
        let repo = await loaded()
        await repo.upsert(makeThread("a", updatedAt: 1, makeTurn("a1")))
        await repo.flush()
        await repo.clear()
        XCTAssertTrue(repo.threads.value.isEmpty)
        XCTAssertEqual(try storedTurnIds(), [:])
        let reopened = await loaded()
        XCTAssertTrue(reopened.threads.value.isEmpty)
    }

    // MARK: Retention by provider

    func testATurnWithNoRecordedProviderIsStored() async throws {
        let repo = await loaded(MemorySettings(AppSettings(unsavedProviders: Set(Provider.allCases))))
        await repo.upsert(makeThread("l", updatedAt: 1, makeTurn("l1", provider: nil)))
        await repo.flush()
        XCTAssertEqual(try storedTurnIds(), ["l": ["l1"]])
    }

}

private struct StoredStore: Decodable {
    var threads: [SearchThread]
}

private final class FailingReader: @unchecked Sendable {
    private let lock = NSLock()
    private var _failing = true
    var failing: Bool {
        get { lock.lock(); defer { lock.unlock() }; return _failing }
        set { lock.lock(); _failing = newValue; lock.unlock() }
    }

    func read(_ url: URL) throws -> Data? {
        if failing { throw CocoaError(.fileReadNoPermission) }
        return try Data(contentsOf: url)
    }
}
