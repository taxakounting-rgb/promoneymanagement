package com.promoney.app.data.repo

import com.promoney.app.data.remote.BillDto
import com.promoney.app.data.remote.PriceHistoryDto
import com.promoney.app.data.remote.RecurringRuleDto
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.remote.SubscriptionDto
import com.promoney.app.data.remote.row
import com.promoney.core.finance.Recurrence
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Recurring rules, bills, subscriptions, and the calendar that merges every dated event. */
@Singleton
class AutomationRepository @Inject constructor(private val remote: Remote, private val ledger: LedgerRepository, private val planning: PlanningRepository) {

    suspend fun rules(type: String? = null) = remote.list<RecurringRuleDto>("recurring_rules", orderBy = "next_occurrence") {
        if (type != null) eq("rule_type", type)
    }
    suspend fun rule(id: String) = remote.one<RecurringRuleDto>("recurring_rules", id)

    fun toRule(r: RecurringRuleDto) = Recurrence.Rule(
        Recurrence.Frequency.of(r.frequency), LocalDate.parse(r.startDate), r.endDate?.let(LocalDate::parse),
        r.intervalCount ?: 1, r.intervalUnit?.let { u -> Recurrence.Unit.entries.first { it.apiValue == u } }, r.maxOccurrences,
    )

    fun nextDue(r: RecurringRuleDto, today: LocalDate = LocalDate.now()): LocalDate? {
        if (r.status != "active") return null
        val from = maxOf(today, r.pausedUntil?.let(LocalDate::parse)?.plusDays(1) ?: today)
        return Recurrence.next(toRule(r), from)
    }

    suspend fun createRule(name: String, type: String, frequency: String, start: LocalDate, end: LocalDate?, interval: Int?, unit: String?,
                           kind: String?, accountId: String?, amount: BigDecimal?, currency: String?, categoryId: String?, description: String?,
                           autoPost: Boolean = false): String {
        val id = Remote.newId()
        val first = Recurrence.next(Recurrence.Rule(Recurrence.Frequency.of(frequency), start, end, interval ?: 1,
            unit?.let { u -> Recurrence.Unit.entries.first { it.apiValue == u } }), start)
        remote.insert("recurring_rules", row("id" to id, "name" to name, "rule_type" to type, "frequency" to frequency, "start_date" to start.toString(),
            "end_date" to end?.toString(), "interval_count" to interval, "interval_unit" to unit, "kind" to kind, "account_id" to accountId,
            "amount" to amount, "currency_code" to currency, "category_id" to categoryId, "description" to description, "auto_post" to autoPost,
            "next_occurrence" to first?.toString()))
        return id
    }

    suspend fun pause(r: RecurringRuleDto, until: LocalDate?) = remote.update("recurring_rules", r.id, r.version, row("status" to "paused", "paused_until" to until?.toString()))
    suspend fun resume(r: RecurringRuleDto) = remote.update("recurring_rules", r.id, r.version, row("status" to "active", "paused_until" to null))
    suspend fun cancel(r: RecurringRuleDto) = remote.update("recurring_rules", r.id, r.version, row("status" to "cancelled"))

    /** Skip one occurrence: move next_occurrence past it. */
    suspend fun skipNext(r: RecurringRuleDto) {
        val cur = r.nextOccurrence?.let(LocalDate::parse) ?: nextDue(r) ?: return
        val after = Recurrence.next(toRule(r), cur.plusDays(1))
        remote.update("recurring_rules", r.id, r.version, row("next_occurrence" to after?.toString(), "last_generated" to cur.toString()))
    }

    /** Edit "this and future" = change the rule from today; past posted transactions are untouched. */
    suspend fun editFuture(r: RecurringRuleDto, amount: BigDecimal?, description: String?, frequency: String, accountId: String?, categoryId: String?) =
        remote.update("recurring_rules", r.id, r.version, row("amount" to amount, "description" to description, "frequency" to frequency,
            "account_id" to accountId, "category_id" to categoryId))

