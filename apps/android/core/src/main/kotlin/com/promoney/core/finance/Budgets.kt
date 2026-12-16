package com.promoney.core.finance

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Budget maths — calc-spec §5. Remaining = limit − Σ eligible net expenses in the period. */
object Budgets {
    enum class Period { WEEKLY, MONTHLY, ANNUAL, CUSTOM }
    enum class Level { OK, HALF, WARNING, EXCEEDED }

    data class Status(val limit: BigDecimal, val spent: BigDecimal, val remaining: BigDecimal, val percentUsed: BigDecimal, val level: Level)

    fun status(limit: BigDecimal, spent: BigDecimal, thresholds: List<Int> = listOf(50, 80, 100)): Status {
        val pct = if (limit.signum() > 0) spent.multiply(BigDecimal(100)).divide(limit, 1, RoundingMode.HALF_EVEN) else BigDecimal.ZERO
        val t = thresholds.sorted()
        val level = when {
            t.size >= 3 && pct >= BigDecimal(t[2]) -> Level.EXCEEDED
            t.size >= 2 && pct >= BigDecimal(t[1]) -> Level.WARNING
            t.isNotEmpty() && pct >= BigDecimal(t[0]) -> Level.HALF
            else -> Level.OK
        }
        return Status(limit, spent, limit - spent, pct, level)
    }

    /** The period containing [today] for a budget anchored at [start] (weeks start Monday, ISO). */
    fun currentPeriod(period: Period, start: LocalDate, today: LocalDate, end: LocalDate? = null): Pair<LocalDate, LocalDate> = when (period) {
        Period.WEEKLY -> {
            val s = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); s to s.plusDays(6)
        }
        Period.MONTHLY -> today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())
        Period.ANNUAL -> today.withDayOfYear(1) to today.withDayOfYear(today.lengthOfYear())
        Period.CUSTOM -> start to (end ?: start)
    }

    /** A date inside the period [steps] periods away from [ref] (negative = earlier). Custom budgets have one period. */
    fun shift(period: Period, ref: LocalDate, steps: Long): LocalDate = when (period) {
        Period.WEEKLY -> ref.plusWeeks(steps)
        Period.MONTHLY -> ref.plusMonths(steps)
        Period.ANNUAL -> ref.plusYears(steps)
        Period.CUSTOM -> ref
    }

    /** Unspent amount carried into the next period: never negative (overspending is not carried). */
    fun carryOver(previous: Status?): BigDecimal = previous?.remaining?.takeIf { it.signum() > 0 } ?: BigDecimal.ZERO

    /** Days left in the period counting [today]; 0 once the period is over, the full length before it starts. */
    fun daysLeft(period: Pair<LocalDate, LocalDate>, today: LocalDate): Long = when {
        today.isAfter(period.second) -> 0
        today.isBefore(period.first) -> period.first.until(period.second, java.time.temporal.ChronoUnit.DAYS) + 1
        else -> today.until(period.second, java.time.temporal.ChronoUnit.DAYS) + 1
    }

    /** How much can be spent per day for the rest of the period without going over (0 when nothing is left). */
    fun perDay(remaining: BigDecimal, daysLeft: Long, scale: Int = 2): BigDecimal =
        if (daysLeft <= 0 || remaining.signum() <= 0) BigDecimal.ZERO.setScale(scale)
        else remaining.divide(BigDecimal(daysLeft), scale, RoundingMode.DOWN)

    /** Thresholds newly crossed between two spend levels (for 50/80/100 % alerts). */
    fun crossedThresholds(limit: BigDecimal, before: BigDecimal, after: BigDecimal, thresholds: List<Int> = listOf(50, 80, 100)): List<Int> {
        if (limit.signum() <= 0) return emptyList()
        fun pct(x: BigDecimal) = x.multiply(BigDecimal(100)).divide(limit, 4, RoundingMode.HALF_EVEN)
        return thresholds.filter { pct(before) < BigDecimal(it) && pct(after) >= BigDecimal(it) }
    }
}
