package com.promoney.core.money

import java.math.BigDecimal

/**
 * Parses user-typed amounts exactly (never via Double). Mirrors the web
 * `parseAmount` and the database rules: at most 15 integer digits, no more
 * decimals than the currency's ISO minor units (rejected, never rounded),
 * thousands separators "," allowed.
 */
object AmountParser {
    sealed interface Result {
        data class Ok(val value: BigDecimal) : Result
        data class Error(val code: AmountError) : Result
    }

    enum class AmountError(val code: String) {
        REQUIRED("required"),
        INVALID("invalid_amount"),
        PRECISION("amount_precision_exceeded"),
    }

    private val pattern = Regex("^\\d{1,15}(\\.\\d+)?$")

    /** Strictly positive amount. */
    fun parse(raw: String, minorUnits: Int): Result {
        val s = raw.trim().replace(",", "")
        if (s.isEmpty()) return Result.Error(AmountError.REQUIRED)
        if (!pattern.matches(s)) return Result.Error(AmountError.INVALID)
        val fraction = s.substringAfter('.', "")
        if (fraction.length > minorUnits) return Result.Error(AmountError.PRECISION)
        val value = BigDecimal(s)
        if (value.signum() <= 0) return Result.Error(AmountError.INVALID)
        return Result.Ok(value)
    }

    /** Zero allowed (opening balances); blank means zero. */
    fun parseOrZero(raw: String, minorUnits: Int): Result {
        val s = raw.trim().replace(",", "")
        if (s.isEmpty() || Regex("^0*(\\.0*)?$").matches(s)) return Result.Ok(BigDecimal.ZERO)
        return parse(raw, minorUnits)
    }
}
