import AppIntents
import ExaCore

/// Text handed over by "Ask Exa" (Shortcuts, Siri, Spotlight) until Home's ask field takes it.
/// Nothing is sent to a provider until the user taps Send.
@MainActor
final class SharedQuestion: ObservableObject {
    static let shared = SharedQuestion()

    @Published var text: String?

    private init() {}
}

/// "Ask Exa": puts text from elsewhere into the ask field. In a shortcut with "Show in Share
/// Sheet" on, it takes the text or link another app shares, like the Android app's share target.
struct AskExaIntent: AppIntent {
    static var title: LocalizedStringResource = "Ask Exa"
    static var description = IntentDescription("Puts text into Exa's ask field. Nothing is sent until you tap Send.")
    static var openAppWhenRun = true

    @Parameter(title: "Text")
    var text: String

    @MainActor
    func perform() async throws -> some IntentResult {
        if let question = SharedText.question(text) { SharedQuestion.shared.text = question }
        return .result()
    }
}

struct ExaShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: AskExaIntent(), phrases: ["Ask \(.applicationName)"])
    }
}
