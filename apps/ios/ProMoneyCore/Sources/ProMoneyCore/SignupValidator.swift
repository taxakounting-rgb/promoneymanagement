import Foundation

/// v3 direct signup: full name + email + password (8+). No phone, no currency, no captcha.
/// Same rules and shared vectors as web and Android: shared/validation-specs/signup-vectors.json.
public enum SignupValidator {
    public static let passwordMin = 8
    public static let nameMax = 100

    public struct Input: Equatable, Sendable {
        public let name: String
        public let email: String
        public let password: String
    }

    public enum ValidationError: String, Error, Equatable, Sendable {
        case invalidName = "invalid_name"
        case invalidEmail = "invalid_email"
        case weakPassword = "weak_password"
    }

    public static func validate(name: String, email: String, password: String) -> Result<Input, ValidationError> {
        let n = name.split(whereSeparator: { $0.isWhitespace }).joined(separator: " ")
        let e = email.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        // Lengths are counted like the web (UTF-16 units for name/email, code points for password).
        guard (1...nameMax).contains(n.utf16.count) else { return .failure(.invalidName) }
        guard isEmail(e) else { return .failure(.invalidEmail) }
        guard password.unicodeScalars.count >= passwordMin else { return .failure(.weakPassword) }
        return .success(Input(name: n, email: e, password: password))
    }

    private static let emailRegex = try! NSRegularExpression(pattern: "^[^\\s@]+@[^\\s@.]+(\\.[^\\s@.]+)+$")

    public static func isEmail(_ s: String) -> Bool {
        guard s.utf16.count <= 254 else { return false }
        return emailRegex.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
    }
}
