package com.promoney.core.insights

import com.promoney.core.money.MoneyFormat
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

    private fun m(amount: BigDecimal, currency: String) = MoneyFormat.format(amount, currency)

    /** monthly[category] = net spend per month, oldest → newest; the last element is the current month. */
    fun unusualSpending(monthly: Map<String, List<BigDecimal>>, currency: String): List<Insight> = monthly.mapNotNull { (cat, series) ->
        if (series.size < 4) return@mapNotNull null
        val current = series.last()
        val prev = series.dropLast(1).takeLast(3)
        val avg = prev.fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(3), 2, RoundingMode.HALF_EVEN)
        if (avg.signum() > 0 && current > avg.multiply(BigDecimal(2))) {
            Insight("unusual_spending", Label.INSIGHT, Severity.WARNING, "Unusual spending: $cat",
                "$cat this month is ${m(current, currency)} so far, more than twice your 3-month average of ${m(avg, currency)}.")
        } else null
    }

    /**
     * Change per category (top movers). Pass like-for-like periods: this month so far against the
     * same days of last month, so the 5th of the month is not compared with a whole month.
     */
    fun spendingTrends(thisMonth: Map<String, BigDecimal>, lastMonth: Map<String, BigDecimal>, currency: String, top: Int = 3,
                       period: String = "the same days last month"): List<Insight> =
        (thisMonth.keys + lastMonth.keys).map { k ->
            val a = lastMonth[k] ?: BigDecimal.ZERO; val b = thisMonth[k] ?: BigDecimal.ZERO
            Triple(k, a, b - a)
        }.filter { it.third.signum() != 0 }.sortedByDescending { it.third.abs() }.take(top).map { (k, a, d) ->
            val pct = if (a.signum() > 0) d.abs().multiply(BigDecimal(100)).divide(a, 0, RoundingMode.HALF_EVEN).toPlainString() + "%" else "new"
            val up = d.signum() > 0
            Insight("spending_trend", Label.INSIGHT, if (up && a.signum() > 0 && d > a.divide(BigDecimal(2), 2, RoundingMode.HALF_EVEN)) Severity.WARNING else Severity.INFO,
                if (a.signum() > 0) "$k ${if (up) "up" else "down"} $pct" else "New spending: $k",
                "You spent ${m(a + d, currency)} on $k, ${m(d.abs(), currency)} ${if (up) "more" else "less"} than ${m(a, currency)} in $period.")
        }

    /** This month so far: income, spending, what is left and the savings rate. */
    fun monthSummary(monthName: String, income: BigDecimal, spending: BigDecimal, topCategory: Pair<String, BigDecimal>?, currency: String): Insight? {
        if (income.signum() == 0 && spending.signum() == 0) return null
        val left = income - spending
        val rate = if (income.signum() > 0) left.multiply(BigDecimal(100)).divide(income, 0, RoundingMode.HALF_EVEN) else null
        val body = buildString {
            append("Income ${m(income, currency)}, spending ${m(spending, currency)}. ")
            append(if (left.signum() >= 0) "You kept ${m(left, currency)}" else "You spent ${m(left.negate(), currency)} more than you earned")
            if (rate != null && left.signum() >= 0) append(" (${rate.toPlainString()}% of income)")
            append(".")
            topCategory?.let { (n, a) -> append(" Biggest spend: $n, ${m(a, currency)}.") }
        }
        return Insight("month_summary", Label.INSIGHT, if (left.signum() < 0) Severity.WARNING else Severity.INFO, "$monthName so far", body)
    }

    /** 50/30/20 starting point from average income (needs / wants / savings). */
    fun budgetRecommendation(avgIncome: BigDecimal, currency: String): Insight? {
        if (avgIncome.signum() <= 0) return null
        fun part(p: Int) = m(avgIncome.multiply(BigDecimal(p)).divide(BigDecimal(100), 0, RoundingMode.HALF_EVEN), currency)
        return Insight("budget_recommendation", Label.ESTIMATE, Severity.INFO, "Suggested monthly budget",
            "Based on your average income of ${m(avgIncome.setScale(0, RoundingMode.HALF_EVEN), currency)} over the last 3 months: needs ${part(50)}, wants ${part(30)}, savings ${part(20)} (the 50/30/20 rule).")
    }

    /** Subscriptions are the easiest saving opportunity. */
    fun savingsOpportunity(monthlySubscriptions: BigDecimal, count: Int, currency: String): Insight? =
        if (count == 0) null else Insight("savings_opportunity", Label.INSIGHT, Severity.INFO, if (count == 1) "1 subscription" else "$count subscriptions",
            "You pay about ${m(monthlySubscriptions.setScale(2, RoundingMode.HALF_EVEN), currency)} a month (${m(monthlySubscriptions.multiply(BigDecimal(12)).setScale(2, RoundingMode.HALF_EVEN), currency)} a year) for subscriptions. Cancelling one you rarely use is an easy saving.")

    data class Flow(val date: LocalDate, val amount: BigDecimal)   // + inflow, − outflow

    /** Bills and subscriptions due in the next [days] days (today included). */
    fun upcoming(items: List<Pair<String, Pair<LocalDate, BigDecimal?>>>, today: LocalDate, currency: String, days: Int = 7): Insight? {
        val soon = items.filter { (_, v) -> !v.first.isBefore(today) && v.first <= today.plusDays(days.toLong()) }.sortedBy { it.second.first }
        if (soon.isEmpty()) return null
        val total = soon.mapNotNull { it.second.second }.fold(BigDecimal.ZERO, BigDecimal::add)
        val names = soon.take(3).joinToString(", ") { (n, v) -> "$n on ${v.first.dayOfMonth} ${v.first.month.name.lowercase().replaceFirstChar(Char::uppercase).take(3)}" }
        return Insight("upcoming_bills", Label.INSIGHT, if (soon.first().second.first == today) Severity.WARNING else Severity.INFO,
            "${soon.size} ${if (soon.size == 1) "payment" else "payments"} due this week",
            "$names${if (soon.size > 3) " and ${soon.size - 3} more" else ""}." + if (total.signum() > 0) " Total ${m(total, currency)}." else "")
    }

    /** Projects the balance day by day; warns at the first day it goes below zero within [days]. */
    fun cashFlowWarning(startBalance: BigDecimal, today: LocalDate, scheduled: List<Flow>, currency: String, days: Int = 30): Insight? {
        var bal = startBalance
        for (d in 0..days) {
            val day = today.plusDays(d.toLong())
            scheduled.filter { it.date == day }.forEach { bal += it.amount }
            if (bal.signum() < 0) {
                return Insight("cash_flow_warning", Label.ESTIMATE, if (d <= 7) Severity.CRITICAL else Severity.WARNING,
                    "Balance may go negative on $day",
                    "Upcoming bills and recurring payments could take your cash and bank balance to ${m(bal, currency)} on $day.")
            }
        }
        return null
    }
}
