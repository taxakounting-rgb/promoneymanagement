package com.promoney.app

import com.promoney.app.data.local.toEntity
import com.promoney.app.data.remote.AccountBalanceDto
import com.promoney.app.data.remote.AccountDto
import com.promoney.app.data.remote.AppJson
import com.promoney.app.data.remote.BillDto
import com.promoney.app.data.remote.BudgetCategoryDto
import com.promoney.app.data.remote.BudgetDto
import com.promoney.app.data.remote.CardStatementDto
import com.promoney.app.data.remote.CardSummaryDto
import com.promoney.app.data.remote.CashFlowDto
import com.promoney.app.data.remote.CategoryDto
import com.promoney.app.data.remote.CreditCardDto
import com.promoney.app.data.remote.CurrencyDto
import com.promoney.app.data.remote.DebtBalanceDto
import com.promoney.app.data.remote.DebtDto
import com.promoney.app.data.remote.DebtPaymentDto
import com.promoney.app.data.remote.DebtScheduleDto
import com.promoney.app.data.remote.DeviceDto
import com.promoney.app.data.remote.DocumentDto
import com.promoney.app.data.remote.EmergencyFundDto
import com.promoney.app.data.remote.ExportRequestDto
import com.promoney.app.data.remote.HouseholdDto
import com.promoney.app.data.remote.HouseholdMemberDto
import com.promoney.app.data.remote.InstallmentDto
import com.promoney.app.data.remote.InstallmentPlanDto
import com.promoney.app.data.remote.InvitationDto
import com.promoney.app.data.remote.NetWorthDto
import com.promoney.app.data.remote.NotificationDto
import com.promoney.app.data.remote.PriceHistoryDto
import com.promoney.app.data.remote.ProfileDto
import com.promoney.app.data.remote.RecurringRuleDto
import com.promoney.app.data.remote.SavingsContributionDto
import com.promoney.app.data.remote.SavingsGoalDto
import com.promoney.app.data.remote.SettingsDto
import com.promoney.app.data.remote.SharedExpenseDto
import com.promoney.app.data.remote.SubscriptionDto
import com.promoney.app.data.remote.TransactionDto
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * Every DTO decodes REAL rows dumped from the migrated database
 * (testing/fixtures/gen-row-fixtures.sh), with the app's AppJson, and money
 * stays exact (NUMERIC → BigDecimal without passing through Double).
 */
class RowContractTest {
    private fun text(name: String) = javaClass.classLoader!!.getResource("rows/$name.json")!!.readText()
    private fun <T> rows(name: String, s: KSerializer<T>): List<T> = AppJson.decodeFromString(ListSerializer(s), text(name))

    @Test fun everyTableAndViewDecodes() {
        val checks: List<Pair<String, KSerializer<*>>> = listOf(
            "profiles" to ProfileDto.serializer(), "user_settings" to SettingsDto.serializer(), "currencies" to CurrencyDto.serializer(),
            "accounts" to AccountDto.serializer(), "account_balances" to AccountBalanceDto.serializer(), "categories" to CategoryDto.serializer(),
            "transactions" to TransactionDto.serializer(), "budgets" to BudgetDto.serializer(), "budget_categories" to BudgetCategoryDto.serializer(),
            "credit_cards" to CreditCardDto.serializer(), "credit_card_summary" to CardSummaryDto.serializer(), "card_statements" to CardStatementDto.serializer(),
            "card_installment_plans" to InstallmentPlanDto.serializer(), "card_installments" to InstallmentDto.serializer(),
            "debts" to DebtDto.serializer(), "debt_balances" to DebtBalanceDto.serializer(), "debt_schedule" to DebtScheduleDto.serializer(),
            "debt_payments" to DebtPaymentDto.serializer(), "savings_goals" to SavingsGoalDto.serializer(), "savings_contributions" to SavingsContributionDto.serializer(),
            "emergency_funds" to EmergencyFundDto.serializer(), "recurring_rules" to RecurringRuleDto.serializer(), "bills" to BillDto.serializer(),
            "subscriptions" to SubscriptionDto.serializer(), "subscription_price_history" to PriceHistoryDto.serializer(),
            "households" to HouseholdDto.serializer(), "household_members" to HouseholdMemberDto.serializer(), "household_invitations" to InvitationDto.serializer(),
            "shared_expenses" to SharedExpenseDto.serializer(), "documents" to DocumentDto.serializer(), "notification_log" to NotificationDto.serializer(),
            "user_devices" to DeviceDto.serializer(), "user_data_exports" to ExportRequestDto.serializer(),
            "cash_flow_summary" to CashFlowDto.serializer(), "net_worth" to NetWorthDto.serializer(),
        )
        for ((name, s) in checks) {
            val list = rows(name, s)
            assertTrue("$name has fixture rows", list.isNotEmpty())
        }
    }

    @Test fun moneyIsExact() {
        val t = rows("transactions", TransactionDto.serializer()).first { it.id == "70000000-0000-0000-0000-000000000001" }
        assertEquals(BigDecimal("1250.5000"), t.amount)
        assertEquals("1250.5000", t.toEntity().amount)        // stored as text locally, never REAL
        val card = rows("credit_card_summary", CardSummaryDto.serializer()).single()
        assertEquals(0, card.outstanding.compareTo(BigDecimal("29000")))   // 10,000 opening + 24,000 purchase − 5,000 card payment
        assertEquals(0, card.availableCredit.compareTo(BigDecimal("171000")))
        val nw = rows("net_worth", NetWorthDto.serializer()).single()
        assertEquals(listOf("USD"), nw.missingRates)               // USD wallet: no rate yet → reported, not an error
    }

    @Test fun cardPaymentIsTransferNotExpense() {
        val txns = rows("transactions", TransactionDto.serializer())
        val legs = txns.filter { it.transferId == "71000000-0000-0000-0000-000000000001" }
        assertEquals(setOf("transfer_out", "transfer_in"), legs.map { it.kind }.toSet())
        assertEquals(1, txns.count { it.kind == "expense" && it.description == "Laptop" })   // purchase counted once
        val cf = rows("cash_flow_summary", CashFlowDto.serializer()).single { it.currencyCode == "PKR" }
        // Expenses = groceries 1,250.50 + laptop 24,000 + loan interest (1,200, recorded as an expense) — the 5,000 card payment is not an expense.
        assertTrue("card payment must not be an expense", cf.expenses < BigDecimal("30450.50"))
    }

    @Test fun syncFeedRowsDecodeIntoLocalCache() {
        val feed = AppJson.parseToJsonElement(text("sync_pull")).jsonObject
        val changes = feed["changes"]!!.jsonArray.map { it.jsonObject }
        assertTrue(changes.size > 50)
        changes.filter { it["table"]!!.jsonPrimitive.content == "transactions" }.forEach { AppJson.decodeFromJsonElement(TransactionDto.serializer(), it["row"]!!).toEntity() }
        changes.filter { it["table"]!!.jsonPrimitive.content == "accounts" }.forEach { AppJson.decodeFromJsonElement(AccountDto.serializer(), it["row"]!!).toEntity("0") }
        changes.filter { it["table"]!!.jsonPrimitive.content == "categories" }.forEach { AppJson.decodeFromJsonElement(CategoryDto.serializer(), it["row"]!!).toEntity() }
        val seqs = changes.map { it["seq"]!!.jsonPrimitive.content.toLong() }
        assertEquals("feed is in commit order", seqs.sorted(), seqs)
    }
}
