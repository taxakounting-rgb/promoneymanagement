package com.promoney.app.ui.plan

import com.promoney.app.ui.components.RowButton
import com.promoney.app.data.parMap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.data.Load
import com.promoney.app.data.remote.BudgetCategoryDto
import com.promoney.app.data.repo.PlanningRepository.BudgetView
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
import com.promoney.app.ui.components.Progress
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.SwitchRow
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.cardSurface
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.parseOptionalAmount
import com.promoney.app.ui.components.pressable
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.HeroGradient
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.txn.TxnRow
import com.promoney.app.ui.txn.categoryOptions
import com.promoney.core.finance.Budgets
import com.promoney.core.money.MoneyFormat
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Alert presets offered when creating or editing a budget: first nudge, warning, over. */
private val ALERT_PRESETS = listOf(listOf(50, 80, 100), listOf(75, 90, 100), listOf(80, 95, 100))
private fun alertLabel(t: List<Int>) = t.sorted().joinToString(" · ") { "$it%" }

private val rangeFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val rangeYearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private fun range(p: Pair<LocalDate, LocalDate>) =
    if (p.first.year == p.second.year) "${p.first.format(rangeFmt)} – ${p.second.format(rangeYearFmt)}" else "${p.first.format(rangeYearFmt)} – ${p.second.format(rangeYearFmt)}"

@Composable
private fun levelColor(l: Budgets.Level): Color {
    val fc = LocalFinanceColors.current
    return when (l) { Budgets.Level.EXCEEDED -> fc.expense; Budgets.Level.WARNING -> fc.warning; Budgets.Level.HALF -> fc.brand; Budgets.Level.OK -> fc.income }
}

private fun levelText(s: Budgets.Status) = when (s.level) {
    Budgets.Level.EXCEEDED -> if (s.remaining.signum() < 0) "Over budget" else "Limit reached"
    Budgets.Level.WARNING -> "Near limit"
    Budgets.Level.HALF -> "Halfway"
    Budgets.Level.OK -> "On track"
}

@Composable
private fun StatusPill(s: Budgets.Status) {
    val c = levelColor(s.level)
    Text(levelText(s), color = c, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = .14f)).padding(horizontal = 10.dp, vertical = 4.dp))
}

// ---------------------------------------------------------------------------------------------- list

