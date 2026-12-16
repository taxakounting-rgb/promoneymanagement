package com.promoney.core.finance

import com.promoney.core.time.IsoDates
import java.time.LocalDate

/**
 * Occurrence dates for recurring rules (daily … annual, custom every N units).
 * Month-based rules are always computed from the anchor so the 31st stays the
 * 31st (or the month's last day) instead of drifting.
 */
object Recurrence {
    enum class Frequency(val apiValue: String) {
        DAILY("daily"), WEEKLY("weekly"), BIWEEKLY("biweekly"), MONTHLY("monthly"),
        QUARTERLY("quarterly"), ANNUAL("annual"), CUSTOM("custom");
        companion object { fun of(v: String) = entries.first { it.apiValue == v } }
    }
    enum class Unit(val apiValue: String) { DAY("day"), WEEK("week"), MONTH("month"), YEAR("year") }

    data class Rule(
        val frequency: Frequency,
        val start: LocalDate,
        val end: LocalDate? = null,
        val intervalCount: Int = 1,
        val intervalUnit: Unit? = null,
        val maxOccurrences: Int? = null,
    )

    /** The k-th occurrence (k = 0 is the start date). */
    fun nth(rule: Rule, k: Int): LocalDate {
        val n = maxOf(1, rule.intervalCount)
        return when (rule.frequency) {
            Frequency.DAILY -> rule.start.plusDays(k.toLong())
            Frequency.WEEKLY -> rule.start.plusWeeks(k.toLong())
            Frequency.BIWEEKLY -> rule.start.plusWeeks(2L * k)
            Frequency.MONTHLY -> IsoDates.addMonthsClamped(rule.start, k)
            Frequency.QUARTERLY -> IsoDates.addMonthsClamped(rule.start, 3 * k)
            Frequency.ANNUAL -> IsoDates.addMonthsClamped(rule.start, 12 * k)
            Frequency.CUSTOM -> when (rule.intervalUnit ?: Unit.MONTH) {
                Unit.DAY -> rule.start.plusDays((n * k).toLong())
                Unit.WEEK -> rule.start.plusWeeks((n * k).toLong())
                Unit.MONTH -> IsoDates.addMonthsClamped(rule.start, n * k)
                Unit.YEAR -> IsoDates.addMonthsClamped(rule.start, 12 * n * k)
            }
        }
    }

    /** Occurrences within [from, to] (inclusive), honouring end date and max count. */
    fun between(rule: Rule, from: LocalDate, to: LocalDate, limit: Int = 1000): List<LocalDate> {
        val out = mutableListOf<LocalDate>()
        var k = 0
        while (k < 100_000 && out.size < limit) {
            if (rule.maxOccurrences != null && k >= rule.maxOccurrences) break
            val d = nth(rule, k)
            if (d > to || (rule.end != null && d > rule.end)) break
            if (d >= from) out += d
            k++
        }
        return out
    }

    /** First occurrence on or after [onOrAfter], or null when the rule has ended. */
    fun next(rule: Rule, onOrAfter: LocalDate): LocalDate? =
        between(rule, onOrAfter, onOrAfter.plusYears(50), limit = 1).firstOrNull()
}
