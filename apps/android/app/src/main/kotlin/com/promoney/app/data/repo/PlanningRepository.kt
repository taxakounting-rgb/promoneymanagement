package com.promoney.app.data.repo

import com.promoney.app.data.local.CategoryEntity
import com.promoney.app.data.local.TxnEntity
import com.promoney.app.data.remote.BudgetCategoryDto
import com.promoney.app.data.remote.BudgetDto
import com.promoney.app.data.remote.CardStatementDto
import com.promoney.app.data.remote.CardSummaryDto
import com.promoney.app.data.remote.CommitteeDto
import com.promoney.app.data.remote.CommitteePaymentDto
import com.promoney.app.data.remote.CreditCardDto
import com.promoney.app.data.remote.DebtBalanceDto
import com.promoney.app.data.remote.DebtChargeDto
import com.promoney.app.data.remote.DebtDto
import com.promoney.app.data.remote.DebtPaymentDto
import com.promoney.app.data.remote.DebtScheduleDto
import com.promoney.app.data.remote.EmergencyFundDto
import com.promoney.app.data.remote.InstallmentDto
import com.promoney.app.data.remote.InstallmentPlanDto
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.remote.SavingsContributionDto
import com.promoney.app.data.remote.SavingsGoalDto
import com.promoney.app.data.remote.row
import com.promoney.core.finance.Amortization
import com.promoney.core.finance.Budgets
import com.promoney.core.finance.Committees
import kotlinx.coroutines.async
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Budgets, credit cards + EMI, personal debts, committees, savings goals, emergency fund (online; RLS-protected). */
@Singleton
class PlanningRepository @Inject constructor(private val remote: Remote, private val ledger: LedgerRepository) {

    // ------------------------------------------------------------------ budgets
    suspend fun budgets() = remote.list<BudgetDto>("budgets", orderBy = "created_at") { eq("is_template", false) }
    suspend fun budgetTemplates() = remote.list<BudgetDto>("budgets") { eq("is_template", true) }
    suspend fun budget(id: String) = remote.one<BudgetDto>("budgets", id)
    suspend fun budgetCategories(budgetId: String) = remote.list<BudgetCategoryDto>("budget_categories") { eq("budget_id", budgetId) }
    /** Category limits of every budget in one request (lists used to ask once per budget). */
    suspend fun allBudgetCategories(): Map<String, List<BudgetCategoryDto>> = remote.list<BudgetCategoryDto>("budget_categories").groupBy { it.budgetId }
    /** Every budget with its view, using two requests in all instead of one per budget. */
    suspend fun budgetViews(today: LocalDate = LocalDate.now()): List<BudgetView> {
        val (list, bcs) = kotlinx.coroutines.coroutineScope { val a = async { budgets() }; val b = async { allBudgetCategories() }; a.await() to b.await() }
        return list.map { budgetView(it, today, lines = bcs[it.id] ?: emptyList()) }
    }

    suspend fun createBudget(name: String, period: String, start: LocalDate, end: LocalDate?, currency: String, total: BigDecimal?,
                             rollover: Boolean, categoryLimits: Map<String, BigDecimal>, template: Boolean = false,
                             thresholds: List<Int> = listOf(50, 80, 100)): String {
        val id = Remote.newId()
        remote.insert("budgets", row("id" to id, "name" to name, "period" to period, "start_date" to start.toString(),
            "end_date" to end?.toString(), "currency_code" to currency, "total_limit" to total, "rollover_enabled" to rollover, "is_template" to template,
            "alert_thresholds" to thresholds.sorted()))
        categoryLimits.forEach { (cat, limit) ->
            remote.insert("budget_categories", row("id" to Remote.newId(), "budget_id" to id, "category_id" to cat, "limit_amount" to limit))
        }
        return id
    }

