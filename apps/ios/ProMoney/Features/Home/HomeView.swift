import SwiftUI

/// Phase 1 dashboard: empty state + optional, dismissible email-verification banner.
struct HomeView: View {
    @Environment(SessionStore.self) private var session
    @State private var showVerify = false
    @State private var verifySent = false
    private let auth = AuthService()
    private let profiles = OnboardingService()

    var body: some View {
        NavigationStack {
            FormCard {
                if showVerify {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(verifySent ? "Check your inbox for a link from ProMoney."
                                        : "Verify your email to make account recovery easier. This is optional.")
                            .font(.callout)
                        HStack {
                            if !verifySent {
                                Button("Send link") { Task { try? await auth.sendVerificationLink(); verifySent = true } }
                            }
                            Button("Dismiss") { showVerify = false }
                        }
                    }
                    .padding(12)
                    .background(Theme.surface2, in: RoundedRectangle(cornerRadius: 10))
                }
                Text("Dashboard").font(.title.bold()).accessibilityAddTraits(.isHeader)
                Text("Your dashboard is ready. Transactions arrive in Phase 2.").foregroundStyle(Theme.textSecondary)
                Button("Sign out", role: .destructive) { Task { try? await auth.signOut() } }
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .refreshable { await loadBanner() }
            .task { await loadBanner() }
        }
    }

    private func loadBanner() async {
        if let p = try? await profiles.profile() { showVerify = p.emailVerifiedAt == nil }
    }
}
