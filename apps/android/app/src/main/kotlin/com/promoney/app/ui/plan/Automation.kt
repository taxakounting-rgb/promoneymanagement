package com.promoney.app.ui.plan

import com.promoney.app.ui.components.RowButton
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.promoney.core.money.MoneyFormat
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import com.promoney.app.data.remote.RecurringRuleDto
import com.promoney.app.data.repo.AutomationRepository.CalendarEvent
import com.promoney.app.data.repo.AutomationRepository.EventKind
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
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.parseOptionalAmount
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.txn.categoryOptions
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

val FREQUENCIES = listOf("daily", "weekly", "biweekly", "monthly", "quarterly", "annual", "custom")

// ---------------------------------------------------------------- bills

@Composable
fun BillsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val data = rememberLoad {
        val (bills, rules) = com.promoney.app.data.both({ r.automation.bills() }, { r.automation.rules().associateBy { it.id } })
        bills.map { b -> b to rules[b.recurringRuleId]?.let { r.automation.billDue(it) } }
    }
    ScreenScaffold("Bills", onBack = back, onAdd = { go(R.BILL_NEW) }, addLabel = "New bill") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { all ->
            val (archived, bills) = all.partition { it.first.status == "archived" }
            ListBody {
                if (archived.isNotEmpty()) {
                    item(key = "archived-header") { com.promoney.app.ui.components.CollapsibleHeader("Archived bills", archived.size, showArchived) { showArchived = !showArchived } }
                    if (showArchived) items(archived, key = { it.first.id }) { (b, _) ->
                        ListRow(b.name, "Archived · no reminders", { go(R.bill(b.id)) }, trailing = {
                            TextButton(onClick = { r.write({ toast(if (it == null) "Restored" else "Failed: $it"); data.refresh() }) { r.automation.setBillStatus(b, "active") } }) { Text("Restore") }
                        })
                    }
                }
                if (bills.isEmpty()) item { EmptyState("No bills yet", "Track electricity, gas, rent, school fees, internet and more. You can be reminded 7 days and 1 day before.", "Add bill") { go(R.BILL_NEW) } }
                items(bills.sortedBy { it.second ?: LocalDate.MAX }, key = { it.first.id }) { (b, next) ->
                    val overdue = next != null && next.isBefore(LocalDate.now())
                    ListRow(b.name, listOfNotNull(pretty(b.billType ?: "other"), next?.let { "next $it" } ?: pretty(b.status), "overdue".takeIf { overdue }).joinToString(" · "),
                        { go(R.bill(b.id)) }, trailing = { b.expectedAmount?.let { MoneyText(it, b.currencyCode) } })
                }
            }
        }
    }
}

