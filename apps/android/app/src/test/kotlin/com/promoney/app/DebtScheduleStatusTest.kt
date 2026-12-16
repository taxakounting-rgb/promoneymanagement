package com.promoney.app

import com.promoney.app.ui.plan.DebtScheduleStatus
import com.promoney.app.ui.plan.DebtScheduleStatus.DUE
import com.promoney.app.ui.plan.DebtScheduleStatus.OVERDUE
import com.promoney.app.ui.plan.DebtScheduleStatus.PAID
import com.promoney.app.ui.plan.DebtScheduleStatus.PARTLY_PAID
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class DebtScheduleStatusTest {
    private val today = LocalDate.parse("2026-12-10")
    private val rows = listOf(
        BigDecimal("1000") to LocalDate.parse("2026-11-01"),
        BigDecimal("1000") to LocalDate.parse("2026-12-01"),
        BigDecimal("1000") to LocalDate.parse("2027-01-01"),
        BigDecimal("1000") to LocalDate.parse("2027-02-01"),
    )

    @Test fun nothingPaid() = assertEquals(listOf(OVERDUE, OVERDUE, DUE, DUE), DebtScheduleStatus.of(rows, BigDecimal.ZERO, today))

    @Test fun paymentsCoverInstallmentsInOrder() =
        assertEquals(listOf(PAID, PAID, PARTLY_PAID, DUE), DebtScheduleStatus.of(rows, BigDecimal("2500"), today))

    @Test fun partlyPaidPastInstallmentIsOverdue() =
        assertEquals(listOf(PAID, OVERDUE, DUE, DUE), DebtScheduleStatus.of(rows, BigDecimal("1500"), today))

    @Test fun overpaymentMarksEverythingPaid() =
        assertEquals(listOf(PAID, PAID, PAID, PAID), DebtScheduleStatus.of(rows, BigDecimal("9000"), today))
}
