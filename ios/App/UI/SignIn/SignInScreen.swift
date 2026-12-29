import ExaCore
import SwiftUI

/// The first screen a new user sees (Android ui/auth/SignInScreen.kt): the wordmark and value line,
/// the two account buttons and the API-key route, which opens a sheet.
struct SignInScreen: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var model = SignInModel()

    var body: some View {
        // The app's auth state replaces this screen once a sign-in succeeds.
        SignInContent(model: model, onAccount: { method in
            model.signInWithAccount(method, auth: app.container.auth, presenter: app.container.presenter, onSignedIn: { _ in })
        })
        .background(Palette.background.ignoresSafeArea())
        .sheet(isPresented: $model.keySheetOpen, onDismiss: { model.keySheetClosed() }) {
            ApiKeySheet(model: model, onSubmit: {
                model.signInWithKey(auth: app.container.auth, onSignedIn: { _ in })
            })
        }
    }
}

private struct SignInContent: View {
    @ObservedObject var model: SignInModel
    let onAccount: (SignInMethod) -> Void

    private var enabled: Bool { model.busy == nil }

    var body: some View {
        GeometryReader { geometry in
            ScrollView {
                VStack(spacing: 0) {
                    Color.clear.frame(height: 24)
                    Spacer(minLength: 0)
                    hero
                    Spacer(minLength: 0)
                    choice
                }
                .padding(.horizontal, 24)
                .frame(maxWidth: .infinity, minHeight: geometry.size.height)
            }
        }
    }

    private var hero: some View {
        VStack(spacing: 20) {
            AppWordmark(textSize: 61)
                .accessibilityAddTraits(.isHeader)
            Text("Ask anything. Get answers built from the best of the web.")
                .font(ShellFont.titleMedium)
                .foregroundStyle(Palette.textMuted)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 300)
        }
        .padding(.vertical, 40)
    }

    private var choice: some View {
        VStack(spacing: 0) {
            if let message = model.error {
                ErrorNotice(message: message, actionLabel: "Dismiss", onAction: { model.dismissError() })
                    .padding(.bottom, 16)
                    .transition(.opacity)
            }
            ProviderRoutes(
                provider: model.provider,
                busy: model.busy,
                enabled: enabled,
                onAccount: onAccount,
                onApiKey: { model.openKeySheet() }
            )
        }
        .frame(maxWidth: 440)
        .padding(.bottom, 12)
        .animation(.easeInOut(duration: 0.2), value: model.error)
    }
}

/// `provider`'s account buttons (if any), its note, and its API-key route.
private struct ProviderRoutes: View {
    let provider: Provider
    let busy: SignInMethod?
    let enabled: Bool
    let onAccount: (SignInMethod) -> Void
    let onApiKey: () -> Void

    private var keyLabel: String { "Use \(provider.withArticle) API key" }

    var body: some View {
        let methods = SignInMethod.accountMethods(provider)
        VStack(spacing: 0) {
            ForEach(Array(methods.enumerated()), id: \.offset) { index, method in
                accountButton(method, filled: index == 0)
                    .padding(.top, index > 0 ? 12 : 0)
                    .accessibilityIdentifier(index == 0 ? "account-signin" : "account-signin-\(index + 1)")
            }
            // Without account sign-in the key is the only route, so it takes the primary button.
            if methods.isEmpty {
                PillButton(label: keyLabel, filled: true, enabled: enabled, loading: busy == .apiKey, action: onApiKey) {
                    Image(systemName: "key.horizontal").font(.system(size: 17, weight: .medium))
                }
                .accessibilityIdentifier("apikey-route")
            }

            Text(signInNote)
                .font(ShellFont.bodySmall)
                .foregroundStyle(Palette.textSubtle)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 12)
                .padding(.top, 14)

            if !methods.isEmpty {
                HStack(spacing: 12) {
                    ShellHairline()
                    Text("or")
                        .font(ShellFont.labelMedium)
                        .foregroundStyle(Palette.textSubtle)
                    ShellHairline()
                }
                .padding(.vertical, 20)

                Button(action: onApiKey) {
                    HStack(spacing: 8) {
                        ZStack {
                            if busy == .apiKey {
                                ProgressView().controlSize(.small).tint(Palette.textPrimary)
                            } else {
                                Image(systemName: "key.horizontal").font(.system(size: 15, weight: .medium))
                            }
                        }
                        .frame(width: 18, height: 18)
                        Text(keyLabel)
                            .font(ShellFont.labelLarge)
                            .multilineTextAlignment(.center)
                    }
                    .foregroundStyle(Palette.textPrimary)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .contentShape(Capsule())
                }
                .buttonStyle(ShellPressStyle())
                .disabled(!enabled)
                .opacity(enabled ? 1 : 0.5)
                .accessibilityIdentifier("apikey-route")
            }
        }
        .frame(maxWidth: .infinity)
    }

    /// The quiet line under a provider's routes: what its account button does, or why there is none.
    private var signInNote: String {
        switch provider {
        case .exa: return "Both open Exa's sign-in page, where you can also create a free account."
        }
    }

    private func accountButton(_ method: SignInMethod, filled: Bool) -> some View {
        let label: String
        switch method {
        case .google: label = "Continue with Google"
        case .email: label = "Continue with email"
        default: label = "Continue with \(provider.label)"
        }
        return PillButton(label: label, filled: filled, enabled: enabled, loading: busy == method, action: { onAccount(method) }) {
            switch method {
            case .google:
                Text("G").font(.system(size: 17, weight: .bold))
            case .email:
                Image(systemName: "envelope").font(.system(size: 16, weight: .medium))
            default:
                ProviderMonogram(
                    provider: provider,
                    size: 20,
                    fill: filled ? Palette.background : Palette.accentSoft,
                    ink: filled ? Palette.textPrimary : Palette.accent
                )
            }
        }
    }
}

/// Full-width 52pt pill: `filled` is the inverse (text-colour) primary, otherwise a quiet outlined secondary.
private struct PillButton<Leading: View>: View {
    let label: String
    let filled: Bool
    let enabled: Bool
    let loading: Bool
    let action: () -> Void
    @ViewBuilder let leading: () -> Leading

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                ZStack {
                    if loading {
                        ProgressView()
                            .controlSize(.small)
                            .tint(filled ? Palette.onInverseSurface : Palette.textPrimary)
                    } else {
                        leading()
                    }
                }
                .frame(width: 20, height: 20)
                Text(label)
                    .font(ShellFont.titleSmall)
                    .multilineTextAlignment(.center)
            }
            .foregroundStyle(filled ? Palette.onInverseSurface : (enabled ? Palette.textPrimary : Palette.textMuted))
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 52)
            .background(
                Capsule().fill(filled ? Palette.inverseSurface.opacity(enabled ? 1 : 0.55) : Palette.surfaceRaised)
            )
            .overlay {
                if !filled { Capsule().strokeBorder(Palette.borderStrong, lineWidth: 1) }
            }
            .contentShape(Capsule())
        }
        .buttonStyle(ShellPressStyle())
        .disabled(!enabled)
    }
}
