package com.promoney.core.finance

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Committee (ROSCA / "BC"): N members each pay the same installment every round; each round one
 * member receives the whole pot (installment x N). Round dates match the server's
 * public.committee_round_date(): weekly = +7 days, fortnightly = +14 days, monthly = same day
 * next month (clamped to the month's last day).
 */
object Committees {
    enum class Frequency(val api: String, val label: String) {
        WEEKLY("weekly", "Weekly"), FORTNIGHTLY("fortnightly", "Every 2 weeks"), MONTHLY("monthly", "Monthly");
        companion object { fun of(api: String) = entries.firstOrNull { it.api == api } ?: MONTHLY }
    }

    enum class RoundState { PAID, OVERDUE, NEXT, UPCOMING }

    data class Round(val no: Int, val date: LocalDate, val state: RoundState, val myTurn: Boolean)

    data class Summary(
        val rounds: List<Round>,
        val pot: BigDecimal,
        val paidCount: Int,
        val totalPaid: BigDecimal,
        val leftToPay: BigDecimal,
        val payoutReceived: Boolean,
        val myTurnDate: LocalDate,
        val endDate: LocalDate,
        /** First unpaid round (overdue or next), null when every round is paid. */
        val nextToPay: Round?,
        val overdueCount: Int,
        /** Paid in minus received: positive = the committee owes you, negative = you still owe installments. */
        val position: BigDecimal,
    ) {
        val finished: Boolean get() = nextToPay == null && payoutReceived
    }

    fun roundDate(start: LocalDate, frequency: Frequency, round: Int): LocalDate = when (frequency) {
        Frequency.WEEKLY -> start.plusDays(7L * (round - 1))
        Frequency.FORTNIGHTLY -> start.plusDays(14L * (round - 1))
        Frequency.MONTHLY -> start.plusMonths((round - 1).toLong())
    }

    fun pot(installment: BigDecimal, members: Int): BigDecimal = installment.multiply(BigDecimal(members))

    /**
     * [paidRounds] = round numbers with an installment recorded; [paidTotal] = sum of those
     * installments; [received] = the pot amount received (null if not yet).
     */
    fun summary(start: LocalDate, frequency: Frequency, members: Int, installment: BigDecimal, myRound: Int,
                paidRounds: Set<Int>, paidTotal: BigDecimal, received: BigDecimal?, today: LocalDate): Summary {
        require(members >= 2 && myRound in 1..members)
        var nextSeen = false
        val rounds = (1..members).map { n ->
            val date = roundDate(start, frequency, n)
            val state = when {
                n in paidRounds -> RoundState.PAID
                date < today -> RoundState.OVERDUE
                !nextSeen -> { nextSeen = true; RoundState.NEXT }
                else -> RoundState.UPCOMING
            }
            Round(n, date, state, n == myRound)
        }
        val unpaid = rounds.count { it.state != RoundState.PAID }
        return Summary(
            rounds = rounds,
            pot = pot(installment, members),
            paidCount = members - unpaid,
            totalPaid = paidTotal,
            leftToPay = installment.multiply(BigDecimal(unpaid)),
            payoutReceived = received != null,
            myTurnDate = roundDate(start, frequency, myRound),
            endDate = roundDate(start, frequency, members),
            nextToPay = rounds.firstOrNull { it.state == RoundState.OVERDUE || it.state == RoundState.NEXT },
            overdueCount = rounds.count { it.state == RoundState.OVERDUE },
            position = paidTotal - (received ?: BigDecimal.ZERO),
        )
    }
}
