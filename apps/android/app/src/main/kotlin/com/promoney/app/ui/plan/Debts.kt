package com.promoney.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import com.promoney.app.data.remote.DebtBalanceDto
import com.promoney.app.ui.components.AmountField
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.DateField
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.EstimateBadge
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
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.core.finance.PayoffPlanner
import java.math.BigDecimal
import java.time.LocalDate

@Composable
fun DebtsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    var direction by rememberSaveable { mutableStateOf("borrowed") }
    val data = rememberLoad { r.planning.debtBalances() }
    ScreenScaffold("Debts & loans", onBack = back, onAdd = { go(R.DEBT_NEW) }, addLabel = "New debt") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { all ->
            val list = all.filter { it.direction == direction }
            ListBody {
                item { Chips(listOf("borrowed", "lent"), direction, { if (it == "borrowed") "I owe" else "Owed to me" }) { direction = it } }
                item {
                    SectionCard(if (direction == "borrowed") "You owe" else "Others owe you") {
                        list.filter { it.status == "active" }.groupBy { it.currencyCode }.forEach { (c, l) ->
                            KeyMoney("Total $c", l.fold(BigDecimal.ZERO) { s, d -> s + d.totalOutstanding }, c)
                        }
                        if (direction == "borrowed") TextButton(onClick = { go(R.PAYOFF) }) { Text("Payoff planner (Snowball vs Avalanche)") }
                    }
                }
                if (list.isEmpty()) item { EmptyState("Nothing here", if (direction == "borrowed") "Record money you borrowed from family, friends or a bank." else "Record money you lent to others.", "Add") { go(R.DEBT_NEW) } }
                items(list, key = { it.debtId }) { d -> DebtRow(d) { go(R.debt(d.debtId)) } }
            }
        }
    }
}

@Composable
private fun DebtRow(d: DebtBalanceDto, open: () -> Unit) = ListRow(d.counterpartyName,
    "${pretty(d.status)} · principal ${com.promoney.core.money.MoneyFormat.format(d.principal, d.currencyCode)}", open,
    trailing = { MoneyText(d.totalOutstanding, d.currencyCode) })

@Composable
fun DebtDetailScreen(id: String, back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(id) {
        val d = r.planning.debt(id) ?: throw IllegalArgumentException("debt_not_found")
        Triple(d, r.planning.debtBalances().firstOrNull { it.debtId == id }, r.planning.debtPayments(id))
    }
    var pay by remember { mutableStateOf(false) }
    var charge by remember { mutableStateOf(false) }
    ScreenScaffold("Debt", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (d, bal, payments) ->
            ListBody {
                item {
                    SectionCard(d.counterpartyName) {
                        bal?.let {
                            MoneyText(it.totalOutstanding, d.currencyCode, style = MaterialTheme.typography.headlineMedium)
                            Text(if (d.direction == "borrowed") "You owe" else "Owed to you", style = MaterialTheme.typography.bodySmall)
                            KeyMoney("Principal outstanding", it.principalOutstanding, d.currencyCode)
                            KeyMoney("Interest outstanding", it.interestOutstanding, d.currencyCode)
                            if (it.chargesOutstanding.signum() != 0) KeyMoney("Charges outstanding", it.chargesOutstanding, d.currencyCode)
                            it.interestPaid?.let { ip -> KeyMoney("Interest paid so far", ip, d.currencyCode) }
                        }
                        KeyMoney("Original principal", d.principal, d.currencyCode)
                        KeyValue("Interest", if (d.interestMethod == "none") "Interest-free" else "${pretty(d.interestMethod)} · ${d.annualRate?.toPlainString() ?: "0"}% a year")
                        KeyValue("Started", d.startDate)
                        d.dueDate?.let { KeyValue("Due", it) }
                        KeyValue("Payments apply to", if (d.allocationOrder == "interest_first") "Interest first, then principal" else "Principal first")
                        KeyValue("Status", pretty(d.status))
                    }
                }
                if (d.status == "active") item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(if (d.direction == "borrowed") "Record repayment" else "Record received", false, { pay = true }, Modifier.weight(1f))
                        OutlinedButton(onClick = { charge = true }, modifier = Modifier.weight(1f)) { Text("Add charge") }
                    }
                }
                if (d.interestMethod == "reducing_balance" || d.interestMethod == "flat") item {
                    OutlinedButton(onClick = { go(R.debtSchedule(d.id)) }) { Text("Installment schedule") }
                }
                item { Text("Payments", style = MaterialTheme.typography.titleMedium) }
                if (payments.isEmpty()) item { Text("No payments yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(payments, key = { it.id }) { p ->
                    ListRow(p.paymentDate + if (p.isEarlySettlement) " · early settlement" else "",
                        "Interest ${com.promoney.core.money.MoneyFormat.format(p.interestPortion ?: BigDecimal.ZERO, d.currencyCode)} · principal ${com.promoney.core.money.MoneyFormat.format(p.principalPortion ?: BigDecimal.ZERO, d.currencyCode)}",
                        trailing = { MoneyText(p.amount, d.currencyCode) })
                }
                if (d.status == "active" && bal?.totalOutstanding?.signum() == 0) item {
                    OutlinedButton(onClick = { r.write({ toast("Marked settled"); data.refresh() }) { r.planning.setDebtStatus(d, "settled") } }) { Text("Mark as settled") }
                }
            }
            if (pay) PaymentDialog(d.currencyCode, bal?.totalOutstanding ?: BigDecimal.ZERO, { pay = false }) { amount, date, accountId, early, notes ->
                pay = false
                r.write({ toast(if (it == null) "Payment recorded — interest first, then principal" else "Failed: $it"); data.refresh() }) {
                    r.planning.recordDebtPayment(d.id, amount, date, accountId, early, notes)
                }
            }
            if (charge) ChargeDialog(d.currencyCode, { charge = false }) { amount, date, desc ->
                charge = false
                r.write({ toast(if (it == null) "Charge added" else "Failed: $it"); data.refresh() }) { r.planning.addDebtCharge(d.id, amount, date, desc) }
            }
        }
    }
}