@Composable
fun BudgetsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad { r.planning.budgets().parMap { r.planning.budgetView(it) }.partition { it.budget.status == "active" } }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    ScreenScaffold("Budgets", onBack = back, onAdd = { go(R.BUDGET_NEW) }, addLabel = "New budget") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (views, archived) ->
            ListBody {
                if (views.isEmpty()) item { EmptyState("No budgets yet", "Set a monthly limit, or limits per category. You'll be alerted as you get close.", "Create budget") { go(R.BUDGET_NEW) } }
                else item(key = "overview") { BudgetsOverview(views) }
                items(views, key = { it.budget.id }) { v -> BudgetCard(v) { go(R.budget(v.budget.id)) } }
                if (archived.isNotEmpty()) {
                    item(key = "archived-header") { CollapsibleHeader("Archived budgets", archived.size, showArchived) { showArchived = !showArchived } }
                    if (showArchived) items(archived, key = { it.budget.id }) { v ->
                        SectionCard("${v.budget.name} · ${pretty(v.budget.period)}", trailing = {
                            TextButton(onClick = { r.write({ toast(if (it == null) "Unarchived — budget is active again" else "Failed: $it") }) { r.planning.unarchiveBudget(v.budget) } }) { Text("Unarchive") }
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

/** Gradient summary: how many budgets are on track / near / over, and the combined money when they share a currency. */
@Composable
internal fun BudgetsOverview(views: List<BudgetView>) {
    val heads = views.mapNotNull { v -> v.headline?.let { v to it } }
    val over = heads.count { it.second.level == Budgets.Level.EXCEEDED }
    val near = heads.count { it.second.level == Budgets.Level.WARNING }
    val ok = heads.size - over - near
    val ccy = views.map { it.budget.currencyCode }.distinct().singleOrNull()
    val onWhite = Color.White
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(HeroGradient)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("This period", color = onWhite.copy(alpha = .75f), style = MaterialTheme.typography.labelLarge)
        if (ccy != null && heads.isNotEmpty()) {
            val limit = heads.fold(BigDecimal.ZERO) { a, h -> a + h.second.limit }
            val spent = heads.fold(BigDecimal.ZERO) { a, h -> a + h.second.spent }
            val left = limit - spent
            Text(MoneyFormat.format(left, ccy), color = onWhite, style = AmountStyle.copy(fontSize = 30.sp), maxLines = 1)
            Text(if (left.signum() < 0) "over across all budgets" else "left to spend across all budgets", color = onWhite.copy(alpha = .8f), style = MaterialTheme.typography.bodySmall)
            val frac = if (limit.signum() > 0) spent.divide(limit, 4, java.math.RoundingMode.HALF_EVEN).toFloat() else 0f
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(onWhite.copy(alpha = .2f))) {
                Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(8.dp).clip(RoundedCornerShape(50)).background(if (frac > 1f) Color(0xFFFCA5A5) else onWhite))
            }
            Text("Spent ${MoneyFormat.format(spent, ccy)} of ${MoneyFormat.format(limit, ccy)}", color = onWhite.copy(alpha = .85f), style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewCount("On track", ok, Color(0xFF6EE7B7), Modifier.weight(1f))
            OverviewCount("Near limit", near, Color(0xFFFCD34D), Modifier.weight(1f))
            OverviewCount("Over", over, Color(0xFFFCA5A5), Modifier.weight(1f))
        }
    }
}

@Composable
private fun OverviewCount(label: String, n: Int, dot: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = .12f)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Text("$n", color = Color.White, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
        }
        Text(label, color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.labelSmall)
    }
}

/** One budget: what's left, the bar, the daily allowance and its tightest categories. Tap to open. */
@Composable
internal fun BudgetCard(v: BudgetView, open: () -> Unit) {
    val fc = LocalFinanceColors.current
    val ccy = v.budget.currencyCode
    val h = v.headline
    Column(Modifier.fillMaxWidth().cardSurface().pressable(label = "Open ${v.budget.name}", onClick = open).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(v.budget.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text("${pretty(v.budget.period)} · ${range(v.period)}", style = MaterialTheme.typography.bodySmall, color = fc.muted)
            }
            h?.let { StatusPill(it) }
        }
        if (h == null) { Text("No limits set yet. Open to add one.", style = MaterialTheme.typography.bodySmall, color = fc.muted); return@Column }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(MoneyFormat.format(h.remaining.abs(), ccy), style = AmountStyle.copy(fontSize = 22.sp),
                color = if (h.remaining.signum() < 0) fc.expense else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Text(if (h.remaining.signum() < 0) "  over" else "  left", style = MaterialTheme.typography.bodySmall, color = fc.muted, modifier = Modifier.padding(bottom = 3.dp))
            Spacer(Modifier.weight(1f))
            Text("${h.percentUsed.toPlainString()}%", color = levelColor(h.level), fontWeight = FontWeight.Bold)
        }
        Progress(h.percentUsed.toFloat() / 100f, levelColor(h.level), "${v.budget.name} ${h.percentUsed}% used")
        Text("Spent ${MoneyFormat.format(h.spent, ccy)} of ${MoneyFormat.format(h.limit, ccy)}" +
            (if (v.daysLeft > 0) " · ${v.daysLeft} day${if (v.daysLeft == 1L) "" else "s"} left" else " · period ended"),
            style = MaterialTheme.typography.bodySmall, color = fc.muted)
        val perDay = Budgets.perDay(h.remaining, v.daysLeft, r2(ccy))
        if (v.daysLeft > 0 && perDay.signum() > 0)
            Text("You can spend about ${MoneyFormat.format(perDay, ccy)} a day", style = MaterialTheme.typography.bodySmall, color = fc.income, fontWeight = FontWeight.SemiBold)
        v.lines.sortedByDescending { it.status.percentUsed }.take(2).forEach { MiniLine(it.name, it.status) }
    }
}

private fun r2(ccy: String) = if (ccy in setOf("JPY", "KRW", "VND", "CLP", "ISK")) 0 else 2

@Composable
private fun MiniLine(name: String, s: Budgets.Status) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text(name, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
            Text("${s.percentUsed.toPlainString()}%", style = MaterialTheme.typography.labelMedium, color = levelColor(s.level))
        }
        Progress(s.percentUsed.toFloat() / 100f, levelColor(s.level), "$name ${s.percentUsed}% used")
    }
}

// ---------------------------------------------------------------------------------------------- detail

