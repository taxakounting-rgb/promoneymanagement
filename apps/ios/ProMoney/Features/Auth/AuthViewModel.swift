import Foundation
import Observation
import ProMoneyCore

@MainActor
@Observable
final class AuthViewModel {
    var name = ""
    var email = ""
    var password = ""
    private(set) var loading = false
    private(set) var errorCode: String?
    private(set) var confirmationRequired = false
    private(set) var resetSent = false
    private(set) var passwordUpdated = false

    private let auth = AuthService()

    /// v3 direct signup: name + email + password, then straight into onboarding.
    func signUp(session: SessionStore) {
        switch SignupValidator.validate(name: name, email: email, password: password) {
        case .failure(let e): errorCode = e.rawValue
        case .success(let v):
            run {
                let signedIn = try await self.auth.signUp(name: v.name, email: v.email, password: v.password)
                if signedIn { await session.routeAfterAuth() } else { self.confirmationRequired = true }
            }
        }
    }

    func signIn(session: SessionStore) {
        guard !email.isEmpty, !password.isEmpty else { errorCode = "required"; return }
        let e = email.trimmingCharacters(in: .whitespaces).lowercased()
        run {
            try await self.auth.signIn(email: e, password: self.password)
            await session.routeAfterAuth()
        }
    }

    func sendReset() {
        let e = email.trimmingCharacters(in: .whitespaces).lowercased()
        guard SignupValidator.isEmail(e) else { errorCode = "invalid_email"; return }
        run(sameAnswerOnError: true) {
            try await self.auth.sendPasswordReset(email: e)
            self.resetSent = true
        }
    }

    func updatePassword(session: SessionStore) {
        guard password.unicodeScalars.count >= SignupValidator.passwordMin else { errorCode = "weak_password"; return }
        run {
            try await self.auth.updatePassword(self.password)
            self.passwordUpdated = true
            await session.routeAfterAuth()
        }
    }

    func clearError() { errorCode = nil }

    private func run(sameAnswerOnError: Bool = false, _ work: @escaping @MainActor () async throws -> Void) {
        guard !loading else { return }
        loading = true
        errorCode = nil
        Task {
            defer { loading = false }
            do {
                try await work()
            } catch {
                let code = ErrorText.code(for: error)
                // Password reset answers the same whether or not the account exists (no enumeration).
                if sameAnswerOnError && code != "rate_limited" && code != "network" { resetSent = true } else { errorCode = code }
            }
        }
    }
}