    /** Post the due occurrence now as a real transaction and advance the rule. */
    suspend fun postNow(r: RecurringRuleDto) {
        val due = r.nextOccurrence?.let(LocalDate::parse) ?: nextDue(r) ?: return
        val acct = r.accountId ?: throw IllegalArgumentException("account_not_found")
        val amount = r.amount ?: throw IllegalArgumentException("invalid_amount")
        ledger.addTransaction(LedgerRepository.NewTxn(r.kind ?: "expense", acct, amount, r.currencyCode ?: "PKR", due, r.categoryId, r.description ?: r.name, source = "recurring"))
        skipNext(r)
    }

    // ------------------------------------------------------------------ bills
    suspend fun bills() = remote.list<BillDto>("bills", orderBy = "name")
    suspend fun bill(id: String) = remote.one<BillDto>("bills", id)

    suspend fun createBill(name: String, type: String, amount: BigDecimal?, currency: String, accountId: String?, categoryId: String?,
                           frequency: String, firstDue: LocalDate, consumerRef: String?, reminderDays: List<Int>): String {
        val ruleId = createRule(name, "bill", frequency, firstDue, null, null, null, "expense", accountId, amount, currency, categoryId, name)
        val id = Remote.newId()
        remote.insert("bills", row("id" to id, "name" to name, "bill_type" to type, "expected_amount" to amount, "currency_code" to currency,
            "account_id" to accountId, "category_id" to categoryId, "recurring_rule_id" to ruleId, "consumer_ref" to consumerRef, "reminder_days" to reminderDays))
        return id
    }

    /** Pay a bill = record the expense and advance its schedule. */
    suspend fun payBill(b: BillDto, amount: BigDecimal, accountId: String, date: LocalDate) {
        ledger.addTransaction(LedgerRepository.NewTxn("expense", accountId, amount, b.currencyCode, date, b.categoryId, b.name, source = "recurring"))
        rule(b.recurringRuleId)?.let { skipNext(it) }
    }

    suspend fun setBillStatus(b: BillDto, status: String) = remote.update("bills", b.id, b.version, row("status" to status))

    // ------------------------------------------------------------------ subscriptions
    suspend fun subscriptions() = remote.list<SubscriptionDto>("subscriptions", orderBy = "name")
    suspend fun subscription(id: String) = remote.one<SubscriptionDto>("subscriptions", id)
    suspend fun priceHistory(id: String) = remote.list<PriceHistoryDto>("subscription_price_history", orderBy = "effective_date", ascending = false) { eq("subscription_id", id) }

    suspend fun createSubscription(name: String, category: String, amount: BigDecimal, currency: String, accountId: String?, frequency: String,
                                   renewal: LocalDate, trialEnds: LocalDate?, website: String?): String {
        val ruleId = createRule(name, "subscription", frequency, renewal, null, null, null, "expense", accountId, amount, currency, null, name)
        val id = Remote.newId()
        remote.insert("subscriptions", row("id" to id, "name" to name, "service_category" to category, "amount" to amount, "currency_code" to currency,
            "account_id" to accountId, "recurring_rule_id" to ruleId, "trial_ends_on" to trialEnds?.toString(), "website" to website,
            "status" to if (trialEnds != null) "trial" else "active"))
        return id
    }

    /** A price change is recorded automatically in subscription_price_history by a database trigger. */
    suspend fun changePrice(s: SubscriptionDto, newAmount: BigDecimal) = remote.update("subscriptions", s.id, s.version, row("amount" to newAmount))
    /** Undo a cancellation: the subscription and its renewal schedule become active again. */
    suspend fun reactivateSubscription(s: SubscriptionDto, rule: RecurringRuleDto?) {
        remote.update("subscriptions", s.id, s.version, row("status" to "active", "cancelled_at" to null))
        rule?.let { resume(it) }
    }
    suspend fun cancelSubscription(s: SubscriptionDto) = remote.update("subscriptions", s.id, s.version, row("status" to "cancelled", "cancelled_at" to java.time.Instant.now().toString()))

    /** Monthly equivalent of a subscription price (for totals). */
    fun monthlyEquivalent(amount: BigDecimal, frequency: String): BigDecimal = when (frequency) {
        "weekly" -> amount.multiply(BigDecimal(52)).divide(BigDecimal(12), 2, java.math.RoundingMode.HALF_EVEN)
        "biweekly" -> amount.multiply(BigDecimal(26)).divide(BigDecimal(12), 2, java.math.RoundingMode.HALF_EVEN)
        "quarterly" -> amount.divide(BigDecimal(3), 2, java.math.RoundingMode.HALF_EVEN)
        "annual" -> amount.divide(BigDecimal(12), 2, java.math.RoundingMode.HALF_EVEN)
        "daily" -> amount.multiply(BigDecimal(365)).divide(BigDecimal(12), 2, java.math.RoundingMode.HALF_EVEN)
        else -> amount
    }

