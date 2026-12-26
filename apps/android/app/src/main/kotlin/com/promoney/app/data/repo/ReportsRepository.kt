package com.promoney.app.data.repo

import com.promoney.app.data.local.signedAccountAmount
import com.promoney.core.export.Table
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Every report is built ONCE as a Table of exact BigDecimals. The screen, PDF,
 * XLSX and CSV all render that same Table, so exported figures always equal the
 * stored values (testing-strategy: "PDF/XLSX export values exactly match").
 */
@Singleton
class ReportsRepository @Inject constructor(
    private val ledger: LedgerRepository,
    private val planning: PlanningRepository,
    private val automation: AutomationRepository,
    private val account: AccountRepository,
) {
    enum class Kind(val title: String) {
        INCOME("Income by category"), EXPENSES("Expenses by category"), CASH_FLOW("Cash flow by month"), NET_WORTH("Net worth"),
        STATEMENT("Account statement"), CARDS("Credit cards"), DEBTS("Debts & loans"), BUDGETS("Budgets"), SAVINGS("Savings goals"),
        SUBSCRIPTIONS("Subscriptions"), FAMILY("Family shared expenses"), TAX("Annual tax summary"),
    }

    data class Params(val from: LocalDate, val to: LocalDate, val currency: String, val accountId: String? = null)

    private suspend fun catName(): (String?) -> String {
        val cats = ledger.categoriesNow().associateBy { it.id }
        return { id -> var c = id?.let(cats::get); if (c == null) "Uncategorised" else { while (c!!.parentId != null) c = cats[c.parentId] ?: break; c.name } }
    }

    suspend fun build(kind: Kind, p: Params): Table = when (kind) {
        Kind.INCOME, Kind.EXPENSES -> {
            val name = catName()
            val txns = ledger.transactionsBetween(p.from, p.to).filter { it.currencyCode == p.currency }
            val rows = if (kind == Kind.INCOME) txns.filter { it.kind == "income" }.groupBy { name(it.categoryId) }.mapValues { (_, l) -> l.sum() }
                       else txns.filter { it.kind == "expense" || it.kind == "refund" }.groupBy { name(it.categoryId) }
                           .mapValues { (_, l) -> l.filter { it.kind == "expense" }.sum() - l.filter { it.kind == "refund" }.sum() }
            val total = rows.values.fold(BigDecimal.ZERO, BigDecimal::add)
            Table(kind.title, listOf("Category", "Amount (${p.currency})", "Share %"),
                rows.entries.sortedByDescending { it.value }.map { (k, v) -> listOf(k, v, pct(v, total)) } + listOf(listOf("Total", total, BigDecimal("100.0"))))
        }
        Kind.CASH_FLOW -> {
            val months = generateSequence(YearMonth.from(p.from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(p.to) }.toList()
            Table(kind.title, listOf("Month", "Income", "Expenses (net of refunds)", "Net cash flow"), months.map { m ->
                val t = ledger.transactionsBetween(m.atDay(1), m.atEndOfMonth()).filter { it.currencyCode == p.currency }
                val inc = t.filter { it.kind == "income" }.sum()
                val exp = t.filter { it.kind == "expense" }.sum() - t.filter { it.kind == "refund" }.sum()
                listOf(m.toString(), inc, exp, inc - exp)
            })
        }
        Kind.NET_WORTH -> {
            val months = generateSequence(YearMonth.from(p.from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(p.to) }.toList()
            Table(kind.title, listOf("As of", "Assets", "Liabilities", "Net worth"), months.mapNotNull { m ->
                val asOf = minOf(m.atEndOfMonth(), LocalDate.now())
                account.netWorth(p.currency, asOf)?.let { listOf(asOf, it.assets, it.liabilities, it.netWorth) }
            })
        }
        Kind.STATEMENT -> {
            // One account, or every account (the default) with an Account column; amounts are in each account's currency.
            val all = ledger.accountsNow()
            val acct = p.accountId?.let { id -> all.firstOrNull { it.id == id } }
            val names = all.associate { it.id to it.name }
            val ccy = all.associate { it.id to it.currencyCode }
            val name = catName()
            val t = ledger.transactionsBetween(p.from, p.to).filter { acct == null || it.accountId == acct.id }
                .sortedWith(compareBy<com.promoney.app.data.local.TxnEntity> { it.txnDate }.thenBy { it.createdAt ?: "" }.thenBy { it.id })
            fun type(k: String) = when (k) { "transfer_in", "transfer_out" -> "Transfer"; "adjustment_in", "adjustment_out" -> "Adjustment"; else -> k.replaceFirstChar { it.uppercase() } }
            if (acct != null) Table("Statement — ${acct.name}", listOf("Date", "Description", "Category", "Type", "Amount (${acct.currencyCode})"), t.map {
                listOf(it.txnDate, it.description ?: "", if (it.kind.startsWith("transfer")) "Transfer" else name(it.categoryId), type(it.kind), it.signedAccountAmount())
            }) else Table("Statement — All accounts", listOf("Date", "Account", "Description", "Category", "Type", "Currency", "Amount"), t.map {
                listOf(it.txnDate, names[it.accountId] ?: "", it.description ?: "", if (it.kind.startsWith("transfer")) "Transfer" else name(it.categoryId),
                    type(it.kind), ccy[it.accountId] ?: it.currencyCode, it.signedAccountAmount())
            })
        }
        Kind.CARDS -> Table(kind.title, listOf("Card", "Currency", "Limit", "Outstanding", "Available", "Utilisation %"),
            planning.cardSummaries().map { listOf(it.bankName + (it.last4?.let { l -> " •••• $l" } ?: ""), it.currencyCode, it.creditLimit, it.outstanding, it.availableCredit, it.utilizationPct ?: BigDecimal.ZERO) })
        Kind.DEBTS -> Table(kind.title, listOf("Counterparty", "Direction", "Currency", "Principal", "Principal outstanding", "Interest outstanding", "Total outstanding", "Status"),
            planning.debtBalances().map { listOf(it.counterpartyName, it.direction, it.currencyCode, it.principal, it.principalOutstanding, it.interestOutstanding, it.totalOutstanding, it.status) })
        Kind.BUDGETS -> Table(kind.title, listOf("Budget", "Line", "Limit", "Spent", "Remaining", "% used"),
            planning.budgetViews(p.to).filter { it.budget.status == "active" }.flatMap { v -> val b = v.budget
                listOfNotNull(v.total?.let { listOf(b.name, "Total", it.limit, it.spent, it.remaining, it.percentUsed) }) +
                    v.lines.map { l -> listOf(b.name, l.name, l.status.limit, l.status.spent, l.status.remaining, l.status.percentUsed) }
            })
        Kind.SAVINGS -> Table(kind.title, listOf("Goal", "Currency", "Target", "Saved", "Target date", "Status"),
            planning.allContributions().let { byGoal -> planning.goals().map { g -> listOf(g.name, g.currencyCode, g.targetAmount, planning.goalBalance(g, byGoal[g.id] ?: emptyList()), g.targetDate ?: "", g.status) } })
        Kind.SUBSCRIPTIONS -> Table(kind.title, listOf("Service", "Currency", "Price", "Billing", "Per month", "Status"),
            automation.rules().associateBy { it.id }.let { rules -> automation.subscriptions().map { s -> val rule = rules[s.recurringRuleId]
                listOf(s.name, s.currencyCode, s.amount, rule?.frequency ?: "", automation.monthlyEquivalent(s.amount, rule?.frequency ?: "monthly"), s.status) } })
        Kind.FAMILY -> Table(kind.title, listOf("Household", "Date", "Description", "Currency", "Amount", "Split"),
            account.households().flatMap { h -> account.sharedExpenses(h.id).filter { LocalDate.parse(it.expenseDate) in p.from..p.to }
                .map { listOf(h.name, it.expenseDate, it.description, it.currencyCode, it.amount, it.splitMethod) } })
        Kind.TAX -> {
            val name = catName()
            val t = ledger.transactionsBetween(p.from, p.to).filter { it.currencyCode == p.currency }
            val income = t.filter { it.kind == "income" }.groupBy { name(it.categoryId) }.mapValues { (_, l) -> l.sum() }
            val exp = t.filter { it.kind == "expense" }.groupBy { name(it.categoryId) }.mapValues { (_, l) -> l.sum() }
            val rows = income.map { listOf("Income", it.key, it.value) } + exp.map { listOf("Expense", it.key, it.value) } +
                listOf(listOf("Total", "Income", income.values.fold(BigDecimal.ZERO, BigDecimal::add)), listOf("Total", "Expenses", exp.values.fold(BigDecimal.ZERO, BigDecimal::add)))
            Table("Annual summary ${p.from}–${p.to}", listOf("Section", "Category", "Amount (${p.currency})"), rows)
        }
    }

    private fun List<com.promoney.app.data.local.TxnEntity>.sum() = fold(BigDecimal.ZERO) { s, t -> s + BigDecimal(t.amount) }
    private fun pct(v: BigDecimal, total: BigDecimal) = if (total.signum() == 0) BigDecimal.ZERO else v.multiply(BigDecimal(100)).divide(total, 1, java.math.RoundingMode.HALF_EVEN)
}