@Composable
fun BillDetailScreen(id: String, back: () -> Unit, edit: () -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val data = rememberLoad(id) {
        val b = r.automation.bill(id) ?: throw IllegalArgumentException("not_found")
        val rule = r.automation.rule(b.recurringRuleId)
        val history = r.ledger.transactionsBetween(LocalDate.now().minusYears(1), LocalDate.now()).filter { it.kind == "expense" && it.description.equals(b.name, true) }
        Triple(b, rule, history)
    }
    var pay by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    ScreenScaffold("Bill", onBack = back, actions = { TextButton(onClick = edit) { Text("Edit") } }) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (b, rule, history) ->
            ListBody {
                item {
                    SectionCard(b.name) {
                        b.expectedAmount?.let { MoneyText(it, b.currencyCode, style = MaterialTheme.typography.headlineMedium) }
                        KeyValue("Type", pretty(b.billType ?: "other"))
                        rule?.let { KeyValue("Repeats", pretty(it.frequency)); r.automation.billDue(it)?.let { d -> KeyValue("Next due", d.toString()) } }
                        KeyValue("Recorded automatically", when {
                            b.expectedAmount == null -> "No (amount varies) — tap Mark paid"
                            b.accountId == null -> "No — choose a Pay from account below"
                            else -> "Yes, on the due date from " + (accounts.firstOrNull { it.id == b.accountId }?.name ?: "your account")
                        })
                        b.consumerRef?.let { KeyValue("Reference no.", it) }
                        KeyValue("Reminders", (b.reminderDays ?: listOf(7, 1)).joinToString(" and ") { "$it day(s) before" })
                        KeyValue("Status", pretty(b.status))
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Mark paid", false, {
                            val acct = b.accountId
                            val amt = b.expectedAmount
                            if (acct != null && amt != null) r.write({ if (it != null) toast("Failed: $it"); data.refresh() }) {
                                r.automation.payBill(b, amt, acct, LocalDate.now())
                                toast(paidMessage(r.automation.rule(b.recurringRuleId)?.let { r.automation.billDue(it) }))
                            } else pay = true
                        }, Modifier.weight(1f))
                        OutlinedButton(onClick = { r.write({ toast("Updated"); data.refresh() }) { r.automation.setBillStatus(b, if (b.status == "active") "paused" else "active") } },
                            modifier = Modifier.weight(1f)) { Text(if (b.status == "active") "Pause" else "Resume") }
                    }
                }
                item {
                    if (b.status == "archived")
                        OutlinedButton(onClick = { r.write({ toast(if (it == null) "Restored" else "Failed: $it"); data.refresh() }) { r.automation.setBillStatus(b, "active") } }, modifier = Modifier.fillMaxWidth()) { Text("Restore bill") }
                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RowButton("Edit bill", edit, Modifier.weight(1f))
                        OutlinedButton(onClick = { r.write({ toast(if (it == null) "Archived — find it under Archived bills" else "Failed: $it"); back() }) { r.automation.setBillStatus(b, "archived") } },
                            modifier = Modifier.weight(1f)) { Text("Archive") }
                    }
                }
                item {
                    TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete bill", color = MaterialTheme.colorScheme.error) }
                }
                if (b.status != "archived") item {
                    Picker("Pay from (records it automatically)", accounts.filter { it.currency == b.currencyCode && !it.archived }, accounts.firstOrNull { it.id == b.accountId }, { it.name },
                        { a -> r.write({ toast(if (it == null) "Saved" else "Failed: $it"); data.refresh() }) { r.automation.setBillAccount(b, rule, a.id) } },
                        noneLabel = "Choose later", onNone = { r.write({ data.refresh() }) { r.automation.setBillAccount(b, rule, null) } })
                }
                item { Text("Payment history", style = MaterialTheme.typography.titleMedium) }
                if (history.isEmpty()) item { Text("No payments recorded in the last year.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(history, key = { it.id }) { t -> ListRow(t.txnDate, accounts.firstOrNull { it.id == t.accountId }?.name, trailing = { MoneyText(BigDecimal(t.amount), t.currencyCode) }) }
            }
            if (pay) {
                var amount by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(b.expectedAmount)) }
                var accountId by remember { mutableStateOf(b.accountId ?: accounts.firstOrNull { it.currency == b.currencyCode && !it.archived }?.id) }
                var date by remember { mutableStateOf(LocalDate.now()) }
                var error by remember { mutableStateOf<String?>(null) }
                AlertDialog(onDismissRequest = { pay = false }, title = { Text("Pay ${b.name}") }, text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AmountField(amount, { amount = it }, b.currencyCode, minorUnits = r.ledger.minorUnits(b.currencyCode))
                        Picker("Paid from", accounts.filter { it.currency == b.currencyCode && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id })
                        DateField(date, { date = it }); ErrorMessage(error)
                    }
                }, confirmButton = { TextButton(onClick = {
                    val (a, e) = parseAmount(amount, r.ledger.minorUnits(b.currencyCode))
                    when { a == null -> error = e; accountId == null -> error = "account_not_found"
                        else -> { pay = false; r.write({ if (it != null) toast("Failed: $it"); data.refresh() }) {
                            r.automation.payBill(b, a, accountId!!, date)
                            toast(paidMessage(r.automation.rule(b.recurringRuleId)?.let { r.automation.billDue(it) }))
                        } } }
                }) { Text("Save") } }, dismissButton = { TextButton(onClick = { pay = false }) { Text("Cancel") } })
            }
            if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete ${b.name}?") },
                text = { Text("The bill and its reminders are removed. Payments already recorded stay in your transactions.") },
                confirmButton = { TextButton(onClick = { confirmDelete = false; r.write({ toast(if (it == null) "Bill deleted" else "Failed: $it"); if (it == null) back() }) { r.automation.deleteBill(b) } }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
        }
    }
}

@Composable
fun BillFormScreen(back: () -> Unit, editId: String? = null) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("electricity") }
    var amount by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var frequency by rememberSaveable { mutableStateOf("monthly") }
    var due by rememberSaveable { mutableStateOf(LocalDate.now().plusDays(10).toString()) }
    var ref by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<com.promoney.app.data.remote.BillDto?>(null) }
    var loaded by rememberSaveable { mutableStateOf(editId == null) }
    LaunchedEffect(editId) {
        if (editId == null) return@LaunchedEffect
        val b = runCatching { r.automation.bill(editId) }.getOrNull() ?: return@LaunchedEffect
        editing = b
        if (!loaded) {
            val rule = runCatching { r.automation.rule(b.recurringRuleId) }.getOrNull()
            name = b.name; type = b.billType ?: "other"; amount = com.promoney.app.ui.components.editAmount(b.expectedAmount); currency = b.currencyCode
            accountId = b.accountId; categoryId = b.categoryId; ref = b.consumerRef ?: ""
            rule?.let { frequency = it.frequency.takeIf { f -> f in FREQUENCIES && f != "custom" } ?: "monthly"; r.automation.billDue(it)?.let { d -> due = d.toString() } }
            loaded = true
        }
    }
    val minor = r.ledger.minorUnits(currency)
    ScreenScaffold(if (editId != null) "Edit bill" else "New bill", onBack = back) { pad ->
        if (!loaded) { Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() }; return@ScreenScaffold }
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(name, { name = it }, "Bill name (e.g. LESCO electricity)", maxLength = 80)
            Picker("Type", listOf("electricity", "gas", "water", "rent", "school_fee", "insurance", "internet", "mobile", "tv_cable", "maintenance", "tax", "loan", "other"), type, ::pretty, { type = it })
            if (editId == null) TextInput(currency, { currency = it.uppercase().take(3) }, "Currency")
            AmountField(amount, { amount = it }, currency, "Amount (leave empty if it changes every month)", minorUnits = minor)
            Picker("Repeats", FREQUENCIES.filter { it != "custom" }, frequency, ::pretty, { frequency = it })
            DateField(LocalDate.parse(due), { due = it.toString() }, "Next due date")
            Picker("Pay from", accounts.filter { it.currency == currency && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id }, noneLabel = "Choose later", onNone = { accountId = null })
            val opts = categoryOptions(categories, "expense")
            Picker("Category", opts, opts.firstOrNull { it.first.id == categoryId }, { it.second }, { categoryId = it.first.id }, noneLabel = "Uncategorised", onNone = { categoryId = null })
            TextInput(ref, { ref = it }, "Consumer / reference number (optional)")
            Text("You get a reminder every day from 7 days before the due date. With an amount and a Pay from account, the bill is recorded as an expense on its due date automatically.", style = MaterialTheme.typography.bodySmall)
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                if (name.isBlank()) { error = "required"; return@PrimaryButton }
                val (a, e) = parseOptionalAmount(amount, minor); if (e != null) { error = e; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast(if (editId != null) "Bill updated" else "Bill saved"); back() } else error = err }) {
                    val b = editing
                    if (editId != null && b != null) r.automation.updateBill(b, name.trim(), type, a, accountId, categoryId, frequency, LocalDate.parse(due), ref.ifBlank { null })
                    else r.automation.createBill(name.trim(), type, a, currency, accountId, categoryId, frequency, LocalDate.parse(due), ref.ifBlank { null }, listOf(7, 1))
                }
            })
        }
    }
}

