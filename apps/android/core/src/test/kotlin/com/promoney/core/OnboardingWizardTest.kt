package com.promoney.core

import com.promoney.core.money.CurrencyInfo
import com.promoney.core.onboarding.OnboardingAccountType
import com.promoney.core.onboarding.OnboardingEvent
import com.promoney.core.onboarding.OnboardingState
import com.promoney.core.onboarding.OnboardingStep
import com.promoney.core.onboarding.OnboardingWizard
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class OnboardingWizardTest {
    private fun run(vararg events: OnboardingEvent, from: OnboardingState = OnboardingState()) =
        events.fold(OnboardingWizard.Transition(from)) { t, e -> OnboardingWizard.reduce(t.state, e) }

    @Test
    fun `happy path submits exact values once`() {
        val t = run(
            OnboardingEvent.SelectCurrency(CurrencyInfo("USD", 2)),
            OnboardingEvent.Next,
            OnboardingEvent.SelectAccountType(OnboardingAccountType.BANK_CURRENT),
            OnboardingEvent.EditBalance("1,250.50"),
            OnboardingEvent.Next,
            OnboardingEvent.EditBudget("900"),
            OnboardingEvent.Finish,
        )
        val sub = t.submit ?: error("expected a submission")
        assertEquals("USD", sub.currencyCode)
        assertEquals("Bank account", sub.accountName)
        assertEquals(OnboardingAccountType.BANK_CURRENT, sub.accountType)
        assertEquals(BigDecimal("1250.50"), sub.openingBalance)
        assertEquals(BigDecimal("900"), sub.monthlyBudget)
        assertEquals(true, t.state.submitting)
        // Double tap while submitting does not submit again.
        assertNull(OnboardingWizard.reduce(t.state, OnboardingEvent.Finish).submit)
        assertEquals(OnboardingStep.DONE, OnboardingWizard.reduce(t.state, OnboardingEvent.SubmitSucceeded).state.step)
    }

    @Test
    fun `budget is skippable`() {
        val t = run(OnboardingEvent.Next, OnboardingEvent.Next, OnboardingEvent.EditBudget("abc"), OnboardingEvent.SkipBudget)
        assertNull(t.submit!!.monthlyBudget)
        assertEquals(BigDecimal.ZERO, t.submit!!.openingBalance)
        assertEquals("PKR", t.submit!!.currencyCode)
    }

    @Test
    fun `account step validates before moving on`() {
        val t = run(OnboardingEvent.Next, OnboardingEvent.EditBalance("10.555"), OnboardingEvent.Next)
        assertEquals(OnboardingStep.ACCOUNT, t.state.step)
        assertEquals("amount_precision_exceeded", t.state.errorCode)
        val blank = run(OnboardingEvent.Next, OnboardingEvent.EditAccountName("   "), OnboardingEvent.Next)
        assertEquals("invalid_account_name", blank.state.errorCode)
    }

    @Test
    fun `edited account name survives type change, default name follows otherwise`() {
        assertEquals("Wallet", run(OnboardingEvent.SelectAccountType(OnboardingAccountType.DIGITAL_WALLET)).state.accountName)
        val edited = run(OnboardingEvent.EditAccountName("JazzCash"), OnboardingEvent.SelectAccountType(OnboardingAccountType.DIGITAL_WALLET))
        assertEquals("JazzCash", edited.state.accountName)
    }

    @Test
    fun `invalid budget blocks finish, failure is recoverable`() {
        val bad = run(OnboardingEvent.Next, OnboardingEvent.Next, OnboardingEvent.EditBudget("0"), OnboardingEvent.Finish)
        assertNull(bad.submit)
        assertEquals("invalid_amount", bad.state.errorCode)
        val failed = run(OnboardingEvent.Next, OnboardingEvent.Next, OnboardingEvent.Finish, OnboardingEvent.SubmitFailed("generic"))
        assertEquals(OnboardingStep.BUDGET, failed.state.step)
        assertEquals("generic", failed.state.errorCode)
        assertNotNull(OnboardingWizard.reduce(failed.state, OnboardingEvent.Finish).submit)
    }

    @Test
    fun `back navigation`() {
        assertEquals(OnboardingStep.CURRENCY, run(OnboardingEvent.Next, OnboardingEvent.Back).state.step)
        assertEquals(OnboardingStep.CURRENCY, run(OnboardingEvent.Back).state.step)
    }
}
