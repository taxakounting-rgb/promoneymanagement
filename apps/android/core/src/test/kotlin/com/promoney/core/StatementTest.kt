package com.promoney.core

import com.promoney.core.finance.Statement
import com.promoney.core.finance.Statement.Line
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class StatementTest {
    private fun d(v: String) = BigDecimal(v)

    @Test
    fun `same-day rows are ordered by entry time, not by random id`() {
        val a = Line("zzz", "2026-12-05", "2026-12-05T09:00:00Z", d("-100"))
        val b = Line("aaa", "2026-12-05", "2026-12-05T18:30:00Z", d("-50"))
        val c = Line("mmm", "2026-12-04", "2026-12-04T23:59:00Z", d("500"))
        val old = Line("bbb", "2026-12-05", null, d("-1"))
        assertEquals(listOf("aaa", "zzz", "bbb", "mmm"), listOf(a, b, c, old).sortedWith(Statement.newestFirst).map { it.id })
    }

    @Test
    fun `balance after each row works back from today and skips pending rows`() {
        val lines = listOf(
            Line("t1", "2026-12-01", "2026-12-01T10:00:00Z", d("10000")),          // salary
            Line("t2", "2026-12-02", "2026-12-02T10:00:00Z", d("-1500.50")),       // groceries
            Line("t3", "2026-12-03", "2026-12-03T10:00:00Z", d("-200"), posted = false),
            Line("t4", "2026-12-03", "2026-12-03T11:00:00Z", d("-300")),
        )
        val b = Statement.balancesAfter(lines, d("8199.50"))
        assertEquals(d("8199.50"), b["t4"])
        assertEquals(d("8499.50"), b["t3"])   // pending: no effect
        assertEquals(d("8499.50"), b["t2"])
        assertEquals(d("10000.00"), b["t1"])
    }

    @Test
    fun `period summary gives opening, money in, money out and closing`() {
        val nov = Line("n1", "2026-11-30", "2026-11-30T10:00:00Z", d("-100"))
        val dec = listOf(Line("d1", "2026-12-01", "2026-12-01T10:00:00Z", d("1000")), Line("d2", "2026-12-02", "2026-12-02T10:00:00Z", d("-250")))
        val janNewer = Line("j1", "2027-01-02", "2027-01-02T10:00:00Z", d("-50"))
        val all = dec + nov + janNewer
        val s = Statement.summary(all, d("5000"), "2026-12-01", "2026-12-31")
        assertEquals(d("5050"), s.closing)      // today 5000, before January's −50
        assertEquals(d("1000"), s.moneyIn)
        assertEquals(d("250"), s.moneyOut)
        assertEquals(d("4300"), s.opening)
        assertEquals(Statement.balancesAfter(all, d("5000"))["n1"], s.opening)   // = balance after the last November row
        // A month with no rows still has the right balance.
        val feb = Statement.summary(all, d("5000"), "2027-02-01", "2027-02-28")
        assertEquals(d("5000"), feb.opening); assertEquals(d("5000"), feb.closing)
    }
}
