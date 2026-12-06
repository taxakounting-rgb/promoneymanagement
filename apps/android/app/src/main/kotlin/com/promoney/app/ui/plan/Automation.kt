package com.promoney.app.ui.plan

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
    val data = rememberLoad { r.automation.bills().map { b -> b to r.automation.rule(b.recurringRuleId)?.let { r.automation.nextDue(it) } } }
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
fun BillDetailScreen(id: String, back: () -> Unit) {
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
    ScreenScaffold("Bill", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (b, rule, history) ->
            ListBody {
                item {
                    SectionCard(b.name) {
                        b.expectedAmount?.let { MoneyText(it, b.currencyCode, style = MaterialTheme.typography.headlineMedium) }
                        KeyValue("Type", pretty(b.billType ?: "other"))
                        rule?.let { KeyValue("Repeats", pretty(it.frequency)); r.automation.nextDue(it)?.let { d -> KeyValue("Next due", d.toString()) } }
                        b.consumerRef?.let { KeyValue("Reference no.", it) }
                        KeyValue("Reminders", (b.reminderDays ?: listOf(7, 1)).joinToString(" and ") { "$it day(s) before" })
                        KeyValue("Status", pretty(b.status))
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Mark paid", false, { pay = true }, Modifier.weight(1f))
                        OutlinedButton(onClick = { r.write({ toast("Updated"); data.refresh() }) { r.automation.setBillStatus(b, if (b.status == "active") "paused" else "active") } },
                            modifier = Modifier.weight(1f)) { Text(if (b.status == "active") "Pause" else "Resume") }
                    }
                }
                item {
                    if (b.status == "archived")
                        OutlinedButton(onClick = { r.write({ toast(if (it == null) "Restored" else "Failed: $it"); data.refresh() }) { r.automation.setBillStatus(b, "active") } }, modifier = Modifier.fillMaxWidth()) { Text("Restore bill") }
                    else
                        TextButton(onClick = { r.write({ toast(if (it == null) "Archived — find it under Archived bills" else "Failed: $it"); back() }) { r.automation.setBillStatus(b, "archived") } }, modifier = Modifier.fillMaxWidth()) { Text("Archive bill") }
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
                        else -> { pay = false; r.write({ toast(if (it == null) "Payment recorded" else "Failed: $it"); data.refresh() }) { r.automation.payBill(b, a, accountId!!, date) } } }
                }) { Text("Save") } }, dismissButton = { TextButton(onClick = { pay = false }) { Text("Cancel") } })
            }
        }
    }
}

