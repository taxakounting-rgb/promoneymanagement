package com.promoney.core

import com.promoney.core.money.AmountParser
import com.promoney.core.money.AmountParser.AmountError
import com.promoney.core.money.AmountParser.Result
import com.promoney.core.money.CurrencyInfo
import com.promoney.core.money.Money
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class AmountParserTest {
    @Test
    fun `mirrors web and database precision rules`() {
        assertEquals(Result.Ok(BigDecimal("1250.50")), AmountParser.parse("1,250.50", 2))
        assertEquals(Result.Error(AmountError.PRECISION), AmountParser.parse("1.234", 2))
        assertEquals(Result.Error(AmountError.PRECISION), AmountParser.parse("12.5", 0))
        assertEquals(Result.Ok(BigDecimal("1.234")), AmountParser.parse("1.234", 3))
        assertEquals(Result.Error(AmountError.INVALID), AmountParser.parse("0", 2))
        assertEquals(Result.Error(AmountError.INVALID), AmountParser.parse("-5", 2))
        assertEquals(Result.Error(AmountError.INVALID), AmountParser.parse("1e5", 2))
        assertEquals(Result.Error(AmountError.INVALID), AmountParser.parse("1234567890123456", 2))
        assertEquals(Result.Error(AmountError.REQUIRED), AmountParser.parse(" ", 2))
        assertEquals(Result.Ok(BigDecimal.ZERO), AmountParser.parseOrZero("", 2))
        assertEquals(Result.Ok(BigDecimal.ZERO), AmountParser.parseOrZero("0.00", 2))
    }

    @Test
    fun `no floating point drift`() {
        val pkr = CurrencyInfo("PKR", 2)
        var total = Money.zero(pkr)
        repeat(10) { total += Money(BigDecimal("0.10"), pkr) }
        assertEquals("1.00", total.toApiString())
    }

    @Test
    fun `half-even rounding matches the database`() {
        val usd = CurrencyInfo("USD", 2)
        assertEquals("2.34", Money(BigDecimal("2.345"), usd).rounded().toApiString())
        assertEquals("2.36", Money(BigDecimal("2.355"), usd).rounded().toApiString())
        assertEquals("-2.34", Money(BigDecimal("-2.345"), usd).rounded().toApiString())
    }

    @Test
    fun `currency mismatch is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            Money(BigDecimal.ONE, CurrencyInfo("PKR", 2)) + Money(BigDecimal.ONE, CurrencyInfo("USD", 2))
        }
    }
}