    suspend fun setCategoryLimit(budgetId: String, categoryId: String, limit: BigDecimal) {
        val existing = budgetCategories(budgetId).firstOrNull { it.categoryId == categoryId }
        if (existing == null) remote.insert("budget_categories", row("id" to Remote.newId(), "budget_id" to budgetId, "category_id" to categoryId, "limit_amount" to limit))
        else remote.update("budget_categories", existing.id, existing.version, row("limit_amount" to limit))
    }

    suspend fun removeCategoryLimit(bc: BudgetCategoryDto) = remote.softDelete("budget_categories", bc.id, bc.version)
    suspend fun archiveBudget(b: BudgetDto) = remote.update("budgets", b.id, b.version, row("status" to "archived"))
    suspend fun unarchiveBudget(b: BudgetDto) = remote.update("budgets", b.id, b.version, row("status" to "active"))
    suspend fun deleteBudget(b: BudgetDto) = remote.softDelete("budgets", b.id, b.version)

    /** Edit a budget's name, overall limit, rollover and alert levels (period and currency stay fixed so history stays comparable). */
    suspend fun updateBudget(b: BudgetDto, name: String, total: BigDecimal?, rollover: Boolean, thresholds: List<Int>) =
        remote.update("budgets", b.id, b.version, row("name" to name, "total_limit" to total, "rollover_enabled" to rollover,
            "alert_thresholds" to thresholds.sorted()))

    data class BudgetLine(val categoryId: String?, val name: String, val status: Budgets.Status, val carried: BigDecimal = BigDecimal.ZERO)
    data class BudgetView(
        val budget: BudgetDto, val period: Pair<LocalDate, LocalDate>, val total: Budgets.Status?, val lines: List<BudgetLine>,
        val carried: BigDecimal = BigDecimal.ZERO,
        /** Expenses and refunds in the period that count toward this budget, newest first. */
        val transactions: List<TxnEntity> = emptyList(),
        val daysLeft: Long = 0,
    ) {
        /** The figure that matters most: the overall limit, or the sum of the category limits when there is none. */
        val headline: Budgets.Status? get() = total ?: lines.takeIf { it.isNotEmpty() }?.let { ls ->
            Budgets.status(ls.fold(BigDecimal.ZERO) { a, l -> a + l.status.limit }, ls.fold(BigDecimal.ZERO) { a, l -> a + l.status.spent }, budget.alertThresholds)
        }
    }

    /**
     * Spent = expenses − refunds in the period, in the budget currency, for the category
     * and its subcategories (calc-spec §5). Transfers never count. Computed from the local ledger.
     * [offset] moves to earlier (negative) or later periods. With rollover on, the unspent part of the
     * previous period (never an overspend) is added to each limit.
     */
    suspend fun budgetView(b: BudgetDto, today: LocalDate = LocalDate.now(), offset: Long = 0, lines: List<BudgetCategoryDto>? = null): BudgetView {
        val kind = Budgets.Period.valueOf(b.period.uppercase())
        val start = LocalDate.parse(b.startDate); val end = b.endDate?.let(LocalDate::parse)
        val ref = Budgets.shift(kind, today, offset)
        val period = Budgets.currentPeriod(kind, start, ref, end)
        val cats = ledger.categoriesNow()
        val bcs = lines ?: budgetCategories(b.id)
        val trees = bcs.associate { it.categoryId to subtree(it.categoryId, cats) }

        suspend fun spentIn(p: Pair<LocalDate, LocalDate>): Pair<List<TxnEntity>, (Set<String>?) -> BigDecimal> {
            val txns = ledger.transactionsBetween(p.first, p.second).filter { it.currencyCode == b.currencyCode && (it.kind == "expense" || it.kind == "refund") }
            return txns to { ids -> txns.filter { ids == null || it.categoryId in ids }.fold(BigDecimal.ZERO) { s, t ->
                if (t.kind == "expense") s + BigDecimal(t.amount) else s - BigDecimal(t.amount) } }
        }

        val (txns, spent) = spentIn(period)
        // Rollover looks back one period, and only if that period belongs to the budget (not before it started).
        val prev = if (b.rolloverEnabled && kind != Budgets.Period.CUSTOM)
            Budgets.currentPeriod(kind, start, Budgets.shift(kind, ref, -1), end).takeIf { !it.second.isBefore(start) }?.let { spentIn(it).second } else null
        fun carried(limit: BigDecimal, ids: Set<String>?) = prev?.let { Budgets.carryOver(Budgets.status(limit, it(ids), b.alertThresholds)) } ?: BigDecimal.ZERO

        val lines = bcs.map { bc ->
            val ids = trees.getValue(bc.categoryId); val c = carried(bc.limitAmount, ids)
            BudgetLine(bc.categoryId, cats.firstOrNull { it.id == bc.categoryId }?.name ?: "Category",
                Budgets.status(bc.limitAmount + c, spent(ids), b.alertThresholds), c)
        }
        val totalCarry = b.totalLimit?.let { carried(it, null) } ?: BigDecimal.ZERO
        val total = b.totalLimit?.let { Budgets.status(it + totalCarry, spent(null), b.alertThresholds) }
        val tracked = if (b.totalLimit != null) null else trees.values.flatten().toSet()
        val counted = txns.filter { tracked == null || it.categoryId in tracked }
            .sortedWith(compareByDescending<TxnEntity> { it.txnDate }.thenByDescending { it.createdAt ?: "" }.thenByDescending { it.id })
        return BudgetView(b, period, total, lines, totalCarry, counted, Budgets.daysLeft(period, today))
    }

