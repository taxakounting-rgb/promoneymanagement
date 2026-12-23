package com.promoney.app.ui.accounts

import com.promoney.app.ui.components.RowButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.promoney.app.data.Load
import com.promoney.app.data.local.signedAccountAmount
import com.promoney.app.data.repo.AccountUi
import com.promoney.app.data.repo.LedgerRepository
import com.promoney.app.ui.components.AmountField
import com.promoney.app.ui.components.DateField
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.KeyMoney
import com.promoney.app.ui.components.KeyValue
import com.promoney.app.ui.components.ListBody
import com.promoney.app.ui.components.ListRow
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.MoneyText
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.SwitchRow
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.txn.TxnRow
import java.math.BigDecimal
import com.promoney.app.ui.txn.statementRows
import com.promoney.app.ui.txn.statementLine
import java.time.LocalDate

val ACCOUNT_TYPES = listOf("cash", "bank_current", "bank_savings", "digital_wallet", "credit_card", "investment", "loan", "other_asset", "other_liability")

/** Accounts grouped into assets and liabilities, with per-currency totals; archived ones on request. */
@Composable
fun AccountsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val accounts by r.ledger.accounts.collectAsState(initial = null)
    var showArchived by rememberSaveable { mutableStateOf(false) }
    ScreenScaffold("Accounts", onBack = back, onAdd = { go(R.ACCOUNT_NEW) }, addLabel = "Add account") { pad ->
        LoadContent(if (accounts == null) Load.Loading else Load.Ready(accounts!!), { r.write { r.ledger.syncNow() } }, pad) { all ->
            val live = all.filter { showArchived || !it.archived }
            ListBody {
                if (all.isEmpty()) item { EmptyState("No accounts yet", "Add cash, a bank account or a wallet with its current balance.", "Add account") { go(R.ACCOUNT_NEW) } }
                listOf("Assets" to live.filter { !it.isLiability }, "Liabilities" to live.filter { it.isLiability }).forEach { (title, list) ->
                    if (list.isEmpty()) return@forEach
                    item {
                        SectionCard(title) {
                            list.groupBy { it.currency }.forEach { (ccy, l) -> KeyMoney("Total $ccy", l.fold(BigDecimal.ZERO) { s, a -> s + a.balance }, ccy) }
                        }
                    }
                    items(list, key = { it.id }) { a -> AccountRow(a) { go(R.account(a.id)) } }
                }
                item { SwitchRow("Show archived accounts", showArchived) { showArchived = it } }
            }
        }
    }
}

@Composable
private fun AccountRow(a: AccountUi, onClick: () -> Unit) = ListRow(
    a.name + if (a.archived) " (archived)" else "",
    listOfNotNull(pretty(a.entity.type), a.entity.institutionName, a.entity.last4?.let { "•••• $it" }, "pending changes".takeIf { a.pendingDelta.signum() != 0 }).joinToString(" · "),
    onClick, trailing = { MoneyText(a.balance, a.currency, colorBySign = a.balance.signum() < 0) },
)