@Composable
private fun PaymentDialog(ccy: String, outstanding: BigDecimal, dismiss: () -> Unit, save: (BigDecimal, LocalDate, String?, Boolean, String?) -> Unit) {
    val r = repos()
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var accountId by remember { mutableStateOf<String?>(null) }
    var early by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Record payment") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyMoney("Outstanding", outstanding, ccy)
            AmountField(amount, { amount = it }, ccy, minorUnits = r.ledger.minorUnits(ccy))
            DateField(date, { date = it })
            Picker("Paid from / into account", accounts.filter { it.currency == ccy && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name },
                { accountId = it.id }, noneLabel = "No account (cash outside ProMoney)", onNone = { accountId = null })
            SwitchRow("Early settlement", early) { early = it; if (it) amount = com.promoney.app.ui.components.editAmount(outstanding) }
            TextInput(notes, { notes = it }, "Notes")
            Text("Payments go to interest first, then principal.", style = MaterialTheme.typography.bodySmall)
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (a, e) = parseAmount(amount, r.ledger.minorUnits(ccy))
        when { a == null -> error = e; a > outstanding -> error = "payment_exceeds_outstanding"; else -> save(a, date, accountId, early, notes.ifBlank { null }) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun ChargeDialog(ccy: String, dismiss: () -> Unit, save: (BigDecimal, LocalDate, String) -> Unit) {
    val r = repos()
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var desc by remember { mutableStateOf("Late fee") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Add charge") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AmountField(amount, { amount = it }, ccy, minorUnits = r.ledger.minorUnits(ccy)); DateField(date, { date = it }); TextInput(desc, { desc = it }, "Description"); ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = { val (a, e) = parseAmount(amount, r.ledger.minorUnits(ccy)); if (a == null) error = e else save(a, date, desc) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun DebtScheduleScreen(id: String, back: () -> Unit) {
    val r = repos()
    val data = rememberLoad(id) { (r.planning.debt(id) ?: throw IllegalArgumentException("debt_not_found")) to r.planning.debtSchedule(id) }
    ScreenScaffold("Installment schedule", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (d, rows) ->
            ListBody {
                if (rows.isEmpty()) item { EmptyState("No schedule", "Schedules exist for loans with a reducing-balance or flat rate.") }
                items(rows, key = { it.id }) { s ->
                    ListRow("${s.seqNo}. ${s.dueDate} · ${pretty(s.status)}",
                        "Principal ${com.promoney.core.money.MoneyFormat.format(s.principalDue, d.currencyCode)} · interest ${com.promoney.core.money.MoneyFormat.format(s.interestDue, d.currencyCode)}",
                        trailing = { MoneyText(s.totalDue ?: (s.principalDue + s.interestDue), d.currencyCode) })
                }
            }
        }
    }
}

@Composable
fun DebtFormScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    var direction by rememberSaveable { mutableStateOf("borrowed") }
    var type by rememberSaveable { mutableStateOf("family") }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var principal by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var due by rememberSaveable { mutableStateOf<String?>(null) }
    var method by rememberSaveable { mutableStateOf("none") }
    var rate by rememberSaveable { mutableStateOf("") }
    var tenure by rememberSaveable { mutableStateOf("") }
    var firstDue by rememberSaveable { mutableStateOf(LocalDate.now().plusMonths(1).toString()) }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var notes by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val minor = r.ledger.minorUnits(currency)
    ScreenScaffold("New debt", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Chips(listOf("borrowed", "lent"), direction, { if (it == "borrowed") "I borrowed" else "I lent" }) { direction = it }
            Picker("Type", listOf("family", "friend", "personal", "bank_loan", "employer_advance", "other"), type, ::pretty, { type = it })
            TextInput(name, { name = it }, if (direction == "borrowed") "Lender name" else "Borrower name", maxLength = 100)
            TextInput(email, { email = it }, "Their email (optional)", keyboard = KeyboardType.Email)
            TextInput(currency, { currency = it.uppercase().take(3) }, "Currency")
            AmountField(principal, { principal = it }, currency, "Principal", minorUnits = minor)
            DateField(LocalDate.parse(start), { start = it.toString() }, "Start date")
            Picker("Interest", listOf("none", "simple", "reducing_balance", "flat"), method,
                { mapOf("none" to "Interest-free", "simple" to "Simple interest", "reducing_balance" to "Installments (reducing balance)", "flat" to "Installments (flat rate)")[it]!! }, { method = it })
            if (method != "none") TextInput(rate, { rate = it }, "Annual rate %", keyboard = KeyboardType.Decimal)
            if (method == "reducing_balance" || method == "flat") {
                TextInput(tenure, { tenure = it.filter(Char::isDigit).take(3) }, "Number of months", keyboard = KeyboardType.Number)
                DateField(LocalDate.parse(firstDue), { firstDue = it.toString() }, "First installment due")
            } else DateField(due?.let(LocalDate::parse), { due = it.toString() }, "Due date (optional)")
            Picker("Account the money went to / came from", accounts.filter { it.currency == currency && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name },
                { accountId = it.id }, noneLabel = "Not linked", onNone = { accountId = null })
            TextInput(notes, { notes = it }, "Notes", singleLine = false)
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                if (name.isBlank()) { error = "required"; return@PrimaryButton }
                val (p, e) = parseAmount(principal, minor); if (p == null) { error = e; return@PrimaryButton }
                val rt = if (method == "none") null else rate.toBigDecimalOrNull() ?: run { error = "invalid_amount"; return@PrimaryButton }
                val n = if (method == "reducing_balance" || method == "flat") tenure.toIntOrNull() ?: run { error = "required"; return@PrimaryButton } else null
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Debt saved"); back() } else error = err }) {
                    r.planning.createDebt(direction, type, name.trim(), email.ifBlank { null }, currency, p, LocalDate.parse(start), due?.let(LocalDate::parse),
                        method, rt, n, if (n != null) LocalDate.parse(firstDue) else null, accountId, notes.ifBlank { null })
                }
            })
        }
    }
}