// ---------------------------------------------------------------- subscriptions

@Composable
fun SubscriptionsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    var showCancelled by rememberSaveable { mutableStateOf(false) }
    val data = rememberLoad {
        val (subs, rules) = com.promoney.app.data.both({ r.automation.subscriptions() }, { r.automation.rules().associateBy { it.id } })
        subs.map { s -> s to rules[s.recurringRuleId] }
    }
    ScreenScaffold("Subscriptions", onBack = back, onAdd = { go(R.SUB_NEW) }, addLabel = "New subscription") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { subs ->
            ListBody {
                val live = subs.filter { it.first.status != "cancelled" }
                if (live.isNotEmpty()) item {
                    SectionCard("Monthly cost") {
                        live.groupBy { it.first.currencyCode }.forEach { (c, l) ->
                            val m = l.fold(BigDecimal.ZERO) { s, (sub, rule) -> s + r.automation.monthlyEquivalent(sub.amount, rule?.frequency ?: "monthly") }
                            KeyMoney("Per month", m, c); KeyMoney("Per year", m.multiply(BigDecimal(12)), c)
                        }
                    }
                }
                if (subs.isEmpty()) item { EmptyState("No subscriptions", "Track streaming, software and memberships, with renewal reminders and price changes.", "Add subscription") { go(R.SUB_NEW) } }
                items(live, key = { it.first.id }) { (s, rule) ->
                    ListRow(s.name, listOfNotNull(pretty(s.status), rule?.let { pretty(it.frequency) }, rule?.let { r.automation.billDue(it) }?.let { "renews $it" }).joinToString(" · "),
                        { go(R.sub(s.id)) }, trailing = { MoneyText(s.amount, s.currencyCode) })
                }
                val cancelled = subs.filter { it.first.status == "cancelled" }
                if (cancelled.isNotEmpty()) {
                    item(key = "cancelled-header") { com.promoney.app.ui.components.CollapsibleHeader("Cancelled", cancelled.size, showCancelled) { showCancelled = !showCancelled } }
                    if (showCancelled) items(cancelled, key = { it.first.id }) { (s, rule) ->
                        ListRow(s.name, "Cancelled" + (s.cancelledAt?.let { " · ${it.take(10)}" } ?: ""), { go(R.sub(s.id)) }, trailing = {
                            TextButton(onClick = { r.write({ toast(if (it == null) "Reactivated" else "Failed: $it"); data.refresh() }) { r.automation.reactivateSubscription(s, rule) } }) { Text("Reactivate") }
                        })
                    }
                }
            }
        }
    }
}

/** Payments recorded for a subscription in the last year (Mark paid and automatic renewals record them under its name). */
private suspend fun subscriptionPayments(r: com.promoney.app.ui.components.Repos, name: String) =
    r.ledger.transactionsBetween(LocalDate.now().minusYears(1), LocalDate.now()).filter { it.kind == "expense" && it.description.equals(name, true) }.sortedByDescending { it.txnDate }

