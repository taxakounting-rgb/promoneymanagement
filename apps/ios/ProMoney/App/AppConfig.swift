import Foundation

/// PUBLIC Supabase configuration from Info.plist (filled by Config/Secrets.xcconfig).
/// Only the anon key ships in the app; Row Level Security authorises every query.
enum AppConfig {
    static var supabaseURL: URL {
        let raw = Bundle.main.object(forInfoDictionaryKey: "SupabaseURL") as? String ?? ""
        return URL(string: raw).flatMap { $0.host == nil ? nil : $0 } ?? URL(string: "https://example.supabase.co")!
    }

    static var supabaseAnonKey: String {
        Bundle.main.object(forInfoDictionaryKey: "SupabaseAnonKey") as? String ?? "public-anon-key-not-set"
    }

    static let redirectVerify = URL(string: "promoney://auth-callback?verify=1")!
    static let redirectReset = URL(string: "promoney://auth-callback?next=reset")!
}
