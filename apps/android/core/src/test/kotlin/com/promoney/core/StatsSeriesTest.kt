package com.promoney.core

import com.promoney.core.ui.StatsSeries
import com.promoney.core.ui.StatsSeries.Entry
import com.promoney.core.ui.StatsSeries.Period
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class StatsSeriesTest {
    private val today = LocalDate.of(2026, 12, 5)
    private fun e(d: String, kind: String, a: String) = Entry(LocalDate.parse(d), kind, BigDecimal(a))
    private val data = listOf(
        e("2026-12-05", "income", "5000.00"), e("2026-12-05", "expense", "1100.00"), e("2026-12-05", "expense", "3000.00"),
        e("2026-12-04", "income", "7000.00"), e("2026-12-03", "expense", "2080.00"), e("2026-12-03", "refund", "80.00"),
        e("2026-12-02", "transfer_out", "999.00"), e("2026-11-28", "expense", "500.00"), e("2025-12-31", "income", "1.00"),
    )

    @Test fun `weekly buckets are the last 7 days and ignore transfers`() {
        val s = StatsSeries.build(Period.WEEK, today, data)
        assertEquals(listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"), s.labels)   // 29 Nov .. 5 Dec 2026
        assertEquals(BigDecimal("12000.00"), s.totalIncome)
        assertEquals(BigDecimal("6100.00"), s.totalExpenses)   // 1100 + 3000 + 2080 − 80 refund; 28 Nov is outside
        assertEquals(BigDecimal("5900.00"), s.net)
        assertEquals(BigDecimal("4100.00"), s.expenses.last())
    }

    @Test fun `monthly buckets are weeks of the month, yearly buckets are months`() {
        val m = StatsSeries.build(Period.MONTH, today, data)
        assertEquals(listOf("W1", "W2", "W3", "W4", "W5"), m.labels)
        assertEquals(BigDecimal("6100.00"), m.expenses[0])
        val y = StatsSeries.build(Period.YEAR, today, data)
        assertEquals(12, y.labels.size)
        assertEquals(BigDecimal("500.00"), y.expenses[10])
        assertEquals(BigDecimal("12000.00"), y.totalIncome)   // 2025 row excluded
    }

    @Test fun `each bucket knows its dates so a tapped point can list its transactions`() {
        val w = StatsSeries.build(Period.WEEK, today, data)
        assertEquals(today to today, w.ranges.last())
        assertEquals(today.minusDays(6) to today.minusDays(6), w.ranges.first())
        val m = StatsSeries.build(Period.MONTH, today, data)
        assertEquals(today.withDayOfMonth(1) to today.withDayOfMonth(7), m.ranges.first())
        assertEquals(today.withDayOfMonth(today.lengthOfMonth()), m.ranges.last().second)
        val y = StatsSeries.build(Period.YEAR, today, data)
        assertEquals(today.withDayOfYear(1).withMonth(2).withDayOfMonth(1) to today.withMonth(2).withDayOfMonth(today.withMonth(2).lengthOfMonth()), y.ranges[1])
    }

    @Test fun `compact amounts for stat chips`() {
        val f = com.promoney.core.money.MoneyFormat::compact
        assertEquals("15.5K", f(BigDecimal("15500")))
        assertEquals("6.18K", f(BigDecimal("6180")))
        assertEquals("1.25M", f(BigDecimal("1250000")))
        assertEquals("950", f(BigDecimal("950.40")))
        assertEquals("−2K", f(BigDecimal("-2000")))
    }
}