    private fun subtree(root: String, cats: List<CategoryEntity>): Set<String> {
        val out = mutableSetOf(root); var grew = true
        while (grew) { grew = cats.filter { it.parentId in out && it.id !in out }.map { out.add(it.id) }.isNotEmpty() }
        return out
    }

    // ------------------------------------------------------------------ credit cards
    suspend fun cardSummaries() = remote.list<CardSummaryDto>("credit_card_summary", live = false)
    suspend fun cards() = remote.list<CreditCardDto>("credit_cards")
    suspend fun card(id: String) = remote.one<CreditCardDto>("credit_cards", id)
    suspend fun statements(cardId: String) = remote.list<CardStatementDto>("card_statements", orderBy = "statement_date", ascending = false) { eq("card_id", cardId) }
    suspend fun updateCard(c: CreditCardDto, limit: BigDecimal, statementDay: Int, dueDays: Int?, apr: BigDecimal?, minPct: BigDecimal?) =
        remote.update("credit_cards", c.id, c.version, row("credit_limit" to limit, "statement_day" to statementDay, "payment_due_days" to (dueDays ?: 20),
            "interest_rate_apr" to apr, "min_payment_percent" to (minPct ?: BigDecimal(5))))

    // ------------------------------------------------------------------ EMI plans
    suspend fun plans(cardId: String? = null) = remote.list<InstallmentPlanDto>("card_installment_plans", orderBy = "first_due_date") {
        if (cardId != null) eq("card_id", cardId)
    }
    suspend fun plan(id: String) = remote.one<InstallmentPlanDto>("card_installment_plans", id)
    suspend fun installments(planId: String) = remote.list<InstallmentDto>("card_installments", orderBy = "seq_no") { eq("plan_id", planId) }

    /**
     * Converts a card purchase into an EMI plan. The purchase stays ONE expense
     * (D-04: principal recognised on the purchase date); markup is recognised per
     * billed installment. Schedule rows come from the shared amortisation engine.
     */
    suspend fun createPlan(cardId: String, purchaseTxnId: String, principal: BigDecimal, annualRate: BigDecimal, months: Int, firstDue: LocalDate,
                           method: Amortization.Method, processingFee: BigDecimal, currency: String): String {
        val places = ledger.minorUnits(currency)
        val rows = Amortization.schedule(principal, annualRate, months, firstDue, places, method)
        val id = Remote.newId()
        val markup = rows.fold(BigDecimal.ZERO) { s, r -> s + r.interest }
        remote.insert("card_installment_plans", row("id" to id, "card_id" to cardId, "purchase_transaction_id" to purchaseTxnId,
            "principal" to principal, "rate_method" to method.apiValue, "annual_rate" to annualRate, "tenure_months" to months,
            "monthly_installment" to rows.first().installment, "total_markup" to markup, "processing_fee" to processingFee,
            "first_due_date" to firstDue.toString()))
        rows.forEach { r ->
            remote.insert("card_installments", row("id" to Remote.newId(), "plan_id" to id, "seq_no" to r.seqNo, "due_date" to r.dueDate.toString(),
                "principal_component" to r.principal, "markup_component" to r.interest))
        }
        return id
    }

