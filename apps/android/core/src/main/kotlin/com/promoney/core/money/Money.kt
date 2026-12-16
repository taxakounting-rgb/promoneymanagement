package com.promoney.core.money

import java.math.BigDecimal
import java.math.RoundingMode

/** ISO 4217 code plus its minor units (PKR 2, USD 2, JPY 0, KWD 3). */
data class CurrencyInfo(val code: String, val minorUnits: Int) {
    init {
        require(code.matches(Regex("^[A-Z]{3}$"))) { "ISO 4217 code expected: $code" }
        require(minorUnits in 0..4) { "minor units out of range: $minorUnits" }
    }
}

/**
 * Exact money value. All arithmetic is BigDecimal; rounding is banker's
 * rounding (HALF_EVEN) to the currency's minor units, matching
 * private.round_half_even in the database and the TypeScript reference engine.
 */
data class Money(val amount: BigDecimal, val currency: CurrencyInfo) {
    operator fun plus(other: Money): Money = sameCurrency(other).let { Money(amount + other.amount, currency) }
    operator fun minus(other: Money): Money = sameCurrency(other).let { Money(amount - other.amount, currency) }

    fun rounded(): Money = Money(amount.setScale(currency.minorUnits, RoundingMode.HALF_EVEN), currency)

    /** Plain decimal string for the API (e.g. "1250.50"); PostgREST casts it to NUMERIC. */
    fun toApiString(): String = amount.toPlainString()

    private fun sameCurrency(other: Money) =
        require(other.currency.code == currency.code) { "currency mismatch: ${currency.code} vs ${other.currency.code}" }

    companion object {
        fun zero(currency: CurrencyInfo) = Money(BigDecimal.ZERO, currency)
    }
}
