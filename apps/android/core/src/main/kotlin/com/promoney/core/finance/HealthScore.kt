package com.promoney.core.finance

import java.math.BigDecimal

/**
 * Financial Health Score — calc-spec §9 (twin of reference/health-score.ts).
 * Exact rationals, one half-even rounding at the end. Every component is
 * returned so the UI can show the breakdown, never just the total.
 */
object HealthScore {
    data class Inputs(
        val avgMonthlyIncome: BigDecimal,
        val avgMonthlyNetExpenses: BigDecimal,
        val avgMonthlyDebtPayments: BigDecimal,
        val budgetsEvaluated: Int,
        val budgetsWithinLimit: Int,
        val emergencyFundBalance: BigDecimal,
        val emergencyFundTargetMonths: BigDecimal = BigDecimal(6),
        val cardOutstandingTotal: BigDecimal,
        val cardLimitTotal: BigDecimal,
        val billsDue6m: Int,
        val billsPaidOnTime6m: Int,
    )

    data class Component(val key: String, val max: Int, val available: Boolean, val points: BigDecimal?, val detail: String)
    data class Result(val score: Int?, val grade: String?, val availablePoints: Int, val components: List<Component>)

    private val Z = Rational.ZERO
    private val ONE = Rational.ONE
    private fun r(d: BigDecimal) = Rational.of(d)
    private fun linear(x: Rational, full: Rational, zero: Rational) = ((zero - x) / (zero - full)).clamp(Z, ONE)
    private fun pct(x: Rational) = (x * Rational.of(100)).round(1).toPlainString()

    fun compute(i: Inputs): Result {
        val income = r(i.avgMonthlyIncome); val exp = r(i.avgMonthlyNetExpenses); val debt = r(i.avgMonthlyDebtPayments)
        data class Part(val key: String, val max: Int, val frac: Rational?, val detail: String)
        val parts = mutableListOf<Part>()

        parts += when {
            income.signum() > 0 -> {
                val s = (income - exp) / income
                Part("savings_rate", 25, (s / Rational.of(1, 5)).clamp(Z, ONE), "rate=${pct(s)}%")
            }
            exp.signum() > 0 -> Part("savings_rate", 25, Z, "no income")
            else -> Part("savings_rate", 25, null, "no data")
        }
        parts += if (i.budgetsEvaluated > 0) {
            Part("budget_adherence", 20, Rational.of(i.budgetsWithinLimit.toLong(), i.budgetsEvaluated.toLong()), "${i.budgetsWithinLimit}/${i.budgetsEvaluated}")
        } else Part("budget_adherence", 20, null, "no budgets")
        parts += when {
            income.signum() > 0 -> {
                val dti = debt / income
                Part("debt_to_income", 20, linear(dti, Rational.of(1, 10), Rational.of(1, 2)), "dti=${pct(dti)}%")
            }
            debt.signum() > 0 -> Part("debt_to_income", 20, Z, "debt with no income")
            else -> Part("debt_to_income", 20, null, "no data")
        }
        parts += if (exp.signum() > 0) {
            val months = r(i.emergencyFundBalance) / exp
            Part("emergency_fund", 15, (months / r(i.emergencyFundTargetMonths)).clamp(Z, ONE), "months=${months.round(1).toPlainString()}")
        } else Part("emergency_fund", 15, null, "no expenses")
        parts += if (i.cardLimitTotal.signum() > 0) {
            val u = r(i.cardOutstandingTotal) / r(i.cardLimitTotal)
            Part("credit_utilization", 10, linear(u, Rational.of(3, 10), Rational.of(9, 10)), "util=${pct(u)}%")
        } else Part("credit_utilization", 10, null, "no cards")
        parts += if (i.billsDue6m > 0) {
            Part("bill_consistency", 10, Rational.of(i.billsPaidOnTime6m.toLong(), i.billsDue6m.toLong()), "${i.billsPaidOnTime6m}/${i.billsDue6m}")
        } else Part("bill_consistency", 10, null, "no bills")

        var earned = Z
        var available = 0
        val components = parts.map { p ->
            if (p.frac == null) Component(p.key, p.max, false, null, p.detail)
            else {
                val pts = p.frac * Rational.of(p.max.toLong())
                earned += pts; available += p.max
                Component(p.key, p.max, true, pts.round(1), p.detail)
            }
        }
        if (available < 50) return Result(null, null, available, components)
        val score = (earned * Rational.of(100) / Rational.of(available.toLong())).round(0).toInt()
        val grade = when {
            score >= 80 -> "excellent"
            score >= 60 -> "good"
            score >= 40 -> "fair"
            else -> "needs_attention"
        }
        return Result(score, grade, available, components)
    }
}