    /** Early settlement: remaining principal (+ optional fee); unbilled future markup is cancelled. */
    suspend fun settlePlanEarly(p: InstallmentPlanDto, settlementAmount: BigDecimal) {
        installments(p.id).filter { it.status == "scheduled" }.forEach { remote.update("card_installments", it.id, it.version, row("status" to "cancelled")) }
        remote.update("card_installment_plans", p.id, p.version, row("status" to "settled_early", "settlement_amount" to settlementAmount,
            "settled_at" to java.time.Instant.now().toString()))
    }

    // ------------------------------------------------------------------ debts
    suspend fun debts() = remote.list<DebtDto>("debts", orderBy = "start_date", ascending = false)
    suspend fun debt(id: String) = remote.one<DebtDto>("debts", id)
    suspend fun debtBalances() = remote.list<DebtBalanceDto>("debt_balances", live = false)
    suspend fun debtSchedule(id: String) = remote.list<DebtScheduleDto>("debt_schedule", orderBy = "seq_no") { eq("debt_id", id) }
    suspend fun debtPayments(id: String) = remote.list<DebtPaymentDto>("debt_payments", orderBy = "payment_date", ascending = false) { eq("debt_id", id) }

    suspend fun debtCharges(id: String) = remote.list<DebtChargeDto>("debt_charges", orderBy = "charge_date", ascending = false) { eq("debt_id", id) }

    /**
     * Adds a debt in one server step (with its installment schedule). With [moveMoney] and an account, the borrowed
     * money goes into that account (or the lent money leaves it).
     */
    suspend fun createDebt(direction: String, type: String, counterparty: String, email: String?, currency: String, principal: BigDecimal,
                           start: LocalDate, due: LocalDate?, method: String, rate: BigDecimal?, tenure: Int?, firstDue: LocalDate?,
                           linkedAccountId: String?, notes: String?, moveMoney: Boolean = false): String {
        val id = Remote.newId()
        remote.rpc("create_debt", row("p_id" to id, "p_direction" to direction, "p_type" to type, "p_name" to counterparty,
            "p_email" to email, "p_currency" to currency, "p_principal" to principal, "p_start" to start.toString(),
            "p_due" to due?.toString(), "p_method" to method, "p_rate" to rate, "p_tenure" to tenure,
            "p_first_due" to firstDue?.toString(), "p_account" to linkedAccountId, "p_notes" to notes,
            "p_move_money" to (moveMoney && linkedAccountId != null), "p_txn_id" to Remote.newId()))
        if (moveMoney && linkedAccountId != null) ledger.syncNow()
        return id
    }

    /** Details always change; amount, dates, interest and account only while nothing has been paid (debt_has_payments). */
    suspend fun updateDebt(id: String, type: String, counterparty: String, email: String?, principal: BigDecimal, start: LocalDate, due: LocalDate?,
                           method: String, rate: BigDecimal?, tenure: Int?, firstDue: LocalDate?, linkedAccountId: String?, notes: String?) {
        remote.rpc("update_debt", row("p_id" to id, "p_type" to type, "p_name" to counterparty, "p_email" to email, "p_principal" to principal,
            "p_start" to start.toString(), "p_due" to due?.toString(), "p_method" to method, "p_rate" to rate, "p_tenure" to tenure,
            "p_first_due" to firstDue?.toString(), "p_account" to linkedAccountId, "p_notes" to notes))
        ledger.syncNow()
    }

