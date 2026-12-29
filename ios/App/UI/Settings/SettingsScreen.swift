import ExaCore
import SwiftUI
import UIKit

/// The account and its answer route, appearance, default search mode, history and
/// about (Android ui/settings/SettingsScreen.kt).
struct SettingsScreen: View {
    @EnvironmentObject private var app: AppModel
    @EnvironmentObject private var library: ThreadListModel

    @State private var confirmSignOut = false
    @State private var confirmClear = false
    @State private var signingOut = false
    @State private var notice: String?
    @State private var noticeTask: Task<Void, Never>?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                if let session { AccountCard(session: session) }

                SettingsSection("Appearance") {
                    ThemeSelector(selected: app.settings.theme, onSelect: setTheme)
                        .padding(16)
                }

                SettingsSection("Default search mode") {
                    ForEach(Array(SearchMode.allCases.enumerated()), id: \.element) { index, mode in
                        if index > 0 { RowDivider() }
                        let selected = mode == app.settings.defaultMode
                        SettingRow(
                            symbol: mode.symbolName,
                            title: mode.label,
                            subtitle: mode.description,
                            selected: selected,
                            action: { setDefaultMode(mode) }
                        ) {
                            if selected {
                                Image(systemName: "checkmark")
                                    .font(.system(size: 16, weight: .medium))
                                    .foregroundStyle(Palette.accent)
                            }
                        }
                        .accessibilityAddTraits(selected ? [.isSelected] : [])
                        .accessibilityIdentifier("default-mode-\(mode.rawValue)")
                    }
                }

                SettingsSection("History") {
                    let count = library.threads.count
                    SettingRow(
                        symbol: "trash",
                        title: "Clear history",
                        subtitle: clearHistorySubtitle(count),
                        enabled: count != 0,
                        action: { confirmClear = true }
                    ) { EmptyView() }
                    .accessibilityIdentifier("clear-history")
                }

                SettingsSection("Account") {
                    SettingRow(
                        symbol: "rectangle.portrait.and.arrow.right",
                        title: "Sign out",
                        enabled: !signingOut,
                        danger: true,
                        action: { confirmSignOut = true }
                    ) {
                        if signingOut { ProgressView().controlSize(.small).tint(Palette.textMuted) }
                    }
                    .accessibilityIdentifier("signout")
                }

