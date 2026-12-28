import ExaCore
import SwiftUI

@main
struct ExaApp: App {
    @StateObject private var model: AppModel

    init() {
        AppFonts.register()
        _model = StateObject(wrappedValue: AppModel(container: AppContainer()))
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .environmentObject(model.library)
                .preferredColorScheme(model.colorScheme)
                .tint(Palette.accent)
                .task { await model.start() }
        }
    }
}
