import XCTest
@testable import ProMoneyCore

/// Same vectors as web (validation.test.ts) and Android (:core SignupValidatorTest).
final class SignupValidatorTests: XCTestCase {
    private struct Vectors: Decodable {
        struct Case: Decodable {
            let name, email, password, expect: String
            let normalizedName, normalizedEmail: String?
        }
        let cases: [Case]
    }

    private func loadVectors() throws -> Vectors {
        // Tests/ProMoneyCoreTests → ProMoneyCore → ios → apps → repo root
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
        let url = root.appendingPathComponent("shared/validation-specs/signup-vectors.json")
        return try JSONDecoder().decode(Vectors.self, from: Data(contentsOf: url))
    }

    func testSharedSignupVectors() throws {
        let v = try loadVectors()
        XCTAssertGreaterThanOrEqual(v.cases.count, 10)
        for c in v.cases {
            switch SignupValidator.validate(name: c.name, email: c.email, password: c.password) {
            case .success(let input):
                XCTAssertEqual(c.expect, "ok", "\(c)")
                XCTAssertEqual(input.name, c.normalizedName)
                XCTAssertEqual(input.email, c.normalizedEmail)
            case .failure(let err):
                XCTAssertEqual(err.rawValue, c.expect, "\(c)")
            }
        }
    }

    func testPasswordCountsCharactersNotUTF16Units() {
        let r = SignupValidator.validate(name: "A", email: "a@b.co", password: "😀😀😀😀😀😀😀")
        XCTAssertEqual(r, .failure(.weakPassword))
    }
}

final class AmountParserTests: XCTestCase {
    func testMirrorsWebAndDatabaseRules() {
        XCTAssertEqual(try AmountParser.parse("1,250.50", minorUnits: 2).get().text, "1250.50")
        XCTAssertEqual(try AmountParser.parse("1,250.50", minorUnits: 2).get().value, Decimal(string: "1250.5"))
        XCTAssertEqual(AmountParser.parse("1.234", minorUnits: 2), .failure(.precision))
        XCTAssertEqual(AmountParser.parse("12.5", minorUnits: 0), .failure(.precision))
        XCTAssertEqual(AmountParser.parse("0", minorUnits: 2), .failure(.invalid))
        XCTAssertEqual(AmountParser.parse("-5", minorUnits: 2), .failure(.invalid))
        XCTAssertEqual(AmountParser.parse("1e5", minorUnits: 2), .failure(.invalid))
        XCTAssertEqual(AmountParser.parse("١٢٣", minorUnits: 2), .failure(.invalid), "non-ASCII digits rejected like web/Android")
        XCTAssertEqual(AmountParser.parse(" ", minorUnits: 2), .failure(.required))
        XCTAssertEqual(try AmountParser.parseOrZero("", minorUnits: 2).get().text, "0")
    }

    func testNoFloatingPointDrift() {
        let pkr = CurrencyInfo(code: "PKR", minorUnits: 2)
        var total = Money(0, pkr)
        for _ in 0..<10 { total = total + Money(Decimal(string: "0.10")!, pkr) }
        XCTAssertEqual(total.amount, Decimal(1))
    }

    func testBankersRounding() {
        let usd = CurrencyInfo(code: "USD", minorUnits: 2)
        XCTAssertEqual(Money(Decimal(string: "2.345")!, usd).rounded().amount, Decimal(string: "2.34"))
        XCTAssertEqual(Money(Decimal(string: "2.355")!, usd).rounded().amount, Decimal(string: "2.36"))
    }
}

final class OnboardingWizardTests: XCTestCase {
    func testHappyPathSubmitsExactValuesOnce() {
        var s = OnboardingState()
        s.reduce(.selectCurrency(CurrencyInfo(code: "USD", minorUnits: 2)))
        s.reduce(.next)
        s.reduce(.selectAccountType(.bankCurrent))
        s.reduce(.editBalance("1,250.50"))
        s.reduce(.next)
        s.reduce(.editBudget("900"))
        let sub = s.reduce(.finish)
        XCTAssertEqual(sub, OnboardingSubmission(currencyCode: "USD", accountName: "Bank account", accountType: .bankCurrent,
                                                 openingBalance: "1250.50", monthlyBudget: "900"))
        XCTAssertNil(s.reduce(.finish), "double tap does not submit twice")
        s.reduce(.submitSucceeded)
        XCTAssertEqual(s.step, .done)
    }

    func testBudgetSkippable() {
        var s = OnboardingState()
        s.reduce(.next); s.reduce(.next); s.reduce(.editBudget("abc"))
        let sub = s.reduce(.skipBudget)
        XCTAssertNil(sub?.monthlyBudget)
        XCTAssertEqual(sub?.openingBalance, "0")
        XCTAssertEqual(sub?.currencyCode, "PKR")
    }

    func testAccountStepValidates() {
        var s = OnboardingState()
        s.reduce(.next); s.reduce(.editBalance("10.555")); s.reduce(.next)
        XCTAssertEqual(s.step, .account)
        XCTAssertEqual(s.errorCode, "amount_precision_exceeded")
        var blank = OnboardingState()
        blank.reduce(.next); blank.reduce(.editAccountName("  ")); blank.reduce(.next)
        XCTAssertEqual(blank.errorCode, "invalid_account_name")
    }

    func testEditedNameSurvivesTypeChange() {
        var s = OnboardingState()
        s.reduce(.selectAccountType(.digitalWallet))
        XCTAssertEqual(s.accountName, "Wallet")
        s.reduce(.editAccountName("JazzCash")); s.reduce(.selectAccountType(.cash))
        XCTAssertEqual(s.accountName, "JazzCash")
    }

    func testFailureIsRecoverable() {
        var s = OnboardingState()
        s.reduce(.next); s.reduce(.next); s.reduce(.finish); s.reduce(.submitFailed("generic"))
        XCTAssertEqual(s.step, .budget)
        XCTAssertEqual(s.errorCode, "generic")
        XCTAssertNotNil(s.reduce(.finish))
    }
}

final class PinLockoutPolicyTests: XCTestCase {
    func testFiveLocksThirtySecondsTenLocksAccount() {
        let now = Date(timeIntervalSince1970: 1_000_000)
        var r = PinLockoutPolicy.Record()
        for _ in 0..<4 {
            let (next, d) = PinLockoutPolicy.onFailure(r, now: now)
            XCTAssertEqual(d, .allowed); r = next
        }
        let (fifth, d5) = PinLockoutPolicy.onFailure(r, now: now)
        XCTAssertEqual(d5, .temporarilyLocked(until: now.addingTimeInterval(30)))
        XCTAssertEqual(PinLockoutPolicy.check(fifth, now: now.addingTimeInterval(30)), .allowed)
        r = fifth
        for _ in 0..<4 { r = PinLockoutPolicy.onFailure(r, now: now).0 }
        XCTAssertEqual(r.failedAttempts, 9)
        XCTAssertEqual(PinLockoutPolicy.onFailure(r, now: now).1, .accountLocked)
    }
}