@Composable
fun AccountFormScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("bank_current") }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var opening by rememberSaveable { mutableStateOf("") }
    var openingDate by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var institution by rememberSaveable { mutableStateOf("") }
    var last4 by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableStateOf("") }
    var statementDay by rememberSaveable { mutableStateOf("1") }
    var dueDays by rememberSaveable { mutableStateOf("20") }
    var apr by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var currencies by remember { mutableStateOf(listOf("PKR", "USD", "AED", "GBP", "EUR", "SAR", "CAD", "AUD", "INR")) }
    LaunchedEffect(Unit) { runCatching { r.ledger.currencies() }.getOrNull()?.let { l -> currencies = l.map { it.code } } }
    // A credit card is a Credit cards feature: hide the type while the admin has it switched off.
    val ent by r.entitlements.state.collectAsState()
    val types = if (ent.enabled("credit_cards")) ACCOUNT_TYPES else ACCOUNT_TYPES - "credit_card"
    LaunchedEffect(types) { if (type !in types) type = "bank_current" }
    val liability = type in setOf("credit_card", "loan", "other_liability")
    val minor = r.ledger.minorUnits(currency)

    ScreenScaffold("Add account", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(name, { name = it }, "Account name", maxLength = 80)
            Picker("Type", types, type, ::pretty, { type = it })
            Picker("Currency", currencies, currency, { it }, { currency = it })
            AmountField(opening, { opening = it }, currency, if (liability) "Amount currently owed" else "Current balance", minorUnits = minor)
            DateField(LocalDate.parse(openingDate), { openingDate = it.toString() }, "Balance as of")
            TextInput(institution, { institution = it }, if (type == "credit_card") "Bank" else "Bank / provider (optional)", maxLength = 100)
            TextInput(last4, { if (it.length <= 4 && it.all(Char::isDigit)) last4 = it }, "Last 4 digits (optional)", keyboard = KeyboardType.Number,
                supporting = "Only the last 4 digits are stored — never full card or account numbers.")
            if (type == "credit_card") {
                AmountField(limit, { limit = it }, currency, "Credit limit", minorUnits = minor)
                TextInput(statementDay, { statementDay = it.filter(Char::isDigit).take(2) }, "Statement day (1–31)", keyboard = KeyboardType.Number)
                TextInput(dueDays, { dueDays = it.filter(Char::isDigit).take(2) }, "Days from statement to due date", keyboard = KeyboardType.Number)
                TextInput(apr, { apr = it }, "Interest rate (APR %, optional)", keyboard = KeyboardType.Decimal)
                Text("Never enter the CVV or card PIN — ProMoney does not store them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                if (name.isBlank()) { error = "invalid_account_name"; return@PrimaryButton }
                val (open, e) = parseAmount(opening, minor, allowZero = true)
                if (open == null) { error = e; return@PrimaryButton }
                var lim: BigDecimal? = null; var day: Int? = null
                if (type == "credit_card") {
                    val (l, e2) = parseAmount(limit, minor); if (l == null) { error = e2; return@PrimaryButton }; lim = l
                    day = statementDay.toIntOrNull()?.takeIf { it in 1..31 } ?: run { error = "required"; return@PrimaryButton }
                }
                val aprVal = apr.takeIf { it.isNotBlank() }?.let { runCatching { BigDecimal(it) }.getOrNull() ?: run { error = "invalid_amount"; return@PrimaryButton } }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Account added"); back() } else error = err }) {
                    r.ledger.addAccount(LedgerRepository.NewAccount(name.trim(), type, currency, open, LocalDate.parse(openingDate), institution.ifBlank { null },
                        last4.ifBlank { null }, lim, day, dueDays.toIntOrNull(), aprVal))
                }
            })
        }
    }
}

