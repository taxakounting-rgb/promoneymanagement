import Foundation
import Observation
import ProMoneyCore

/// Thin shell around the pure ProMoneyCore state machine; performs the single submit.
@MainActor
@Observable
final class OnboardingViewModel {
    private(set) var state = OnboardingState()
    private(set) var currencies: [CurrencyInfo] = []
    private(set) var firstName: String?
    private let service = OnboardingService()

    func load() async {
        if let p = try? await service.profile(), let n = p.displayName?.split(separator: " ").first {
            firstName = String(n)
        }
        let list = (try? await service.currencies()) ?? []
        currencies = list.isEmpty ? [CurrencyInfo(code: "PKR", minorUnits: 2), CurrencyInfo(code: "USD", minorUnits: 2)] : list
        if let first = currencies.first { send(.selectCurrency(first)) }
    }

    func send(_ e: OnboardingEvent) {
        guard let submission = state.reduce(e) else { return }
        Task {
            do {
                try await service.complete(submission)   // idempotent server-side
                send(.submitSucceeded)
            } catch {
                send(.submitFailed(ErrorText.code(for: error)))
            }
        }
    }
}
