import Foundation

/// Parses typed amounts exactly. Mirrors web `parseAmount`, Android `AmountParser`
/// and the database: ≤ 15 integer digits, no more decimals than the currency allows
/// (rejected, never rounded), "," thousands separators allowed, ASCII digits only.
public enum AmountParser {
    public enum AmountError: String, Error, Equatable, Sendable {
        case required = "required"
        case invalid = "invalid_amount"
        case precision = "amount_precision_exceeded"
    }

    /// Result keeps the exact text the user typed (minus separators) so the API
    /// receives the same digits, e.g. "1250.50".
    public struct Parsed: Equatable, Sendable {
        public let value: Decimal
        public let text: String
    }

    private static let pattern = try! NSRegularExpression(pattern: "^[0-9]{1,15}(\\.[0-9]+)?$")
    private static let zeroPattern = try! NSRegularExpression(pattern: "^0*(\\.0*)?$")

    public static func parse(_ raw: String, minorUnits: Int) -> Result<Parsed, AmountError> {
        let s = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: "")
        if s.isEmpty { return .failure(.required) }
        guard matches(pattern, s) else { return .failure(.invalid) }
        let fraction = s.split(separator: ".", omittingEmptySubsequences: false).dropFirst().first ?? ""
        if fraction.count > minorUnits { return .failure(.precision) }
        guard let value = Decimal(string: s, locale: Locale(identifier: "en_US_POSIX")), value > 0 else { return .failure(.invalid) }
        return .success(Parsed(value: value, text: s))
    }

    /// Zero allowed (opening balances); blank means zero.
    public static func parseOrZero(_ raw: String, minorUnits: Int) -> Result<Parsed, AmountError> {
        let s = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: "")
        if s.isEmpty || matches(zeroPattern, s) { return .success(Parsed(value: 0, text: "0")) }
        return parse(raw, minorUnits: minorUnits)
    }

    private static func matches(_ re: NSRegularExpression, _ s: String) -> Bool {
        re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil
    }
}