@Composable
fun SubscriptionDetailScreen(id: String, back: () -> Unit, edit: () -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val data = rememberLoad(id) { val s = r.automation.subscription(id) ?: throw IllegalArgumentException("not_found"); Triple(s, r.automation.rule(s.recurringRuleId), subscriptionPayments(r, s.name)) }
    var price by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    ScreenScaffold("Subscription", onBack = back, actions = { TextButton(onClick = edit) { Text("Edit") } }) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (s, rule, history) ->
            ListBody {
                item {
                    SectionCard(s.name) {
                        MoneyText(s.amount, s.currencyCode, style = MaterialTheme.typography.headlineMedium)
                        rule?.let { KeyValue("Billing", pretty(it.frequency)); r.automation.billDue(it)?.let { d -> KeyValue("Next renewal", d.toString()) } }
                        KeyValue("Recorded automatically", if (s.accountId == null) "No — choose a Charged to account below"
                            else "Yes, on the renewal date from " + (accounts.firstOrNull { it.id == s.accountId }?.name ?: "your account"))
                        s.trialEndsOn?.let { KeyValue("Trial ends", it) }
                        KeyValue("Category", pretty(s.serviceCategory ?: "other"))
                        KeyValue("Status", pretty(s.status))
                        s.website?.let { KeyValue("Website", it) }
                    }
                }
                if (s.status != "cancelled") item {
                    PrimaryButton("Mark paid", false, {
                        val acct = s.accountId
                        if (acct == null) toast("Choose a Charged to account first")
                        else r.write({ if (it != null) toast("Failed: $it"); data.refresh() }) {
                            r.automation.paySubscription(s, s.amount, acct, LocalDate.now())
                            toast(paidMessage(r.automation.rule(s.recurringRuleId)?.let { r.automation.billDue(it) }))
                        }
                    })
                }
                if (s.status != "cancelled") item {
                    Picker("Charged to (records it automatically)", accounts.filter { it.currency == s.currencyCode && !it.archived }, accounts.firstOrNull { it.id == s.accountId }, { it.name },
                        { a -> r.write({ toast(if (it == null) "Saved" else "Failed: $it"); data.refresh() }) { r.automation.setSubscriptionAccount(s, rule, a.id) } },
                        noneLabel = "Not set", onNone = { r.write({ data.refresh() }) { r.automation.setSubscriptionAccount(s, rule, null) } })
                }
                if (s.status != "cancelled") item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RowButton("Price changed", { price = true }, Modifier.weight(1f))
                        OutlinedButton(onClick = { r.write({ toast("Cancelled"); data.refresh() }) { r.automation.cancelSubscription(s); rule?.let { r.automation.cancel(it) } } },
                            modifier = Modifier.weight(1f)) { Text("Cancel") }
                    }
                }
                if (s.status == "cancelled") item {
                    PrimaryButton("Reactivate subscription", false, { r.write({ toast(if (it == null) "Reactivated" else "Failed: $it"); data.refresh() }) { r.automation.reactivateSubscription(s, rule) } })
                }
                item { TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete subscription", color = MaterialTheme.colorScheme.error) } }
                item { Text("Payment history", style = MaterialTheme.typography.titleMedium) }
                if (history.isEmpty()) item { Text("No payments recorded in the last year.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(history, key = { it.id }) { t -> ListRow(t.txnDate, accounts.firstOrNull { it.id == t.accountId }?.name, trailing = { MoneyText(BigDecimal(t.amount), t.currencyCode) }) }
            }
            if (price) {
                var amt by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(s.amount)) }
                AlertDialog(onDismissRequest = { price = false }, title = { Text("New price") }, text = {
                    AmountField(amt, { amt = it }, s.currencyCode, minorUnits = r.ledger.minorUnits(s.currencyCode))
                }, confirmButton = { TextButton(onClick = {
                    parseAmount(amt, r.ledger.minorUnits(s.currencyCode)).first?.let { v ->
                        price = false; r.write({ toast(if (it == null) "Price updated" else "Failed: $it"); data.refresh() }) { r.automation.changePrice(s, v) }
                    }
                }) { Text("Save") } }, dismissButton = { TextButton(onClick = { price = false }) { Text("Cancel") } })
            }
            if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete ${s.name}?") },
                text = { Text("The subscription and its renewals are removed. Charges already recorded stay in your transactions.") },
                confirmButton = { TextButton(onClick = { confirmDelete = false; r.write({ toast(if (it == null) "Subscription deleted" else "Failed: $it"); if (it == null) back() }) { r.automation.deleteSubscription(s) } }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
        }
    }
}

/** "Paid. Next due 12 Jan 2027." */
private fun paidMessage(next: LocalDate?) =
    "Paid and recorded." + (next?.let { " Next due " + it.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)) + "." } ?: "")

@Composable
fun SubscriptionEditScreen(id: String, back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val data = rememberLoad(id) { val s = r.automation.subscription(id) ?: throw IllegalArgumentException("not_found"); s to r.automation.rule(s.recurringRuleId) }
    ScreenScaffold("Edit subscription", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (s, rule) ->
            var name by rememberSaveable { mutableStateOf(s.name) }
            var amount by rememberSaveable { mutableStateOf(com.promoney.app.ui.components.editAmount(s.amount)) }
            var frequency by rememberSaveable { mutableStateOf(rule?.frequency?.takeIf { it in listOf("weekly", "monthly", "quarterly", "annual") } ?: "monthly") }
            var renewal by rememberSaveable { mutableStateOf((rule?.let { r.automation.billDue(it) } ?: LocalDate.now()).toString()) }
            var accountId by rememberSaveable { mutableStateOf(s.accountId) }
            var error by remember { mutableStateOf<String?>(null) }
            var saving by remember { mutableStateOf(false) }
            val minor = r.ledger.minorUnits(s.currencyCode)
            Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextInput(name, { name = it }, "Service name", maxLength = 80)
                AmountField(amount, { amount = it }, s.currencyCode, "Price", minorUnits = minor)
                Chips(listOf("weekly", "monthly", "quarterly", "annual"), frequency, ::pretty) { frequency = it }
                DateField(LocalDate.parse(renewal), { renewal = it.toString() }, "Next renewal")
                Picker("Charged to", accounts.filter { it.currency == s.currencyCode && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id }, noneLabel = "Not set", onNone = { accountId = null })
                Text("Payments from now on use the new price. Past payments keep their amount.", style = MaterialTheme.typography.bodySmall)
                ErrorMessage(error)
                PrimaryButton("Save changes", saving, {
                    if (name.isBlank()) { error = "required"; return@PrimaryButton }
                    val (a, e) = parseAmount(amount, minor); if (a == null) { error = e; return@PrimaryButton }
                    saving = true
                    r.write({ err -> saving = false; if (err == null) { toast("Subscription updated"); back() } else error = err }) {
                        r.automation.updateSubscription(s, name.trim(), frequency, LocalDate.parse(renewal))
                        val fresh = r.automation.subscription(s.id) ?: s
                        if (a.compareTo(fresh.amount) != 0) r.automation.changePrice(fresh, a)
                        if (accountId != fresh.accountId) r.automation.setSubscriptionAccount(r.automation.subscription(s.id) ?: fresh, r.automation.rule(s.recurringRuleId), accountId)
                    }
                })
            }
        }
    }
}

