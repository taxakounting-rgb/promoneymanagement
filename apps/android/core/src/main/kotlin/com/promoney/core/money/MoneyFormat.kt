package com.promoney.core.money

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Display formatting (never used for maths). Amounts are stored at ISO precision;
 * PKR shows whole rupees unless there are paisa (D-01). Grouping is western
 * (1,250,000) by default or South-Asian lakh/crore (12,50,000) when chosen.
 */
object MoneyFormat {
    /** Currencies displayed without decimals unless the amount has a fraction. */
    private val wholeByDefault = setOf("PKR", "INR", "JPY", "KRW", "IDR", "VND")

    fun format(amount: BigDecimal, currency: String, minorUnits: Int = 2, lakh: Boolean = false, withCode: Boolean = true): String {
        val hasFraction = amount.stripTrailingZeros().scale() > 0
        val places = if (currency in wholeByDefault && !hasFraction) 0 else minorUnits
        val v = amount.setScale(places, RoundingMode.HALF_EVEN)
        val body = if (lakh) lakhGrouping(v.abs(), places) else western(v.abs(), places)
        val sign = if (v.signum() < 0) "−" else ""
        return if (withCode) "$sign$currency $body" else "$sign$body"
    }

    fun signed(amount: BigDecimal, currency: String, minorUnits: Int = 2): String {
        val s = format(amount.abs(), currency, minorUnits)
        return if (amount.signum() >= 0) "+$s" else "−$s"
    }

    /**
     * Short display for small stat chips: 15500 → "15.5K", 6180 → "6.18K", 1250000 → "1.25M", 950 → "950".
     * Display only (never stored or summed); always next to the exact amount elsewhere on screen.
     */
    fun compact(amount: BigDecimal): String {
        val a = amount.abs()
        val (div, suffix) = when {
            a >= BigDecimal(1_000_000_000) -> BigDecimal(1_000_000_000) to "B"
            a >= BigDecimal(1_000_000) -> BigDecimal(1_000_000) to "M"
            a >= BigDecimal(1_000) -> BigDecimal(1_000) to "K"
            else -> BigDecimal.ONE to ""
        }
        val v = a.divide(div, 3, RoundingMode.HALF_EVEN)
        val scaled = v.round(java.math.MathContext(3, RoundingMode.HALF_EVEN)).stripTrailingZeros()
        val body = if (suffix.isEmpty()) a.setScale(0, RoundingMode.HALF_EVEN).toPlainString() else scaled.toPlainString() + suffix
        return if (amount.signum() < 0) "−$body" else body
    }

    private fun western(v: BigDecimal, places: Int): String {
        val pattern = if (places > 0) "#,##0." + "0".repeat(places) else "#,##0"
        return DecimalFormat(pattern, DecimalFormatSymbols(Locale.US)).apply { roundingMode = RoundingMode.HALF_EVEN }.format(v)
    }

    private fun lakhGrouping(v: BigDecimal, places: Int): String {
        val plain = v.setScale(places, RoundingMode.HALF_EVEN).toPlainString()
        val int = plain.substringBefore('.')
        val frac = if (places > 0) "." + plain.substringAfter('.') else ""
        if (int.length <= 3) return int + frac
        val last3 = int.takeLast(3)
        val rest = int.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        return "$rest,$last3$frac"
    }
}
