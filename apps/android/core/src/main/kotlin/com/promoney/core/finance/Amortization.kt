package com.promoney.core.finance

import com.promoney.core.time.IsoDates
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.LocalDate

/**
 * Amortisation schedules — twin of private.amortization_schedule (SQL) and the
 * TypeScript reference (calc-spec §7). Exact: integer arithmetic plus one
 * half-even rounding per figure, so all engines produce identical rows.
 */
object Amortization {
    enum class Method(val apiValue: String) { REDUCING_BALANCE("reducing_balance"), FLAT("flat") }

    data class Row(
        val seqNo: Int,
        val dueDate: LocalDate,
        val openingBalance: BigDecimal,
        val installment: BigDecimal,
        val interest: BigDecimal,
        val principal: BigDecimal,
        val closingBalance: BigDecimal,
    )

    private val BASE: BigInteger = BigInteger.valueOf(12_000_000)

    private fun div(n: BigDecimal, d: BigDecimal, places: Int) = n.divide(d, places, RoundingMode.HALF_EVEN)

    fun schedule(
        principal: BigDecimal,
        annualRatePct: BigDecimal,
        months: Int,
        firstDue: LocalDate,
        places: Int,
        method: Method = Method.REDUCING_BALANCE,
    ): List<Row> {
        require(months >= 1 && principal.signum() > 0 && annualRatePct.signum() >= 0) { "invalid_amortization_input" }
        val rate4 = annualRatePct.movePointRight(4)
        require(rate4.stripTrailingZeros().scale() <= 0) { "rate_precision_exceeded" }

        val rows = ArrayList<Row>(months)
        var bal = principal
        fun push(i: Int, interest: BigDecimal, prin: BigDecimal) {
            rows += Row(i, IsoDates.addMonthsClamped(firstDue, i - 1), bal, prin + interest, interest, prin, bal - prin)
            bal -= prin
        }

        if (method == Method.FLAT) {
            val n = BigDecimal(months)
            val markup = div(principal * annualRatePct * n, BigDecimal(1200), places)
            val markupEach = div(markup, n, places)
            val prinEach = div(principal, n, places)
            var markupLeft = markup
            for (i in 1..months) {
                val last = i == months
                val interest = if (last) markupLeft else markupEach
                push(i, interest, if (last) bal else prinEach)
                markupLeft -= interest
            }
            return rows
        }

        // Monthly rate r = r4 / 12,000,000 with r4 the annual rate in 1/10000 of a percent.
        val r4 = rate4.toBigIntegerExact()
        val emi = if (r4.signum() == 0) {
            div(principal, BigDecimal(months), places)
        } else {
            val a = (BASE + r4).pow(months)
            val b = BASE.pow(months)
            div(principal * BigDecimal(r4 * a), BigDecimal(BASE * (a - b)), places)
        }
        val r4d = BigDecimal(r4)
        val based = BigDecimal(BASE)
        for (i in 1..months) {
            val interest = div(bal * r4d, based, places)
            val prin = if (i == months) bal else (emi - interest).min(bal)
            require(prin.signum() >= 0) { "negative_amortization" }
            push(i, interest, prin)
        }
        return rows
    }

    /** EMI = P·r·(1+r)^n / ((1+r)^n − 1), rounded to the currency's places. */
    fun installment(principal: BigDecimal, annualRatePct: BigDecimal, months: Int, places: Int, method: Method = Method.REDUCING_BALANCE) =
        schedule(principal, annualRatePct, months, LocalDate.of(2000, 1, 1), places, method).first().installment
}
