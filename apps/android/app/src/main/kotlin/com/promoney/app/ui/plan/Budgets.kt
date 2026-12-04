package com.promoney.app.ui.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.promoney.app.data.Load
import com.promoney.app.ui.components.AmountField
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.CollapsibleHeader
import com.promoney.app.ui.components.DateField
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.KeyValue
import com.promoney.app.ui.components.ListBody
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.SwitchRow
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.parseOptionalAmount
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.home.BudgetBar
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.txn.categoryOptions
import java.math.BigDecimal
import java.time.LocalDate

@Composable
fun BudgetsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad { r.planning.budgets().map { r.planning.budgetView(it) }.partition { it.budget.status == "active" } }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    ScreenScaffold("Budgets", onBack = back, onAdd = { go(R.BUDGET_NEW) }, addLabel = "New budget") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (views, archived) ->
            ListBody {
                if (views.isEmpty()) item { EmptyState("No budgets yet", "Set a monthly limit, or limits per category. You'll be alerted at 50%, 80% and 100%.", "Create budget") { go(R.BUDGET_NEW) } }
                items(views, key = { it.budget.id }) { v ->
                    SectionCard("${v.budget.name} · ${pretty(v.budget.period)}", trailing = { TextButton(onClick = { go(R.budget(v.budget.id)) }) { Text("Open") } }) {
                        Text("${v.period.first} – ${v.period.second}", style = MaterialTheme.typography.bodySmall)
                        v.total?.let { BudgetBar("Total", it, v.budget.currencyCode) }
                        v.lines.forEach { BudgetBar(it.name, it.status, v.budget.currencyCode) }
                        if (v.total == null && v.lines.isEmpty()) Text("No limits set yet.")
                    }
                }
                if (archived.isNotEmpty()) {
                    item(key = "archived-header") { CollapsibleHeader("Archived budgets", archived.size, showArchived) { showArchived = !showArchived } }
                    if (showArchived) items(archived, key = { it.budget.id }) { v ->
                        SectionCard("${v.budget.name} · ${pretty(v.budget.period)}", trailing = {
                            TextButton(onClick = { r.write({ toast(if (it == null) "Unarchived — budget is active again" else "Failed: $it"); data.refresh() }) { r.planning.unarchiveBudget(v.budget) } }) { Text("Unarchive") }
                        }) {
                            Text("Archived · not tracked or alerted", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { go(R.budget(v.budget.id)) }) { Text("Open") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BudgetDetailScreen(id: String, back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    val data = rememberLoad(id) { val b = r.planning.budget(id) ?: throw IllegalArgumentException("not_found"); r.planning.budgetView(b) to r.planning.budgetCategories(id) }
    var addLimit by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    ScreenScaffold("Budget", onBack = back, onAdd = { addLimit = true }, addLabel = "Add category limit") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (v, bcs) ->
            ListBody {
                item {
                    SectionCard(v.budget.name) {
                        if (v.budget.status == "archived") Text("Archived", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                        KeyValue("Period", "${pretty(v.budget.period)} · ${v.period.first} – ${v.period.second}")
                        KeyValue("Currency", v.budget.currencyCode)
                        KeyValue("Rollover", if (v.budget.rolloverEnabled) "On — unspent amount carries to next period" else "Off")
                        KeyValue("Alerts", v.budget.alertThresholds.joinToString(" / ") { "$it%" })
                    }
                }
                item {
                    SectionCard("Planned vs actual") {
                        v.total?.let { BudgetBar("Total", it, v.budget.currencyCode) }
                        v.lines.forEach { BudgetBar(it.name, it.status, v.budget.currencyCode) }
                        if (v.lines.isEmpty() && v.total == null) Text("Add a category limit to start tracking.")
                    }
                }
                items(bcs, key = { it.id }) { bc ->
                    com.promoney.app.ui.components.ListRow(categories.firstOrNull { it.id == bc.categoryId }?.name ?: "Category",
                        "Limit " + com.promoney.core.money.MoneyFormat.format(bc.limitAmount, v.budget.currencyCode),
                        trailing = { TextButton(onClick = { r.write({ data.refresh() }) { r.planning.removeCategoryLimit(bc) } }) { Text("Remove") } })
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (v.budget.status == "archived")
                            OutlinedButton(onClick = { r.write({ toast(if (it == null) "Unarchived" else "Failed: $it"); data.refresh() }) { r.planning.unarchiveBudget(v.budget) } }, modifier = Modifier.weight(1f)) { Text("Unarchive") }
                        else
                            OutlinedButton(onClick = { r.write({ toast(if (it == null) "Archived — find it under Archived budgets" else "Failed: $it"); back() }) { r.planning.archiveBudget(v.budget) } }, modifier = Modifier.weight(1f)) { Text("Archive") }
                        OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.weight(1f)) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (addLimit) LimitDialog(v.budget.currencyCode, categoryOptions(categories, "expense"), { addLimit = false }) { cat, amt ->
                addLimit = false
                r.write({ toast(if (it == null) "Limit saved" else "Failed: $it"); data.refresh() }) { r.planning.setCategoryLimit(v.budget.id, cat, amt) }
            }
            if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete budget?") },
                text = { Text("Your transactions are not affected.") },
                confirmButton = { TextButton(onClick = { confirmDelete = false; r.write({ toast("Deleted"); back() }) { r.planning.deleteBudget(v.budget) } }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
        }
    }
}

@Composable
private fun LimitDialog(currency: String, options: List<Pair<com.promoney.app.data.local.CategoryEntity, String>>, dismiss: () -> Unit,
                        save: (String, BigDecimal) -> Unit) {
    val r = repos()
    var cat by remember { mutableStateOf<String?>(null) }
    var amount by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Category limit") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker("Category", options, options.firstOrNull { it.first.id == cat }, { it.second }, { cat = it.first.id })
            AmountField(amount, { amount = it }, currency, "Limit", minorUnits = r.ledger.minorUnits(currency))
            Text("A limit on a category includes its subcategories.", style = MaterialTheme.typography.bodySmall)
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (a, e) = parseAmount(amount, r.ledger.minorUnits(currency))
        when { cat == null -> error = "required"; a == null -> error = e; else -> save(cat!!, a) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun BudgetFormScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var name by rememberSaveable { mutableStateOf("Monthly budget") }
    var period by rememberSaveable { mutableStateOf("monthly") }
    var start by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    var end by rememberSaveable { mutableStateOf(LocalDate.now().plusMonths(1).toString()) }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var total by rememberSaveable { mutableStateOf("") }
    var rollover by rememberSaveable { mutableStateOf(false) }
    var template by rememberSaveable { mutableStateOf(false) }
    val limits = remember { mutableStateListOf<Pair<String, String>>() }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val templates = rememberLoad { runCatching { r.planning.budgetTemplates() }.getOrDefault(emptyList()) }
    LaunchedEffect(Unit) { runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { currency = it } }
    val opts = categoryOptions(categories, "expense").filter { it.first.parentId == null }
    val minor = r.ledger.minorUnits(currency)

    ScreenScaffold("New budget", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            (templates.state as? Load.Ready)?.value?.takeIf { it.isNotEmpty() }?.let { ts ->
                Picker("Start from template", ts, null, { it.name }, { t ->
                    name = t.name.removeSuffix(" (template)"); period = t.period; currency = t.currencyCode; total = t.totalLimit?.toPlainString() ?: ""; rollover = t.rolloverEnabled
                    r.write { r.planning.budgetCategories(t.id).forEach { bc -> limits += bc.categoryId to bc.limitAmount.toPlainString() } }
                })
            }
            TextInput(name, { name = it }, "Name", maxLength = 80)
            Chips(listOf("weekly", "monthly", "annual", "custom"), period, ::pretty) { period = it }
            DateField(LocalDate.parse(start), { start = it.toString() }, "Starts")
            if (period == "custom") DateField(LocalDate.parse(end), { end = it.toString() }, "Ends")
            TextInput(currency, { currency = it.uppercase().take(3) }, "Currency")
            AmountField(total, { total = it }, currency, "Overall limit (optional)", minorUnits = minor)
            SwitchRow("Roll over unspent amount", rollover) { rollover = it }
            SwitchRow("Save as template", template, "Reuse these limits for future budgets") { template = it }
            Text("Category limits", style = MaterialTheme.typography.titleMedium)
            limits.forEachIndexed { i, (cat, amt) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { Picker("Category", opts, opts.firstOrNull { it.first.id == cat }, { it.second }, { limits[i] = it.first.id to amt }) }
                    Box(Modifier.weight(1f)) { AmountField(amt, { limits[i] = cat to it }, currency, "Limit", minorUnits = minor) }
                }
            }
            OutlinedButton(onClick = { opts.firstOrNull { o -> limits.none { it.first == o.first.id } }?.let { limits += it.first.id to "" } }) { Text("Add category limit") }
            ErrorMessage(error)
            PrimaryButton("Create budget", saving, {
                val (t, e) = parseOptionalAmount(total, minor); if (e != null) { error = e; return@PrimaryButton }
                val parsed = limits.map { (c, a) -> val (v, e2) = parseAmount(a, minor); if (v == null) { error = e2; return@PrimaryButton }; c to v }.toMap()
                if (t == null && parsed.isEmpty()) { error = "required"; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Budget created"); back() } else error = err }) {
                    r.planning.createBudget(if (template) "$name (template)" else name, period, LocalDate.parse(start),
                        if (period == "custom") LocalDate.parse(end) else null, currency, t, rollover, parsed, template)
                }
            })
        }
    }
}
