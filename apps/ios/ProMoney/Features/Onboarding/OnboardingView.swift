import ProMoneyCore
import SwiftUI

/// 4-step wizard: currency → first account → monthly budget (skippable) → done.
struct OnboardingView: View {
    @Environment(SessionStore.self) private var session
    @State private var vm = OnboardingViewModel()

    private var s: OnboardingState { vm.state }

    var body: some View {
        FormCard {
            Text("Step \(s.step.rawValue) of \(s.totalSteps)").font(.subheadline).foregroundStyle(Theme.muted)
            StepBar(current: s.step.rawValue, total: s.totalSteps)
            switch s.step {
            case .currency: currencyStep
            case .account: accountStep
            case .budget: budgetStep
            case .done: doneStep
            }
        }
        .animation(.default, value: s.step)
        .task { await vm.load() }
    }

    // MARK: Step 1
    @ViewBuilder private var currencyStep: some View {
        Text(vm.firstName.map { "Welcome, \($0)" } ?? "Set up ProMoney").font(.title.bold()).accessibilityAddTraits(.isHeader)
        Text("Choose your main currency").font(.headline)
        Text("Totals on your dashboard are shown in this currency. You can add accounts in other currencies later.")
            .foregroundStyle(Theme.textSecondary)
        Picker("Currency", selection: Binding(get: { s.currency }, set: { vm.send(.selectCurrency($0)) })) {
            ForEach(vm.currencies) { Text($0.code).tag($0) }
        }
        .pickerStyle(.menu)
        .frame(maxWidth: .infinity, alignment: .leading)
        .fieldStyle()
        PrimaryButton(title: "Continue", loading: vm.currencies.isEmpty) { vm.send(.next) }
    }

    // MARK: Step 2
    @ViewBuilder private var accountStep: some View {
        Text("Add your first account").font(.title.bold()).accessibilityAddTraits(.isHeader)
        Text("Start with the cash in your wallet or one bank account. Enter what it holds today.")
            .foregroundStyle(Theme.textSecondary)
        Text("Account type").font(.subheadline).foregroundStyle(Theme.textSecondary)
        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
            ForEach(OnboardingAccountType.allCases) { type in
                Button { vm.send(.selectAccountType(type)) } label: {
                    Text(label(type)).frame(maxWidth: .infinity, minHeight: 48)
                }
                .buttonStyle(.bordered)
                .tint(s.accountType == type ? Theme.brand : Theme.border)
                .accessibilityAddTraits(s.accountType == type ? .isSelected : [])
            }
        }
        labeled("Account name") {
            TextField("", text: Binding(get: { s.accountName }, set: { vm.send(.editAccountName($0)) }))
        }
        labeled("Current balance (\(s.currency.code))") {
            TextField("0", text: Binding(get: { s.balanceText }, set: { vm.send(.editBalance($0)) }))
                .keyboardType(.decimalPad).font(Theme.amountFont())
        }
        ErrorLine(code: s.errorCode)
        HStack(spacing: 12) {
            Button("Back") { vm.send(.back) }.buttonStyle(.bordered).frame(minHeight: 48)
            PrimaryButton(title: "Continue") { vm.send(.next) }
        }
    }

    // MARK: Step 3
    @ViewBuilder private var budgetStep: some View {
        Text("Set a monthly budget").font(.title.bold()).accessibilityAddTraits(.isHeader)
        Text("Optional. How much do you want to spend in a month? You can split it by category later.")
            .foregroundStyle(Theme.textSecondary)
        labeled("Monthly budget (\(s.currency.code))") {
            TextField("0", text: Binding(get: { s.budgetText }, set: { vm.send(.editBudget($0)) }))
                .keyboardType(.decimalPad).font(Theme.amountFont())
        }
        ErrorLine(code: s.errorCode)
        HStack(spacing: 12) {
            Button("Back") { vm.send(.back) }.buttonStyle(.bordered).disabled(s.submitting)
            Button("Skip") { vm.send(.skipBudget) }.buttonStyle(.bordered).disabled(s.submitting)
            PrimaryButton(title: "Finish setup", loading: s.submitting) { vm.send(.finish) }
        }
    }

    // MARK: Step 4
    @ViewBuilder private var doneStep: some View {
        Text("You’re all set").font(.title.bold()).accessibilityAddTraits(.isHeader)
        Text("Your dashboard is ready. Add your first income or expense whenever you like.").foregroundStyle(Theme.textSecondary)
        if let sub = s.submitted {
            LabeledContent("Main currency", value: sub.currencyCode)
            LabeledContent("First account") {
                Text("\(sub.accountName) · \(sub.openingBalance) \(sub.currencyCode)").font(Theme.amountFont(.callout))
            }
            LabeledContent("Monthly budget") {
                Text(sub.monthlyBudget.map { "\($0) \(sub.currencyCode)" } ?? "Not set").font(Theme.amountFont(.callout))
            }
        }
        PrimaryButton(title: "Go to dashboard") { session.onboardingFinished() }
    }

    private func label(_ t: OnboardingAccountType) -> String {
        switch t {
        case .cash: "Cash"
        case .bankCurrent: "Bank – current"
        case .bankSavings: "Bank – savings"
        case .digitalWallet: "Digital wallet"
        }
    }
}

private struct StepBar: View {
    let current: Int
    let total: Int
    var body: some View {
        HStack(spacing: 8) {
            ForEach(1...total, id: \.self) { i in
                Capsule().fill(i <= current ? Theme.brand : Theme.surface2).frame(height: 6)
            }
        }
        .accessibilityElement()
        .accessibilityLabel("Step \(current) of \(total)")
    }
}
