package com.promoney.core.finance

import java.math.BigDecimal

/**
 * Bank-statement view of transactions: a stable order (date, then entry time, then id — newest
 * first) and the balance after each row, worked backwards from today's balance. Only posted rows
 * move the balance; "pending" rows are listed but leave it unchanged (like a bank's uncleared items).
 */
object Statement {
    data class Line(
        val id: String,
        val date: String,          // yyyy-MM-dd
        val createdAt: String?,    // ISO instant; null for old cached rows
        val signed: BigDecimal,    // + money in (credit), − money out (debit), in the account's currency
        val posted: Boolean = true,
    )

    /** Newest first: date desc, then entry time desc (unknown last), then id desc. */
    val newestFirst: Comparator<Line> = compareByDescending<Line> { it.date }
        .thenComparator { a, b ->
            when {
                a.createdAt == b.createdAt -> 0
                a.createdAt == null -> 1
                b.createdAt == null -> -1
                else -> b.createdAt.compareTo(a.createdAt)
            }
        }
        .thenByDescending { it.id }

    /**
     * Balance after each line. [lines] can be in any order and may include rows outside the
     * period on screen (all rows newer than a shown row must be present for its balance to be right).
     */
    fun balancesAfter(lines: List<Line>, currentBalance: BigDecimal): Map<String, BigDecimal> {
        var running = currentBalance
        val out = LinkedHashMap<String, BigDecimal>(lines.size)
        for (l in lines.sortedWith(newestFirst)) {
            out[l.id] = running
            if (l.posted) running -= l.signed
        }
        return out
    }

    /** Balance at the end of [date] (yyyy-MM-dd): today's balance minus every posted row dated after it. */
    fun balanceAtEndOf(date: String, lines: List<Line>, currentBalance: BigDecimal): BigDecimal =
        lines.filter { it.posted && it.date > date }.fold(currentBalance) { b, l -> b - l.signed }

    /** Opening and closing balance of the period [from]..[to], plus money in/out inside it. */
    data class Summary(val opening: BigDecimal, val moneyIn: BigDecimal, val moneyOut: BigDecimal, val closing: BigDecimal)

    fun summary(lines: List<Line>, currentBalance: BigDecimal, from: String, to: String): Summary {
        val inPeriod = lines.filter { it.posted && it.date >= from && it.date <= to }
        val moneyIn = inPeriod.filter { it.signed.signum() > 0 }.fold(BigDecimal.ZERO) { s, l -> s + l.signed }
        val moneyOut = inPeriod.filter { it.signed.signum() < 0 }.fold(BigDecimal.ZERO) { s, l -> s - l.signed }
        val closing = balanceAtEndOf(to, lines, currentBalance)
        return Summary(closing - moneyIn + moneyOut, moneyIn, moneyOut, closing)
    }
}
