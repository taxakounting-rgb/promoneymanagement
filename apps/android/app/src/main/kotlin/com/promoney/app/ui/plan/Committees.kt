package com.promoney.app.ui.plan

import com.promoney.app.ui.components.RowButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.promoney.app.data.remote.CommitteeDto
import com.promoney.app.data.repo.AccountUi
import com.promoney.app.data.repo.PlanningRepository
import com.promoney.app.ui.components.AmountField
import com.promoney.app.ui.components.Chips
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
import com.promoney.app.ui.components.editAmount
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.finance.Committees
import com.promoney.core.finance.Committees.RoundState
import com.promoney.core.money.MoneyFormat
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val dayFmt = DateTimeFormatter.ofPattern("d MMM yyyy")
private fun LocalDate.nice(): String = format(dayFmt)
private fun freqLabel(api: String) = Committees.Frequency.of(api).label

/** Accounts money can be paid from / received into: not archived, same currency, not a committee's own account. */
private fun payableAccounts(all: List<AccountUi>, currency: String, committeeAccount: String) =
    all.filter { !it.archived && it.currency == currency && it.id != committeeAccount && !(it.entity.type == "other_asset" && it.name.startsWith("Committee: ")) }

@Composable
fun CommitteesScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    var tab by rememberSaveable { mutableStateOf("active") }
    val data = rememberLoad { r.planning.committeeViews() }
    ScreenScaffold("Committees", onBack = back, onAdd = { go(R.COMMITTEE_NEW) }, addLabel = "New committee") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { all ->
            val list = all.filter { if (tab == "active") it.committee.status == "active" else it.committee.status != "active" }
            ListBody {
                item { Chips(listOf("active", "past"), tab, { if (it == "active") "Running" else "Completed" }) { tab = it } }
                val running = all.filter { it.committee.status == "active" }
                if (tab == "active" && running.isNotEmpty()) item {
                    SectionCard("This month") {
                        val today = LocalDate.now()
                        running.groupBy { it.committee.currencyCode }.forEach { (ccy, l) ->
                            val due = l.flatMap { v -> v.summary.rounds.filter { it.state != RoundState.PAID && !it.date.isAfter(today.withDayOfMonth(today.lengthOfMonth())) }
                                .map { v.committee.installmentAmount } }.fold(BigDecimal.ZERO, BigDecimal::add)
                            KeyMoney("Installments due ($ccy)", due, ccy)
                            KeyMoney("Paid in, not yet received ($ccy)", l.fold(BigDecimal.ZERO) { s, v -> s + v.summary.position }, ccy, colorBySign = true)
                        }
                        val overdue = running.sumOf { it.summary.overdueCount }
                        if (overdue > 0) Text(if (overdue == 1) "1 installment is overdue." else "$overdue installments are overdue.",
                            color = LocalFinanceColors.current.warning, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (list.isEmpty()) item {
                    if (tab == "active") EmptyState("No committees yet",
                        "A committee (BC) is a group where everyone pays the same amount every month and one member takes the whole pot each round. Add yours to track installments and your turn.",
                        "Add committee") { go(R.COMMITTEE_NEW) }
                    else EmptyState("Nothing here", "Completed and cancelled committees appear here.")
                }
                items(list, key = { it.committee.id }) { v -> CommitteeRow(v) { go(R.committee(v.committee.id)) } }
            }
        }
    }
}

@Composable
internal fun CommitteeRow(v: PlanningRepository.CommitteeView, open: () -> Unit) {
    val c = v.committee; val s = v.summary
    val next = s.nextToPay
    val sub = buildString {
        append("${s.paidCount}/${c.membersCount} paid · ${freqLabel(c.frequency)}")
        append(if (s.payoutReceived) " · pot received" else " · my turn ${s.myTurnDate.nice()}")
        if (next != null && next.state == RoundState.OVERDUE) append(" · overdue")
    }
    ListRow(c.name, sub, open, leading = Icons.Filled.Groups, trailing = { MoneyText(c.installmentAmount, c.currencyCode) })
}

@Composable
fun CommitteeDetailScreen(id: String, back: () -> Unit, go: (String) -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val fc = LocalFinanceColors.current
    val data = rememberLoad(id) {
        val c = r.planning.committee(id) ?: throw IllegalArgumentException("committee_not_found")
        r.planning.committeeView(c, r.planning.committeePayments(id))
    }
    var pay by remember { mutableStateOf<Int?>(null) }
    var receive by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<com.promoney.app.data.remote.CommitteePaymentDto?>(null) }
    var delete by remember { mutableStateOf(false) }
    val ready = data.state is com.promoney.app.data.Load.Ready<*>
    ScreenScaffold("Committee", onBack = back, actions = { if (ready) TextButton(onClick = { go(R.committeeEdit(id)) }) { Text("Edit") } }) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { v ->
            val c = v.committee; val s = v.summary
            val active = c.status == "active"
            ListBody {
                item { CommitteeHero(v) }
                if (active) item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.nextToPay?.let { n -> PrimaryButton("Pay round ${n.no}", false, { pay = n.no }, Modifier.weight(1f)) }
                        if (!s.payoutReceived) RowButton("Received pot", { receive = true }, Modifier.weight(1f))
                    }
                }
                if (active && s.overdueCount > 0) item {
                    Text(if (s.overdueCount == 1) "1 installment is overdue." else "${s.overdueCount} installments are overdue.",
                        color = fc.warning, fontWeight = FontWeight.SemiBold)
                }
                item { Text("Rounds", style = MaterialTheme.typography.titleMedium) }
                items(s.rounds, key = { it.no }) { rd ->
                    val paid = v.payments.firstOrNull { it.kind == "contribution" && it.roundNo == rd.no }
                    RoundRow(rd, paid, when {
                        paid != null -> ({ undo = paid })
                        active -> ({ pay = rd.no })
                        else -> null
                    })
                }
                v.payout?.let { p ->
                    item {
                        ListRow("Pot received", "${LocalDate.parse(p.paidOn).nice()} · tap to undo", { undo = p },
                            trailing = { MoneyText(p.amount, c.currencyCode) })
                    }
                }
                item {
                    Text("Installments move money into the \"Committee: ${c.name}\" account and the pot moves it out, so they are transfers, not expenses or income.",
                        style = MaterialTheme.typography.bodySmall, color = fc.muted)
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (active) OutlinedButton(onClick = { r.write({ toast(if (it == null) "Marked completed" else "Failed: $it") }) { r.planning.setCommitteeStatus(c, "completed") } },
                            modifier = Modifier.weight(1f)) { Text("Mark completed") }
                        else OutlinedButton(onClick = { r.write({ toast(if (it == null) "Committee reopened" else "Failed: $it") }) { r.planning.setCommitteeStatus(c, "active") } },
                            modifier = Modifier.weight(1f)) { Text("Reopen") }
                        TextButton(onClick = { delete = true }, modifier = Modifier.weight(1f)) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            pay?.let { round ->
                CommitteePayDialog(c, "Pay round $round", c.installmentAmount, { pay = null }) { accountId, amount, date ->
                    pay = null
                    r.write({ toast(if (it == null) "Round $round paid" else "Failed: $it") }) {
                        r.planning.recordCommitteePayment(c.id, "contribution", round, accountId, amount, date, null)
                    }
                }
            }
            if (receive) CommitteePayDialog(c, "Received the pot", s.pot, { receive = false }, into = true) { accountId, amount, date ->
                receive = false
                r.write({ toast(if (it == null) "Pot received" else "Failed: $it") }) {
                    r.planning.recordCommitteePayment(c.id, "payout", c.myPayoutRound, accountId, amount, date, null)
                }
            }
            undo?.let { p ->
                AlertDialog(onDismissRequest = { undo = null },
                    title = { Text(if (p.kind == "payout") "Undo pot received?" else "Undo round ${p.roundNo}?") },
                    text = { Text(if (p.transferId != null) "The transfer of ${MoneyFormat.format(p.amount, c.currencyCode)} is deleted and the account balances go back."
                                  else "This round was marked as paid when the committee was added. It is marked unpaid again.") },
                    confirmButton = { TextButton(onClick = {
                        undo = null
                        r.write({ toast(if (it == null) "Undone" else "Failed: $it") }) { r.planning.deleteCommitteePayment(p.id) }
                    }) { Text("Undo") } },
                    dismissButton = { TextButton(onClick = { undo = null }) { Text("Keep") } })
            }
            if (delete) AlertDialog(onDismissRequest = { delete = false }, title = { Text("Delete committee?") },
                text = { Text("${c.name}, its installments and its account are deleted. The money you paid goes back to the accounts it came from in ProMoney.") },
                confirmButton = { TextButton(onClick = {
                    delete = false
                    r.write({ if (it == null) { toast("Committee deleted"); back() } else toast("Failed: $it") }) { r.planning.deleteCommittee(c.id) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { delete = false }) { Text("Cancel") } })
        }
    }
}

/** Pot, progress and position of one committee (stateless, also used by previews). */
@Composable
internal fun CommitteeHero(v: PlanningRepository.CommitteeView) {
    val fc = LocalFinanceColors.current
    val c = v.committee; val s = v.summary
    val active = c.status == "active"
    SectionCard(c.name) {
        Text("Pot", style = MaterialTheme.typography.labelMedium, color = fc.muted)
        MoneyText(s.pot, c.currencyCode, style = MaterialTheme.typography.headlineMedium)
        Text("${MoneyFormat.format(c.installmentAmount, c.currencyCode)} x ${c.membersCount} members · ${freqLabel(c.frequency)}",
            style = MaterialTheme.typography.bodySmall, color = fc.muted)
        val f = s.paidCount.toFloat() / c.membersCount
        Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(8.dp).clip(RoundedCornerShape(50)).background(fc.muted.copy(alpha = 0.2f))) {
            Box(Modifier.fillMaxWidth(f).height(8.dp).clip(RoundedCornerShape(50)).background(fc.brand))
        }
        Text("${s.paidCount} of ${c.membersCount} installments paid", style = MaterialTheme.typography.bodySmall)
        KeyValue("My turn", "Round ${c.myPayoutRound} · ${s.myTurnDate.nice()}")
        KeyValue("Pot", if (s.payoutReceived) "Received ${v.payout?.paidOn?.let { LocalDate.parse(it).nice() } ?: ""}" else "Not received yet")
        KeyMoney("Paid in so far", s.totalPaid, c.currencyCode)
        KeyMoney("Left to pay", s.leftToPay, c.currencyCode)
        KeyMoney(if (s.position.signum() >= 0) "Committee owes you" else "You still owe", s.position.abs(), c.currencyCode)
        KeyValue("Runs", "${LocalDate.parse(c.startDate).nice()} to ${s.endDate.nice()}")
        val org = if (c.iAmOrganizer) "You" else c.organizerName
        if (!org.isNullOrBlank()) KeyValue("Organizer", org)
        if (!active) KeyValue("Status", if (c.status == "completed") "Completed" else "Cancelled")
        c.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = fc.muted) }
    }
}

