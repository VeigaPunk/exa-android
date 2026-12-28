import ExaCore
import SwiftUI

// Provider copy and small visuals shared by sign-in, Home and Settings
// (Android ui/components/ProviderText.kt, ProviderMark.kt and ui/settings/SessionCopy.kt).

extension Provider {
    /// The label with its indefinite article, for "Use an Exa API key".
    var withArticle: String {
        let vowel = label.lowercased().first.map { "aeiou".contains($0) } ?? false
        return (vowel ? "an " : "a ") + label
    }

    /// Host of `apiKeysURL` for link copy, e.g. "dashboard.exa.ai".
    var apiKeysHost: String { apiKeysURL.host ?? apiKeysURL.absoluteString }
}

/// The Android type scale names used by the shell screens (Type.kt), in the app typeface.
enum ShellFont {
    static let titleLarge = Font.mono(19, .semibold, relativeTo: .title3)
    static let titleMedium = Font.mono(16, .medium, relativeTo: .headline)
    static let titleSmall = Font.mono(14, .medium, relativeTo: .subheadline)
    static let bodyLarge = Font.mono(15, .regular, relativeTo: .body)
    static let bodyMedium = Font.mono(13, .regular, relativeTo: .subheadline)
    static let bodySmall = Font.mono(12, .regular, relativeTo: .footnote)
    static let labelLarge = Font.mono(13, .medium, relativeTo: .subheadline)
    static let labelMedium = Font.mono(11, .medium, relativeTo: .caption)
}

/// Provider monogram with explicit colours (Android `ProviderMark(container:, content:)`); the
/// default is the soft accent tile used in headers and sheets.
struct ProviderMonogram: View {
    var provider: Provider
    var size: CGFloat
    var fill: Color = Palette.accentSoft
    var ink: Color = Palette.accent

    var body: some View {
        Text(provider.monogram)
            .font(.mono(size * 0.5, .semibold))
            .lineLimit(1)
            .foregroundStyle(ink)
            .frame(width: size, height: size)
            .background(fill, in: RoundedRectangle(cornerRadius: size * 0.3, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// One-pixel divider in the border colour.
struct ShellHairline: View {
    @Environment(\.displayScale) private var displayScale

    var body: some View {
        Rectangle().fill(Palette.border).frame(height: 1 / max(displayScale, 1))
    }
}

/// Quiet press feedback for the shell's custom buttons: dims while held.
struct ShellPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.6 : 1)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}
