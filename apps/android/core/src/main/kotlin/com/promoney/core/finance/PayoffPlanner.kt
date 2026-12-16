package com.promoney.core.finance

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Debt payoff projection — Snowball (smallest balance first) vs Avalanche
 * (highest rate first). Always labelled "Estimate" in the UI: it assumes the
 * same monthly budget every month and monthly compounding of the stated APR.
 */
object PayoffPlanner {
    enum class Strategy { SNOWBALL, AVALANCHE }

    data class Debt(val id: String, val name: String, val balance: BigDecimal, val annualRatePct: BigDecimal, val minPayment: BigDecimal)
    data class DebtResult(val id: String, val name: String, val monthsToPayoff: Int?, val interestPaid: BigDecimal)
    data class Plan(val strategy: Strategy, val months: Int?, val totalInterest: BigDecimal, val order: List<String>, val perDebt: List<DebtResult>)

    const val MAX_MONTHS = 600

    fun plan(debts: List<Debt>, monthlyBudget: BigDecimal, strategy: Strategy, places: Int = 2): Plan {
        val active = debts.filter { it.balance.signum() > 0 }
        val order = when (strategy) {
            Strategy.SNOWBALL -> active.sortedWith(compareBy<Debt> { it.balance }.thenByDescending { it.annualRatePct })
            Strategy.AVALANCHE -> active.sortedWith(compareByDescending<Debt> { it.annualRatePct }.thenBy { it.balance })
        }
        val bal = order.associate { it.id to it.balance }.toMutableMap()
        val interest = order.associate { it.id to BigDecimal.ZERO }.toMutableMap()
        val paidOff = mutableMapOf<String, Int>()
        val minTotal = order.fold(BigDecimal.ZERO) { a, d -> a + d.minPayment }
        if (order.isEmpty()) return Plan(strategy, 0, BigDecimal.ZERO, emptyList(), emptyList())
        if (monthlyBudget < minTotal || monthlyBudget.signum() <= 0) {
            return Plan(strategy, null, BigDecimal.ZERO, order.map { it.id }, order.map { DebtResult(it.id, it.name, null, BigDecimal.ZERO) })
        }
        var month = 0
        while (bal.values.any { it.signum() > 0 } && month < MAX_MONTHS) {
            month++
            // 1. accrue interest
            for (d in order) {
                val b = bal.getValue(d.id)
                if (b.signum() <= 0) continue
                val i = (b * d.annualRatePct).divide(BigDecimal(1200), places, RoundingMode.HALF_EVEN)
                bal[d.id] = b + i
                interest[d.id] = interest.getValue(d.id) + i
            }
            // 2. minimums
            var budget = monthlyBudget
            for (d in order) {
                val b = bal.getValue(d.id)
                if (b.signum() <= 0) continue
                val pay = d.minPayment.min(b).min(budget)
                bal[d.id] = b - pay; budget -= pay
            }
            // 3. everything left goes to the target debt(s) in strategy order
            for (d in order) {
                if (budget.signum() <= 0) break
                val b = bal.getValue(d.id)
                if (b.signum() <= 0) continue
                val pay = b.min(budget)
                bal[d.id] = b - pay; budget -= pay
            }
            for (d in order) if (bal.getValue(d.id).signum() <= 0 && d.id !in paidOff) paidOff[d.id] = month
        }
        val done = bal.values.all { it.signum() <= 0 }
        return Plan(
            strategy,
            if (done) month else null,
            interest.values.fold(BigDecimal.ZERO, BigDecimal::add),
            order.map { it.id },
            order.map { DebtResult(it.id, it.name, paidOff[it.id], interest.getValue(it.id)) },
        )
    }
}