    /** Removes the debt with its payments, charges, schedule and every account entry they made. */
    suspend fun deleteDebt(id: String) { remote.rpc("delete_debt", row("p_id" to id)); ledger.syncNow() }

    /** Server allocates interest first, then principal; updates the linked account in the same transaction. */
    suspend fun recordDebtPayment(debtId: String, amount: BigDecimal, date: LocalDate, accountId: String?, earlySettlement: Boolean, notes: String?) {
        remote.rpc("record_debt_payment", row("p_payment_id" to Remote.newId(), "p_debt_id" to debtId, "p_amount" to amount,
            "p_payment_date" to date.toString(), "p_account_id" to accountId, "p_is_early_settlement" to earlySettlement, "p_notes" to notes,
            "p_principal_txn_id" to Remote.newId(), "p_interest_txn_id" to Remote.newId(), "p_charges_txn_id" to Remote.newId()))
        ledger.syncNow()
    }

    /** Replaces a payment with the corrected one (its account entries are rebuilt). */
    suspend fun updateDebtPayment(paymentId: String, amount: BigDecimal, date: LocalDate, accountId: String?, earlySettlement: Boolean, notes: String?) {
        remote.rpc("update_debt_payment", row("p_id" to paymentId, "p_new_id" to Remote.newId(), "p_amount" to amount,
            "p_payment_date" to date.toString(), "p_account_id" to accountId, "p_is_early_settlement" to earlySettlement, "p_notes" to notes))
        ledger.syncNow()
    }

    suspend fun deleteDebtPayment(paymentId: String) { remote.rpc("delete_debt_payment", row("p_id" to paymentId)); ledger.syncNow() }

    suspend fun addDebtCharge(debtId: String, amount: BigDecimal, date: LocalDate, description: String) =
        remote.insert("debt_charges", row("id" to Remote.newId(), "debt_id" to debtId, "amount" to amount, "charge_date" to date.toString(), "description" to description))

    suspend fun updateDebtCharge(id: String, amount: BigDecimal, date: LocalDate, description: String) {
        remote.rpc("update_debt_charge", row("p_id" to id, "p_amount" to amount, "p_date" to date.toString(), "p_description" to description))
    }

    suspend fun deleteDebtCharge(id: String) { remote.rpc("delete_debt_charge", row("p_id" to id)) }

    suspend fun setDebtStatus(d: DebtDto, status: String) = remote.update("debts", d.id, d.version, row("status" to status))

    // ------------------------------------------------------------------ committees (ROSCA / "BC")
    suspend fun committees() = remote.list<CommitteeDto>("committees", orderBy = "start_date", ascending = false)
    suspend fun committee(id: String) = remote.one<CommitteeDto>("committees", id)
    suspend fun committeePayments(committeeId: String? = null) =
        remote.list<CommitteePaymentDto>("committee_payments", orderBy = "round_no") { if (committeeId != null) eq("committee_id", committeeId) }

    data class CommitteeView(val committee: CommitteeDto, val payments: List<CommitteePaymentDto>, val summary: Committees.Summary) {
        val payout: CommitteePaymentDto? get() = payments.firstOrNull { it.kind == "payout" }
    }

    fun committeeView(c: CommitteeDto, payments: List<CommitteePaymentDto>, today: LocalDate = LocalDate.now()): CommitteeView {
        val mine = payments.filter { it.committeeId == c.id }
        val contributions = mine.filter { it.kind == "contribution" }
        val summary = Committees.summary(LocalDate.parse(c.startDate), Committees.Frequency.of(c.frequency), c.membersCount, c.installmentAmount,
            c.myPayoutRound, contributions.map { it.roundNo }.toSet(), contributions.fold(BigDecimal.ZERO) { s, p -> s + p.amount },
            mine.firstOrNull { it.kind == "payout" }?.amount, today)
        return CommitteeView(c, mine, summary)
    }

