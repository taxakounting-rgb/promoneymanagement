import SwiftUI

@main
struct ProMoneyApp: App {
    @State private var session = SessionStore()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(session)
                .preferredColorScheme(.dark)          // dark-first; Settings (Phase 2) adds Light / System
                .tint(Theme.brand)
                .onOpenURL { url in Task { await session.handle(url: url) } }   // promoney://auth-callback
        }
    }
}

/// Routes between auth, onboarding and home from the live session + profile.
struct RootView: View {
    @Environment(SessionStore.self) private var session

    var body: some View {
        Group {
            switch session.route {
            case .loading: ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.canvasGradient)
            case .signedOut: AuthFlowView()
            case .onboarding: OnboardingView()
            case .home: HomeView()
            case .resetPassword: NavigationStack { ResetPasswordView() }
            }
        }
        .task { await session.start() }
    }
}
