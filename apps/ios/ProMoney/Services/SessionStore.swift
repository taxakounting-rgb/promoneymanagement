import Foundation
import Observation
import Supabase

/// App-wide auth/navigation state. Signup → onboarding → home, with email links routed here.
@MainActor
@Observable
final class SessionStore {
    enum Route: Equatable { case loading, signedOut, onboarding, home, resetPassword }

    private(set) var route: Route = .loading
    private let auth = AuthService()
    private let onboarding = OnboardingService()
    private var listening = false

    func start() async {
        guard !listening else { return }
        listening = true
        for await (event, session) in SupabaseService.client.auth.authStateChanges {
            switch event {
            case .initialSession, .signedIn:
                if session == nil { route = .signedOut } else if route != .resetPassword { await routeAfterAuth() }
            case .signedOut:
                route = .signedOut
            case .passwordRecovery:
                route = .resetPassword
            default:
                break
            }
        }
    }

    func routeAfterAuth() async {
        let profile = try? await onboarding.profile()
        route = profile?.onboardingCompletedAt == nil ? .onboarding : .home
    }

    /// Called when the 4-step wizard completes.
    func onboardingFinished() { route = .home }

    /// promoney://auth-callback?verify=1 (optional verification) or ?next=reset (password reset link).
    func handle(url: URL) async {
        guard url.scheme == "promoney", url.host == "auth-callback" else { return }
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        let isReset = items.contains { $0.name == "next" && $0.value == "reset" }
        if isReset { route = .resetPassword }
        do {
            _ = try await SupabaseService.client.auth.session(from: url)
            if items.contains(where: { $0.name == "verify" && $0.value == "1" }) {
                try? await auth.markEmailVerified()
            }
        } catch {
            if isReset { route = .signedOut }
        }
    }
}
