package com.promoney.app.ui.txn

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import com.promoney.app.ui.components.pressable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.promoney.app.data.Load
import com.promoney.app.data.local.TxnEntity
import com.promoney.app.data.local.signedAccountAmount
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.KeyMoney
import com.promoney.app.ui.components.ListBody
import com.promoney.app.ui.components.ListRow
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.MoneyText
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.LocalFinanceColors
import java.math.BigDecimal
import java.time.YearMonth

@Composable
fun TxnRow(t: TxnEntity, category: String?, account: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val label = when (t.kind) {
        "transfer_in", "transfer_out" -> "Transfer"
        "refund" -> "Refund"
        "adjustment_in", "adjustment_out" -> "Adjustment"
        else -> category ?: pretty(t.kind)
    }
    val fc = LocalFinanceColors.current
    val title = t.description?.takeIf { it.isNotBlank() } ?: label
    val tag = if (title.equals(label, ignoreCase = true)) pretty(t.kind) else label   // never repeat the title on the right
    val visual = com.promoney.app.ui.components.categoryVisual(category, t.kind)
    val date = runCatching { java.time.LocalDate.parse(t.txnDate).format(java.time.format.DateTimeFormatter.ofPattern("MMM dd", java.util.Locale.ENGLISH)) }.getOrDefault(t.txnDate)
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
        .pressable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        com.promoney.app.ui.components.IconTile(visual.icon, com.promoney.app.ui.theme.tint(visual.pick))
        androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(date, account, "Pending sync".takeIf { t.pending }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = fc.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            val signed = t.signedAccountAmount()
            val transfer = t.kind.startsWith("transfer")
            Text(com.promoney.core.money.MoneyFormat.signed(signed, t.currencyCode).let { if (t.currencyCode == "PKR") it.replaceFirst("PKR ", "") else it },   // PKR (the default) is implied, as in the design
                color = if (transfer) fc.transfer else if (signed.signum() >= 0) fc.income else fc.expense,
                style = com.promoney.app.ui.theme.AmountStyle, maxLines = 1, overflow = TextOverflow.Clip)
            Text(tag, style = MaterialTheme.typography.labelSmall, color = fc.muted, maxLines = 1)
        }
    }
}

private enum class KindFilter(val label: String, val kinds: Set<String>?) {
    ALL("All", null), EXPENSE("Expenses", setOf("expense")), INCOME("Income", setOf("income")),
    TRANSFER("Transfers", setOf("transfer_in", "transfer_out")), REFUND("Refunds", setOf("refund")),
}

/**
 * Transactions as a bank statement: month by month, newest first in a fixed order (date, then the
 * time each entry was made), with Date | Details | Amount (Dr/Cr) | Balance columns and an
 * opening/closing summary. Pick one account for its own statement, or "All accounts" for the
 * combined balance (shown when every account uses one currency). Search and filters narrow the
 * rows; each row keeps its true balance.
 */
