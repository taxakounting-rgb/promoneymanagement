import Foundation

/// Asset account types the wizard may create (cards and loans have their own flows).
public enum OnboardingAccountType: String, CaseIterable, Sendable, Identifiable {
    case cash = "cash"
    case bankCurrent = "bank_current"
    case bankSavings = "bank_savings"
    case digitalWallet = "digital_wallet"

    public var id: String { rawValue }

    public var defaultName: String {
        switch self {
        case .cash: "Cash"
        case .bankCurrent: "Bank account"
        case .bankSavings: "Savings account"
        case .digitalWallet: "Wallet"
        }
    }
}

public enum OnboardingStep: Int, CaseIterable, Sendable { case currency = 1, account, budget, done }

/// What public.complete_onboarding receives. Amounts are exact decimal strings.
public struct OnboardingSubmission: Equatable, Sendable {
    public let currencyCode: String
    public let accountName: String
    public let accountType: OnboardingAccountType
    public let openingBalance: String
    public let monthlyBudget: String?
}

public enum OnboardingEvent: Equatable, Sendable {
    case selectCurrency(CurrencyInfo)
    case selectAccountType(OnboardingAccountType)
    case editAccountName(String)
    case editBalance(String)
    case editBudget(String)
    case next, back, skipBudget, finish
    case submitSucceeded
    case submitFailed(String)
}

/// Pure state machine for the 4-step wizard (1 currency → 2 first account →
/// 3 optional monthly budget → 4 done). Identical behaviour to the Android
/// `OnboardingWizard`; the view model performs the returned submission.
public struct OnboardingState: Equatable, Sendable {
    public var step: OnboardingStep = .currency
    public var currency = CurrencyInfo(code: "PKR", minorUnits: 2)
    public var accountType: OnboardingAccountType = .cash
    public var accountName = OnboardingAccountType.cash.defaultName
    public var accountNameEdited = false
    public var balanceText = ""
    public var budgetText = ""
    public var errorCode: String?
    public var submitting = false
    public var submitted: OnboardingSubmission?

    public init() {}

    public var totalSteps: Int { OnboardingStep.allCases.count }

    /// Applies an event; returns a submission when the caller must call the server.
    @discardableResult
    public mutating func reduce(_ e: OnboardingEvent) -> OnboardingSubmission? {
        switch e {
        case .selectCurrency(let c): currency = c; errorCode = nil
        case .selectAccountType(let t):
            accountType = t
            if !accountNameEdited { accountName = t.defaultName }
            errorCode = nil
        case .editAccountName(let n): accountName = n; accountNameEdited = true; errorCode = nil
        case .editBalance(let t): balanceText = t; errorCode = nil
        case .editBudget(let t): budgetText = t; errorCode = nil
        case .back:
            switch step {
            case .account: step = .currency; errorCode = nil
            case .budget: step = .account; errorCode = nil
            default: break
            }
        case .next:
            switch step {
            case .currency: step = .account; errorCode = nil
            case .account:
                if let err = accountError() { errorCode = err } else { step = .budget; errorCode = nil }
            case .budget: return finish()
            case .done: break
            }
        case .skipBudget:
            if step == .budget && !submitting { return submit(budget: nil) }
        case .finish:
            return finish()
        case .submitSucceeded:
            step = .done; submitting = false
        case .submitFailed(let code):
            submitting = false; submitted = nil; errorCode = code
        }
        return nil
    }

    private mutating func finish() -> OnboardingSubmission? {
        guard step == .budget, !submitting else { return nil }
        if budgetText.trimmingCharacters(in: .whitespaces).isEmpty { return submit(budget: nil) }
        switch AmountParser.parse(budgetText, minorUnits: currency.minorUnits) {
        case .success(let b): return submit(budget: b.text)
        case .failure(let err): errorCode = err.rawValue; return nil
        }
    }

    private mutating func submit(budget: String?) -> OnboardingSubmission? {
        guard case .success(let balance) = AmountParser.parseOrZero(balanceText, minorUnits: currency.minorUnits) else {
            step = .account; errorCode = accountError(); return nil
        }
        let s = OnboardingSubmission(
            currencyCode: currency.code, accountName: normalizedName, accountType: accountType,
            openingBalance: balance.text, monthlyBudget: budget)
        submitting = true; errorCode = nil; submitted = s
        return s
    }

    private func accountError() -> String? {
        let n = normalizedName
        if n.isEmpty || n.utf16.count > 80 { return "invalid_account_name" }
        if case .failure(let err) = AmountParser.parseOrZero(balanceText, minorUnits: currency.minorUnits) { return err.rawValue }
        return nil
    }

    private var normalizedName: String { accountName.split(whereSeparator: { $0.isWhitespace }).joined(separator: " ") }
}