    /** All committees with their progress, loaded in two calls. */
    suspend fun committeeViews(): List<CommitteeView> = kotlinx.coroutines.coroutineScope {
        val cs = async { committees() }
        val ps = async { committeePayments() }
        val payments = ps.await()
        cs.await().map { committeeView(it, payments) }
    }

    /**
     * Creates the committee and its own account on the server. Rounds already paid (and the pot,
     * if already received) are recorded without moving money today.
     */
    suspend fun createCommittee(name: String, currency: String, installment: BigDecimal, members: Int, frequency: String, start: LocalDate,
                                myRound: Int, organizer: String?, iAmOrganizer: Boolean, roundsPaid: Int, potReceived: Boolean, notes: String?): String {
        val id = Remote.newId()
        remote.rpc("create_committee", row("p_id" to id, "p_name" to name, "p_currency" to currency, "p_installment" to installment,
            "p_members" to members, "p_frequency" to frequency, "p_start" to start.toString(), "p_my_round" to myRound,
            "p_organizer_name" to organizer, "p_i_am_organizer" to iAmOrganizer, "p_rounds_already_paid" to roundsPaid,
            "p_payout_already_received" to potReceived, "p_notes" to notes))
        ledger.syncNow()
        return id
    }

    /** Installment = transfer from [accountId] into the committee account; payout = transfer out of it into [accountId]. */
    suspend fun recordCommitteePayment(committeeId: String, kind: String, round: Int, accountId: String, amount: BigDecimal, date: LocalDate, notes: String?) {
        remote.rpc("record_committee_payment", row("p_id" to Remote.newId(), "p_committee_id" to committeeId, "p_kind" to kind, "p_round" to round,
            "p_account_id" to accountId, "p_amount" to amount, "p_date" to date.toString(), "p_notes" to notes))
        ledger.syncNow()
    }

    /** Edits a committee; rounds already recorded must still fit the members count (invalid_committee). */
    suspend fun updateCommittee(id: String, name: String, installment: BigDecimal, members: Int, frequency: String, start: LocalDate, myRound: Int,
                                organizer: String?, iAmOrganizer: Boolean, notes: String?) {
        remote.rpc("update_committee", row("p_id" to id, "p_name" to name, "p_installment" to installment, "p_members" to members,
            "p_frequency" to frequency, "p_start" to start.toString(), "p_my_round" to myRound, "p_organizer_name" to organizer,
            "p_i_am_organizer" to iAmOrganizer, "p_notes" to notes))
        ledger.syncNow()
    }

    suspend fun deleteCommitteePayment(id: String) { remote.rpc("delete_committee_payment", row("p_id" to id)); ledger.syncNow() }
    suspend fun deleteCommittee(id: String) { remote.rpc("delete_committee", row("p_id" to id)); ledger.syncNow() }
    suspend fun setCommitteeStatus(c: CommitteeDto, status: String) = remote.update("committees", c.id, c.version, row("status" to status))

    // ------------------------------------------------------------------ savings
    suspend fun goals() = remote.list<SavingsGoalDto>("savings_goals", orderBy = "created_at")
    suspend fun goal(id: String) = remote.one<SavingsGoalDto>("savings_goals", id)
    suspend fun contributions(goalId: String) = remote.list<SavingsContributionDto>("savings_contributions", orderBy = "contribution_date", ascending = false) { eq("goal_id", goalId) }
    /** Contributions of every goal in one request, grouped by goal (lists used to ask once per goal). */
    suspend fun allContributions(): Map<String, List<SavingsContributionDto>> =
        remote.list<SavingsContributionDto>("savings_contributions", orderBy = "contribution_date", ascending = false).groupBy { it.goalId }

    suspend fun createGoal(name: String, type: String, currency: String, target: BigDecimal, opening: BigDecimal, targetDate: LocalDate?,
                           monthly: BigDecimal?, linkedAccountId: String?): String {
        val id = Remote.newId()
        remote.insert("savings_goals", row("id" to id, "name" to name, "goal_type" to type, "currency_code" to currency, "target_amount" to target,
            "opening_amount" to opening, "target_date" to targetDate?.toString(), "monthly_target" to monthly, "linked_account_id" to linkedAccountId))
        return id
    }

