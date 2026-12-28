import XCTest
@testable import ExaCore

/// Ported from the Android ProviderNotesTest and DiscoverViewModelTest.
final class ThreadTextTests: XCTestCase {
    private func turn(_ id: String, _ provider: Provider?, answer: String = "An answer.", status: TurnStatus = .complete) -> Turn {
        Turn(id: id, query: "Q\(id)", mode: .search, focus: .web, createdAt: 0, answer: answer, status: status, provider: provider)
    }

    private func thread(_ turns: Turn...) -> SearchThread {
        SearchThread(id: "t", title: "T", turns: turns, createdAt: 0, updatedAt: 0)
    }

    func testTheFooterNamesTheModeAlone() {
        XCTAssertEqual(ThreadNotes.answeredLabel(mode: .search, provider: .exa, saved: true), "Search")
        XCTAssertEqual(ThreadNotes.answeredDescription(mode: .pro, provider: .exa, saved: true), "Answered with Pro mode")
    }

    func testStoryQuestionReadsNaturally() {
        XCTAssertEqual(DiscoverText.storyQuestion(DiscoverItem(title: "  Astronomers map the largest\nknown structure.  ", url: "https://nature.com/a")),
                       "Tell me about: Astronomers map the largest known structure")
        XCTAssertEqual(DiscoverText.storyQuestion(DiscoverItem(title: "EU agrees on USB-C for laptops | The Verge", url: "https://theverge.com/a")),
                       "Tell me about: EU agrees on USB-C for laptops")
        XCTAssertEqual(DiscoverText.storyQuestion(DiscoverItem(title: " ", url: "https://www.theverge.com/a")), "Tell me about: theverge.com")
    }
}
