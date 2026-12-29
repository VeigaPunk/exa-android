import SwiftUI

/// Shown while the stored sessions are restored: the wordmark on the page background, matching
/// the launch screen so the hand-over is seamless.
struct Splash: View {
    var body: some View {
        ZStack {
            Palette.background.ignoresSafeArea()
            AppWordmark(textSize: 40)
        }
        .accessibilityIdentifier("splash")
    }
}