@Composable
fun SubscriptionFormScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("streaming") }
    var amount by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var frequency by rememberSaveable { mutableStateOf("monthly") }
    var renewal by rememberSaveable { mutableStateOf(LocalDate.now().plusMonths(1).toString()) }
    var trial by rememberSaveable { mutableStateOf<String?>(null) }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var website by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val minor = r.ledger.minorUnits(currency)
    ScreenScaffold("New subscription", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(name, { name = it }, "Service name", maxLength = 80)
            Picker("Category", listOf("streaming", "music", "software", "cloud", "news", "fitness", "membership", "gaming", "education", "other"), category, ::pretty, { category = it })
            TextInput(currency, { currency = it.uppercase().take(3) }, "Currency")
            AmountField(amount, { amount = it }, currency, "Price", minorUnits = minor)
            Chips(listOf("weekly", "monthly", "quarterly", "annual"), frequency, ::pretty) { frequency = it }
            DateField(LocalDate.parse(renewal), { renewal = it.toString() }, "Next renewal")
            DateField(trial?.let(LocalDate::parse), { trial = it.toString() }, "Free trial ends (optional)")
            Picker("Charged to", accounts.filter { it.currency == currency && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id }, noneLabel = "Not set", onNone = { accountId = null })
            Text("With an account set, each renewal is recorded as an expense on its date automatically.", style = MaterialTheme.typography.bodySmall)
            TextInput(website, { website = it }, "Website (optional)", keyboard = KeyboardType.Uri)
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                if (name.isBlank()) { error = "required"; return@PrimaryButton }
                val (a, e) = parseAmount(amount, minor); if (a == null) { error = e; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Subscription saved"); back() } else error = err }) {
                    r.automation.createSubscription(name.trim(), category, a, currency, accountId, frequency, LocalDate.parse(renewal), trial?.let(LocalDate::parse), website.ifBlank { null })
                }
            })
        }
    }
}

// ---------------------------------------------------------------- recurring

@Composable
fun RecurringScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad { r.automation.rules().filter { it.ruleType == "transaction" || it.ruleType == "expected_income" } }
    var menu by remember { mutableStateOf<RecurringRuleDto?>(null) }
    ScreenScaffold("Recurring transactions", onBack = back, onAdd = { go(R.RECURRING_NEW) }, addLabel = "New recurring") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { rules ->
            ListBody {
                if (rules.isEmpty()) item { EmptyState("Nothing recurring yet", "Salary, rent, committee payments, monthly transfers…", "Add recurring") { go(R.RECURRING_NEW) } }
                items(rules, key = { it.id }) { rule ->
                    ListRow(rule.name, listOfNotNull(pretty(rule.frequency), pretty(rule.status), r.automation.nextDue(rule)?.let { "next $it" }).joinToString(" · "),
                        { menu = rule }, trailing = { rule.amount?.let { MoneyText(if (rule.kind == "income") it else it.negate(), rule.currencyCode ?: "PKR", colorBySign = true) } })
                }
            }
            menu?.let { rule ->
                AlertDialog(onDismissRequest = { menu = null }, title = { Text(rule.name) }, text = {
                    Column {
                        listOfNotNull(
                            ("Post now" to { r.write({ toast(if (it == null) "Posted" else "Failed: $it"); data.refresh() }) { r.automation.postNow(rule) } }).takeIf { rule.status == "active" },
                            ("Skip next occurrence" to { r.write({ toast(if (it == null) "Skipped" else "Failed: $it"); data.refresh() }) { r.automation.skipNext(rule) } }).takeIf { rule.status == "active" },
                            if (rule.status == "active") "Pause" to { r.write({ toast("Paused"); data.refresh() }) { r.automation.pause(rule, null) } }
                            else "Resume" to { r.write({ toast("Resumed"); data.refresh() }) { r.automation.resume(rule) } },
                            "Cancel" to { r.write({ toast("Cancelled"); data.refresh() }) { r.automation.cancel(rule) } },
                        ).forEach { (label, action) -> TextButton(onClick = { menu = null; action() }) { Text(label) } }
                        Text("To change the amount for this and future occurrences, cancel and create a new rule; past transactions are kept.", style = MaterialTheme.typography.bodySmall)
                    }
                }, confirmButton = { TextButton(onClick = { menu = null }) { Text("Close") } })
            }
        }
    }
}

