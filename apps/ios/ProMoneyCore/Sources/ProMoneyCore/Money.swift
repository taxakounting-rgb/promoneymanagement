import Foundation

/// ISO 4217 code plus minor units (PKR 2, USD 2, JPY 0, KWD 3).
public struct CurrencyInfo: Hashable, Sendable, Identifiable {
    public let code: String
    public let minorUnits: Int
    public var id: String { code }
    public init(code: String, minorUnits: Int) {
        precondition(code.count == 3 && code == code.uppercased(), "ISO 4217 code expected")
        precondition((0...4).contains(minorUnits))
        self.code = code
        self.minorUnits = minorUnits
    }
}

/// Exact money: Foundation `Decimal` only (never Double). Rounding is banker's
/// rounding to the currency's minor units, like the database and the other apps.
public struct Money: Equatable, Sendable {
    public let amount: Decimal
    public let currency: CurrencyInfo

    public init(_ amount: Decimal, _ currency: CurrencyInfo) {
        self.amount = amount
        self.currency = currency
    }

    public static func + (a: Money, b: Money) -> Money {
        precondition(a.currency == b.currency, "currency mismatch")
        return Money(a.amount + b.amount, a.currency)
    }

    public static func - (a: Money, b: Money) -> Money {
        precondition(a.currency == b.currency, "currency mismatch")
        return Money(a.amount - b.amount, a.currency)
    }

    public func rounded() -> Money {
        var input = amount
        var out = Decimal()
        NSDecimalRound(&out, &input, currency.minorUnits, .bankers)
        return Money(out, currency)
    }

    /// Minimal plain decimal string for the API ("1250.5"); PostgREST casts it to NUMERIC.
    /// (Decimal does not keep trailing zeros; the value is still exact.)
    public var apiString: String {
        var v = amount
        return NSDecimalString(&v, Locale(identifier: "en_US_POSIX"))
    }
}