@Composable
fun BillFormScreen(back: () -> Unit) {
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
    val minor = r.ledger.minorUnits(currency)
    ScreenScaffold("New bill", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(name, { name = it }, "Bill name (e.g. LESCO electricity)", maxLength = 80)
            Picker("Type", listOf("electricity", "gas", "water", "rent", "school_fee", "insurance", "internet", "mobile", "tv_cable", "maintenance", "tax", "loan", "other"), type, ::pretty, { type = it })
            TextInput(currency, { currency = it.uppercase().take(3) }, "Currency")
            AmountField(amount, { amount = it }, currency, "Usual amount (optional)", minorUnits = minor)
            Picker("Repeats", FREQUENCIES.filter { it != "custom" }, frequency, ::pretty, { frequency = it })
            DateField(LocalDate.parse(due), { due = it.toString() }, "Next due date")
            Picker("Pay from", accounts.filter { it.currency == currency && !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id }, noneLabel = "Choose later", onNone = { accountId = null })
            val opts = categoryOptions(categories, "expense")
            Picker("Category", opts, opts.firstOrNull { it.first.id == categoryId }, { it.second }, { categoryId = it.first.id }, noneLabel = "Uncategorised", onNone = { categoryId = null })
            TextInput(ref, { ref = it }, "Consumer / reference number (optional)")
            Text("Reminders 7 days and 1 day before — turn them on in Settings › Notifications.", style = MaterialTheme.typography.bodySmall)
            ErrorMessage(error)
            PrimaryButton("Save", saving, {
                if (name.isBlank()) { error = "required"; return@PrimaryButton }
                val (a, e) = parseOptionalAmount(amount, minor); if (e != null) { error = e; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Bill saved"); back() } else error = err }) {
                    r.automation.createBill(name.trim(), type, a, currency, accountId, categoryId, frequency, LocalDate.parse(due), ref.ifBlank { null }, listOf(7, 1))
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
    val data = rememberLoad { r.automation.subscriptions().map { s -> s to r.automation.rule(s.recurringRuleId) } }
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
                    ListRow(s.name, listOfNotNull(pretty(s.status), rule?.let { pretty(it.frequency) }, rule?.let { r.automation.nextDue(it) }?.let { "renews $it" }).joinToString(" · "),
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

@Composable
fun SubscriptionDetailScreen(id: String, back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(id) { val s = r.automation.subscription(id) ?: throw IllegalArgumentException("not_found"); Triple(s, r.automation.rule(s.recurringRuleId), r.automation.priceHistory(id)) }
    var price by remember { mutableStateOf(false) }
    ScreenScaffold("Subscription", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (s, rule, history) ->
            ListBody {
                item {
                    SectionCard(s.name) {
                        MoneyText(s.amount, s.currencyCode, style = MaterialTheme.typography.headlineMedium)
                        rule?.let { KeyValue("Billing", pretty(it.frequency)); r.automation.nextDue(it)?.let { d -> KeyValue("Next renewal", d.toString()) } }
                        s.trialEndsOn?.let { KeyValue("Trial ends", it) }
                        KeyValue("Category", pretty(s.serviceCategory ?: "other"))
                        KeyValue("Status", pretty(s.status))
                        s.website?.let { KeyValue("Website", it) }
                    }
                }
                if (s.status != "cancelled") item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { price = true }, modifier = Modifier.weight(1f)) { Text("Price changed") }
                        OutlinedButton(onClick = { r.write({ toast("Cancelled"); data.refresh() }) { r.automation.cancelSubscription(s); rule?.let { r.automation.cancel(it) } } },
                            modifier = Modifier.weight(1f)) { Text("Cancel") }
                    }
                }
                if (s.status == "cancelled") item {
                    PrimaryButton("Reactivate subscription", false, { r.write({ toast(if (it == null) "Reactivated" else "Failed: $it"); data.refresh() }) { r.automation.reactivateSubscription(s, rule) } })
                }
                item { Text("Price history", style = MaterialTheme.typography.titleMedium) }
                if (history.isEmpty()) item { Text("No price changes recorded.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(history, key = { it.id }) { h ->
                    ListRow(h.effectiveDate ?: "", "${h.oldAmount?.let { com.promoney.core.money.MoneyFormat.format(it, s.currencyCode) } ?: "—"} → ${h.newAmount?.let { com.promoney.core.money.MoneyFormat.format(it, s.currencyCode) } ?: "—"}")
                }
            }
            if (price) {
                var amt by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(s.amount)) }
                AlertDialog(onDismissRequest = { price = false }, title = { Text("New price") }, text = {
                    AmountField(amt, { amt = it }, s.currencyCode, minorUnits = r.ledger.minorUnits(s.currencyCode))
                }, confirmButton = { TextButton(onClick = {
                    parseAmount(amt, r.ledger.minorUnits(s.currencyCode)).first?.let { v ->
                        price = false; r.write({ toast(if (it == null) "Price updated (history kept)" else "Failed: $it"); data.refresh() }) { r.automation.changePrice(s, v) }
                    }
                }) { Text("Save") } }, dismissButton = { TextButton(onClick = { price = false }) { Text("Cancel") } })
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
            Picker("Charged to", accounts.filter { !it.archived }, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id }, noneLabel = "Not set", onNone = { accountId = null })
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
    var ym by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var weekView by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val month = YearMonth.parse(ym)
    val data = rememberLoad(ym) { r.automation.calendar(month.atDay(1), month.atEndOfMonth()) }
    ScreenScaffold("Financial calendar", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { events ->
            val sel = LocalDate.parse(selected)
            ListBody {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { ym = month.minusMonths(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                        Text("${pretty(month.month.name.lowercase())} ${month.year}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { ym = month.plusMonths(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
                    }
                }
                item { Chips(listOf(false, true), weekView, { if (it) "Week" else "Month" }) { weekView = it } }
                if (!weekView) item { MonthGrid(month, events, sel) { selected = it.toString() } }
                val list = if (weekView) events.filter { it.date >= sel.minusDays(sel.dayOfWeek.value - 1L) && it.date <= sel.plusDays(7L - sel.dayOfWeek.value) }
                           else events.filter { it.date == sel }
                item { Text(if (weekView) "Week of ${sel.minusDays(sel.dayOfWeek.value - 1L)}" else sel.toString(), style = MaterialTheme.typography.titleMedium) }
                if (list.isEmpty()) item { Text("Nothing due.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(list) { e -> EventRow(e) { open(e.deepLink) } }
                if (events.isEmpty()) item { EmptyState("Nothing scheduled this month", "Bills, renewals, salary, card dates, loan installments and EMIs appear here.") }
            }
        }
    }
}

@Composable
private fun EventRow(e: CalendarEvent, open: () -> Unit) = ListRow(e.title, "${e.date} · ${pretty(e.kind.name.lowercase())}", open,
    trailing = { e.amount?.let { MoneyText(it, e.currency ?: "") } })

@Composable
private fun MonthGrid(month: YearMonth, events: List<CalendarEvent>, selected: LocalDate, pick: (LocalDate) -> Unit) {
    val fc = LocalFinanceColors.current
    val first = month.atDay(1)
    val lead = first.dayOfWeek.value - 1   // Monday-first
    val cells = (0 until lead).map { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row { listOf("M", "T", "W", "T", "F", "S", "S").forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        cells.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (week + List(7 - week.size) { null }).forEach { d ->
                    Box(Modifier.weight(1f).aspectRatio(1f)) {
                        if (d != null) {
                            val n = events.count { it.date == d }
                            val isSel = d == selected
                            Column(Modifier.fillMaxSize().background(if (isSel) fc.surface2 else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(8.dp))
                                .let { if (d == LocalDate.now()) it.border(1.dp, fc.brand, RoundedCornerShape(8.dp)) else it }
                                .clickable { pick(d) }.semantics { contentDescription = "$d, $n events" },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("${d.dayOfMonth}", style = MaterialTheme.typography.bodyMedium)
                                if (n > 0) Box(Modifier.size(6.dp).background(if (events.any { it.date == d && it.kind in setOf(EventKind.BILL, EventKind.CARD_DUE, EventKind.LOAN, EventKind.EMI) }) fc.expense else fc.income, CircleShape))
                            }
                        }
                    }
                }
            }
        }
    }
}

