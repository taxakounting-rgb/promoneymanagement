package com.promoney.app.data.repo

import kotlinx.coroutines.async
import com.promoney.app.data.parMap
import com.promoney.app.data.local.TxnEntity
import com.promoney.core.finance.HealthScore
import com.promoney.core.finance.PayoffPlanner
import com.promoney.core.finance.Recurrence
import com.promoney.core.insights.Insights
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Health score inputs and rules/statistics insights, computed on the device from
 * the user's own data. Nothing here is sent anywhere.
 */
@Singleton
class InsightsRepository @Inject constructor(
    private val ledger: LedgerRepository,
    private val planning: PlanningRepository,
    private val automation: AutomationRepository,
) {
    data class MonthTotals(val income: BigDecimal, val netExpenses: BigDecimal, val debtPayments: BigDecimal)

    private fun totals(txns: List<TxnEntity>, currency: String): MonthTotals {
        var inc = BigDecimal.ZERO; var exp = BigDecimal.ZERO; var debt = BigDecimal.ZERO
        txns.filter { it.currencyCode == currency }.forEach {
            val a = BigDecimal(it.amount)
            when (it.kind) {
                "income" -> inc += a
                "expense" -> exp += a
                "refund" -> exp -= a
                "debt_out" -> debt += a
            }
        }
        return MonthTotals(inc, exp, debt)
    }

    suspend fun monthTotals(currency: String, month: LocalDate): MonthTotals =
        totals(ledger.transactionsBetween(month.withDayOfMonth(1), month.withDayOfMonth(month.lengthOfMonth())), currency)

    /** Trailing 3 FULL months (calc-spec §9). */
    suspend fun healthScore(currency: String, today: LocalDate = LocalDate.now()): HealthScore.Result {
        val months = (1..3).map { today.minusMonths(it.toLong()) }
        val per = months.map { monthTotals(currency, it) }
        fun avg(sel: (MonthTotals) -> BigDecimal) = per.fold(BigDecimal.ZERO) { s, m -> s + sel(m) }.divide(BigDecimal(3), 4, RoundingMode.HALF_EVEN)
        val income = avg { it.income }; val exp = avg { it.netExpenses }; val debt = avg { it.debtPayments }

        // Budget adherence: category lines of active budgets in the last closed month.
        var evaluated = 0; var within = 0
        runCatching { planning.budgets() }.getOrDefault(emptyList()).filter { it.status == "active" && it.currencyCode == currency }.forEach { b ->
            runCatching { planning.budgetView(b, today.minusMonths(1)) }.getOrNull()?.lines?.forEach { l ->
                evaluated++; if (l.status.remaining.signum() >= 0) within++
            }
        }
        val ef = runCatching { planning.emergencyFund() }.getOrNull()
        val efBalance = ef?.let { (_, g) -> if (g.currencyCode == currency) planning.goalBalance(g, planning.contributions(g.id)) else BigDecimal.ZERO } ?: BigDecimal.ZERO
        val efMonths = ef?.first?.targetMonths ?: BigDecimal(6)
        val cards = runCatching { planning.cardSummaries() }.getOrDefault(emptyList()).filter { it.currencyCode == currency }
        val (due, onTime) = billConsistency(today)
        return HealthScore.compute(HealthScore.Inputs(
            income, exp, debt, evaluated, within, efBalance, efMonths,
            cards.fold(BigDecimal.ZERO) { s, c -> s + c.outstanding.max(BigDecimal.ZERO) },
            cards.fold(BigDecimal.ZERO) { s, c -> s + c.creditLimit }, due, onTime,
        ))
    }

    /** Bills due in the last 6 months vs. paid on or before the due date (expense with the bill's name within 10 days before due). */
    private suspend fun billConsistency(today: LocalDate): Pair<Int, Int> {
        val bills = runCatching { automation.bills() }.getOrDefault(emptyList()).filter { it.status == "active" }
        if (bills.isEmpty()) return 0 to 0
        val from = today.minusMonths(6)
        val txns = ledger.transactionsBetween(from.minusDays(10), today).filter { it.kind == "expense" }
        var due = 0; var ok = 0
        for (b in bills) {
            val rule = automation.rule(b.recurringRuleId) ?: continue
            for (d in Recurrence.between(automation.toRule(rule), from, today.minusDays(1))) {
                due++
                if (txns.any { t -> t.description.equals(b.name, true) && LocalDate.parse(t.txnDate) in d.minusDays(10)..d }) ok++
            }
        }
        return due to ok
    }

    /** Category net spend for the last [n] months (oldest → newest, current month last), by category name. */
    private suspend fun categorySeries(currency: String, n: Int, today: LocalDate): Map<String, List<BigDecimal>> {
        val cats = ledger.categoriesNow().associateBy { it.id }
        fun top(id: String?): String { var c = id?.let(cats::get) ?: return "Uncategorised"; while (c.parentId != null) c = cats[c.parentId] ?: break; return c.name }
        val months = (n - 1 downTo 0).map { today.minusMonths(it.toLong()) }
        val perMonth = months.map { m ->
            ledger.transactionsBetween(m.withDayOfMonth(1), m.withDayOfMonth(m.lengthOfMonth())).filter { it.currencyCode == currency && (it.kind == "expense" || it.kind == "refund") }
                .groupBy { top(it.categoryId) }.mapValues { (_, l) -> l.fold(BigDecimal.ZERO) { s, t -> if (t.kind == "refund") s - BigDecimal(t.amount) else s + BigDecimal(t.amount) } }
        }
        val names = perMonth.flatMap { it.keys }.toSet()
        return names.associateWith { name -> perMonth.map { it[name] ?: BigDecimal.ZERO } }
    }

    /** Net spend per top-level category between two dates (refunds reduce it). */
    private suspend fun categorySpend(currency: String, from: LocalDate, to: LocalDate): Map<String, BigDecimal> {
        val cats = ledger.categoriesNow().associateBy { it.id }
        fun top(id: String?): String { var c = id?.let(cats::get) ?: return "Uncategorised"; while (c.parentId != null) c = cats[c.parentId] ?: break; return c.name }
        return ledger.transactionsBetween(from, to).filter { it.currencyCode == currency && (it.kind == "expense" || it.kind == "refund") }
            .groupBy { top(it.categoryId) }.mapValues { (_, l) -> l.fold(BigDecimal.ZERO) { s, t -> if (t.kind == "refund") s - BigDecimal(t.amount) else s + BigDecimal(t.amount) } }
            .filterValues { it.signum() != 0 }
    }

    suspend fun insights(currency: String, today: LocalDate = LocalDate.now()): List<Insights.Insight> = kotlinx.coroutines.coroutineScope {
        // Server reads start together up front; local (Room) figures are worked out meanwhile.
        val eventsA = async { runCatching { automation.calendar(today, today.plusDays(30)) }.getOrDefault(emptyList()) }
        val subsA = async {
            runCatching {
                val (subs, rules) = com.promoney.app.data.both({ automation.subscriptions() }, { automation.rules().associateBy { it.id } })
                subs.filter { (it.status == "active" || it.status == "trial") && it.currencyCode == currency }.mapNotNull { s -> rules[s.recurringRuleId]?.let { s to it } }
            }.getOrNull()
        }
        val debtA = async { runCatching { debtProjection(currency) }.getOrNull() }
        val out = mutableListOf<Insights.Insight>()
        val monthStart = today.withDayOfMonth(1)

        // This month so far.
        val now = totals(ledger.transactionsBetween(monthStart, today), currency)
        val thisMonth = categorySpend(currency, monthStart, today)
        val monthName = today.month.name.lowercase().replaceFirstChar(Char::uppercase)
        Insights.monthSummary(monthName, now.income, now.netExpenses, thisMonth.maxByOrNull { it.value }?.toPair(), currency)?.let(out::add)

        // Coming up this week (only unpaid bills/subscriptions; paused or cancelled ones are left out).
        val events = eventsA.await()
        Insights.upcoming(events.filter { (it.kind == AutomationRepository.EventKind.BILL || it.kind == AutomationRepository.EventKind.SUBSCRIPTION || it.kind == AutomationRepository.EventKind.LOAN) && (it.currency == null || it.currency == currency) }
            .map { it.title to (it.date to it.amount) }, today, currency)?.let(out::add)

        // Unusual: this month so far vs. the 3 previous full months.
        out += Insights.unusualSpending(categorySeries(currency, 4, today), currency)

        // Trends, like for like: day 1..today of this month vs. the same days of last month.
        val lastStart = monthStart.minusMonths(1)
        val lastSameDay = lastStart.withDayOfMonth(minOf(today.dayOfMonth, lastStart.lengthOfMonth()))
        out += Insights.spendingTrends(thisMonth, categorySpend(currency, lastStart, lastSameDay), currency,
            period = "the same days of ${lastStart.month.name.lowercase().replaceFirstChar(Char::uppercase)} (1 to ${lastSameDay.dayOfMonth})")

        val avgIncome = (1..3).map { monthTotals(currency, today.minusMonths(it.toLong())).income }.fold(BigDecimal.ZERO, BigDecimal::add)
            .divide(BigDecimal(3), 0, RoundingMode.HALF_EVEN)
        Insights.budgetRecommendation(avgIncome, currency)?.let(out::add)
        subsA.await()?.let { rules ->
            val monthly = rules.fold(BigDecimal.ZERO) { a, (s, r) -> a + automation.monthlyEquivalent(s.amount, r.frequency) }
            Insights.savingsOpportunity(monthly, rules.size, currency)?.let(out::add)
        }
        cashFlowWarning(currency, today, events)?.let(out::add)
        debtA.await()?.let(out::add)
        out
    }

    /** Liquid balance (cash, bank, wallet) vs. the scheduled money in and out over the next 30 days. */
    private suspend fun cashFlowWarning(currency: String, today: LocalDate, events: List<AutomationRepository.CalendarEvent>): Insights.Insight? {
        val liquid = ledger.accountsNow().filter { it.currencyCode == currency && it.archivedAt == null && it.type in setOf("cash", "bank_current", "bank_savings", "digital_wallet") }
            .fold(BigDecimal.ZERO) { s, a -> s + BigDecimal(a.serverBalance) }
        val flows = events.filter { it.amount != null && it.currency == currency }
            .map { Insights.Flow(it.date, if (it.inflow) it.amount!! else it.amount!!.negate()) }
        return Insights.cashFlowWarning(liquid, today, flows, currency)
    }

    private suspend fun debtProjection(currency: String): Insights.Insight? {
        val debts = planOptions(currency) ?: return null
        val budget = debts.fold(BigDecimal.ZERO) { s, d -> s + d.minPayment }.multiply(BigDecimal("1.2")).setScale(0, RoundingMode.UP)
        val a = PayoffPlanner.plan(debts, budget, PayoffPlanner.Strategy.AVALANCHE)
        val months = a.months ?: return null
        return Insights.Insight("debt_projection", Insights.Label.ESTIMATE, Insights.Severity.INFO, "Debt-free in about $months months",
            "Paying $currency ${budget.toPlainString()} a month (20% above minimums), highest-rate first, you could be debt-free by ${LocalDate.now().plusMonths(months.toLong()).withDayOfMonth(1)}.")
    }

    /** Borrowed debts + card balances as planner inputs (minimum = schedule installment, or 5% of balance). */
    suspend fun planOptions(currency: String): List<PayoffPlanner.Debt>? = kotlinx.coroutines.coroutineScope {
        val debtsA = async { runCatching { planning.debts() }.getOrDefault(emptyList()).filter { it.direction == "borrowed" && it.status == "active" && it.currencyCode == currency } }
        val balancesA = async { runCatching { planning.debtBalances() }.getOrDefault(emptyList()).associateBy { it.debtId } }
        val cardsA = async { runCatching { planning.cardSummaries() }.getOrDefault(emptyList()).filter { it.currencyCode == currency && it.outstanding.signum() > 0 } }
        val balances = balancesA.await()
        val list = debtsA.await().parMap { d ->
            val bal = balances[d.id]?.totalOutstanding ?: return@parMap null
            if (bal.signum() <= 0) return@parMap null
            val sched = runCatching { planning.debtSchedule(d.id) }.getOrDefault(emptyList()).firstOrNull { it.status != "paid" }
            val min = sched?.let { it.totalDue ?: (it.principalDue + it.interestDue) } ?: bal.multiply(BigDecimal("0.05")).setScale(0, RoundingMode.UP)
            PayoffPlanner.Debt(d.id, d.counterpartyName, bal, d.annualRate ?: BigDecimal.ZERO, min.min(bal))
        }.filterNotNull() + cardsA.await().parMap { c ->
            val apr = runCatching { planning.card(c.cardId)?.interestRateApr }.getOrNull() ?: BigDecimal(36)
            PayoffPlanner.Debt(c.cardId, c.bankName, c.outstanding, apr, c.outstanding.multiply(BigDecimal("0.05")).setScale(0, RoundingMode.UP))
        }
        list.ifEmpty { null }
    }
}
