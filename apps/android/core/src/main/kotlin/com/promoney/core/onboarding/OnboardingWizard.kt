package com.promoney.core.onboarding

import com.promoney.core.money.AmountParser
import com.promoney.core.money.CurrencyInfo
import java.math.BigDecimal

/** Asset account types the wizard may create (cards and loans have their own flows). */
enum class OnboardingAccountType(val apiValue: String, val defaultName: String) {
    CASH("cash", "Cash"),
    BANK_CURRENT("bank_current", "Bank account"),
    BANK_SAVINGS("bank_savings", "Savings account"),
    DIGITAL_WALLET("digital_wallet", "Wallet"),
}

enum class OnboardingStep(val number: Int) { CURRENCY(1), ACCOUNT(2), BUDGET(3), DONE(4) }

/** What public.complete_onboarding receives. Amounts are exact decimals. */
data class OnboardingSubmission(
    val currencyCode: String,
    val accountName: String,
    val accountType: OnboardingAccountType,
    val openingBalance: BigDecimal,
    val monthlyBudget: BigDecimal?,
)

data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.CURRENCY,
    val currency: CurrencyInfo = CurrencyInfo("PKR", 2),
    val accountType: OnboardingAccountType = OnboardingAccountType.CASH,
    val accountName: String = OnboardingAccountType.CASH.defaultName,
    val accountNameEdited: Boolean = false,
    val balanceText: String = "",
    val budgetText: String = "",
    val errorCode: String? = null,
    val submitting: Boolean = false,
    val submitted: OnboardingSubmission? = null,
) {
    val totalSteps: Int get() = OnboardingStep.entries.size
}

sealed interface OnboardingEvent {
    data class SelectCurrency(val currency: CurrencyInfo) : OnboardingEvent
    data class SelectAccountType(val type: OnboardingAccountType) : OnboardingEvent
    data class EditAccountName(val name: String) : OnboardingEvent
    data class EditBalance(val text: String) : OnboardingEvent
    data class EditBudget(val text: String) : OnboardingEvent
    data object Next : OnboardingEvent
    data object Back : OnboardingEvent
    data object SkipBudget : OnboardingEvent
    data object Finish : OnboardingEvent
    data object SubmitSucceeded : OnboardingEvent
    data class SubmitFailed(val errorCode: String) : OnboardingEvent
}

/**
 * Pure state machine for the 4-step wizard (1 currency → 2 first account →
 * 3 optional monthly budget → 4 done). The ViewModel performs the side effect
 * when [Transition.submit] is non-null; nothing here touches the network.
 */
object OnboardingWizard {
    data class Transition(val state: OnboardingState, val submit: OnboardingSubmission? = null)

    fun reduce(s: OnboardingState, e: OnboardingEvent): Transition = when (e) {
        is OnboardingEvent.SelectCurrency -> Transition(s.copy(currency = e.currency, errorCode = null))
        is OnboardingEvent.SelectAccountType -> Transition(
            s.copy(
                accountType = e.type,
                accountName = if (s.accountNameEdited) s.accountName else e.type.defaultName,
                errorCode = null,
            ),
        )
        is OnboardingEvent.EditAccountName -> Transition(s.copy(accountName = e.name, accountNameEdited = true, errorCode = null))
        is OnboardingEvent.EditBalance -> Transition(s.copy(balanceText = e.text, errorCode = null))
        is OnboardingEvent.EditBudget -> Transition(s.copy(budgetText = e.text, errorCode = null))
        OnboardingEvent.Back -> Transition(
            when (s.step) {
                OnboardingStep.ACCOUNT -> s.copy(step = OnboardingStep.CURRENCY, errorCode = null)
                OnboardingStep.BUDGET -> s.copy(step = OnboardingStep.ACCOUNT, errorCode = null)
                else -> s
            },
        )
        OnboardingEvent.Next -> next(s)
        OnboardingEvent.SkipBudget -> if (s.step == OnboardingStep.BUDGET && !s.submitting) submit(s, null) else Transition(s)
        OnboardingEvent.Finish -> finish(s)
        OnboardingEvent.SubmitSucceeded -> Transition(s.copy(step = OnboardingStep.DONE, submitting = false))
        is OnboardingEvent.SubmitFailed -> Transition(s.copy(submitting = false, submitted = null, errorCode = e.errorCode))
    }

    private fun next(s: OnboardingState): Transition = when (s.step) {
        OnboardingStep.CURRENCY -> Transition(s.copy(step = OnboardingStep.ACCOUNT, errorCode = null))
        OnboardingStep.ACCOUNT -> {
            val error = accountError(s)
            if (error != null) Transition(s.copy(errorCode = error)) else Transition(s.copy(step = OnboardingStep.BUDGET, errorCode = null))
        }
        OnboardingStep.BUDGET -> finish(s)
        OnboardingStep.DONE -> Transition(s)
    }

    private fun finish(s: OnboardingState): Transition {
        if (s.step != OnboardingStep.BUDGET || s.submitting) return Transition(s)
        if (s.budgetText.isBlank()) return submit(s, null)
        return when (val r = AmountParser.parse(s.budgetText, s.currency.minorUnits)) {
            is AmountParser.Result.Ok -> submit(s, r.value)
            is AmountParser.Result.Error -> Transition(s.copy(errorCode = r.code.code))
        }
    }

    private fun submit(s: OnboardingState, budget: BigDecimal?): Transition {
        val balance = (AmountParser.parseOrZero(s.balanceText, s.currency.minorUnits) as? AmountParser.Result.Ok)?.value
            ?: return Transition(s.copy(step = OnboardingStep.ACCOUNT, errorCode = accountError(s)))
        val submission = OnboardingSubmission(
            currencyCode = s.currency.code,
            accountName = normalizedName(s.accountName),
            accountType = s.accountType,
            openingBalance = balance,
            monthlyBudget = budget,
        )
        return Transition(s.copy(submitting = true, errorCode = null, submitted = submission), submission)
    }

    private fun accountError(s: OnboardingState): String? {
        val name = normalizedName(s.accountName)
        if (name.isEmpty() || name.length > 80) return "invalid_account_name"
        return when (val r = AmountParser.parseOrZero(s.balanceText, s.currency.minorUnits)) {
            is AmountParser.Result.Ok -> null
            is AmountParser.Result.Error -> r.code.code
        }
    }

    private fun normalizedName(n: String) = n.trim().replace(Regex("\\s+"), " ")
}