@Composable
fun BudgetDetailScreen(id: String, back: () -> Unit, go: (String) -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val fc = LocalFinanceColors.current
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    var offset by rememberSaveable { mutableLongStateOf(0L) }
    val data = rememberLoad(id, offset) {
        val b = r.planning.budget(id) ?: throw IllegalArgumentException("not_found")
        r.planning.budgetView(b, offset = offset) to r.planning.budgetCategories(id)
    }
    var limitFor by remember { mutableStateOf<BudgetCategoryDto?>(null) }
    var addLimit by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    ScreenScaffold("Budget", onBack = back, actions = { if (data.state is com.promoney.app.data.Load.Ready<*>) TextButton(onClick = { edit = true }) { Text("Edit") } },
        onAdd = { addLimit = true }, addLabel = "Add category limit") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (v, bcs) ->
            val ccy = v.budget.currencyCode
            ListBody {
                if (v.budget.period != "custom") item(key = "period") {
                    PeriodSwitcher(v.period, offset, { offset -= 1 }, { offset += 1 })
                }
                item(key = "hero") { BudgetHero(v, current = offset == 0L) }
                item(key = "cats-title") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Category limits", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f).semantics { heading() })
                        TextButton(onClick = { addLimit = true }) { Text("Add limit") }
                    }
                }
                if (v.lines.isEmpty()) item(key = "cats-empty") {
                    Text(if (v.total != null) "Only the overall limit is tracked. Add a category limit to watch a single area, like Food or Shopping."
                        else "Add a category limit to start tracking.", style = MaterialTheme.typography.bodySmall, color = fc.muted)
                }
                items(v.lines, key = { "line-" + it.categoryId }) { line ->
                    val bc = bcs.firstOrNull { it.categoryId == line.categoryId }
                    CategoryLine(line, ccy) { limitFor = bc }
                }
                item(key = "settings") {
                    SectionCard("Settings", trailing = {
                        TextButton(onClick = { edit = true }) { Icon(Icons.Filled.Edit, null, Modifier.size(16.dp)); Text("  Edit") }
                    }) {
                        if (v.budget.status == "archived") Text("Archived · not tracked or alerted", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                        KeyValue("Repeats", pretty(v.budget.period))
                        KeyValue("Currency", ccy)
                        KeyValue("Overall limit", v.budget.totalLimit?.let { MoneyFormat.format(it, ccy) } ?: "None (category limits only)")
                        KeyValue("Rollover", if (v.budget.rolloverEnabled) "On" else "Off")
                        KeyValue("Alerts at", alertLabel(v.budget.alertThresholds))
                    }
                }
                item(key = "txn-title") {
                    Text("Counted in this period (${v.transactions.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp).semantics { heading() })
                }
                if (v.transactions.isEmpty()) item(key = "txn-empty") {
                    Text("No spending in ${ccy} for this budget in this period.", style = MaterialTheme.typography.bodySmall, color = fc.muted)
                }
                items(v.transactions, key = { "t-" + it.id }) { t ->
                    TxnRow(t, categories.firstOrNull { it.id == t.categoryId }?.name, accounts.firstOrNull { it.id == t.accountId }?.name) { go(R.txn(t.id)) }
                }
                item(key = "actions") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        RowButton("Edit", { edit = true }, Modifier.weight(1f))
                        if (v.budget.status == "archived")
                            RowButton("Unarchive", { r.write({ toast(if (it == null) "Unarchived" else "Failed: $it") }) { r.planning.unarchiveBudget(v.budget) } }, Modifier.weight(1f))
                        else
                            RowButton("Archive", { r.write({ toast(if (it == null) "Archived — find it under Archived budgets" else "Failed: $it"); if (it == null) back() }) { r.planning.archiveBudget(v.budget) } }, Modifier.weight(1f))
                        RowButton("Delete", { confirmDelete = true }, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            val opts = categoryOptions(categories, "expense")
            if (addLimit) LimitDialog(ccy, opts.filter { o -> bcs.none { it.categoryId == o.first.id } }, null, null, { addLimit = false }, null) { cat, amt ->
                addLimit = false
                r.write({ toast(if (it == null) "Limit saved" else "Failed: $it") }) { r.planning.setCategoryLimit(v.budget.id, cat, amt) }
            }
            limitFor?.let { bc ->
                LimitDialog(ccy, opts, bc.categoryId, bc.limitAmount, { limitFor = null }, onRemove = {
                    limitFor = null
                    r.write({ toast(if (it == null) "Limit removed" else "Failed: $it") }) { r.planning.removeCategoryLimit(bc) }
                }) { cat, amt ->
                    limitFor = null
                    r.write({ toast(if (it == null) "Limit updated" else "Failed: $it") }) {
                        if (cat != bc.categoryId) { r.planning.removeCategoryLimit(bc) }
                        r.planning.setCategoryLimit(v.budget.id, cat, amt)
                    }
                }
            }
            if (edit) EditBudgetDialog(v, { edit = false }) { name, total, rollover, alerts ->
                edit = false
                r.write({ toast(if (it == null) "Budget updated" else "Failed: $it") }) { r.planning.updateBudget(v.budget, name, total, rollover, alerts) }
            }
            if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete budget?") },
                text = { Text("Your transactions are not affected.") },
                confirmButton = { TextButton(onClick = { confirmDelete = false; r.write({ toast(if (it == null) "Deleted" else "Failed: $it"); if (it == null) back() }) { r.planning.deleteBudget(v.budget) } }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
        }
    }
}

@Composable
internal fun PeriodSwitcher(p: Pair<LocalDate, LocalDate>, offset: Long, prev: () -> Unit, next: () -> Unit) {
    val fc = LocalFinanceColors.current
    Row(Modifier.fillMaxWidth().cardSurface().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = prev) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous period") }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(range(p), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(when (offset) { 0L -> "Current period"; -1L -> "Last period"; else -> if (offset < 0) "${-offset} periods ago" else "Upcoming" },
                style = MaterialTheme.typography.labelSmall, color = fc.muted)
        }
        IconButton(onClick = next, enabled = offset < 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next period") }
    }
}

