package com.promoney.app.ui.more

import java.math.BigDecimal

/** One "A pays B" line that clears the household's balances. */
data class Debt(val from: String, val to: String, val amount: BigDecimal, val currency: String)

object FamilyMath {
    /**
     * Turns each member's net position (paid minus share; positive = is owed money) into the
     * fewest simple payments: the biggest debtor pays the biggest creditor until both sides are
     * zero. Works per currency; amounts are never mixed across currencies.
     */
    fun settle(nets: List<Triple<String, String, BigDecimal>>): List<Debt> {
        val out = mutableListOf<Debt>()
        nets.groupBy { it.second }.forEach { (ccy, rows) ->
            val owe = rows.filter { it.third.signum() < 0 }.map { it.first to it.third.negate() }.sortedByDescending { it.second }.toMutableList()
            val owed = rows.filter { it.third.signum() > 0 }.map { it.first to it.third }.sortedByDescending { it.second }.toMutableList()
            var i = 0; var j = 0
            while (i < owe.size && j < owed.size) {
                val pay = owe[i].second.min(owed[j].second)
                if (pay.signum() > 0) out += Debt(owe[i].first, owed[j].first, pay, ccy)
                owe[i] = owe[i].first to owe[i].second - pay
                owed[j] = owed[j].first to owed[j].second - pay
                if (owe[i].second.signum() == 0) i++
                if (owed[j].second.signum() == 0) j++
            }
        }
        return out
    }
}
