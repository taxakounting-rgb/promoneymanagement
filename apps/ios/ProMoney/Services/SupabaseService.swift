import Foundation
import ProMoneyCore
import Supabase

/// Single Supabase client. On Apple platforms supabase-swift persists the session
/// (access + rotating refresh token) in the Keychain by default (KeychainLocalStorage) —
/// never in UserDefaults.
enum SupabaseService {
    static let client = SupabaseClient(
        supabaseURL: AppConfig.supabaseURL,
        supabaseKey: AppConfig.supabaseAnonKey,
        options: SupabaseClientOptions(
            auth: .init(redirectToURL: URL(string: "promoney://auth-callback"), flowType: .pkce, autoRefreshToken: true)
        )
    )
}

struct ProfileRow: Decodable, Sendable {
    let displayName: String?
    let defaultCurrency: String
    let onboardingCompletedAt: String?
    let emailVerifiedAt: String?

    enum CodingKeys: String, CodingKey {
        case displayName = "display_name"
        case defaultCurrency = "default_currency"
        case onboardingCompletedAt = "onboarding_completed_at"
        case emailVerifiedAt = "email_verified_at"
    }
}

private struct CurrencyRow: Decodable { let code: String; let minor_units: Int }

/// public.complete_onboarding parameters. Amounts are decimal STRINGS (exact; no Double).
private struct OnboardingParams: Encodable {
    let p_default_currency: String
    let p_account_name: String
    let p_account_type: String
    let p_opening_balance: String
    let p_monthly_budget: String?

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(p_default_currency, forKey: .p_default_currency)
        try c.encode(p_account_name, forKey: .p_account_name)
        try c.encode(p_account_type, forKey: .p_account_type)
        try c.encode(p_opening_balance, forKey: .p_opening_balance)
        try c.encode(p_monthly_budget, forKey: .p_monthly_budget)   // explicit null when the budget step is skipped
    }

    enum CodingKeys: String, CodingKey { case p_default_currency, p_account_name, p_account_type, p_opening_balance, p_monthly_budget }
}

struct AuthService {
    private var auth: AuthClient { SupabaseService.client.auth }

    /// v3 direct signup. Returns false only if the project still requires email confirmation.
    func signUp(name: String, email: String, password: String) async throws -> Bool {
        let res = try await auth.signUp(email: email, password: password,
                                        data: ["display_name": .string(name)],   // read by on_auth_user_created
                                        redirectTo: AppConfig.redirectVerify)
        return res.session != nil
    }

    func signIn(email: String, password: String) async throws {
        _ = try await auth.signIn(email: email, password: password)
    }

    /// Emailed LINK (no SMS, no code) that reopens the app on the set-new-password screen.
    func sendPasswordReset(email: String) async throws {
        try await auth.resetPasswordForEmail(email, redirectTo: AppConfig.redirectReset)
    }

    func updatePassword(_ password: String) async throws {
        _ = try await auth.update(user: UserAttributes(password: password))
    }

    /// Optional verification: emails a sign-in link; returning through it lets the DB stamp email_verified_at.
    func sendVerificationLink() async throws {
        guard let email = auth.currentUser?.email else { return }
        try await auth.signInWithOTP(email: email, redirectTo: AppConfig.redirectVerify, shouldCreateUser: false)
    }

    func markEmailVerified() async throws {
        try await SupabaseService.client.rpc("mark_email_verified").execute()
    }

    func signOut() async throws { try await auth.signOut() }
}

struct OnboardingService {
    static let pinned = ["PKR", "USD", "AED", "GBP", "EUR", "SAR", "CAD", "AUD", "INR"]

    func profile() async throws -> ProfileRow? {
        guard let uid = SupabaseService.client.auth.currentUser?.id else { return nil }
        let rows: [ProfileRow] = try await SupabaseService.client.from("profiles")
            .select("display_name,default_currency,onboarding_completed_at,email_verified_at")
            .eq("id", value: uid)
            .limit(1)
            .execute().value
        return rows.first
    }

    func currencies() async throws -> [CurrencyInfo] {
        let rows: [CurrencyRow] = try await SupabaseService.client.from("currencies")
            .select("code,minor_units").eq("is_active", value: true).execute().value
        let all = rows.map { CurrencyInfo(code: $0.code, minorUnits: $0.minor_units) }
        let pinned = Self.pinned.compactMap { code in all.first { $0.code == code } }
        return pinned + all.filter { !Self.pinned.contains($0.code) }.sorted { $0.code < $1.code }
    }

    /// Atomic + idempotent server call: retrying after a lost response creates nothing twice.
    func complete(_ s: OnboardingSubmission) async throws {
        try await SupabaseService.client.rpc("complete_onboarding", params: OnboardingParams(
            p_default_currency: s.currencyCode, p_account_name: s.accountName, p_account_type: s.accountType.rawValue,
            p_opening_balance: s.openingBalance, p_monthly_budget: s.monthlyBudget)).execute()
    }
}
