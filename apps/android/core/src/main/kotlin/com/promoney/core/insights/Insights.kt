package com.promoney.core.insights

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * Rules/statistics insights computed on the device from the user's own data
 * (no data leaves the app). Everything here is labelled "Insight" or
 * "Estimate" in the UI and is never shown as an actual balance.
 */
object Insights {
    enum class Label { INSIGHT, ESTIMATE }
    enum class Severity { INFO, WARNING, CRITICAL }
    data class Insight(val type: String, val label: Label, val severity: Severity, val title: String, val body: String)

    /** monthly[category] = net spend per month, oldest → newest; the last element is the current month. */
    fun unusualSpending(monthly: Map<String, List<BigDecimal>>, currency: String): List<Insight> = monthly.mapNotNull { (cat, series) ->
        if (series.size < 4) return@mapNotNull null
        val current = series.last()
        val prev = series.dropLast(1).takeLast(3)
        val avg = prev.fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(3), 2, RoundingMode.HALF_EVEN)
        if (avg.signum() > 0 && current > avg.multiply(BigDecimal(2))) {
            Insight("unusual_spending", Label.INSIGHT, Severity.WARNING, "Unusual spending: $cat",
                "$cat this month is $currency ${current.toPlainString()}, more than twice your 3-month average of $currency ${avg.toPlainString()}.")
        } else null
    }

    /** Month-over-month change per category (top movers). */
    fun spendingTrends(thisMonth: Map<String, BigDecimal>, lastMonth: Map<String, BigDecimal>, currency: String, top: Int = 3): List<Insight> =
        (thisMonth.keys + lastMonth.keys).map { k ->
            val a = lastMonth[k] ?: BigDecimal.ZERO; val b = thisMonth[k] ?: BigDecimal.ZERO
            Triple(k, a, b - a)
        }.filter { it.third.signum() != 0 }.sortedByDescending { it.third.abs() }.take(top).map { (k, a, d) ->
            val pct = if (a.signum() > 0) d.multiply(BigDecimal(100)).divide(a, 0, RoundingMode.HALF_EVEN).toPlainString() + "%" else "new"
            Insight("spending_trend", Label.INSIGHT, Severity.INFO, "$k ${if (d.signum() > 0) "up" else "down"} $pct",
                "$k changed by $currency ${d.toPlainString()} compared with last month.")
        }

    /** 50/30/20 starting point from average income (needs / wants / savings). */
    fun budgetRecommendation(avgIncome: BigDecimal, currency: String): Insight? {
        if (avgIncome.signum() <= 0) return null
        fun part(p: Int) = avgIncome.multiply(BigDecimal(p)).divide(BigDecimal(100), 0, RoundingMode.HALF_EVEN).toPlainString()
        return Insight("budget_recommendation", Label.ESTIMATE, Severity.INFO, "Suggested monthly budget",
            "Based on average income of $currency ${avgIncome.setScale(0, RoundingMode.HALF_EVEN).toPlainString()}: needs $currency ${part(50)}, wants $currency ${part(30)}, savings $currency ${part(20)}.")
    }

    /** Subscriptions are the easiest saving opportunity. */
    fun savingsOpportunity(monthlySubscriptions: BigDecimal, count: Int, currency: String): Insight? =
        if (count == 0) null else Insight("savings_opportunity", Label.INSIGHT, Severity.INFO, "$count subscriptions",
            "You pay $currency ${monthlySubscriptions.toPlainString()} a month ($currency ${monthlySubscriptions.multiply(BigDecimal(12)).toPlainString()} a year) for subscriptions. Cancelling one you rarely use is an easy saving.")

    data class Flow(val date: LocalDate, val amount: BigDecimal)   // + inflow, − outflow

    /** Projects the balance day by day; warns at the first day it goes below zero within [days]. */
    fun cashFlowWarning(startBalance: BigDecimal, today: LocalDate, scheduled: List<Flow>, currency: String, days: Int = 30): Insight? {
        var bal = startBalance
        for (d in 0..days) {
            val day = today.plusDays(d.toLong())
            scheduled.filter { it.date == day }.forEach { bal += it.amount }
            if (bal.signum() < 0) {
                return Insight("cash_flow_warning", Label.ESTIMATE, if (d <= 7) Severity.CRITICAL else Severity.WARNING,
                    "Balance may go negative on $day",
                    "Upcoming bills and recurring payments could take your cash and bank balance to $currency ${bal.toPlainString()} on $day.")
            }
        }
        return null
    }
}