                SettingsSection("About") {
                    SettingRow(symbol: "info.circle", title: "Version", subtitle: nil) {
                        Text(Self.version)
                            .font(ShellFont.bodyMedium)
                            .foregroundStyle(Palette.textMuted)
                    }
                    .accessibilityElement(children: .combine)
                    RowDivider()
                    SettingRow(symbol: "doc.text", title: "Open-source licences", action: { app.path.append(.licences) }) {
                        Image(systemName: "chevron.right")
                            .font(.system(size: 14, weight: .medium))
                            .foregroundStyle(Palette.textSubtle)
                    }
                    .accessibilityIdentifier("open-licences")
                }
            }
            .padding(.horizontal, 16)
            .readableWidth()
            .padding(.top, 4)
            .padding(.bottom, 24)
        }
        .background(Palette.background.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("settings-view")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Text("Settings")
                    .font(ShellFont.titleLarge)
                    .foregroundStyle(Palette.textPrimary)
                    .accessibilityAddTraits(.isHeader)
            }
        }
        .toolbarBackground(Palette.background, for: .navigationBar)
        .overlay(alignment: .bottom) { noticeView }
        .alert("Sign out?", isPresented: $confirmSignOut) {
            Button("Sign out", role: .destructive) { signOut() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(signOutText(session))
        }
        .alert("Clear history?", isPresented: $confirmClear) {
            Button("Clear history", role: .destructive) { clearHistory() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Every thread on this device will be deleted. This can't be undone.")
        }
    }

    // MARK: Actions

    private var session: Session? {
        if case let .signedIn(active, _) = app.authState { return active }
        return nil
    }

    private func setTheme(_ theme: ThemeMode) {
        guard theme != app.settings.theme else { return }
        UISelectionFeedbackGenerator().selectionChanged()
        app.updateSettings { settings in
            var updated = settings
            updated.theme = theme
            return updated
        }
    }

    private func setDefaultMode(_ mode: SearchMode) {
        app.updateSettings { settings in
            var updated = settings
            updated.defaultMode = mode
            return updated
        }
    }

    /// The app goes back to the sign-in screen once the session is gone.
    private func signOut() {
        guard !signingOut, let provider = app.activeProvider else { return }
        signingOut = true
        let auth = app.container.auth
        Task {
            await auth.signOut(provider)
            signingOut = false
        }
    }

    private func clearHistory() {
        let threads = app.container.threads
        Task {
            await threads.clear()
            show("History cleared")
        }
    }

    private func clearHistorySubtitle(_ count: Int) -> String {
        switch count {
        case 0: return "No threads on this device"
        case 1: return "Delete the 1 thread on this device"
        default: return "Delete all \(count) threads on this device"
        }
    }

    private func show(_ message: String) {
        noticeTask?.cancel()
        withAnimation(.easeOut(duration: 0.2)) { notice = message }
        noticeTask = Task {
            try? await Task.sleep(nanoseconds: 3_500_000_000)
            guard !Task.isCancelled else { return }
            withAnimation(.easeIn(duration: 0.2)) { notice = nil }
        }
    }

    @ViewBuilder private var noticeView: some View {
        if let notice {
            Text(notice)
                .font(ShellFont.bodyMedium)
                .foregroundStyle(Palette.onInverseSurface)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Palette.inverseSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .padding(.horizontal, 12)
                .padding(.bottom, 8)
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .accessibilityIdentifier("settings-notice")
                .onTapGesture { withAnimation { self.notice = nil } }
        }
    }

    private static let version: String = {
        let info = Bundle.main.infoDictionary
        let name = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(name) (\(build))"
    }()
}

// MARK: - Rows

/// Heading plus a raised card holding the section's rows.
private struct SettingsSection<Content: View>: View {
    let title: String
    let content: Content

    init(_ title: String, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .font(ShellFont.labelMedium)
                .foregroundStyle(Palette.textMuted)
                .padding(.leading, 4)
                .accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) { content }
                .frame(maxWidth: .infinity, alignment: .leading)
                .card()
        }
    }
}

private struct RowDivider: View {
    var body: some View {
        ShellHairline().padding(.leading, 16)
    }
}

/// Icon, title, optional subtitle and trailing content; tappable when it has an action.
private struct SettingRow<Trailing: View>: View {
    let symbol: String
    let title: String
    var subtitle: String?
    var enabled = true
    var selected = false
    var danger = false
    var action: (() -> Void)?
    @ViewBuilder var trailing: () -> Trailing

    init(symbol: String, title: String, subtitle: String? = nil, enabled: Bool = true, selected: Bool = false,
         danger: Bool = false, action: (() -> Void)? = nil, @ViewBuilder trailing: @escaping () -> Trailing) {
        self.symbol = symbol
        self.title = title
        self.subtitle = subtitle
        self.enabled = enabled
        self.selected = selected
        self.danger = danger
        self.action = action
        self.trailing = trailing
    }

    var body: some View {
        if let action {
            Button(action: action) { content }
                .buttonStyle(ShellPressStyle())
                .disabled(!enabled)
        } else {
            content
        }
    }