    suspend fun updateGoal(g: SavingsGoalDto, name: String, target: BigDecimal, targetDate: LocalDate?, monthly: BigDecimal?, status: String) =
        remote.update("savings_goals", g.id, g.version, row("name" to name, "target_amount" to target, "target_date" to targetDate?.toString(),
            "monthly_target" to monthly, "status" to status))

    /** Savings balance = opening + Σ contributions − Σ withdrawals (calc-spec). The DB rejects over-withdrawal. */
    suspend fun setGoalStatus(g: SavingsGoalDto, status: String) = remote.update("savings_goals", g.id, g.version, row("status" to status))
    suspend fun contribute(goalId: String, kind: String, amount: BigDecimal, date: LocalDate, notes: String?) =
        remote.insert("savings_contributions", row("id" to Remote.newId(), "goal_id" to goalId, "kind" to kind, "amount" to amount,
            "contribution_date" to date.toString(), "notes" to notes))

    fun goalBalance(g: SavingsGoalDto, cs: List<SavingsContributionDto>): BigDecimal =
        cs.fold(g.openingAmount ?: BigDecimal.ZERO) { s, c -> if (c.kind == "withdrawal") s - c.amount else s + c.amount }

    suspend fun emergencyFund(): Pair<EmergencyFundDto, SavingsGoalDto>? {
        val ef = remote.list<EmergencyFundDto>("emergency_funds").firstOrNull() ?: return null
        val g = goal(ef.savingsGoalId) ?: return null
        return ef to g
    }

    suspend fun createEmergencyFund(currency: String, targetMonths: BigDecimal, basis: String, manualExpense: BigDecimal?, target: BigDecimal, opening: BigDecimal): String {
        val goalId = createGoal("Emergency fund", "emergency", currency, target, opening, null, null, null)
        remote.insert("emergency_funds", row("id" to Remote.newId(), "savings_goal_id" to goalId, "target_months" to targetMonths,
            "expense_basis" to basis, "manual_monthly_expense" to manualExpense))
        return goalId
    }

    /** Changes how many months the fund covers and how monthly expenses are measured; the goal's target follows. */
    suspend fun updateEmergencyFund(fund: EmergencyFundDto, goal: SavingsGoalDto, targetMonths: BigDecimal, basis: String, manualExpense: BigDecimal?, target: BigDecimal) {
        remote.update("emergency_funds", fund.id, fund.version, row("target_months" to targetMonths, "expense_basis" to basis,
            "manual_monthly_expense" to if (basis == "manual") manualExpense else null))
        if (target.compareTo(goal.targetAmount) != 0) remote.update("savings_goals", goal.id, goal.version, row("target_amount" to target))
    }

    /** Removes the emergency fund and its savings goal (soft delete; no money moves). */
    suspend fun deleteEmergencyFund(fund: EmergencyFundDto, goal: SavingsGoalDto) {
        remote.softDelete("emergency_funds", fund.id, fund.version)
        remote.softDelete("savings_goals", goal.id, goal.version)
    }

    /** Average monthly net expenses over the last [months] full months (local ledger, given currency). */
    suspend fun avgMonthlyExpenses(currency: String, months: Int, today: LocalDate = LocalDate.now()): BigDecimal {
        val end = today.withDayOfMonth(1).minusDays(1)
        val start = end.withDayOfMonth(1).minusMonths((months - 1).toLong())
        val total = ledger.transactionsBetween(start, end).filter { it.currencyCode == currency }.fold(BigDecimal.ZERO) { s, t ->
            when (t.kind) { "expense" -> s + BigDecimal(t.amount); "refund" -> s - BigDecimal(t.amount); else -> s }
        }
        return total.divide(BigDecimal(months), ledger.minorUnits(currency), java.math.RoundingMode.HALF_EVEN)
    }
}