@Composable
fun RecurringFormScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("expense") }
    var amount by rememberSaveable { mutableStateOf("") }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var frequency by rememberSaveable { mutableStateOf("monthly") }
    var interval by rememberSaveable { mutableStateOf("2") }
    var unit by rememberSaveable { mutableStateOf("week") }
    var start by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var end by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(accounts) { if (accountId == null) accountId = accounts.firstOrNull { !it.archived }?.id }
    val account = accounts.firstOrNull { it.id == accountId }
    val ccy = account?.currency ?: "PKR"
    ScreenScaffold("New recurring transaction", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Chips(listOf("expense", "income"), kind, ::pretty) { kind = it; categoryId = null }
            TextInput(name, { name = it }, if (kind == "income") "Name (e.g. Salary)" else "Name (e.g. Rent)", maxLength = 80)
            Picker("Account", accounts.filter { !it.archived }, account, { it.name }, { accountId = it.id })
            AmountField(amount, { amount = it }, ccy, minorUnits = r.ledger.minorUnits(ccy))
            val opts = categoryOptions(categories, kind)
            Picker("Category", opts, opts.firstOrNull { it.first.id == categoryId }, { it.second }, { categoryId = it.first.id }, noneLabel = "Uncategorised", onNone = { categoryId = null })
            Picker("Repeats", FREQUENCIES, frequency, ::pretty, { frequency = it })
            if (frequency == "custom") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { TextInput(interval, { interval = it.filter(Char::isDigit).take(3) }, "Every", keyboard = KeyboardType.Number) }
                Box(Modifier.weight(1f)) { Picker("Unit", listOf("day", "week", "month", "year"), unit, { "$it(s)" }, { unit = it }) }
            }
            DateField(LocalDate.parse(start), { start = it.toString() }, "First date")
            DateField(end?.let(LocalDate::parse), { end = it.toString() }, "Ends (optional)")
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                if (name.isBlank() || account == null) { error = "required"; return@PrimaryButton }
                val (a, e) = parseAmount(amount, r.ledger.minorUnits(ccy)); if (a == null) { error = e; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Recurring transaction saved"); back() } else error = err }) {
                    r.automation.createRule(name.trim(), if (kind == "income") "expected_income" else "transaction", frequency, LocalDate.parse(start), end?.let(LocalDate::parse),
                        if (frequency == "custom") interval.toIntOrNull() else null, if (frequency == "custom") unit else null, kind, account.id, a, ccy, categoryId, name.trim())
                }
            })
        }
    }
}

// ---------------------------------------------------------------- calendar

