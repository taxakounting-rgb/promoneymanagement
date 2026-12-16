package com.promoney.app.ui.plan

import com.promoney.app.ui.components.RowButton
import androidx.compose.foundation.layout.Arrangement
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
import com.promoney.app.data.remote.DebtBalanceDto
import com.promoney.app.data.remote.DebtChargeDto
import com.promoney.app.data.remote.DebtDto
import com.promoney.app.data.remote.DebtPaymentDto
import kotlinx.coroutines.async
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

private fun debtStatusLabel(s: String) = when (s) { "active" -> "Active"; "settled" -> "Settled"; "written_off" -> "Written off"; else -> pretty(s) }
private fun fmt(v: BigDecimal, ccy: String) = com.promoney.core.money.MoneyFormat.format(v, ccy)

@Composable
fun DebtDetailScreen(id: String, back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(id) {
        kotlinx.coroutines.coroutineScope {
            val d = async { r.planning.debt(id) }
            val b = async { r.planning.debtBalances().firstOrNull { it.debtId == id } }
            val p = async { r.planning.debtPayments(id) }
            val c = async { runCatching { r.planning.debtCharges(id) }.getOrDefault(emptyList()) }
            DebtDetail(d.await() ?: throw IllegalArgumentException("debt_not_found"), b.await(), p.await(), c.await())
        }
    }
    var pay by remember { mutableStateOf(false) }
    var charge by remember { mutableStateOf(false) }
    var paymentMenu by remember { mutableStateOf<DebtPaymentDto?>(null) }
    var editPayment by remember { mutableStateOf<DebtPaymentDto?>(null) }
    var deletePayment by remember { mutableStateOf<DebtPaymentDto?>(null) }
    var chargeMenu by remember { mutableStateOf<DebtChargeDto?>(null) }
    var editCharge by remember { mutableStateOf<DebtChargeDto?>(null) }
    var deleteDebt by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val ready = data.state is com.promoney.app.data.Load.Ready<*>
    ScreenScaffold("Debt", onBack = back, actions = { if (ready) TextButton(onClick = { go(R.debtEdit(id)) }) { Text("Edit") } }) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (d, bal, payments, charges) ->
            val ccy = d.currencyCode
            ListBody {
                item {
                    SectionCard(d.counterpartyName) {
                        bal?.let {
                            MoneyText(it.totalOutstanding, ccy, style = MaterialTheme.typography.headlineMedium)
                            Text(if (d.direction == "borrowed") "You owe" else "Owed to you", style = MaterialTheme.typography.bodySmall)
                            KeyMoney("Principal outstanding", it.principalOutstanding, ccy)
                            KeyMoney("Interest outstanding", it.interestOutstanding, ccy)
                            if (it.chargesOutstanding.signum() != 0) KeyMoney("Charges outstanding", it.chargesOutstanding, ccy)
                            it.interestPaid?.takeIf { ip -> ip.signum() != 0 }?.let { ip -> KeyMoney("Interest paid so far", ip, ccy) }
                        }
                        KeyMoney("Original amount", d.principal, ccy)
                        KeyValue("Type", pretty(d.debtType ?: "personal"))
                        KeyValue("Interest", if (d.interestMethod == "none") "Interest-free" else "${methodLabel(d.interestMethod)} · ${d.annualRate?.stripTrailingZeros()?.toPlainString() ?: "0"}% a year")
                        if (d.tenureMonths != null) KeyValue("Installments", "${d.tenureMonths} months from ${d.firstDueDate ?: ""}")
                        KeyValue("Started", d.startDate)
                        d.dueDate?.let { KeyValue("Due", it) }
                        KeyValue("Status", debtStatusLabel(d.status))
                        d.counterpartyEmail?.let { KeyValue("Email", it) }
                        d.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (d.status == "active") item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(if (d.direction == "borrowed") "Record repayment" else "Record received", false, { pay = true }, Modifier.weight(1f))
                        RowButton("Add charge", { charge = true }, Modifier.weight(1f))
                    }
                }
                if (d.interestMethod == "reducing_balance" || d.interestMethod == "flat") item {
                    OutlinedButton(onClick = { go(R.debtSchedule(d.id)) }, modifier = Modifier.fillMaxWidth()) { Text("Installment schedule") }
                }
                item { Text("Payments", style = MaterialTheme.typography.titleMedium) }
                if (payments.isEmpty()) item { Text("No payments yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                else item { Text("Tap a payment to correct or remove it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(payments, key = { it.id }) { p ->
                    ListRow(p.paymentDate + if (p.isEarlySettlement) " · early settlement" else "",
                        "Interest ${fmt(p.interestPortion ?: BigDecimal.ZERO, ccy)} · principal ${fmt(p.principalPortion ?: BigDecimal.ZERO, ccy)}" +
                            ((p.chargesPortion ?: BigDecimal.ZERO).takeIf { it.signum() != 0 }?.let { " · charges ${fmt(it, ccy)}" } ?: ""),
                        onClick = { paymentMenu = p }, trailing = { MoneyText(p.amount, ccy) })
                }
                if (charges.isNotEmpty()) {
                    item { Text("Charges", style = MaterialTheme.typography.titleMedium) }
                    items(charges, key = { "c" + it.id }) { c ->
                        ListRow(c.description?.ifBlank { null } ?: "Charge", c.chargeDate, onClick = { chargeMenu = c }, trailing = { MoneyText(c.amount, ccy) })
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            d.status == "active" && bal?.totalOutstanding?.signum() == 0 ->
                                OutlinedButton(onClick = { r.write({ toast(if (it == null) "Marked settled" else "Failed: $it") }) { r.planning.setDebtStatus(d, "settled") } },
                                    modifier = Modifier.fillMaxWidth()) { Text("Mark as settled") }
                            d.status == "active" ->
                                OutlinedButton(onClick = { r.write({ toast(if (it == null) "Written off" else "Failed: $it") }) { r.planning.setDebtStatus(d, "written_off") } },
                                    modifier = Modifier.fillMaxWidth()) { Text(if (d.direction == "lent") "Write off (will not be repaid)" else "Mark as forgiven") }
                            else ->
                                OutlinedButton(onClick = { r.write({ toast(if (it == null) "Debt reopened" else "Failed: $it") }) { r.planning.setDebtStatus(d, "active") } },
                                    modifier = Modifier.fillMaxWidth()) { Text("Reopen") }
                        }
                        TextButton(onClick = { deleteDebt = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Delete debt", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            val outstanding = bal?.totalOutstanding ?: BigDecimal.ZERO
            if (pay) PaymentDialog("Record payment", ccy, outstanding, null, { pay = false }) { amount, date, accountId, early, notes ->
                pay = false
                r.write({ toast(if (it == null) "Payment recorded" else "Failed: $it") }) {
                    r.planning.recordDebtPayment(d.id, amount, date, accountId, early, notes)
                }
            }
            editPayment?.let { p ->
                PaymentDialog("Correct payment", ccy, outstanding + p.amount, p, { editPayment = null }) { amount, date, accountId, early, notes ->
                    editPayment = null
                    r.write({ toast(if (it == null) "Payment corrected" else "Failed: $it") }) {
                        r.planning.updateDebtPayment(p.id, amount, date, accountId, early, notes)
                    }
                }
            }
            paymentMenu?.let { p ->
                ChoiceDialog("Payment of ${fmt(p.amount, ccy)}", "${p.paymentDate}${p.notes?.let { " · $it" } ?: ""}", { paymentMenu = null },
                    listOf("Edit" to { paymentMenu = null; editPayment = p }, "Delete" to { paymentMenu = null; deletePayment = p }))
            }
            deletePayment?.let { p ->
                ConfirmDialog("Delete this payment?", "The payment of ${fmt(p.amount, ccy)} on ${p.paymentDate} is removed, along with its entries in your accounts. The amount owed goes back up.",
                    "Delete", { deletePayment = null }) {
                    deletePayment = null
                    r.write({ toast(if (it == null) "Payment deleted" else "Failed: $it") }) { r.planning.deleteDebtPayment(p.id) }
                }
            }
            if (charge) ChargeDialog("Add charge", ccy, null, { charge = false }) { amount, date, desc ->
                charge = false
                r.write({ toast(if (it == null) "Charge added" else "Failed: $it") }) { r.planning.addDebtCharge(d.id, amount, date, desc) }
            }
            editCharge?.let { c ->
                ChargeDialog("Edit charge", ccy, c, { editCharge = null }) { amount, date, desc ->
                    editCharge = null
                    r.write({ toast(if (it == null) "Charge updated" else "Failed: $it") }) { r.planning.updateDebtCharge(c.id, amount, date, desc) }
                }
            }
            chargeMenu?.let { c ->
                ChoiceDialog("Charge of ${fmt(c.amount, ccy)}", "${c.chargeDate} · ${c.description ?: ""}", { chargeMenu = null },
                    listOf("Edit" to { chargeMenu = null; editCharge = c }, "Delete" to {
                        chargeMenu = null
                        r.write({ toast(if (it == null) "Charge deleted" else "Failed: $it") }) { r.planning.deleteDebtCharge(c.id) }
                    }))
            }
            if (deleteDebt) ConfirmDialog("Delete this debt?",
                "${d.counterpartyName}, its ${payments.size} payment(s), charges and schedule are deleted. Any money it moved in your accounts is taken back out. This cannot be undone.",
                "Delete", { deleteDebt = false }) {
                deleteDebt = false; busy = true
                r.write({ err -> busy = false; if (err == null) { toast("Debt deleted"); back() } else toast("Failed: $err") }) { r.planning.deleteDebt(d.id) }
            }
        }
    }
}

private data class DebtDetail(val debt: DebtDto, val balance: DebtBalanceDto?, val payments: List<DebtPaymentDto>, val charges: List<DebtChargeDto>)

private fun methodLabel(m: String) = mapOf("none" to "Interest-free", "simple" to "Simple interest",
    "reducing_balance" to "Installments (reducing balance)", "flat" to "Installments (flat rate)")[m] ?: pretty(m)

@Composable
private fun ChoiceDialog(title: String, body: String, dismiss: () -> Unit, choices: List<Pair<String, () -> Unit>>) =
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(body) },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                choices.forEach { (label, act) ->
                    TextButton(onClick = act) { Text(label, color = if (label == "Delete") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Close") } })

@Composable
private fun ConfirmDialog(title: String, body: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) =
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(body) },
        confirmButton = { TextButton(onClick = confirm) { Text(action, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })

@Composable
private fun PaymentDialog(title: String, ccy: String, outstanding: BigDecimal, initial: DebtPaymentDto?, dismiss: () -> Unit,
                          save: (BigDecimal, LocalDate, String?, Boolean, String?) -> Unit) {
    val r = repos()
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val minor = r.ledger.minorUnits(ccy)
    var amount by remember { mutableStateOf(initial?.let { com.promoney.app.ui.components.editAmount(it.amount, minor) } ?: "") }
    var date by remember { mutableStateOf(initial?.paymentDate?.let(LocalDate::parse) ?: LocalDate.now()) }
    var accountId by remember { mutableStateOf<String?>(initial?.accountId) }
    var early by remember { mutableStateOf(initial?.isEarlySettlement ?: false) }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyMoney("Outstanding", outstanding, ccy)
            AmountField(amount, { amount = it }, ccy, minorUnits = minor)
            DateField(date, { date = it })
            Picker("Paid from / into account", accounts.filter { it.currency == ccy && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name },
                { accountId = it.id }, noneLabel = "No account (cash outside ProMoney)", onNone = { accountId = null })
            SwitchRow("Pay off everything (early settlement)", early) { early = it; if (it) amount = com.promoney.app.ui.components.editAmount(outstanding, minor) }
            TextInput(notes, { notes = it }, "Notes")
            Text("Payments go to charges and interest first, then principal.", style = MaterialTheme.typography.bodySmall)
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (a, e) = parseAmount(amount, minor)
        when { a == null -> error = e; a > outstanding -> error = "payment_exceeds_outstanding"; else -> save(a, date, accountId, early, notes.ifBlank { null }) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun ChargeDialog(title: String, ccy: String, initial: DebtChargeDto?, dismiss: () -> Unit, save: (BigDecimal, LocalDate, String) -> Unit) {
    val r = repos()
    val minor = r.ledger.minorUnits(ccy)
    var amount by remember { mutableStateOf(initial?.let { com.promoney.app.ui.components.editAmount(it.amount, minor) } ?: "") }
    var date by remember { mutableStateOf(initial?.chargeDate?.let(LocalDate::parse) ?: LocalDate.now()) }
    var desc by remember { mutableStateOf(initial?.description ?: "Late fee") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AmountField(amount, { amount = it }, ccy, minorUnits = minor); DateField(date, { date = it }); TextInput(desc, { desc = it }, "Description", maxLength = 200); ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = { val (a, e) = parseAmount(amount, minor); if (a == null) error = e else save(a, date, desc.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun DebtScheduleScreen(id: String, back: () -> Unit) {
    val r = repos()
    val data = rememberLoad(id) {
        kotlinx.coroutines.coroutineScope {
            val d = async { r.planning.debt(id) }
            val s = async { r.planning.debtSchedule(id) }
            val p = async { r.planning.debtPayments(id) }
            Triple(d.await() ?: throw IllegalArgumentException("debt_not_found"), s.await(), p.await())
        }
    }
    ScreenScaffold("Installment schedule", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (d, rows, payments) ->
            val states = DebtScheduleStatus.of(rows.map { (it.totalDue ?: (it.principalDue + it.interestDue)) to LocalDate.parse(it.dueDate) },
                payments.fold(BigDecimal.ZERO) { s, p -> s + (p.principalPortion ?: BigDecimal.ZERO) + (p.interestPortion ?: BigDecimal.ZERO) }, LocalDate.now())
            ListBody {
                if (rows.isEmpty()) item { EmptyState("No schedule", "Schedules exist for loans with a reducing-balance or flat rate.") }
                else item {
                    SectionCard("Summary") {
                        KeyValue("Installments", "${rows.size}")
                        KeyValue("Paid", "${states.count { it == DebtScheduleStatus.PAID }}")
                        val overdue = states.count { it == DebtScheduleStatus.OVERDUE }
                        if (overdue > 0) KeyValue("Overdue", "$overdue")
                        KeyMoney("Total of installments", rows.fold(BigDecimal.ZERO) { s, x -> s + (x.totalDue ?: (x.principalDue + x.interestDue)) }, d.currencyCode)
                    }
                }
                items(rows.size, key = { rows[it].id }) { i ->
                    val s = rows[i]
                    ListRow("${s.seqNo}. ${s.dueDate} · ${states[i].label}",
                        "Principal ${fmt(s.principalDue, d.currencyCode)} · interest ${fmt(s.interestDue, d.currencyCode)}",
                        trailing = { MoneyText(s.totalDue ?: (s.principalDue + s.interestDue), d.currencyCode) })
                }
            }
        }
    }
}

/** Which installments are covered by what has been paid so far (in order), and which are overdue. */
enum class DebtScheduleStatus(val label: String) {
    PAID("Paid"), PARTLY_PAID("Partly paid"), OVERDUE("Overdue"), DUE("Due");
    companion object {
        fun of(rows: List<Pair<BigDecimal, LocalDate>>, paid: BigDecimal, today: LocalDate): List<DebtScheduleStatus> {
            var left = paid
            return rows.map { (due, date) ->
                val covered = left.min(due).max(BigDecimal.ZERO)
                left -= covered
                when {
                    covered >= due -> PAID
                    date.isBefore(today) -> OVERDUE
                    covered.signum() > 0 -> PARTLY_PAID
                    else -> DUE
                }
            }
        }
    }
}

@Composable
fun DebtFormScreen(back: () -> Unit, editId: String? = null) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    var currencies by remember { mutableStateOf(listOf("PKR")) }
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
    var moveMoney by rememberSaveable { mutableStateOf(true) }
    var notes by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(editId == null) }
    var hasPayments by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        runCatching { r.ledger.currencies().map { it.code } }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { currencies = it }
        if (editId == null) runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { if (principal.isEmpty()) currency = it }
    }
    if (editId != null && !loaded) LaunchedEffect(editId) {
        val d = runCatching { r.planning.debt(editId) }.getOrNull()
        if (d == null) { error = "debt_not_found"; return@LaunchedEffect }
        hasPayments = runCatching { r.planning.debtPayments(editId).isNotEmpty() }.getOrDefault(true)
        direction = d.direction; type = d.debtType ?: "personal"; name = d.counterpartyName; email = d.counterpartyEmail.orEmpty()
        currency = d.currencyCode; principal = com.promoney.app.ui.components.editAmount(d.principal, r.ledger.minorUnits(d.currencyCode))
        start = d.startDate; due = d.dueDate; method = d.interestMethod
        rate = d.annualRate?.takeIf { it.signum() != 0 }?.stripTrailingZeros()?.toPlainString().orEmpty()
        tenure = d.tenureMonths?.toString().orEmpty(); firstDue = d.firstDueDate ?: firstDue
        accountId = d.linkedAccountId; notes = d.notes.orEmpty(); loaded = true
    }
    if (editId != null) LaunchedEffect(editId) {
        hasPayments = runCatching { r.planning.debtPayments(editId).isNotEmpty() }.getOrDefault(hasPayments)
    }
    val minor = r.ledger.minorUnits(currency)
    val locked = editId != null && hasPayments
    val installments = method == "reducing_balance" || method == "flat"
    ScreenScaffold(if (editId == null) "New debt" else "Edit debt", onBack = back) { pad ->
        if (!loaded) { Column(Modifier.fillMaxSize().padding(pad).padding(16.dp)) { if (error != null) ErrorMessage(error) else Text("Loading...") }; return@ScreenScaffold }
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (editId == null) Chips(listOf("borrowed", "lent"), direction, { if (it == "borrowed") "I borrowed" else "I lent" }) { direction = it }
            else KeyValue("Direction", if (direction == "borrowed") "I borrowed" else "I lent")
            Picker("Type", listOf("family", "friend", "personal", "bank_loan", "employer_advance", "other"), type, ::pretty, { type = it })
            TextInput(name, { name = it }, if (direction == "borrowed") "Lender name" else "Borrower name", maxLength = 120)
            TextInput(email, { email = it }, "Their email (optional)", keyboard = KeyboardType.Email)
            if (locked) Text("Payments are recorded, so the amount, dates, interest and account are locked. Delete the payments first to change them.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (editId == null) Picker("Currency", currencies, currency, { it }, { currency = it; accountId = null })
            else KeyValue("Currency", currency)
            if (!locked) {
                AmountField(principal, { principal = it }, currency, "Amount (principal)", minorUnits = minor)
                DateField(LocalDate.parse(start), { start = it.toString() }, "Start date")
                Picker("Interest", listOf("none", "simple", "reducing_balance", "flat"), method, ::methodLabel, { method = it })
                if (method != "none") TextInput(rate, { rate = it.filter { c -> c.isDigit() || c == '.' }.take(8) }, "Annual rate % (0 to 100)", keyboard = KeyboardType.Decimal)
                if (installments) {
                    TextInput(tenure, { tenure = it.filter(Char::isDigit).take(3) }, "Number of months (1 to 480)", keyboard = KeyboardType.Number)
                    DateField(LocalDate.parse(firstDue), { firstDue = it.toString() }, "First installment due")
                }
                Picker("Account the money went to / came from", accounts.filter { it.currency == currency && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name },
                    { accountId = it.id }, noneLabel = "Not linked", onNone = { accountId = null })
                if (editId == null && accountId != null) SwitchRow(if (direction == "borrowed") "Add this money to the account balance" else "Take this money out of the account balance",
                    moveMoney, "Turn off if the account already shows it.") { moveMoney = it }
            } else {
                KeyMoney("Amount (principal)", principal.toBigDecimalOrNull() ?: BigDecimal.ZERO, currency)
                KeyValue("Interest", methodLabel(method) + if (method != "none") " · $rate%" else "")
            }
            if (!installments) DateField(due?.let(LocalDate::parse), { due = it.toString() }, "Due date (optional)")
            if (!installments && due != null) TextButton(onClick = { due = null }) { Text("Clear due date") }
            TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = 2000)
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                error = null
                if (name.isBlank()) { error = "required"; return@PrimaryButton }
                val (p, e) = parseAmount(principal, minor); if (p == null) { error = e; return@PrimaryButton }
                val rt = if (method == "none") null else rate.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 && it <= BigDecimal(100) } ?: run { error = "invalid_debt"; return@PrimaryButton }
                val n = if (installments) tenure.toIntOrNull()?.takeIf { it in 1..480 } ?: run { error = "invalid_debt"; return@PrimaryButton } else null
                val s = LocalDate.parse(start)
                val dd = if (installments) null else due?.let(LocalDate::parse)
                if (dd != null && dd.isBefore(s)) { error = "invalid_date"; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast(if (editId == null) "Debt saved" else "Debt updated"); back() } else error = err }) {
                    if (editId == null) r.planning.createDebt(direction, type, name.trim(), email.trim().ifBlank { null }, currency, p, s, dd,
                        method, rt, n, if (n != null) LocalDate.parse(firstDue) else null, accountId, notes.ifBlank { null }, moveMoney)
                    else r.planning.updateDebt(editId, type, name.trim(), email.trim().ifBlank { null }, p, s, dd,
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
    var currency by rememberSaveable { mutableStateOf<String?>(null) }
    val all = rememberLoad { r.planning.debtBalances().filter { it.direction == "borrowed" && it.status == "active" && it.totalOutstanding.signum() > 0 } }
    LaunchedEffect(Unit) {
        if (currency == null) currency = runCatching { r.account.settings()?.reportingCurrency }.getOrNull() ?: "PKR"
    }
    val ccy = currency ?: "PKR"
    val data = rememberLoad(ccy) { r.insights.planOptions(ccy) ?: emptyList() }
    var budget by rememberSaveable(ccy) { mutableStateOf<String?>(null) }
    val minor = r.ledger.minorUnits(ccy)
    ScreenScaffold("Payoff planner", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { debts ->
            val other = ((all.state as? com.promoney.app.data.Load.Ready<List<DebtBalanceDto>>)?.value.orEmpty().map { it.currencyCode } + ccy).distinct().sorted()
            ListBody {
                item { EstimateBadge() }
                if (other.size > 1) item { Chips(other, ccy, { it }) { currency = it } }
                if (debts.isEmpty()) { item { EmptyState("No debts to plan", "Money you borrowed and credit card balances in $ccy appear here.") }; return@ListBody }
                val minTotal = debts.fold(BigDecimal.ZERO) { s, d -> s + d.minPayment }
                val text = budget ?: com.promoney.app.ui.components.editAmount(minTotal, minor)
                val monthly = parseAmount(text, minor).first
                item {
                    SectionCard("Monthly amount for debts") {
                        KeyMoney("Total owed", debts.fold(BigDecimal.ZERO) { s, d -> s + d.balance }, ccy)
                        KeyMoney("Minimum payments", minTotal, ccy)
                        AmountField(text, { budget = it }, ccy, "I can pay each month", minorUnits = minor)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(BigDecimal.ONE, BigDecimal("1.25"), BigDecimal("1.5"), BigDecimal(2)).forEach { f ->
                                TextButton(onClick = { budget = com.promoney.app.ui.components.editAmount(minTotal.multiply(f).setScale(0, java.math.RoundingMode.UP), minor) }) {
                                    Text(if (f == BigDecimal.ONE) "Minimum" else "x${f.stripTrailingZeros().toPlainString()}")
                                }
                            }
                        }
                    }
                }
                if (monthly == null || monthly.signum() <= 0) { item { Text("Enter the amount you can pay each month.", color = MaterialTheme.colorScheme.error) }; return@ListBody }
                if (monthly < minTotal) {
                    item { Text("This is less than the minimum payments (${fmt(minTotal, ccy)}). Increase it to see a plan.", color = MaterialTheme.colorScheme.error) }
                    return@ListBody
                }
                val plans = PayoffPlanner.Strategy.entries.map { PayoffPlanner.plan(debts, monthly, it, minor) }
                val best = plans.filter { it.months != null }.minWithOrNull(compareBy<PayoffPlanner.Plan> { it.totalInterest }.thenBy { it.months!! })
                items(plans, key = { it.strategy.name }) { p ->
                    SectionCard(if (p.strategy == PayoffPlanner.Strategy.SNOWBALL) "Snowball — smallest balance first" else "Avalanche — highest rate first") {
                        if (p.months == null) Text("At this amount the debts are not paid off within ${PayoffPlanner.MAX_MONTHS / 12} years. Increase the monthly amount.")
                        else {
                            if (p === best && plans.count { it.months != null } > 1) Text("Saves the most interest", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            KeyValue("Debt-free by", "${LocalDate.now().plusMonths(p.months!!.toLong()).format(java.time.format.DateTimeFormatter.ofPattern("MMM yyyy"))} (${monthsText(p.months!!)})")
                            KeyMoney("Total interest", p.totalInterest, ccy)
                            Text("Order", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            p.perDebt.forEachIndexed { i, d -> KeyValue("${i + 1}. ${d.name}", d.monthsToPayoff?.let { m -> "paid off in ${monthsText(m)}" } ?: "-") }
                        }
                    }
                }
                item {
                    SectionCard("Your debts") {
                        debts.forEach { d -> KeyValue(d.name, "${fmt(d.balance, ccy)} · ${d.annualRatePct.stripTrailingZeros().toPlainString()}% · min ${fmt(d.minPayment, ccy)}") }
                    }
                }
                item { Text("Assumes the same payment every month and the stated rates. Minimum is the installment for loans with a schedule, otherwise 5% of the balance. Actual results vary.", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

private fun monthsText(m: Int): String {
    val y = m / 12; val mo = m % 12
    return listOfNotNull(y.takeIf { it > 0 }?.let { if (it == 1) "1 year" else "$it years" }, mo.takeIf { it > 0 || y == 0 }?.let { if (it == 1) "1 month" else "$it months" }).joinToString(" ")
}
