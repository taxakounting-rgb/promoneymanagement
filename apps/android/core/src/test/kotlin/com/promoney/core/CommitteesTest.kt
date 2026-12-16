package com.promoney.core

import com.promoney.core.finance.Committees
import com.promoney.core.finance.Committees.Frequency
import com.promoney.core.finance.Committees.RoundState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class CommitteesTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun `round dates follow the frequency and clamp month ends like the server`() {
        assertEquals(d("2026-01-15"), Committees.roundDate(d("2026-01-01"), Frequency.FORTNIGHTLY, 2))
        assertEquals(d("2026-01-22"), Committees.roundDate(d("2026-01-01"), Frequency.WEEKLY, 4))
        assertEquals(d("2026-02-28"), Committees.roundDate(d("2026-01-31"), Frequency.MONTHLY, 2))
        assertEquals(d("2026-03-31"), Committees.roundDate(d("2026-01-31"), Frequency.MONTHLY, 3))
    }

    @Test fun `summary marks paid, overdue, next and my turn`() {
        val s = Committees.summary(d("2026-09-01"), Frequency.MONTHLY, 10, BigDecimal("5000"), 4,
            setOf(1, 2), BigDecimal("10000"), null, today = d("2026-12-09"))
        assertEquals(BigDecimal("50000"), s.pot)
        assertEquals(listOf(RoundState.PAID, RoundState.PAID, RoundState.OVERDUE, RoundState.OVERDUE, RoundState.NEXT, RoundState.UPCOMING),
            s.rounds.take(6).map { it.state })
        assertEquals(2, s.overdueCount)
        assertEquals(3, s.nextToPay!!.no)
        assertEquals(d("2026-12-01"), s.myTurnDate)
        assertEquals(d("2027-06-01"), s.endDate)
        assertEquals(BigDecimal("40000"), s.leftToPay)
        assertTrue(s.rounds[3].myTurn)
        assertFalse(s.finished)
    }

    @Test fun `position is paid in minus pot received, finished when all paid and pot received`() {
        val early = Committees.summary(d("2026-01-01"), Frequency.MONTHLY, 5, BigDecimal("1000"), 1,
            setOf(1), BigDecimal("1000"), BigDecimal("5000"), today = d("2026-01-02"))
        assertEquals(BigDecimal("-4000"), early.position)
        val done = Committees.summary(d("2026-01-01"), Frequency.WEEKLY, 3, BigDecimal("1000"), 3,
            setOf(1, 2, 3), BigDecimal("3000"), BigDecimal("3000"), today = d("2026-03-01"))
        assertNull(done.nextToPay)
        assertEquals(0, BigDecimal.ZERO.compareTo(done.position))
        assertTrue(done.finished)
    }
}
