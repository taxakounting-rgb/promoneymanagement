package com.promoney.core.finance

import com.promoney.core.time.IsoDates
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate

/** Personal-debt maths — twins of SQL simple_interest_accrued / record_debt_payment (calc-spec §6). */
object Debts {
    data class Payment(val date: LocalDate, val principalPortion: BigDecimal)
    data class Outstanding(val principal: BigDecimal, val interest: BigDecimal, val charges: BigDecimal) {
        val total: BigDecimal get() = principal + interest + charges
    }
    data class Allocation(val principal: BigDecimal, val interest: BigDecimal, val charges: BigDecimal)

    /** Simple interest, Actual/365 fixed, on outstanding principal; one rounding at the end. */
    fun simpleInterestAccrued(
        principal: BigDecimal, annualRatePct: BigDecimal, start: LocalDate, asOf: LocalDate,
        payments: List<Payment>, places: Int,
    ): BigDecimal {
        if (annualRatePct.signum() == 0 || IsoDates.daysBetween(start, asOf) <= 0) return BigDecimal.ZERO.setScale(places)
        var bal = principal
        var from = start
        var acc = BigDecimal.ZERO   // Σ balance × rate% × days (exact)
        for (p in payments.filter { IsoDates.daysBetween(it.date, asOf) >= 0 }.sortedBy { it.date }) {
            val days = IsoDates.daysBetween(from, p.date)
            if (days > 0) { acc += bal * annualRatePct * BigDecimal(days); from = p.date }
            bal -= p.principalPortion
        }
        acc += bal * annualRatePct * BigDecimal(IsoDates.daysBetween(from, asOf))
        return acc.divide(BigDecimal(BigInteger.valueOf(36500)), places, RoundingMode.HALF_EVEN)
    }

    /** interest_first: charges → interest → principal (the brief's rule); principal_first: the reverse. */
    fun allocate(amount: BigDecimal, out: Outstanding, interestFirst: Boolean = true): Allocation {
        var rest = amount
        fun take(cap: BigDecimal): BigDecimal { val t = rest.min(cap.max(BigDecimal.ZERO)); rest -= t; return t }
        val a = if (interestFirst) {
            val c = take(out.charges); val i = take(out.interest); val p = take(out.principal)
            Allocation(p, i, c)
        } else {
            val p = take(out.principal); val i = take(out.interest); val c = take(out.charges)
            Allocation(p, i, c)
        }
        require(rest.signum() <= 0) { "payment_exceeds_outstanding" }
        return a
    }
}
