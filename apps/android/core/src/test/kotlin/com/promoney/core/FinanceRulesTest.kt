package com.promoney.core

import com.promoney.core.finance.Budgets
import com.promoney.core.finance.Debts
import com.promoney.core.finance.PayoffPlanner
import com.promoney.core.finance.Recurrence
import com.promoney.core.money.MoneyFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class FinanceRulesTest {
    private fun d(s: String) = BigDecimal(s)

    @Test
    fun `loan repayment allocates interest first, then principal`() {
        val out = Debts.Outstanding(principal = d("100000"), interest = d("3287.67"), charges = d("0"))
        val a = Debts.allocate(d("10000"), out)
        assertEquals(d("3287.67"), a.interest)
        assertEquals(d("6712.33"), a.principal)       // same figures as pgTAP 040
        assertThrows(IllegalArgumentException::class.java) { Debts.allocate(d("200000"), out) }
    }

    @Test
    fun `simple interest actual 365 with a mid-term principal payment`() {
        val start = LocalDate.of(2026, 1, 1)
        // 100,000 at 12% for 31 days, then 50,000 for 28 days: (100000·12·31 + 50000·12·28)/36500 = 1479.45
        val i = Debts.simpleInterestAccrued(d("100000"), d("12"), start, LocalDate.of(2026, 3, 1),
            listOf(Debts.Payment(LocalDate.of(2026, 2, 1), d("50000"))), 2)
        assertEquals(d("1479.45"), i)
    }

    @Test
    fun `avalanche pays less interest than snowball`() {
        val debts = listOf(
            PayoffPlanner.Debt("a", "Card", d("50000"), d("36"), d("2500")),
            PayoffPlanner.Debt("b", "Friend", d("10000"), d("0"), d("1000")),
            PayoffPlanner.Debt("c", "Bank", d("200000"), d("18"), d("6000")),
        )
        val snow = PayoffPlanner.plan(debts, d("20000"), PayoffPlanner.Strategy.SNOWBALL)
        val aval = PayoffPlanner.plan(debts, d("20000"), PayoffPlanner.Strategy.AVALANCHE)
        assertEquals(listOf("b", "a", "c"), snow.order)
        assertEquals(listOf("a", "c", "b"), aval.order)
        assertTrue(aval.totalInterest <= snow.totalInterest)
        assertTrue((aval.months ?: 999) <= 20)
        assertNull(PayoffPlanner.plan(debts, d("5000"), PayoffPlanner.Strategy.AVALANCHE).months, "budget below minimums")
    }

    @Test
    fun `budget thresholds 50 80 100`() {
        assertEquals(Budgets.Level.OK, Budgets.status(d("1000"), d("499")).level)
        assertEquals(Budgets.Level.HALF, Budgets.status(d("1000"), d("500")).level)
        assertEquals(Budgets.Level.WARNING, Budgets.status(d("1000"), d("800")).level)
        assertEquals(Budgets.Level.EXCEEDED, Budgets.status(d("1000"), d("1000.01")).level)
        assertEquals(d("-0.01"), Budgets.status(d("1000"), d("1000.01")).remaining)
        assertEquals(listOf(80, 100), Budgets.crossedThresholds(d("1000"), d("700"), d("1200")))
    }

    @Test
    fun `monthly recurrence on the 31st clamps without drift`() {
        val r = Recurrence.Rule(Recurrence.Frequency.MONTHLY, LocalDate.of(2026, 1, 31))
        assertEquals(listOf("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30"),
            Recurrence.between(r, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 4, 30)).map { it.toString() })
        val custom = Recurrence.Rule(Recurrence.Frequency.CUSTOM, LocalDate.of(2026, 1, 1), intervalCount = 10, intervalUnit = Recurrence.Unit.DAY, maxOccurrences = 3)
        assertEquals(listOf("2026-01-01", "2026-01-11", "2026-01-21"), Recurrence.between(custom, LocalDate.of(2025, 1, 1), LocalDate.of(2027, 1, 1)).map { it.toString() })
        assertEquals(LocalDate.of(2026, 1, 15), Recurrence.next(Recurrence.Rule(Recurrence.Frequency.BIWEEKLY, LocalDate.of(2026, 1, 1)), LocalDate.of(2026, 1, 2)))
        assertNull(Recurrence.next(Recurrence.Rule(Recurrence.Frequency.WEEKLY, LocalDate.of(2026, 1, 1), end = LocalDate.of(2026, 1, 10)), LocalDate.of(2026, 2, 1)))
    }

    @Test
    fun `money display`() {
        assertEquals("PKR 1,250,000", MoneyFormat.format(d("1250000.00"), "PKR"))
        assertEquals("PKR 1,250.50", MoneyFormat.format(d("1250.50"), "PKR"), "paisa shown when present (D-01)")
        assertEquals("PKR 12,50,000", MoneyFormat.format(d("1250000"), "PKR", lakh = true))
        assertEquals("USD 0.10", MoneyFormat.format(d("0.1"), "USD"))
        assertEquals("−KWD 1.234", MoneyFormat.format(d("-1.2345"), "KWD", minorUnits = 3), "half-even: 1.2345 → 1.234")
    }
}
