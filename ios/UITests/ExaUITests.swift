import XCTest

/// Uses the app against this repository's fixture server (`tools/fixture-server`, started by CI) and
/// saves a screenshot of every screen. Debug builds honour two launch arguments: `-resetState` (wipe
/// the Keychain record and the stored files) and `-fixtureBase <url>` (Exa's hosts → fixture server).
final class ExaUITests: XCTestCase {
    private let app = XCUIApplication()
    private static let fixtureBase = ProcessInfo.processInfo.environment["FIXTURE_BASE"] ?? "http://127.0.0.1:8787"

    override func setUp() {
        continueAfterFailure = false
    }

    private func launch(reset: Bool = true, textSize: String? = nil) {
        var arguments = ["-fixtureBase", Self.fixtureBase]
        if reset { arguments.append("-resetState") }
        if let textSize { arguments += ["-UIPreferredContentSizeCategoryName", textSize] }
        app.launchArguments = arguments
        app.launch()
    }

    private func element(_ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    @discardableResult
    private func waitFor(_ id: String, _ timeout: TimeInterval = 30, line: UInt = #line) -> XCUIElement {
        let found = element(id)
        if !found.waitForExistence(timeout: timeout) {
            snap("failed-\(line)")
            XCTFail("\(id) did not appear within \(Int(timeout)) s", line: line)
        }
        return found
    }

    private func tap(_ id: String, line: UInt = #line) { waitFor(id, line: line).tap() }

    private func text(_ part: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", part)).firstMatch
    }

    private func see(_ part: String, _ timeout: TimeInterval = 20, line: UInt = #line) {
        if !text(part).waitForExistence(timeout: timeout) {
            snap("failed-\(line)")
            XCTFail("no “\(part)” on screen", line: line)
        }
    }

    private func pause(_ seconds: TimeInterval) { RunLoop.current.run(until: Date().addingTimeInterval(seconds)) }

    private func snap(_ name: String) {
        pause(1)
        guard let dir = ProcessInfo.processInfo.environment["SHOTS_DIR"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(name).png"))
    }

    /// Types `key` in the key sheet and submits it.
    private func enterKey(_ key: String = "fixture-key", snapAs name: String? = nil) {
        tap("apikey-route")
        let field = waitFor("apikey-field")
        field.tap()
        field.typeText(key)
        if let name {
            // Screenshots blank a secure field, so show the (fixture) key for the picture.
            let show = app.buttons["Show key"].firstMatch
            if show.exists { show.tap() }
            snap(name)
        }
        tap("apikey-submit")
    }

    private func ask(_ question: String) {
        let field = waitFor("ask-field")
        field.tap()
        field.typeText(question)
        tap("ask-send")
    }

    private func answered(line: UInt = #line) {
        waitFor("thread-view", line: line)
        waitFor("answer-copy", 90, line: line)
    }

    private func scrollToTop() {
        for _ in 0..<8 { app.swipeDown(velocity: .fast) }
    }

    /// A tap on the dimmed area above a half-height sheet, as a user would.
    private func dismissSheet(_ id: String) {
        for _ in 0..<2 where element(id).exists {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.12)).tap()
            pause(1.2)
        }
    }

    private func goBack() {
        for id in ["thread-back", "nav-back"] where element(id).exists {
            element(id).tap()
            return
        }
        app.navigationBars.buttons.firstMatch.tap()
    }

    /// Key sign-in, an answer with sources, its sheets, Discover, Library, Settings, dark theme, sign-out.
    func test1EveryScreen() {
        launch()
        waitFor("account-signin")
        see("Continue with Google")
        see("Continue with email")
        snap("01-sign-in")
        enterKey(snapAs: "02-key")
        waitFor("home-view")
        snap("03-home")

        ask("How is grid-scale battery storage changing peak demand?")
        answered()
        snap("04-answer-end")
        scrollToTop()
        snap("05-answer-top")
        tap("sources-header")
        waitFor("sources-sheet")
        snap("06-sources")
        dismissSheet("sources-sheet")
        tap("thread-menu")
        snap("07-thread-menu")
        tap("export-thread")
        waitFor("export-sheet")
        snap("08-export")
        dismissSheet("export-sheet")
        goBack()

        waitFor("home-view")
        app.tabBars.buttons["Discover"].tap()
        waitFor("discover-view")
        _ = app.staticTexts.element(boundBy: 6).waitForExistence(timeout: 15)
        snap("09-discover")
        app.tabBars.buttons["Library"].tap()
        waitFor("library-view")
        see("grid-scale")
        snap("10-library")

        app.tabBars.buttons["Home"].tap()
        tap("open-settings")
        waitFor("settings-view")
        see("api.exa.ai")
        snap("11-settings")
        app.buttons["Dark"].firstMatch.tap()
        snap("12-settings-dark")
        goBack()
        waitFor("home-view")
        snap("13-home-dark")
        app.tabBars.buttons["Library"].tap()
        text("grid-scale").tap()
        waitFor("thread-view")
        scrollToTop()
        snap("14-answer-dark")
        goBack()
        waitFor("library-view")
        app.tabBars.buttons["Home"].tap()

        tap("open-settings")
        let signOut = waitFor("signout")
        for _ in 0..<5 where !signOut.isHittable { app.swipeUp() }
        snap("15-settings-lower")
        signOut.tap()
        see("Your API key will be removed")
        snap("16-sign-out")
        app.alerts.buttons["Sign out"].tap()
        waitFor("account-signin")
    }

    /// Stop keeps the partial answer; the key and the threads survive a relaunch.
    func test2StopAndRelaunch() {
        launch()
        waitFor("account-signin")
        enterKey()
        waitFor("home-view")
        ask("fixture:short How does a heat pump work")
        answered()
        snap("20-short-answer")
        ask("fixture:slow And in a cold climate")
        waitFor("ask-stop")
        pause(3)
        snap("21-streaming")
        tap("ask-stop")
        waitFor("answer-retry")
        snap("22-stopped")

        app.terminate()
        launch(reset: false)
        waitFor("home-view")
        app.tabBars.buttons["Library"].tap()
        waitFor("library-view")
        see("heat pump")
        snap("23-library-after-relaunch")
    }

    /// Exa's refusals are shown: a wrong key at sign-in, no credits in an answer.
    func test3Refusals() {
        launch()
        waitFor("account-signin")
        enterKey("not-a-real-key")
        waitFor("apikey-error")
        snap("30-key-refused")
        XCTAssertFalse(element("home-view").exists, "a refused key must not sign in")
        app.terminate()

        launch()
        waitFor("account-signin")
        enterKey()
        waitFor("home-view")
        ask("fixture:402 What is new")
        XCTAssertTrue(app.buttons["Retry"].firstMatch.waitForExistence(timeout: 60), "a refused answer offers another try")
        snap("31-no-credits")
    }

    /// Accessibility text size.
    func test4LargeText() {
        launch(textSize: "UICTContentSizeCategoryAccessibilityL")
        waitFor("account-signin")
        snap("40-sign-in-large")
        enterKey()
        waitFor("home-view")
        snap("41-home-large")
        ask("fixture:short What does a heat pump do")
        answered()
        scrollToTop()
        snap("42-answer-large")
        goBack()
        tap("open-settings")
        waitFor("settings-view")
        snap("43-settings-large")
    }

    /// The Exa account: authorization code + PKCE in the system's sign-in sheet, against the fixture's login page.
    func test5ExaAccount() {
        launch()
        tap("account-signin")
        let consent = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Continue"]
        if consent.waitForExistence(timeout: 20) { consent.tap() }
        let google = app.webViews.links.matching(NSPredicate(format: "label CONTAINS[c] 'Google'")).firstMatch
        XCTAssertTrue(google.waitForExistence(timeout: 60), "the fixture's login page should show")
        snap("50-login-page")
        google.tap()
        waitFor("home-view", 60)
        snap("51-home-account")
        ask("How is grid-scale battery storage changing peak demand?")
        waitFor("thread-view")
        waitFor("answer-copy", 120)
        snap("52-answer-account")
        goBack()
        tap("open-settings")
        see("mcp.exa.ai")
        snap("53-settings-account")
    }
}