    // ------------------------------------------------------------------ calendar
    enum class EventKind { BILL, SUBSCRIPTION, SALARY, RECURRING, CARD_STATEMENT, CARD_DUE, LOAN, EMI, SAVINGS }
    data class CalendarEvent(val date: LocalDate, val kind: EventKind, val title: String, val amount: BigDecimal?, val currency: String?, val deepLink: String)

    /** Every dated financial event in [from, to]: bills, renewals, salary, card statement/due dates, loan installments, EMIs. */
    suspend fun calendar(from: LocalDate, to: LocalDate): List<CalendarEvent> {
        val out = mutableListOf<CalendarEvent>()
        val rules = rules().filter { it.status == "active" }
        val bills = bills().associateBy { it.recurringRuleId }
        val subs = subscriptions().associateBy { it.recurringRuleId }
        // A paused/archived bill or a paused/cancelled subscription keeps its rule row, so skip it here:
        // otherwise it would still show in the calendar and trigger due reminders.
        val silenced = bills.values.filter { it.status != "active" }.map { it.recurringRuleId } +
            subs.values.filter { it.status != "active" && it.status != "trial" }.map { it.recurringRuleId }
        for (r in rules) if (r.id !in silenced) for (d in Recurrence.between(toRule(r), from, to)) {
            val kind = when {
                bills.containsKey(r.id) -> EventKind.BILL
                subs.containsKey(r.id) -> EventKind.SUBSCRIPTION
                r.ruleType == "expected_income" || (r.kind == "income" && r.name.contains("salary", true)) -> EventKind.SALARY
                r.ruleType == "savings" -> EventKind.SAVINGS
                else -> EventKind.RECURRING
            }
            val link = bills[r.id]?.let { "promoney://bills/${it.id}" } ?: subs[r.id]?.let { "promoney://subscriptions/${it.id}" } ?: "promoney://recurring"
            out += CalendarEvent(d, kind, r.name, r.amount, r.currencyCode, link)
        }
        runCatching { planning.cards() }.getOrDefault(emptyList()).forEach { c ->
            var m = from.withDayOfMonth(1)
            while (m <= to) {
                val stmt = m.withDayOfMonth(minOf(c.statementDay, m.lengthOfMonth()))
                if (stmt in from..to) out += CalendarEvent(stmt, EventKind.CARD_STATEMENT, "${c.bankName} statement", null, null, "promoney://cards/${c.id}")
                val due = stmt.plusDays((c.paymentDueDays ?: 20).toLong())
                if (due in from..to) out += CalendarEvent(due, EventKind.CARD_DUE, "${c.bankName} payment due", null, null, "promoney://cards/${c.id}")
                m = m.plusMonths(1)
            }
        }
        runCatching { planning.debts() }.getOrDefault(emptyList()).filter { it.status == "active" }.forEach { d ->
            runCatching { planning.debtSchedule(d.id) }.getOrDefault(emptyList()).filter { it.status != "paid" }.forEach { s ->
                val date = LocalDate.parse(s.dueDate)
                if (date in from..to) out += CalendarEvent(date, EventKind.LOAN, "${d.counterpartyName} installment ${s.seqNo}",
                    s.totalDue ?: (s.principalDue + s.interestDue), d.currencyCode, "promoney://debts/${d.id}")
            }
        }
        runCatching { planning.plans() }.getOrDefault(emptyList()).filter { it.status == "active" }.forEach { p ->
            runCatching { planning.installments(p.id) }.getOrDefault(emptyList()).filter { it.status == "scheduled" || it.status == "billed" }.forEach { i ->
                val date = LocalDate.parse(i.dueDate)
                if (date in from..to) out += CalendarEvent(date, EventKind.EMI, "EMI ${i.seqNo}/${p.tenureMonths}",
                    i.amount ?: (i.principalComponent + i.markupComponent), null, "promoney://emi/${p.id}")
            }
        }
        return out.sortedBy { it.date }
    }
}