/** The big number for the period: left (or over), progress, spent of limit, days left, daily allowance, rollover. */
@Composable
internal fun BudgetHero(v: BudgetView, current: Boolean) {
    val fc = LocalFinanceColors.current
    val ccy = v.budget.currencyCode
    val h = v.headline
    Column(Modifier.fillMaxWidth().cardSurface(24.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(v.budget.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            h?.let { StatusPill(it) }
        }
        if (h == null) { Text("No limits yet. Add an overall limit (Edit) or a category limit.", color = fc.muted, style = MaterialTheme.typography.bodySmall); return@Column }
        Text(if (h.remaining.signum() < 0) "Over by" else "Left to spend", style = MaterialTheme.typography.labelLarge, color = fc.muted)
        Text(MoneyFormat.format(h.remaining.abs(), ccy), style = AmountStyle.copy(fontSize = 30.sp),
            color = if (h.remaining.signum() < 0) fc.expense else MaterialTheme.colorScheme.onSurface, maxLines = 1)
        Progress(h.percentUsed.toFloat() / 100f, levelColor(h.level), "${h.percentUsed}% of the budget used")
        Row {
            Text("Spent ${MoneyFormat.format(h.spent, ccy)}", style = MaterialTheme.typography.bodySmall, color = fc.muted, modifier = Modifier.weight(1f))
            Text("of ${MoneyFormat.format(h.limit, ccy)} · ${h.percentUsed.toPlainString()}%", style = MaterialTheme.typography.bodySmall, color = fc.muted)
        }
        HorizontalDivider(color = fc.border)
        Row {
            HeroStat(if (current) "Days left" else "Period", if (current) "${v.daysLeft}" else if (v.daysLeft == 0L) "Ended" else "Upcoming", Modifier.weight(1f))
            val perDay = Budgets.perDay(h.remaining, v.daysLeft, r2(ccy))
            HeroStat("Per day", if (current && v.daysLeft > 0) MoneyFormat.format(perDay, ccy) else "–", Modifier.weight(1f))
            HeroStat("Rolled over", if (v.budget.rolloverEnabled) MoneyFormat.format(v.carried + v.lines.fold(BigDecimal.ZERO) { a, l -> a + l.carried }, ccy) else "Off", Modifier.weight(1f))
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = LocalFinanceColors.current.muted)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

@Composable
internal fun CategoryLine(line: com.promoney.app.data.repo.PlanningRepository.BudgetLine, ccy: String, edit: () -> Unit) {
    val fc = LocalFinanceColors.current
    val s = line.status
    Column(Modifier.fillMaxWidth().cardSurface().pressable(label = "Edit ${line.name} limit", onClick = edit).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(line.name, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text("${s.percentUsed.toPlainString()}%", color = levelColor(s.level), fontWeight = FontWeight.Bold)
            Icon(Icons.Filled.Edit, null, tint = fc.muted, modifier = Modifier.padding(start = 8.dp).size(16.dp))
        }
        Progress(s.percentUsed.toFloat() / 100f, levelColor(s.level), "${line.name} ${s.percentUsed}% used")
        Row {
            Text("${MoneyFormat.format(s.spent, ccy)} of ${MoneyFormat.format(s.limit, ccy)}", style = MaterialTheme.typography.bodySmall, color = fc.muted, modifier = Modifier.weight(1f))
            Text(if (s.remaining.signum() < 0) "${MoneyFormat.format(s.remaining.abs(), ccy)} over" else "${MoneyFormat.format(s.remaining, ccy)} left",
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = if (s.remaining.signum() < 0) fc.expense else fc.income)
        }
        if (line.carried.signum() > 0) Text("Includes ${MoneyFormat.format(line.carried, ccy)} rolled over", style = MaterialTheme.typography.labelSmall, color = fc.muted)
    }
}

@Composable
private fun LimitDialog(currency: String, options: List<Pair<com.promoney.app.data.local.CategoryEntity, String>>, initialCat: String?, initialAmount: BigDecimal?,
                        dismiss: () -> Unit, onRemove: (() -> Unit)?, save: (String, BigDecimal) -> Unit) {
    val r = repos()
    var cat by remember { mutableStateOf(initialCat) }
    var amount by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(initialAmount)) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (initialCat == null) "Add category limit" else "Edit category limit") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (options.isEmpty() && initialCat == null) Text("Every expense category already has a limit.")
            else Picker("Category", options, options.firstOrNull { it.first.id == cat }, { it.second }, { cat = it.first.id })
            AmountField(amount, { amount = it }, currency, "Limit", minorUnits = r.ledger.minorUnits(currency))
            Text("A limit on a category includes its subcategories.", style = MaterialTheme.typography.bodySmall)
            ErrorMessage(error)
            if (onRemove != null) TextButton(onClick = onRemove) { Text("Remove this limit", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = {
        val (a, e) = parseAmount(amount, r.ledger.minorUnits(currency))
        when { cat == null -> error = "required"; a == null -> error = e; else -> save(cat!!, a) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun EditBudgetDialog(v: BudgetView, dismiss: () -> Unit, save: (String, BigDecimal?, Boolean, List<Int>) -> Unit) {
    val r = repos()
    val ccy = v.budget.currencyCode
    var name by remember { mutableStateOf(v.budget.name) }
    var total by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(v.budget.totalLimit)) }
    var rollover by remember { mutableStateOf(v.budget.rolloverEnabled) }
    var alerts by remember { mutableStateOf(ALERT_PRESETS.firstOrNull { it == v.budget.alertThresholds.sorted() } ?: v.budget.alertThresholds.sorted()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Edit budget") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(name, { name = it }, "Name", maxLength = 80)
            AmountField(total, { total = it }, ccy, "Overall limit (optional)", minorUnits = r.ledger.minorUnits(ccy))
            SwitchRow("Roll over unspent amount", rollover, "Unspent money from the last period is added to this one") { rollover = it }
            Text("Alert me at", style = MaterialTheme.typography.labelLarge)
            Chips((ALERT_PRESETS + listOf(alerts)).distinct(), alerts, ::alertLabel) { alerts = it }
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (t, e) = parseOptionalAmount(total, r.ledger.minorUnits(ccy))
        when {
            name.isBlank() -> error = "required"
            e != null -> error = e
            t == null && v.lines.isEmpty() -> error = "Set an overall limit or add a category limit first."
            else -> save(name.trim(), t, rollover, alerts)
        }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

// ---------------------------------------------------------------------------------------------- create

@Composable
fun BudgetFormScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val fc = LocalFinanceColors.current
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var name by rememberSaveable { mutableStateOf("Monthly budget") }
    var period by rememberSaveable { mutableStateOf("monthly") }
    var start by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    var end by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).plusMonths(1).minusDays(1).toString()) }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var currencies by remember { mutableStateOf(listOf("PKR", "USD", "AED", "GBP", "EUR", "SAR")) }
    var total by rememberSaveable { mutableStateOf("") }
    var rollover by rememberSaveable { mutableStateOf(false) }
    var template by rememberSaveable { mutableStateOf(false) }
    var alertsIdx by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    val limits = remember { mutableStateListOf<Pair<String, String>>() }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val templates = rememberLoad { runCatching { r.planning.budgetTemplates() }.getOrDefault(emptyList()) }
    LaunchedEffect(Unit) {
        runCatching { r.ledger.currencies().map { it.code } }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { currencies = it }
        runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { currency = it }
    }
    val opts = categoryOptions(categories, "expense").filter { it.first.parentId == null }
    val minor = r.ledger.minorUnits(currency)
    // Names the period so the default name follows it until the user types their own.
    fun defaultName(p: String) = when (p) { "weekly" -> "Weekly budget"; "annual" -> "Yearly budget"; "custom" -> "Budget"; else -> "Monthly budget" }

    ScreenScaffold("New budget", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            (templates.state as? Load.Ready)?.value?.takeIf { it.isNotEmpty() }?.let { ts ->
                Picker("Start from template", ts, null, { it.name }, { t ->
                    name = t.name.removeSuffix(" (template)"); period = t.period; currency = t.currencyCode; total = com.promoney.app.ui.components.editAmount(t.totalLimit); rollover = t.rolloverEnabled
                    alertsIdx = ALERT_PRESETS.indexOf(t.alertThresholds.sorted()).coerceAtLeast(0)
                    r.write { limits.clear(); r.planning.budgetCategories(t.id).forEach { bc -> limits += bc.categoryId to com.promoney.app.ui.components.editAmount(bc.limitAmount) } }
                })
            }
            TextInput(name, { name = it }, "Name", maxLength = 80)
            Text("Repeats", style = MaterialTheme.typography.labelLarge)
            Chips(listOf("weekly", "monthly", "annual", "custom"), period, { if (it == "custom") "One-off" else pretty(it) }) { p ->
                if (name == defaultName(period)) name = defaultName(p); period = p
            }
            DateField(LocalDate.parse(start), { start = it.toString() }, if (period == "custom") "Starts" else "Track from")
            if (period == "custom") DateField(LocalDate.parse(end), { end = it.toString() }, "Ends")
            Picker("Currency", currencies, currency, { it }, { currency = it })
            AmountField(total, { total = it }, currency, "Overall limit (optional)", minorUnits = minor)
            SwitchRow("Roll over unspent amount", rollover, "Unspent money carries into the next period") { rollover = it }
            Text("Alert me at", style = MaterialTheme.typography.labelLarge)
            Chips(ALERT_PRESETS.indices.toList(), alertsIdx, { alertLabel(ALERT_PRESETS[it]) }) { alertsIdx = it }
            SwitchRow("Save as template", template, "Reuse these limits for future budgets") { template = it }
            Text("Category limits", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (limits.isEmpty()) Text("Optional. Watch areas like Food or Shopping on their own.", style = MaterialTheme.typography.bodySmall, color = fc.muted)
            limits.forEachIndexed { i, (cat, amt) ->
                // Each category once: other rows' picks are left out of this row's list.
                val mine = opts.filter { o -> o.first.id == cat || limits.none { it.first == o.first.id } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Picker("Category", mine, mine.firstOrNull { it.first.id == cat }, { it.second }, { limits[i] = it.first.id to amt }) }
                    Box(Modifier.weight(1f)) { AmountField(amt, { limits[i] = cat to it }, currency, "Limit", minorUnits = minor) }
                    IconButton(onClick = { limits.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove limit") }
                }
            }
            if (opts.any { o -> limits.none { it.first == o.first.id } })
                OutlinedButton(onClick = { opts.firstOrNull { o -> limits.none { it.first == o.first.id } }?.let { limits += it.first.id to "" } }) { Text("Add category limit") }
            ErrorMessage(error)
            PrimaryButton("Create budget", saving, {
                error = null
                if (name.isBlank()) { error = "Give the budget a name."; return@PrimaryButton }
                if (period == "custom" && LocalDate.parse(end).isBefore(LocalDate.parse(start))) { error = "The end date is before the start date."; return@PrimaryButton }
                val (t, e) = parseOptionalAmount(total, minor); if (e != null) { error = e; return@PrimaryButton }
                val parsed = limits.map { (c, a) -> val (v, e2) = parseAmount(a, minor); if (v == null) { error = e2; return@PrimaryButton }; c to v }.toMap()
                if (t == null && parsed.isEmpty()) { error = "Set an overall limit or at least one category limit."; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Budget created"); back() } else error = err }) {
                    r.planning.createBudget(if (template) "${name.trim()} (template)" else name.trim(), period, LocalDate.parse(start),
                        if (period == "custom") LocalDate.parse(end) else null, currency, t, rollover, parsed, template, ALERT_PRESETS[alertsIdx])
                }
            })
        }
    }
}
