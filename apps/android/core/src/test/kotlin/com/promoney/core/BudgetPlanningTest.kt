package com.promoney.core

import com.promoney.core.finance.Budgets
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class BudgetPlanningTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun `periods shift by whole periods and custom budgets stay put`() {
        assertEquals(d("2026-11-15"), Budgets.shift(Budgets.Period.MONTHLY, d("2026-12-15"), -1))
        assertEquals(d("2026-12-22"), Budgets.shift(Budgets.Period.WEEKLY, d("2026-12-15"), 1))
        assertEquals(d("2026-12-15"), Budgets.shift(Budgets.Period.CUSTOM, d("2026-12-15"), 3))
    }

    @Test fun `only unspent money rolls over`() {
        assertEquals(BigDecimal("400.00"), Budgets.carryOver(Budgets.status(BigDecimal("1000.00"), BigDecimal("600.00"))))
        assertEquals(BigDecimal.ZERO, Budgets.carryOver(Budgets.status(BigDecimal("1000.00"), BigDecimal("1200.00"))))
        assertEquals(BigDecimal.ZERO, Budgets.carryOver(null))
    }

    @Test fun `daily allowance counts today and never goes negative`() {
        val dec = d("2026-12-01") to d("2026-12-31")
        assertEquals(27, Budgets.daysLeft(dec, d("2026-12-05")))
        assertEquals(0, Budgets.daysLeft(dec, d("2027-01-02")))
        assertEquals(31, Budgets.daysLeft(dec, d("2026-11-20")))
        assertEquals(BigDecimal("100.00"), Budgets.perDay(BigDecimal("2700.00"), 27))
        assertEquals(BigDecimal("33.33"), Budgets.perDay(BigDecimal("100.00"), 3))
        assertEquals(BigDecimal("0.00"), Budgets.perDay(BigDecimal("-5.00"), 3))
    }
}
