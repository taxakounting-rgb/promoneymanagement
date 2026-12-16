package com.promoney.core.time

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Calendar-date helpers (no time zones: booking dates are already local — calc-spec §8). */
object IsoDates {
    /** anchor + n months, clamped to month end; always computed from the anchor (no drift). */
    fun addMonthsClamped(anchor: LocalDate, months: Int): LocalDate {
        val ym = YearMonth.from(anchor).plusMonths(months.toLong())
        return ym.atDay(minOf(anchor.dayOfMonth, ym.lengthOfMonth()))
    }

    fun daysBetween(a: LocalDate, b: LocalDate): Long = ChronoUnit.DAYS.between(a, b)

    fun monthStart(d: LocalDate): LocalDate = d.withDayOfMonth(1)
    fun monthEnd(d: LocalDate): LocalDate = YearMonth.from(d).atEndOfMonth()
}