@Composable
internal fun RoundRow(rd: Committees.Round, paid: com.promoney.app.data.remote.CommitteePaymentDto?, onClick: (() -> Unit)?) {
    val fc = LocalFinanceColors.current
    val (label, color) = when (rd.state) {
        RoundState.PAID -> "Paid" to fc.income
        RoundState.OVERDUE -> "Overdue" to fc.warning
        RoundState.NEXT -> "Due next" to fc.brand
        RoundState.UPCOMING -> "Upcoming" to fc.muted
    }
    ListRow("Round ${rd.no}" + if (rd.myTurn) " · your turn" else "",
        rd.date.nice() + (paid?.let { " · paid ${LocalDate.parse(it.paidOn).nice()}" + if (it.transferId == null) " (before adding)" else "" } ?: ""),
        onClick = onClick,
        trailing = { Text(label, color = color, style = MaterialTheme.typography.labelLarge) })
}

@Composable
private fun CommitteePayDialog(c: CommitteeDto, title: String, suggested: BigDecimal, dismiss: () -> Unit, into: Boolean = false,
                               save: (String, BigDecimal, LocalDate) -> Unit) {
    val r = repos()
    val all by r.ledger.accounts.collectAsState(initial = emptyList())
    val accounts = payableAccounts(all, c.currencyCode, c.accountId)
    var accountId by remember { mutableStateOf<String?>(null) }
    var amount by remember { mutableStateOf(editAmount(suggested)) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(accounts.size) { if (accountId == null) accountId = accounts.firstOrNull()?.id }
    val minor = r.ledger.minorUnits(c.currencyCode)
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (accounts.isEmpty()) Text("Add a ${c.currencyCode} account (cash, bank or wallet) first.")
            else Picker(if (into) "Received into" else "Paid from", accounts, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id })
            AmountField(amount, { amount = it }, c.currencyCode, minorUnits = minor)
            DateField(date, { date = it })
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (a, e) = parseAmount(amount, minor)
        val acc = accountId
        when {
            acc == null -> error = "account_not_found"
            a == null -> error = e
            else -> save(acc, a, date)
        }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun CommitteeFormScreen(back: () -> Unit, go: (String) -> Unit, editId: String? = null) {
    val r = repos()
    val toast = LocalToaster.current
    var name by rememberSaveable { mutableStateOf("") }
    var organizer by rememberSaveable { mutableStateOf("") }
    var iAmOrganizer by rememberSaveable { mutableStateOf(false) }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var installment by rememberSaveable { mutableStateOf("") }
    var members by rememberSaveable { mutableStateOf("10") }
    var frequency by rememberSaveable { mutableStateOf("monthly") }
    var start by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    var myRound by rememberSaveable { mutableStateOf("1") }
    var roundsPaid by rememberSaveable { mutableStateOf("") }
    var potReceived by rememberSaveable { mutableStateOf(false) }
    var notes by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var currencies by remember { mutableStateOf(listOf("PKR")) }
    var loaded by rememberSaveable { mutableStateOf(editId == null) }
    LaunchedEffect(Unit) {
        runCatching { r.ledger.currencies().map { it.code } }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { currencies = it }
        if (editId == null) runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { if (installment.isEmpty()) currency = it }
    }
    if (editId != null && !loaded) LaunchedEffect(editId) {
        val c = runCatching { r.planning.committee(editId) }.getOrNull() ?: run { error = "committee_not_found"; return@LaunchedEffect }
        name = c.name; organizer = c.organizerName.orEmpty(); iAmOrganizer = c.iAmOrganizer; currency = c.currencyCode
        installment = editAmount(c.installmentAmount, r.ledger.minorUnits(c.currencyCode)); members = c.membersCount.toString()
        frequency = c.frequency; start = c.startDate; myRound = c.myPayoutRound.toString(); notes = c.notes.orEmpty(); loaded = true
    }
    val minor = r.ledger.minorUnits(currency)
    val n = members.toIntOrNull()
    val mine = myRound.toIntOrNull()
    val startDate = LocalDate.parse(start)
    val freq = Committees.Frequency.of(frequency)
    val today = LocalDate.now()
    // Rounds whose date has passed: the user may already have paid them before adding the committee here.
    val pastRounds = if (n != null && n >= 2) (1..n).count { !Committees.roundDate(startDate, freq, it).isAfter(today) } else 0
    val myTurnPassed = n != null && mine != null && mine in 1..n && !Committees.roundDate(startDate, freq, mine).isAfter(today)

    ScreenScaffold(if (editId == null) "New committee" else "Edit committee", onBack = back) { pad ->
        if (!loaded) { Column(Modifier.fillMaxSize().padding(pad).padding(16.dp)) { if (error != null) ErrorMessage(error) else Text("Loading...") }; return@ScreenScaffold }
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(name, { name = it }, "Committee name", maxLength = 120, supporting = "For example: Office committee, Family BC")
            SwitchRow("I am the organizer", iAmOrganizer) { iAmOrganizer = it }
            if (!iAmOrganizer) TextInput(organizer, { organizer = it }, "Organizer name (optional)", maxLength = 120)
            if (editId == null) Picker("Currency", currencies, currency, { it }, { currency = it }) else KeyValue("Currency", currency)
            AmountField(installment, { installment = it }, currency, "Installment per round", minorUnits = minor)
            TextInput(members, { members = it.filter(Char::isDigit).take(3) }, "Number of members (2 to 100)", keyboard = KeyboardType.Number)
            Chips(Committees.Frequency.entries.map { it.api }, frequency, ::freqLabel) { frequency = it }
            DateField(startDate, { start = it.toString() }, "First round date")
            TextInput(myRound, { myRound = it.filter(Char::isDigit).take(3) }, "My turn (round number)", keyboard = KeyboardType.Number,
                supporting = if (n != null && mine != null && mine in 1..n && n >= 2) "You get the pot on ${Committees.roundDate(startDate, freq, mine).nice()}" else null)
            if (editId == null && pastRounds > 0) {
                TextInput(roundsPaid, { roundsPaid = it.filter(Char::isDigit).take(3) }, "Rounds I already paid (before today)", keyboard = KeyboardType.Number,
                    supporting = "$pastRounds round(s) are due by today. They are recorded without moving money today.")
                if (myTurnPassed) SwitchRow("I already received the pot", potReceived) { potReceived = it }
            }
            TextInput(notes, { notes = it }, "Notes", singleLine = false)
            val inst = parseAmount(installment, minor).first
            if (inst != null && n != null && n in 2..100) SectionCard("Summary") {
                KeyMoney("Pot each round", Committees.pot(inst, n), currency)
                KeyValue("Last round", Committees.roundDate(startDate, freq, n).nice())
                KeyValue("Total you pay", MoneyFormat.format(inst.multiply(BigDecimal(n)), currency))
            }
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                if (name.isBlank()) { error = "required"; return@PrimaryButton }
                val (a, e) = parseAmount(installment, minor); if (a == null) { error = e; return@PrimaryButton }
                if (n == null || n !in 2..100 || mine == null || mine !in 1..n) { error = "invalid_committee"; return@PrimaryButton }
                val paid = roundsPaid.toIntOrNull() ?: 0
                if (paid > pastRounds) { error = "invalid_committee"; return@PrimaryButton }
                saving = true
                if (editId != null) {
                    r.write({ err -> saving = false; if (err == null) { toast("Committee updated"); back() } else error = err }) {
                        r.planning.updateCommittee(editId, name.trim(), a, n, frequency, startDate, mine,
                            organizer.trim().ifBlank { null }.takeIf { !iAmOrganizer }, iAmOrganizer, notes.ifBlank { null })
                    }
                    return@PrimaryButton
                }
                var created: String? = null
                r.write({ err ->
                    saving = false
                    if (err == null) { toast("Committee saved"); back(); created?.let { go(R.committee(it)) } } else error = err
                }) {
                    created = r.planning.createCommittee(name.trim(), currency, a, n, frequency, startDate, mine,
                        organizer.trim().ifBlank { null }.takeIf { !iAmOrganizer }, iAmOrganizer, paid, potReceived && myTurnPassed, notes.ifBlank { null })
                }
            })
        }
    }
}