@Composable
fun TransactionsScreen(go: (String) -> Unit, back: (() -> Unit)? = null, initialAccount: String? = null) {
    val r = repos()
    val fc = LocalFinanceColors.current
    var ym by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    val month = YearMonth.parse(ym)
    val all by r.ledger.allTransactions.collectAsState(initial = null)
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var kind by rememberSaveable { mutableStateOf(KindFilter.ALL) }
    var accountId by rememberSaveable { mutableStateOf(initialAccount) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var showFilters by remember { mutableStateOf(false) }

    ScreenScaffold("Transactions", onBack = back, onAdd = { go(R.txnNew()) }, addLabel = "Add transaction", actions = {
        IconButton(onClick = { showFilters = !showFilters }) { Icon(Icons.Filled.FilterList, "Filters") }
    }) { pad ->
        LoadContent(if (all == null) Load.Loading else Load.Ready(all!!), onRetry = { r.write { r.ledger.syncNow() } }, padding = pad) { everything ->
            // Scope: one account, or all of them.
            val scopeAccounts = accounts.filter { accountId == null || it.id == accountId }
            val scoped = everything.filter { t -> accountId == null || t.accountId == accountId }
            val currencies = scopeAccounts.map { it.currency }.toSet()
            val currency = currencies.singleOrNull()
            val current = scopeAccounts.fold(BigDecimal.ZERO) { s, a -> s + a.balance }
            val lines = remember(scoped) { scoped.map { it.statementLine() } }
            val balances = remember(lines, current, currency) { if (currency != null) com.promoney.core.finance.Statement.balancesAfter(lines, current) else null }
            val from = month.atDay(1).toString(); val to = month.atEndOfMonth().toString()
            val inMonth = scoped.filter { it.txnDate in from..to }
            val shown = inMonth.filter { t ->
                (kind.kinds == null || t.kind in kind.kinds!!) &&
                    (categoryId == null || t.categoryId == categoryId || categories.firstOrNull { it.id == t.categoryId }?.parentId == categoryId) &&
                    (query.isBlank() || (t.description ?: "").contains(query, true) || (t.notes ?: "").contains(query, true) || t.amount.contains(query) ||
                        (categories.firstOrNull { it.id == t.categoryId }?.name ?: "").contains(query, true))
            }
            // No gap between statement rows (they form one table); other blocks get 12 dp below them.
            ListBody(spacing = 0.dp) {
                item(key = "month") { Gap {
                    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { ym = month.minusMonths(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                        Text("${month.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${month.year}", style = MaterialTheme.typography.titleMedium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f))
                        IconButton(onClick = { ym = month.plusMonths(1).toString() }, enabled = month < YearMonth.now()) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
                    }
                } }
                item(key = "accounts") { Gap {
                    val list = accounts.filter { !it.archived || it.id == accountId }
                    Chips(listOf<com.promoney.app.data.repo.AccountUi?>(null) + list, list.firstOrNull { it.id == accountId }, { it?.name ?: "All accounts" }) { accountId = it?.id }
                } }
                item(key = "kind") { Gap { Chips(KindFilter.entries, kind, { it.label }) { kind = it } } }
                if (showFilters) item(key = "filters") { Gap {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(query, { query = it }, label = { Text("Search description, category, notes, amount") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Picker("Category", categories.filter { it.parentId == null }, categories.firstOrNull { it.id == categoryId }, { it.name }, { categoryId = it.id },
                            noneLabel = "All categories", onNone = { categoryId = null })
                    }
                } }
                item(key = "summary") { Gap {
                    if (currency != null) {
                        val title = (scopeAccounts.singleOrNull()?.name ?: "All accounts") + " · statement for " +
                            month.month.name.lowercase().replaceFirstChar { it.uppercase() } + " ${month.year}"
                        StatementSummary(com.promoney.core.finance.Statement.summary(lines, current, from, to), currency, title)
                    } else Text("Your accounts use different currencies. Choose one account to see its running balance.",
                        style = MaterialTheme.typography.bodySmall, color = fc.muted)
                } }
                item(key = "totals") { Gap { Totals(inMonth) } }
                if (shown.isEmpty()) item(key = "empty") { Gap { EmptyState("No transactions", "Nothing matches this month and filter.", "Add transaction") { go(R.txnNew()) } } }
                else statementRows(shown, balances, currency, { t -> categories.firstOrNull { it.id == t.categoryId }?.name },
                    { t -> if (accountId == null) accounts.firstOrNull { it.id == t.accountId }?.name else null }) { go(R.txn(it.id)) }
            }
        }
    }
}

/** Wraps a block of the statement screen with the usual 12 dp gap below it. */
@Composable
private fun Gap(content: @Composable () -> Unit) = androidx.compose.foundation.layout.Box(Modifier.padding(bottom = 12.dp)) { content() }

@Composable
private fun Totals(txns: List<TxnEntity>) {
    // Per currency; transfers and adjustments are never income or expense.
    val byCcy = txns.groupBy { it.currencyCode }
    if (byCcy.isEmpty()) return
    SectionCard("Income and expenses (transfers excluded)") {
        byCcy.forEach { (ccy, l) ->
            val inc = l.filter { it.kind == "income" }.fold(BigDecimal.ZERO) { s, t -> s + BigDecimal(t.amount) }
            val exp = l.filter { it.kind == "expense" }.fold(BigDecimal.ZERO) { s, t -> s + BigDecimal(t.amount) } -
                l.filter { it.kind == "refund" }.fold(BigDecimal.ZERO) { s, t -> s + BigDecimal(t.amount) }
            KeyMoney("Income", inc, ccy, colorBySign = true)
            KeyMoney("Expenses (after refunds)", exp.negate(), ccy, colorBySign = true)
            KeyMoney("Saved this month", inc - exp, ccy, colorBySign = true)
        }
    }
}

@Composable
fun TxnDetailScreen(id: String, back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val t by r.ledger.transaction(id).collectAsState(initial = null)
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    val toast = com.promoney.app.ui.components.LocalToaster.current
    var confirm by remember { mutableStateOf(false) }
    ScreenScaffold("Transaction", onBack = back) { pad ->
        val txn = t
        if (txn == null) { EmptyState("Transaction not found", "It may have been deleted on another device."); return@ScreenScaffold }
        androidx.compose.foundation.layout.Box(Modifier.padding(pad)) { ListBody {
            item {
                SectionCard {
                    MoneyText(txn.signedAccountAmount(), txn.currencyCode, colorBySign = true, signed = true, style = MaterialTheme.typography.headlineMedium)
                    com.promoney.app.ui.components.KeyValue("Type", pretty(txn.kind))
                    com.promoney.app.ui.components.KeyValue("Date", txn.txnDate)
                    com.promoney.app.ui.components.KeyValue("Account", accounts.firstOrNull { it.id == txn.accountId }?.name ?: "—")
                    if (txn.categoryId != null) com.promoney.app.ui.components.KeyValue("Category", categories.firstOrNull { it.id == txn.categoryId }?.name ?: "—")
                    txn.description?.let { com.promoney.app.ui.components.KeyValue("Description", it) }
                    txn.notes?.let { com.promoney.app.ui.components.KeyValue("Notes", it) }
                    txn.paymentMethod?.let { com.promoney.app.ui.components.KeyValue("Payment method", pretty(it)) }
                    if (txn.amount != txn.accountAmount) com.promoney.app.ui.components.KeyValue("Charged to account", txn.accountAmount, mono = true)
                    if (txn.pending) Text("Pending sync — saved on this device and sent when online.", color = LocalFinanceColors.current.warning, style = MaterialTheme.typography.bodySmall)
                    if (txn.transferId != null) Text("Transfers are not income or expenses; edit by deleting and re-entering.", style = MaterialTheme.typography.bodySmall)
                }
            }
            item(key = "receipt") { ReceiptSection(txn.id) }
            if (!txn.pending) item(key = "tags") { TagsSection(txn.id) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (txn.transferId == null) com.promoney.app.ui.components.PrimaryButton("Edit", false, { go(R.txnEdit(txn.id)) })
                    if (txn.kind == "expense") androidx.compose.material3.OutlinedButton(onClick = { go(R.txnNew("refund") + "&refundOf=${txn.id}&account=${txn.accountId}") },
                        modifier = Modifier.fillMaxWidth()) { Text("Record refund") }
                    androidx.compose.material3.OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        } }
        if (confirm) androidx.compose.material3.AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Delete this transaction?") },
            text = { Text(if (txn.transferId != null) "Both sides of the transfer are removed from your balances." else "It will be removed from your balances.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = {
                confirm = false
                r.write({ e -> toast(if (e == null) "Deleted" else "Could not delete (${e})"); if (e == null) back() }) { r.ledger.deleteTransaction(txn.id) }
            }) { Text("Delete") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    }
}