@Composable
fun CalendarScreen(back: () -> Unit, open: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    var ym by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var view by rememberSaveable { mutableStateOf(CalView.MONTH) }
    var filter by rememberSaveable { mutableStateOf(CalFilter.ALL) }
    var selected by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var paying by remember { mutableStateOf<CalendarEvent?>(null) }
    val month = YearMonth.parse(ym)
    val today = LocalDate.now()
    fun goMonth(m: YearMonth) {
        ym = m.toString()
        selected = (if (m == YearMonth.now()) today else m.atDay(1)).toString()
    }
    val data = rememberLoad(ym) { r.automation.calendar(month.atDay(1), month.atEndOfMonth()) }
    ScreenScaffold("Financial calendar", onBack = back, actions = {
        if (month != YearMonth.now() || selected != today.toString()) TextButton(onClick = { goMonth(YearMonth.now()) }) { Text("Today") }
    }) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { all ->
            val events = all.filter { filter.matches(it.kind, it.inflow) }
            val sel = LocalDate.parse(selected)
            ListBody {
                item(key = "nav") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { goMonth(month.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                        Text("${pretty(month.month.name.lowercase())} ${month.year}", style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        IconButton(onClick = { goMonth(month.plusMonths(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
                    }
                }
                item(key = "summary") { MonthSummary(events, today) }
                item(key = "filters") { Chips(CalFilter.entries, filter, { it.label }) { filter = it } }
                item(key = "views") { Chips(CalView.entries, view, { it.label }) { view = it } }
                when (view) {
                    CalView.MONTH -> {
                        item(key = "grid") {
                            MonthGrid(month, events, sel, { selected = it.toString() },
                                swipe = { forward -> goMonth(if (forward) month.plusMonths(1) else month.minusMonths(1)) })
                        }
                        val list = events.filter { it.date == sel }
                        item(key = "day-head") { DayHeader(sel, list, today) }
                        if (list.isEmpty()) item(key = "day-empty") { Text("Nothing due on this day.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        items(list, key = { "d-" + it.deepLink + it.date + it.title }) { e -> EventRow(e, today, { paying = e }) { open(e.deepLink) } }
                    }
                    CalView.WEEK -> {
                        val ws = sel.minusDays(sel.dayOfWeek.value - 1L)
                        item(key = "week-nav") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { val n = sel.minusWeeks(1); if (YearMonth.from(n) != month) ym = YearMonth.from(n).toString(); selected = n.toString() }) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous week") }
                                Text("${ws.dayOfMonth} ${pretty(ws.month.name.lowercase()).take(3)} to ${ws.plusDays(6).dayOfMonth} ${pretty(ws.plusDays(6).month.name.lowercase()).take(3)}",
                                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                IconButton(onClick = { val n = sel.plusWeeks(1); if (YearMonth.from(n) != month) ym = YearMonth.from(n).toString(); selected = n.toString() }) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week") }
                            }
                        }
                        agenda(events.filter { it.date >= ws && it.date <= ws.plusDays(6) }, today, { paying = it }, open, "Nothing due this week.")
                    }
                    CalView.AGENDA -> agenda(events, today, { paying = it }, open, "Nothing scheduled this month.")
                }
                if (all.isEmpty()) item(key = "empty") { EmptyState("Nothing scheduled this month", "Bills, renewals, salary, card dates, loan installments and EMIs appear here.") }
            }
        }
    }
    paying?.let { e -> PayEventDialog(e, { paying = null }) { msg -> paying = null; toast(msg); data.refresh() } }
}

private enum class CalView(val label: String) { MONTH("Month"), WEEK("Week"), AGENDA("List") }

private enum class CalFilter(val label: String) {
    ALL("All"), BILLS("Bills"), SUBSCRIPTIONS("Subscriptions"), INCOME("Income"), CARDS("Cards"), LOANS("Loans and EMI"), COMMITTEES("Committees");
    fun matches(k: EventKind, inflow: Boolean) = when (this) {
        ALL -> true
        BILLS -> k == EventKind.BILL
        SUBSCRIPTIONS -> k == EventKind.SUBSCRIPTION
        INCOME -> inflow || k == EventKind.SALARY
        CARDS -> k == EventKind.CARD_DUE || k == EventKind.CARD_STATEMENT
        LOANS -> k == EventKind.LOAN || k == EventKind.EMI
        COMMITTEES -> k == EventKind.COMMITTEE
    }
}

private fun CalendarEvent.isIn() = inflow || kind == EventKind.SALARY
private fun CalendarEvent.payable() = (billId != null || subscriptionId != null) && !inflow
private fun kindLabel(k: EventKind) = when (k) {
    EventKind.BILL -> "Bill"; EventKind.SUBSCRIPTION -> "Subscription"; EventKind.SALARY -> "Income"; EventKind.RECURRING -> "Recurring"
    EventKind.CARD_STATEMENT -> "Card statement"; EventKind.CARD_DUE -> "Card payment"; EventKind.LOAN -> "Loan"; EventKind.EMI -> "EMI"; EventKind.SAVINGS -> "Savings"; EventKind.COMMITTEE -> "Committee"
}

/** Money per currency, e.g. "PKR 12,000 · USD 20". */
private fun totals(list: List<CalendarEvent>): String =
    list.filter { it.amount != null && it.currency != null }.groupBy { it.currency!! }
        .map { (c, es) -> MoneyFormat.format(es.fold(BigDecimal.ZERO) { a, e -> a + e.amount!! }, c) }
        .joinToString(" · ").ifEmpty { "None" }

@Composable
private fun MonthSummary(events: List<CalendarEvent>, today: LocalDate) {
    val fc = LocalFinanceColors.current
    val out = events.filter { !it.isIn() }
    val inc = events.filter { it.isIn() }
    val overdue = events.filter { it.payable() && it.date < today }
    val next = events.firstOrNull { it.date >= today && !it.isIn() && it.amount != null }
    SectionCard("This month") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Going out", style = MaterialTheme.typography.labelMedium, color = fc.muted)
                Text(totals(out), style = MaterialTheme.typography.titleSmall, color = fc.expense)
            }
            Column(Modifier.weight(1f)) {
                Text("Coming in", style = MaterialTheme.typography.labelMedium, color = fc.muted)
                Text(totals(inc), style = MaterialTheme.typography.titleSmall, color = fc.income)
            }
        }
        Text("${events.size} event(s) · ${out.count { it.payable() }} bill(s) and subscription(s) left to pay",
            style = MaterialTheme.typography.bodySmall, color = fc.muted)
        if (overdue.isNotEmpty()) Text("${overdue.size} overdue: ${totals(overdue)}", style = MaterialTheme.typography.labelLarge, color = fc.warning)
        next?.let { Text("Next: ${it.title} on ${it.date.dayOfMonth} ${pretty(it.date.month.name.lowercase()).take(3)} (${whenText(it.date, today)})",
            style = MaterialTheme.typography.bodySmall) }
    }
}

private fun whenText(d: LocalDate, today: LocalDate): String {
    val n = java.time.temporal.ChronoUnit.DAYS.between(today, d)
    return when {
        n == 0L -> "today"; n == 1L -> "tomorrow"; n == -1L -> "yesterday"
        n > 1 -> "in $n days"; else -> "${-n} days ago"
    }
}

@Composable
private fun DayHeader(d: LocalDate, list: List<CalendarEvent>, today: LocalDate) {
    Column(Modifier.padding(top = 4.dp)) {
        Text("${pretty(d.dayOfWeek.name.lowercase())}, ${d.dayOfMonth} ${pretty(d.month.name.lowercase())}",
            style = MaterialTheme.typography.titleMedium)
        if (list.isNotEmpty()) Text("Due ${totals(list.filter { !it.isIn() })}" +
            (list.filter { it.isIn() }.takeIf { it.isNotEmpty() }?.let { " · Expected ${totals(it)}" } ?: "") + " · ${whenText(d, today)}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.agenda(list: List<CalendarEvent>, today: LocalDate, pay: (CalendarEvent) -> Unit, open: (String) -> Unit, empty: String) {
    if (list.isEmpty()) { item(key = "agenda-empty") { Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant) }; return }
    list.groupBy { it.date }.forEach { (d, es) ->
        item(key = "h-$d") { DayHeader(d, es, today) }
        items(es, key = { "a-" + it.deepLink + it.date + it.title }) { e -> EventRow(e, today, { pay(e) }) { open(e.deepLink) } }
    }
}

@Composable
private fun EventRow(e: CalendarEvent, today: LocalDate, pay: () -> Unit, open: () -> Unit) {
    val fc = LocalFinanceColors.current
    val overdue = e.payable() && e.date < today
    val status = when {
        overdue -> "Overdue"
        e.date == today -> "Due today"
        else -> whenText(e.date, today).replaceFirstChar { it.uppercase() }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(when { e.isIn() -> fc.income; overdue -> fc.warning; e.amount == null -> fc.info; else -> fc.expense }, CircleShape))
        Box(Modifier.weight(1f)) {
            ListRow(e.title, "${kindLabel(e.kind)} · $status", open, trailing = {
                e.amount?.let { Text((if (e.isIn()) "+" else "") + MoneyFormat.format(it, e.currency ?: ""),
                    color = if (e.isIn()) fc.income else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall) }
            })
        }
        if (e.payable() && e.amount != null && e.date <= today.plusDays(31)) TextButton(onClick = pay) { Text("Paid") }
    }
}

@Composable
private fun PayEventDialog(e: CalendarEvent, dismiss: () -> Unit, done: (String) -> Unit) {
    val r = repos()
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val ccy = e.currency ?: return
    val item = rememberLoad(e.billId ?: e.subscriptionId ?: "") {
        e.billId?.let { r.automation.bill(it) } to e.subscriptionId?.let { r.automation.subscription(it) }
    }
    val (bill, sub) = (item.state as? com.promoney.app.data.Load.Ready)?.value ?: (null to null)
    val preset = bill?.accountId ?: sub?.accountId
    var amount by remember(e) { mutableStateOf(com.promoney.app.ui.components.editAmount(e.amount)) }
    var accountId by remember(preset) { mutableStateOf(preset ?: accounts.firstOrNull { it.currency == ccy && !it.archived }?.id) }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Mark ${e.title} paid") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Due ${e.date}. The payment is recorded as an expense and the next due date moves forward.",
                style = MaterialTheme.typography.bodySmall)
            AmountField(amount, { amount = it }, ccy, minorUnits = r.ledger.minorUnits(ccy))
            Picker("Paid from", accounts.filter { it.currency == ccy && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id })
            DateField(date, { date = it }); ErrorMessage(error)
        }
    }, confirmButton = { TextButton(enabled = bill != null || sub != null, onClick = {
        val (a, err) = parseAmount(amount, r.ledger.minorUnits(ccy))
        when {
            a == null -> error = err
            accountId == null -> error = "account_not_found"
            else -> r.write({ if (it != null) error = it }) {
                val rule = if (bill != null) { r.automation.payBill(bill, a, accountId!!, date); r.automation.rule(bill.recurringRuleId) }
                           else { r.automation.paySubscription(sub!!, a, accountId!!, date); r.automation.rule(sub.recurringRuleId) }
                done(paidMessage(rule?.let { r.automation.billDue(it) }))
            }
        }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun MonthGrid(month: YearMonth, events: List<CalendarEvent>, selected: LocalDate, pick: (LocalDate) -> Unit, swipe: (Boolean) -> Unit) {
    val fc = LocalFinanceColors.current
    val today = LocalDate.now()
    val first = month.atDay(1)
    val lead = first.dayOfWeek.value - 1   // Monday-first
    val cells = (0 until lead).map { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    val byDay = events.groupBy { it.date }
    var drag by remember { mutableStateOf(0f) }
    Column(Modifier.pointerInput(month) {
        detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
            if (drag < -120f) swipe(true) else if (drag > 120f) swipe(false)
            drag = 0f
        }) { _, dx -> drag += dx }
    }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
        cells.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (week + List(7 - week.size) { null }).forEach { d ->
                    Box(Modifier.weight(1f).aspectRatio(0.9f)) {
                        if (d != null) {
                            val es = byDay[d].orEmpty()
                            val isSel = d == selected
                            val hasOut = es.any { !it.isIn() }
                            val hasIn = es.any { it.isIn() }
                            val late = es.any { it.payable() && it.date < today }
                            Column(Modifier.fillMaxSize().background(if (isSel) fc.surface2 else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(8.dp))
                                .let { if (d == today) it.border(1.dp, fc.brand, RoundedCornerShape(8.dp)) else it }
                                .clickable { pick(d) }.semantics { contentDescription = "$d, ${es.size} events" + if (late) ", overdue" else "" },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("${d.dayOfMonth}", style = MaterialTheme.typography.bodyMedium,
                                    color = if (d.dayOfWeek.value >= 6) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                if (es.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 2.dp)) {
                                    if (hasOut) Box(Modifier.size(5.dp).background(if (late) fc.warning else fc.expense, CircleShape))
                                    if (hasIn) Box(Modifier.size(5.dp).background(fc.income, CircleShape))
                                    if (es.size > 2) Text("+${es.size - 1}", style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp), color = fc.muted)
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Legend(fc.expense, "To pay"); Legend(fc.income, "Income"); Legend(fc.warning, "Overdue")
            Text("Swipe to change month", style = MaterialTheme.typography.labelSmall, color = fc.muted)
        }
    }
}

@Composable
private fun Legend(c: androidx.compose.ui.graphics.Color, label: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(6.dp).background(c, CircleShape)); Text(" $label", style = MaterialTheme.typography.labelSmall)
}


