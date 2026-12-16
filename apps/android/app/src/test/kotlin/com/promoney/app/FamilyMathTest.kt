package com.promoney.app

import com.promoney.app.ui.more.Debt
import com.promoney.app.ui.more.FamilyMath
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal

class FamilyMathTest {
    private fun d(s: String) = BigDecimal(s)

    @Test fun twoPeopleOnePayment() {
        val r = FamilyMath.settle(listOf(Triple("a", "PKR", d("500.00")), Triple("b", "PKR", d("-500.00"))))
        assertEquals(listOf(Debt("b", "a", d("500.00"), "PKR")), r)
    }

    @Test fun threePeopleClearEveryBalance() {
        // a paid 900 for three people (300 each): b and c each owe a 300.
        val r = FamilyMath.settle(listOf(Triple("a", "PKR", d("600.00")), Triple("b", "PKR", d("-300.00")), Triple("c", "PKR", d("-300.00"))))
        assertEquals(2, r.size)
        assertEquals(d("600.00"), r.filter { it.to == "a" }.fold(BigDecimal.ZERO) { s, x -> s + x.amount })
    }

    @Test fun currenciesAreNeverMixed() {
        val r = FamilyMath.settle(listOf(Triple("a", "PKR", d("100")), Triple("b", "PKR", d("-100")), Triple("a", "USD", d("-5")), Triple("b", "USD", d("5"))))
        assertEquals(setOf(Debt("b", "a", d("100"), "PKR"), Debt("a", "b", d("5"), "USD")), r.toSet())
    }

    @Test fun settledHouseholdNeedsNoPayments() {
        assertEquals(emptyList<Debt>(), FamilyMath.settle(listOf(Triple("a", "PKR", d("0.00")), Triple("b", "PKR", d("0.00")))))
    }
}