    private var content: some View {
        HStack(spacing: 14) {
            Image(systemName: symbol)
                .font(.system(size: 17, weight: .regular))
                .foregroundStyle(danger ? Palette.danger : selected ? Palette.accent : Palette.textMuted)
                .frame(width: 20)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(ShellFont.bodyLarge)
                    .foregroundStyle(danger ? Palette.danger : Palette.textPrimary)
                if let subtitle {
                    Text(subtitle)
                        .font(ShellFont.bodySmall)
                        .foregroundStyle(Palette.textMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            trailing()
        }
        .opacity(enabled ? 1 : 0.45)
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
    }
}

/// Who is signed in and what that means for answers.
private struct AccountCard: View {
    let session: Session

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 14) {
                AccountBadge(session: session, size: 48)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(ShellFont.titleMedium)
                        .foregroundStyle(Palette.textPrimary)
                        .lineLimit(1)
                    Text(subtitle)
                        .font(ShellFont.bodyMedium)
                        .foregroundStyle(Palette.textMuted)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if case let .apiKey(_, keyPreview) = session {
                    Text(keyPreview)
                        .font(ShellFont.bodyMedium)
                        .foregroundStyle(Palette.textMuted)
                        .lineLimit(1)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(Palette.surfaceSunken, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
            }
            .padding(16)
            .accessibilityElement(children: .combine)
            RowDivider()
            RouteRow(route: ProviderAnswerRoute(session: session))
        }
        .card()
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("account-card")
    }

    private var title: String {
        switch session {
        case .apiKey: return "API key"
        case let .account(_, displayName, email, _): return displayName ?? email ?? "Exa account"
        }
    }

    private var subtitle: String {
        switch session {
        case .apiKey: return "api.exa.ai"
        case let .account(_, displayName, email, _):
            if displayName != nil, let email { return email }
            return "Exa account"
        }
    }
}

/// Where the active provider sends questions.
private struct RouteRow: View {
    let route: ProviderAnswerRoute

    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: route.symbol)
                .font(.system(size: 17, weight: .regular))
                .foregroundStyle(Palette.accent)
                .frame(width: 20)
                .padding(.top, 2)
            VStack(alignment: .leading, spacing: 4) {
                Text(route.title)
                    .font(ShellFont.titleSmall)
                    .foregroundStyle(Palette.textPrimary)
                Text(route.explanation)
                    .font(ShellFont.bodySmall)
                    .foregroundStyle(Palette.textMuted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(16)
        .accessibilityElement(children: .combine)
    }
}

/// System / Light / Dark as one outlined segmented row (Android ThemeSelector): each segment shows
/// its icon when all three have room for the widest label with one, the words alone otherwise.
private struct ThemeSelector: View {
    let selected: ThemeMode
    let onSelect: (ThemeMode) -> Void

    private static let options: [(mode: ThemeMode, label: String, symbol: String)] = [
        (.system, "System", "circle.lefthalf.filled"),
        (.light, "Light", "sun.max"),
        (.dark, "Dark", "moon"),
    ]

    var body: some View {
        ViewThatFits(in: .horizontal) {
            row(icons: true)
            row(icons: false)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("theme-picker")
    }

    private func row(icons: Bool) -> some View {
        HStack(spacing: 0) {
            ForEach(Array(Self.options.enumerated()), id: \.offset) { index, option in
                if index > 0 { Rectangle().fill(Palette.borderStrong).frame(width: 1) }
                segment(option.mode, label: option.label, symbol: icons ? option.symbol : nil)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .clipShape(Capsule())
        .overlay(Capsule().strokeBorder(Palette.borderStrong, lineWidth: 1))
    }

    private func segment(_ mode: ThemeMode, label: String, symbol: String?) -> some View {
        let isSelected = mode == selected
        return Button { onSelect(mode) } label: {
            HStack(spacing: 8) {
                if let symbol {
                    Image(systemName: symbol)
                        .font(.system(size: 15, weight: .regular))
                        .accessibilityHidden(true)
                }
                // Every segment is as wide as the widest label, so the fit check covers all three.
                ZStack {
                    Text("System").hidden()
                    Text(label)
                }
                .font(ShellFont.labelLarge)
                .lineLimit(1)
                .minimumScaleFactor(symbol == nil ? 0.7 : 1)
            }
            .foregroundStyle(isSelected ? Palette.accent : Palette.textMuted)
            .padding(.horizontal, symbol == nil ? 4 : 12)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(isSelected ? Palette.accentSoft : Color.clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(ShellPressStyle())
        .accessibilityLabel(label)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }
}
