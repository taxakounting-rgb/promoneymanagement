import SwiftUI

/// Semantic colours from the generated tokens (shared/design-tokens/dist/ProMoneyTokens.swift).
enum Theme {
    typealias T = ProMoneyTokens.Dark
    static let canvas = T.bgCanvas
    static let surface = T.bgSurface1
    static let surface2 = T.bgSurface2
    static let textPrimary = T.textPrimary
    static let textSecondary = T.textSecondary
    static let muted = T.textMuted
    static let brand = T.brandPrimary
    static let accent = T.brandAccent
    static let action = T.actionPrimaryBg
    static let onAction = T.actionPrimaryFg
    static let income = T.incomeText
    static let expense = T.expenseText
    static let warning = T.warningText
    static let border = T.borderInteractive

    static let canvasGradient = LinearGradient(colors: [T.bgCanvas, T.bgGradientEnd], startPoint: .top, endPoint: .bottom)

    /// Amounts: monospaced with tabular digits (JetBrains Mono once bundled; SF Mono until then).
    static func amountFont(_ style: Font.TextStyle = .body) -> Font { .system(style, design: .monospaced).monospacedDigit().weight(.semibold) }
}

/// Card-style container used by auth and onboarding (adapts to iPhone and iPad widths).
struct FormCard<Content: View>: View {
    @ViewBuilder var content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Label("ProMoney", systemImage: "circle.circle.fill")
                    .font(.title2.bold()).foregroundStyle(Theme.textPrimary).labelStyle(.titleAndIcon)
                VStack(alignment: .leading, spacing: 14) { content }
                    .padding(20)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 16))
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(Theme.surface2))
            }
            .frame(maxWidth: 480)
            .padding(.horizontal, 16)
            .padding(.vertical, 32)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Theme.canvasGradient.ignoresSafeArea())
        .foregroundStyle(Theme.textPrimary)
    }
}

struct PrimaryButton: View {
    let title: String
    var loading = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Group { if loading { ProgressView().tint(Theme.onAction) } else { Text(title).fontWeight(.semibold) } }
                .frame(maxWidth: .infinity, minHeight: 48)
        }
        .buttonStyle(.borderedProminent)
        .tint(Theme.action)
        .disabled(loading)
    }
}

struct FieldStyle: ViewModifier {
    func body(content: Content) -> some View {
        content
            .padding(.horizontal, 12)
            .frame(minHeight: 48)
            .background(Theme.surface2, in: RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(Theme.border.opacity(0.6)))
    }
}

extension View {
    func fieldStyle() -> some View { modifier(FieldStyle()) }
}

struct ErrorLine: View {
    let code: String?
    var body: some View {
        if let code {
            Text(ErrorText.message(for: code))
                .font(.callout).foregroundStyle(Theme.expense)
                .accessibilityAddTraits(.isStaticText)
        }
    }
}
