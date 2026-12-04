package com.promoney.core.ui

import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Buckets for the Statistics chart. Income = `income` rows; expenses = `expense` minus `refund`
 * (transfers, card payments and adjustments are never income or spending). Amounts stay exact;
 * only the chart converts to Float for drawing.
 */
object StatsSeries {
    enum class Period(val label: String) { WEEK("Weekly"), MONTH("Monthly"), YEAR("Yearly") }

    data class Entry(val date: LocalDate, val kind: String, val amount: BigDecimal)
    data class Series(val labels: List<String>, val income: List<BigDecimal>, val expenses: List<BigDecimal>, val from: LocalDate, val to: LocalDate) {
        val totalIncome: BigDecimal get() = income.fold(BigDecimal.ZERO, BigDecimal::add)
        val totalExpenses: BigDecimal get() = expenses.fold(BigDecimal.ZERO, BigDecimal::add)
        val net: BigDecimal get() = totalIncome - totalExpenses
    }

    fun range(period: Period, today: LocalDate): Pair<LocalDate, LocalDate> = when (period) {
        Period.WEEK -> today.minusDays(6) to today
        Period.MONTH -> today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())
        Period.YEAR -> today.withDayOfYear(1) to today.withDayOfYear(today.lengthOfYear())
    }

    fun build(period: Period, today: LocalDate, entries: List<Entry>): Series {
        val (from, to) = range(period, today)
        val labels: List<String>
        val index: (LocalDate) -> Int
        when (period) {
            Period.WEEK -> {
                labels = (0..6).map { from.plusDays(it.toLong()).dayOfWeek.short() }
                index = { (it.toEpochDay() - from.toEpochDay()).toInt() }
            }
            Period.MONTH -> {
                val weeks = (today.lengthOfMonth() + 6) / 7
                labels = (1..weeks).map { "W$it" }
                index = { (it.dayOfMonth - 1) / 7 }
            }
            Period.YEAR -> {
                labels = (1..12).map { java.time.Month.of(it).getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
                index = { it.monthValue - 1 }
            }
        }
        val inc = MutableList(labels.size) { BigDecimal.ZERO }
        val exp = MutableList(labels.size) { BigDecimal.ZERO }
        entries.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.forEach { e ->
            val i = index(e.date)
            when (e.kind) {
                "income" -> inc[i] = inc[i] + e.amount
                "expense" -> exp[i] = exp[i] + e.amount
                "refund" -> exp[i] = exp[i] - e.amount
            }
        }
        return Series(labels, inc, exp, from, to)
    }

    private fun DayOfWeek.short() = getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
}