/** Statement (bank-statement table with running balance), reconciliation, edit, archive. */
@Composable
fun AccountDetailScreen(id: String, back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val txns by r.ledger.accountTransactions(id).collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var reconcile by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val a = accounts.firstOrNull { it.id == id }
    ScreenScaffold(a?.name ?: "Account", onBack = back, onAdd = { go(R.txnNew(accountId = id)) }, addLabel = "Add transaction") { pad ->
        if (a == null) { Box(Modifier.padding(pad)) { EmptyState("Account not found", "It may have been removed on another device.") }; return@ScreenScaffold }
        Box(Modifier.padding(pad)) { ListBody(spacing = 0.dp) {
            item { Box(Modifier.padding(bottom = 12.dp)) {
                SectionCard {
                    MoneyText(a.balance, a.currency, style = MaterialTheme.typography.headlineMedium, colorBySign = a.balance.signum() < 0)
                    KeyValue("Type", pretty(a.entity.type))
                    KeyMoney("Opening balance (${a.entity.openingDate})", BigDecimal(a.entity.openingBalance), a.currency)
                    if (a.pendingDelta.signum() != 0) KeyMoney("Not yet synced", a.pendingDelta, a.currency, colorBySign = true)
                    a.entity.institutionName?.let { KeyValue("Institution", it) }
                    a.entity.last4?.let { KeyValue("Number", "•••• $it") }
                    a.entity.notes?.let { KeyValue("Notes", it) }
                }
            } }
            item { Box(Modifier.padding(bottom = 12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowButton("Reconcile", { reconcile = true }, Modifier.weight(1f))
                    RowButton("Edit", { edit = true }, Modifier.weight(1f))
                    OutlinedButton(onClick = { r.write({ toast(if (it == null) (if (a.archived) "Restored" else "Archived") else "Failed: $it") }) { r.ledger.archiveAccount(a.id, !a.archived) } },
                        modifier = Modifier.weight(1f)) { Text(if (a.archived) "Restore" else "Archive") }
                }
            } }
            if (a.entity.type == "credit_card") item { Box(Modifier.padding(bottom = 12.dp)) { PrimaryButton("Pay card bill", false, { go(R.transfer("card_payment", a.id)) }) } }
            item { Box(Modifier.padding(bottom = 12.dp)) {
                TextButton(onClick = { confirmDelete = true }, enabled = !deleting, modifier = Modifier.fillMaxWidth()) {
                    Text("Delete account", color = MaterialTheme.colorScheme.error)
                }
            } }
            item { Text("Statement", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 12.dp)) }
            if (txns.isEmpty()) item { EmptyState("No transactions", "Transactions on this account appear here.") }
            else {
                // Bank-statement table, newest first, with the balance after each row.
                val balances = com.promoney.core.finance.Statement.balancesAfter(txns.map { it.statementLine() }, a.balance)
                statementRows(txns, balances, a.currency, { t -> categories.firstOrNull { it.id == t.categoryId }?.name }, { null }) { go(R.txn(it.id)) }
            }
        } }
        if (reconcile) ReconcileDialog(a, onDismiss = { reconcile = false }) { bal, date ->
            reconcile = false
            r.write({ toast(if (it == null) "Reconciled" else "Failed: $it") }) {
                val diff = r.ledger.reconcile(a.id, bal, date)
                if (diff.signum() == 0) throw IllegalArgumentException("already_matches")
            }
        }
        if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete ${a.name}?") },
            text = { Text(if (txns.isEmpty()) "This account is removed. This cannot be undone."
                else "This account and its ${txns.size} transaction(s) are removed, including both sides of any transfers. Bills and subscriptions charged to it are unlinked. This cannot be undone. To keep the history, use Archive instead.") },
            confirmButton = { TextButton(onClick = {
                confirmDelete = false; deleting = true
                r.write({ deleting = false; toast(if (it == null) "Account deleted" else "Failed: $it"); if (it == null) back() }) { r.ledger.deleteAccount(a.id) }
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
        if (edit) EditAccountDialog(a, onDismiss = { edit = false }) { n, inst, notes ->
            edit = false
            r.write({ toast(if (it == null) "Updated" else "Failed: $it") }) { r.ledger.updateAccount(a.id, n, inst, notes) }
        }
    }
}

@Composable
private fun ReconcileDialog(a: AccountUi, onDismiss: () -> Unit, onConfirm: (BigDecimal, LocalDate) -> Unit) {
    val r = repos()
    var text by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var negative by remember { mutableStateOf(a.balance.signum() < 0) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Reconcile ${a.name}") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Enter the balance shown on your bank statement. ProMoney posts the difference as an adjustment (never as income or expense).")
            KeyMoney("ProMoney balance", a.balance, a.currency)
            AmountField(text, { text = it }, a.currency, "Statement balance", minorUnits = r.ledger.minorUnits(a.currency))
            SwitchRow("Balance is negative / owed", negative) { negative = it }
            DateField(date, { date = it }, "Statement date")
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (v, e) = parseAmount(text, r.ledger.minorUnits(a.currency), allowZero = true)
        if (v == null) error = e else onConfirm(if (negative) v.negate() else v, date)
    }) { Text("Reconcile") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun EditAccountDialog(a: AccountUi, onDismiss: () -> Unit, onSave: (String, String?, String?) -> Unit) {
    var name by remember { mutableStateOf(a.name) }
    var inst by remember { mutableStateOf(a.entity.institutionName ?: "") }
    var notes by remember { mutableStateOf(a.entity.notes ?: "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Edit account") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(name, { name = it }, "Name", maxLength = 80)
            TextInput(inst, { inst = it }, "Institution", maxLength = 100)
            TextInput(notes, { notes = it }, "Notes", singleLine = false)
            Text("Currency and type can't change once the account has transactions.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onSave(name.trim(), inst.ifBlank { null }, notes.ifBlank { null }) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