/** Snowball vs Avalanche — always labelled Estimate. */
@Composable
fun PayoffScreen(back: () -> Unit) {
    val r = repos()
    var currency by rememberSaveable { mutableStateOf("PKR") }
    LaunchedEffect(Unit) { runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { currency = it } }
    val data = rememberLoad(currency) { r.insights.planOptions(currency) ?: emptyList() }
    var budget by rememberSaveable { mutableStateOf("") }
    ScreenScaffold("Payoff planner", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { debts ->
            ListBody {
                item { EstimateBadge() }
                if (debts.isEmpty()) { item { EmptyState("No debts to plan", "Borrowed debts and card balances in $currency appear here.") }; return@ListBody }
                val minTotal = debts.fold(BigDecimal.ZERO) { s, d -> s + d.minPayment }
                item {
                    SectionCard("Monthly amount for debts") {
                        KeyMoney("Minimum payments", minTotal, currency)
                        AmountField(budget.ifBlank { com.promoney.app.ui.components.editAmount(minTotal) }, { budget = it }, currency, "I can pay each month", minorUnits = r.ledger.minorUnits(currency))
                    }
                }
                val monthly = (budget.ifBlank { minTotal.toPlainString() }).replace(",", "").toBigDecimalOrNull() ?: minTotal
                val plans = PayoffPlanner.Strategy.entries.map { PayoffPlanner.plan(debts, monthly, it) }
                items(plans) { p ->
                    SectionCard(if (p.strategy == PayoffPlanner.Strategy.SNOWBALL) "Snowball — smallest balance first" else "Avalanche — highest rate first") {
                        if (p.months == null) Text("This amount does not cover the minimum payments.")
                        else {
                            KeyValue("Debt-free", "${LocalDate.now().plusMonths(p.months!!.toLong()).withDayOfMonth(1)} (${p.months} months)")
                            KeyMoney("Total interest", p.totalInterest, currency)
                            p.perDebt.forEach { d -> KeyValue(d.name, d.monthsToPayoff?.let { m -> "paid off in $m months" } ?: "—") }
                        }
                    }
                }
                item { Text("Assumes the same payment every month and the stated rates. Actual results vary.", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

