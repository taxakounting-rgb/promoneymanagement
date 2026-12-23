import Foundation
import Supabase

/// Stable error codes (shared with web, Android and the database) → English text.
/// Raw server messages are never shown to users.
enum ErrorText {
    static func message(for code: String) -> String {
        switch code {
        case "invalid_name": "Enter your name (up to 100 characters)."
        case "invalid_email": "Enter a valid email address."
        case "weak_password": "Password must be at least 8 characters."
        case "user_exists": "An account with this email already exists."
        case "invalid_credentials": "Email or password is incorrect."
        case "rate_limited": "Too many attempts. Please wait a moment."
        case "network": "You appear to be offline. Check your connection and try again."
        case "required": "This field is required."
        case "invalid_amount": "Enter an amount greater than zero, using digits only."
        case "amount_precision_exceeded": "Too many decimal places for this currency."
        case "invalid_account_name": "Enter an account name (up to 80 characters)."
        case "unsupported_currency": "Choose a currency from the list."
        default: "Something went wrong. Please try again."
        }
    }

    static func code(for error: Error) -> String {
        if error is URLError { return "network" }
        if let e = error as? AuthError {
            switch e.errorCode {
            case .userAlreadyExists, .emailExists: return "user_exists"
            case .invalidCredentials: return "invalid_credentials"
            case .weakPassword: return "weak_password"
            case ErrorCode("email_address_invalid"): return "invalid_email"
            case .overRequestRateLimit, .overEmailSendRateLimit: return "rate_limited"
            default: return "generic"
            }
        }
        let text = String(describing: error)
        for known in ["unsupported_currency", "invalid_account_name", "amount_precision_exceeded", "invalid_amount"] where text.contains(known) {
            return known
        }
        return "generic"
    }
}
