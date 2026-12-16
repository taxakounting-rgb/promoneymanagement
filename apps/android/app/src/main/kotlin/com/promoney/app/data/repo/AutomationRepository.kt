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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.json.JsonObject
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
        // interval_count is NOT NULL (default 1): sending JSON null would override the default and fail the insert.
        val id = Remote.newId()
        val first = Recurrence.next(Recurrence.Rule(Recurrence.Frequency.of(frequency), start, end, interval ?: 1,
            unit?.let { u -> Recurrence.Unit.entries.first { it.apiValue == u } }), start)
        remote.insert("recurring_rules", row("id" to id, "name" to name, "rule_type" to type, "frequency" to frequency, "start_date" to start.toString(),
            "end_date" to end?.toString(), "interval_count" to (interval ?: 1), "interval_unit" to unit, "kind" to kind, "account_id" to accountId,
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
        // A bill without a fixed amount is a reminder-only schedule (the database requires an amount on posting rules).
        val ruleId = createRule(name, if (amount == null) "reminder" else "bill", frequency, firstDue, null, null, null, "expense", accountId, amount, currency, categoryId, name)
        val id = Remote.newId()
        remote.insert("bills", row("id" to id, "name" to name, "bill_type" to type, "expected_amount" to amount, "currency_code" to currency,
            "account_id" to accountId, "category_id" to categoryId, "recurring_rule_id" to ruleId, "consumer_ref" to consumerRef, "reminder_days" to reminderDays))
        return id
    }

    /** Pay a bill = record the expense for its next unpaid due date and advance its schedule. */
    suspend fun payBill(b: BillDto, amount: BigDecimal, accountId: String, date: LocalDate) {
        val r = rule(b.recurringRuleId) ?: throw IllegalArgumentException("not_found")
        markPaid(r, amount, accountId, b.currencyCode, b.categoryId, b.name, date)
    }

    /** Pay a subscription's next renewal now (one tap): same as a bill. */
    suspend fun paySubscription(s: SubscriptionDto, amount: BigDecimal, accountId: String, date: LocalDate) {
        val r = rule(s.recurringRuleId) ?: throw IllegalArgumentException("not_found")
        markPaid(r, amount, accountId, s.currencyCode, r.categoryId, s.name, date)
    }

    /** The next unpaid due date of a bill/subscription schedule (can be in the past when overdue). */
    fun billDue(r: RecurringRuleDto, today: LocalDate = LocalDate.now()): LocalDate? {
        if (r.status != "active") return null
        val paused = r.pausedUntil?.let(LocalDate::parse)?.plusDays(1)
        val next = r.nextOccurrence?.let(LocalDate::parse) ?: return nextDue(r, today)
        return if (paused != null && next < paused) Recurrence.next(toRule(r), paused) else next
    }

    /** One id per (schedule, due date): a retry, a second device or the automatic run can never record it twice. */
    private fun occurrenceId(ruleId: String, due: LocalDate) = java.util.UUID.nameUUIDFromBytes("pm-occurrence:$ruleId:$due".toByteArray()).toString()

    private suspend fun markPaid(r: RecurringRuleDto, amount: BigDecimal, accountId: String, currency: String, categoryId: String?, name: String, paidOn: LocalDate) {
        val due = billDue(r) ?: paidOn
        ledger.addTransaction(LedgerRepository.NewTxn("expense", accountId, amount, currency, paidOn, categoryId, name,
            source = "recurring", id = occurrenceId(r.id, due), recurringRuleId = r.id))
        advance(r.id, due)
    }

    /**
     * Moves a bill/subscription schedule past [paidDue] (next month for a monthly bill). Re-reads the
     * schedule and retries if another device or the automatic run changed it in the meantime, so a
     * paid bill always shows its next due date.
     */
    private suspend fun advance(ruleId: String, paidDue: LocalDate): LocalDate? {
        repeat(3) {
            val r = rule(ruleId) ?: return null
            val cur = r.nextOccurrence?.let(LocalDate::parse)
            val after = Recurrence.next(toRule(r), paidDue.plusDays(1))
            if (cur != null && after != null && cur >= after) return cur      // already moved on
            val ok = runCatching { remote.update("recurring_rules", r.id, r.version, row("next_occurrence" to after?.toString(), "last_generated" to paidDue.toString())) }.isSuccess
            if (ok) return after
        }
        return null
    }

    /** Edits a bill and its schedule. A new due date or frequency restarts the schedule from that date. */
    suspend fun updateBill(b: BillDto, name: String, type: String, amount: BigDecimal?, accountId: String?, categoryId: String?,
                           frequency: String, nextDue: LocalDate, consumerRef: String?) {
        remote.update("bills", b.id, b.version, row("name" to name, "bill_type" to type, "expected_amount" to amount, "account_id" to accountId,
            "category_id" to categoryId, "consumer_ref" to consumerRef))
        val r = rule(b.recurringRuleId) ?: return
        val reschedule = r.frequency != frequency || billDue(r) != nextDue
        var values = row("name" to name, "description" to name, "rule_type" to if (amount == null) "reminder" else "bill", "amount" to amount,
            "account_id" to accountId, "category_id" to categoryId, "frequency" to frequency)
        if (reschedule) values = JsonObject(values + row("start_date" to nextDue.toString(), "next_occurrence" to nextDue.toString()))
        remote.update("recurring_rules", r.id, r.version, values)
    }

    /** Deletes a bill and its schedule. Expenses already recorded for it stay in your transactions. */
    suspend fun deleteBill(b: BillDto) {
        remote.softDelete("bills", b.id, b.version)
        rule(b.recurringRuleId)?.let { runCatching { remote.softDelete("recurring_rules", it.id, it.version) } }
    }

    /** Deletes a subscription and its renewal schedule; past charges stay. */
    suspend fun deleteSubscription(s: SubscriptionDto) {
        remote.softDelete("subscriptions", s.id, s.version)
        rule(s.recurringRuleId)?.let { runCatching { remote.softDelete("recurring_rules", it.id, it.version) } }
    }

    /** Edits a subscription's name and billing cycle (price changes go through [changePrice] so history is kept). */
    suspend fun updateSubscription(s: SubscriptionDto, name: String, frequency: String, nextRenewal: LocalDate) {
        if (name != s.name) remote.update("subscriptions", s.id, s.version, row("name" to name))
        val r = rule(s.recurringRuleId) ?: return
        val reschedule = r.frequency != frequency || billDue(r) != nextRenewal
        var values = row("name" to name, "description" to name, "frequency" to frequency)
        if (reschedule) values = JsonObject(values + row("start_date" to nextRenewal.toString(), "next_occurrence" to nextRenewal.toString()))
        remote.update("recurring_rules", r.id, r.version, values)
    }

    /**
     * Bills and subscriptions with a fixed amount and a "pay from" account are recorded as expenses on their due
     * date automatically (catching up on any missed ones). Runs when the app opens and once a day in the background.
     * Returns how many expenses were recorded.
     */
    suspend fun processDue(today: LocalDate = LocalDate.now()): Int {
        val rules = rules().filter { it.status == "active" }.associateBy { it.id }
        data class Item(val ruleId: String, val name: String, val amount: BigDecimal?, val currency: String, val accountId: String?, val categoryId: String?, val notBefore: LocalDate?)
        val items = bills().filter { it.status == "active" }.map { Item(it.recurringRuleId, it.name, it.expectedAmount, it.currencyCode, it.accountId, it.categoryId, null) } +
            subscriptions().filter { it.status == "active" || it.status == "trial" }.map { s ->
                Item(s.recurringRuleId, s.name, s.amount, s.currencyCode, s.accountId, null, s.trialEndsOn?.let(LocalDate::parse))
            }
        var posted = 0
        for (it in items) {
            val r = rules[it.ruleId] ?: continue
            val amount = it.amount ?: r.amount ?: continue
            val account = it.accountId ?: r.accountId ?: continue
            var due = billDue(r, today) ?: continue
            var last: LocalDate? = null
            var guard = 0
            while (due <= today && guard++ < 24) {
                if (it.notBefore == null || due >= it.notBefore) {
                    val ok = runCatching {
                        ledger.addTransaction(LedgerRepository.NewTxn("expense", account, amount, it.currency, due, it.categoryId ?: r.categoryId, it.name,
                            source = "recurring", id = occurrenceId(r.id, due), recurringRuleId = r.id))
                    }.isSuccess
                    if (!ok) break
                    posted++
                }
                last = due
                due = Recurrence.next(toRule(r), due.plusDays(1)) ?: break
            }
            if (last != null) advance(r.id, last)
        }
        return posted
    }

    suspend fun setBillStatus(b: BillDto, status: String) {
        remote.update("bills", b.id, b.version, row("status" to status))
        // Back to active: start from the next due date, so the paused months are not recorded as expenses.
        if (status == "active") rule(b.recurringRuleId)?.let { restartFromToday(it) }
    }

    private suspend fun restartFromToday(r: RecurringRuleDto) {
        val next = Recurrence.next(toRule(r), LocalDate.now()) ?: return
        val cur = r.nextOccurrence?.let(LocalDate::parse)
        if (cur == null || cur < LocalDate.now()) runCatching { remote.update("recurring_rules", r.id, r.version, row("next_occurrence" to next.toString())) }
    }

    suspend fun setBillAccount(b: BillDto, r: RecurringRuleDto?, accountId: String?) {
        remote.update("bills", b.id, b.version, row("account_id" to accountId))
        r?.let { remote.update("recurring_rules", it.id, it.version, row("account_id" to accountId)) }
    }

    suspend fun setSubscriptionAccount(s: SubscriptionDto, r: RecurringRuleDto?, accountId: String?) {
        remote.update("subscriptions", s.id, s.version, row("account_id" to accountId))
        r?.let { remote.update("recurring_rules", it.id, it.version, row("account_id" to accountId)) }
    }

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
    suspend fun changePrice(s: SubscriptionDto, newAmount: BigDecimal) {
        remote.update("subscriptions", s.id, s.version, row("amount" to newAmount))
        rule(s.recurringRuleId)?.let { runCatching { remote.update("recurring_rules", it.id, it.version, row("amount" to newAmount)) } }   // calendar and reminders show the new price
    }
    /** Undo a cancellation: the subscription and its renewal schedule become active again. */
    suspend fun reactivateSubscription(s: SubscriptionDto, rule: RecurringRuleDto?) {
        remote.update("subscriptions", s.id, s.version, row("status" to "active", "cancelled_at" to null))
        rule?.let { resume(it); this.rule(it.id)?.let { fresh -> restartFromToday(fresh) } }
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
    enum class EventKind { BILL, SUBSCRIPTION, SALARY, RECURRING, CARD_STATEMENT, CARD_DUE, LOAN, EMI, SAVINGS, COMMITTEE }
    data class CalendarEvent(val date: LocalDate, val kind: EventKind, val title: String, val amount: BigDecimal?, val currency: String?, val deepLink: String,
                             val inflow: Boolean = false, val billId: String? = null, val subscriptionId: String? = null)

    /** Every dated financial event in [from, to]: bills, renewals, salary, card statement/due dates, loan installments, EMIs, committee rounds. */
    suspend fun calendar(from: LocalDate, to: LocalDate): List<CalendarEvent> = kotlinx.coroutines.coroutineScope {
        // Independent reads run together; schedules per debt / plan are fetched in parallel too.
        val rulesA = async { rules().filter { it.status == "active" } }
        val billsA = async { bills() }
        val subsA = async { subscriptions() }
        val cardsA = async { runCatching { planning.cards() }.getOrDefault(emptyList()) }
        val debtsA = async {
            runCatching { planning.debts() }.getOrDefault(emptyList()).filter { it.status == "active" }
                .map { d -> async { d to runCatching { planning.debtSchedule(d.id) }.getOrDefault(emptyList()) } }.awaitAll()
        }
        val plansA = async {
            runCatching { planning.plans() }.getOrDefault(emptyList()).filter { it.status == "active" }
                .map { p -> async { p to runCatching { planning.installments(p.id) }.getOrDefault(emptyList()) } }.awaitAll()
        }
        val committeesA = async { runCatching { planning.committeeViews() }.getOrDefault(emptyList()).filter { it.committee.status == "active" } }
        val out = mutableListOf<CalendarEvent>()
        val bills = billsA.await().associateBy { it.recurringRuleId }
        val subs = subsA.await().associateBy { it.recurringRuleId }
        // A paused/archived bill or a paused/cancelled subscription keeps its rule row, so skip it here:
        // otherwise it would still show in the calendar and trigger due reminders.
        val silenced = bills.values.filter { it.status != "active" }.map { it.recurringRuleId } +
            subs.values.filter { it.status != "active" && it.status != "trial" }.map { it.recurringRuleId }
        for (r in rulesA.await()) if (r.id !in silenced) for (d in Recurrence.between(toRule(r), from, to)) {
            // Bills and subscriptions: dates before the next unpaid one are already paid, so they are not shown or reminded.
            if ((bills.containsKey(r.id) || subs.containsKey(r.id)) && r.nextOccurrence != null && d < LocalDate.parse(r.nextOccurrence)) continue
            val kind = when {
                bills.containsKey(r.id) -> EventKind.BILL
                subs.containsKey(r.id) -> EventKind.SUBSCRIPTION
                r.ruleType == "expected_income" || (r.kind == "income" && r.name.contains("salary", true)) -> EventKind.SALARY
                r.ruleType == "savings" -> EventKind.SAVINGS
                else -> EventKind.RECURRING
            }
            val link = bills[r.id]?.let { "promoney://bills/${it.id}" } ?: subs[r.id]?.let { "promoney://subscriptions/${it.id}" } ?: "promoney://recurring"
            out += CalendarEvent(d, kind, r.name, r.amount, r.currencyCode, link, inflow = r.kind == "income",
                billId = bills[r.id]?.id, subscriptionId = subs[r.id]?.id)
        }
        cardsA.await().forEach { c ->
            var m = from.withDayOfMonth(1)
            while (m <= to) {
                val stmt = m.withDayOfMonth(minOf(c.statementDay, m.lengthOfMonth()))
                if (stmt in from..to) out += CalendarEvent(stmt, EventKind.CARD_STATEMENT, "${c.bankName} statement", null, null, "promoney://cards/${c.id}")
                val due = stmt.plusDays((c.paymentDueDays ?: 20).toLong())
                if (due in from..to) out += CalendarEvent(due, EventKind.CARD_DUE, "${c.bankName} payment due", null, null, "promoney://cards/${c.id}")
                m = m.plusMonths(1)
            }
        }
        debtsA.await().forEach { (d, schedule) ->
            schedule.filter { it.status != "paid" }.forEach { s ->
                val date = LocalDate.parse(s.dueDate)
                if (date in from..to) out += CalendarEvent(date, EventKind.LOAN, "${d.counterpartyName} installment ${s.seqNo}",
                    s.totalDue ?: (s.principalDue + s.interestDue), d.currencyCode, "promoney://debts/${d.id}")
            }
        }
        plansA.await().forEach { (p, installments) ->
            installments.filter { it.status == "scheduled" || it.status == "billed" }.forEach { i ->
                val date = LocalDate.parse(i.dueDate)
                if (date in from..to) out += CalendarEvent(date, EventKind.EMI, "EMI ${i.seqNo}/${p.tenureMonths}",
                    i.amount ?: (i.principalComponent + i.markupComponent), null, "promoney://emi/${p.id}")
            }
        }
        committeesA.await().forEach { v ->
            val c = v.committee
            // Unpaid installments (overdue ones stay visible until paid) and the pot on the user's turn.
            v.summary.rounds.filter { it.state != com.promoney.core.finance.Committees.RoundState.PAID && it.date in from..to }.forEach { rd ->
                out += CalendarEvent(rd.date, EventKind.COMMITTEE, "${c.name} round ${rd.no}/${c.membersCount}", c.installmentAmount, c.currencyCode,
                    "promoney://committees/${c.id}")
            }
            if (!v.summary.payoutReceived && v.summary.myTurnDate in from..to)
                out += CalendarEvent(v.summary.myTurnDate, EventKind.COMMITTEE, "${c.name} pot (your turn)", v.summary.pot, c.currencyCode,
                    "promoney://committees/${c.id}", inflow = true)
        }
        out.sortedBy { it.date }
    }
}
