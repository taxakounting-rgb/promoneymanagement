package com.promoney.app.ui.plan

import kotlinx.coroutines.async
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
import com.promoney.app.data.remote.SavingsContributionDto
import com.promoney.app.data.remote.SavingsGoalDto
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
import com.promoney.app.ui.components.RowButton
import com.promoney.app.ui.components.Progress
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
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class GoalProgress(val goal: SavingsGoalDto, val saved: BigDecimal, val contributions: List<SavingsContributionDto>) {
    val pct: BigDecimal get() = if (goal.targetAmount.signum() > 0) saved.multiply(BigDecimal(100)).divide(goal.targetAmount, 1, RoundingMode.HALF_EVEN) else BigDecimal.ZERO
    val daysLeft: Long? get() = goal.targetDate?.let { ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(it)) }
    /** Monthly amount still needed to hit the target date. */
    val neededPerMonth: BigDecimal? get() {
        val d = goal.targetDate?.let(LocalDate::parse) ?: return null
        val months = ChronoUnit.MONTHS.between(LocalDate.now().withDayOfMonth(1), d.withDayOfMonth(1)).coerceAtLeast(1)
        return (goal.targetAmount - saved).max(BigDecimal.ZERO).divide(BigDecimal(months), 2, RoundingMode.UP)
    }
}

@Composable
fun SavingsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val data = rememberLoad {
        val (goals, byGoal) = kotlinx.coroutines.coroutineScope { val a = async { r.planning.goals() }; val b = async { r.planning.allContributions() }; a.await() to b.await() }
        goals.filter { it.goalType != "emergency" }.map { g -> val cs = byGoal[g.id] ?: emptyList(); GoalProgress(g, r.planning.goalBalance(g, cs), cs) }
    }
    val toast = LocalToaster.current
    var showArchived by rememberSaveable { mutableStateOf(false) }
    ScreenScaffold("Savings goals", onBack = back, onAdd = { go(R.SAVINGS_NEW) }, addLabel = "New goal") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { all ->
            val (archived, goals) = all.partition { it.goal.status == "archived" }
            ListBody {
                if (goals.isEmpty()) item { EmptyState("No goals yet", "Save for a house, car, wedding, Hajj or anything else.", "Create goal") { go(R.SAVINGS_NEW) } }
                items(goals, key = { it.goal.id }) { p -> GoalCard(p) { go(R.savings(p.goal.id)) } }
                if (archived.isNotEmpty()) {
                    item(key = "archived-header") { com.promoney.app.ui.components.CollapsibleHeader("Archived goals", archived.size, showArchived) { showArchived = !showArchived } }
                    if (showArchived) items(archived, key = { it.goal.id }) { p ->
                        com.promoney.app.ui.components.ListRow(p.goal.name, "Archived", { go(R.savings(p.goal.id)) }, trailing = {
                            TextButton(onClick = { r.write({ toast(if (it == null) "Restored" else "Failed: $it"); data.refresh() }) { r.planning.setGoalStatus(p.goal, "active") } }) { Text("Restore") }
                        })
                    }
                }
                item { TextButton(onClick = { go(R.EMERGENCY) }) { Text("Emergency fund →") } }
            }
        }
    }
}

@Composable
private fun GoalCard(p: GoalProgress, open: (() -> Unit)?) {
    SectionCard(p.goal.name, trailing = if (open != null) { { TextButton(onClick = open) { Text("Open") } } } else null) {
        Row { MoneyText(p.saved, p.goal.currencyCode); Text("  of  "); MoneyText(p.goal.targetAmount, p.goal.currencyCode) }
        Progress(p.pct.toFloat() / 100f, if (p.pct >= BigDecimal(100)) LocalFinanceColors.current.income else LocalFinanceColors.current.brand, "${p.pct}% saved")
        Text("${p.pct.toPlainString()}% · " + (p.daysLeft?.let { if (it >= 0) "$it days left" else "target date passed" } ?: "no target date"), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun SavingsDetailScreen(id: String, back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(id) { val g = r.planning.goal(id) ?: throw IllegalArgumentException("not_found"); val cs = r.planning.contributions(id); GoalProgress(g, r.planning.goalBalance(g, cs), cs) }
    var move by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf(false) }
    ScreenScaffold("Goal", onBack = back, actions = { if (data.state is com.promoney.app.data.Load.Ready<*>) TextButton(onClick = { edit = true }) { Text("Edit") } }) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { p ->
            ListBody {
                item { GoalCard(p, null) }
                item {
                    SectionCard("Plan") {
                        KeyMoney("Remaining", (p.goal.targetAmount - p.saved).max(BigDecimal.ZERO), p.goal.currencyCode)
                        p.goal.targetDate?.let { KeyValue("Target date", it) }
                        p.goal.monthlyTarget?.let { KeyMoney("Your monthly target", it, p.goal.currencyCode) }
                        p.neededPerMonth?.let { KeyMoney("Needed per month to finish on time", it, p.goal.currencyCode) }
                        Projection(p)
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Add money", false, { move = "contribution" }, Modifier.weight(1f))
                        RowButton("Withdraw", { move = "withdrawal" }, Modifier.weight(1f))
                    }
                }
                item { Text("History", style = MaterialTheme.typography.titleMedium) }
                if (p.contributions.isEmpty()) item { Text("No contributions yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(p.contributions, key = { it.id }) { c ->
                    ListRow(c.contributionDate, pretty(c.kind) + (c.notes?.let { " · $it" } ?: ""),
                        trailing = { MoneyText(if (c.kind == "withdrawal") c.amount.negate() else c.amount, p.goal.currencyCode, colorBySign = true, signed = true) })
                }
            }
            move?.let { kind ->
                MoveDialog(kind, p.goal.currencyCode, { move = null }) { amt, date, notes ->
                    move = null
                    r.write({ toast(if (it == null) "Saved" else "Failed: $it"); data.refresh() }) { r.planning.contribute(p.goal.id, kind, amt, date, notes) }
                }
            }
            if (edit) EditGoalDialog(p.goal, { edit = false }) { name, target, date, monthly, status ->
                edit = false
                r.write({ toast(if (it == null) "Goal updated" else "Failed: $it"); data.refresh() }) { r.planning.updateGoal(p.goal, name, target, date, monthly, status) }
            }
        }
    }
}

/** Month-by-month projection at the monthly target (Estimate). */
@Composable
private fun Projection(p: GoalProgress) {
    val monthly = p.goal.monthlyTarget ?: return
    if (monthly.signum() <= 0) return
    val months = (p.goal.targetAmount - p.saved).max(BigDecimal.ZERO).divide(monthly, 0, RoundingMode.UP).toLong()
    Row { EstimateBadge(); Text("  At ${com.promoney.core.money.MoneyFormat.format(monthly, p.goal.currencyCode)}/month you reach the target by ${LocalDate.now().plusMonths(months).withDayOfMonth(1)}.",
        style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun MoveDialog(kind: String, ccy: String, dismiss: () -> Unit, save: (BigDecimal, LocalDate, String?) -> Unit) {
    val r = repos()
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var notes by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(if (kind == "withdrawal") "Withdraw" else "Add money") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AmountField(amount, { amount = it }, ccy, minorUnits = r.ledger.minorUnits(ccy)); DateField(date, { date = it }); TextInput(notes, { notes = it }, "Notes"); ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = { val (a, e) = parseAmount(amount, r.ledger.minorUnits(ccy)); if (a == null) error = e else save(a, date, notes.ifBlank { null }) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun EditGoalDialog(g: SavingsGoalDto, dismiss: () -> Unit, save: (String, BigDecimal, LocalDate?, BigDecimal?, String) -> Unit) {
    val r = repos()
    var name by remember { mutableStateOf(g.name) }
    var target by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(g.targetAmount)) }
    var date by remember { mutableStateOf(g.targetDate?.let(LocalDate::parse)) }
    var monthly by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(g.monthlyTarget)) }
    var status by remember { mutableStateOf(g.status) }
    var error by remember { mutableStateOf<String?>(null) }
    val minor = r.ledger.minorUnits(g.currencyCode)
    AlertDialog(onDismissRequest = dismiss, title = { Text("Edit goal") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(name, { name = it }, "Name"); AmountField(target, { target = it }, g.currencyCode, "Target", minorUnits = minor)
            DateField(date, { date = it }, "Target date"); AmountField(monthly, { monthly = it }, g.currencyCode, "Monthly target", minorUnits = minor)
            Chips(listOf("active", "paused", "achieved", "archived"), status, ::pretty) { status = it }; ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (t, e) = parseAmount(target, minor); val (m, e2) = parseOptionalAmount(monthly, minor)
        when { t == null -> error = e; e2 != null -> error = e2; else -> save(name, t, date, m, status) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun SavingsFormScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("general") }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var target by rememberSaveable { mutableStateOf("") }
    var opening by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf<String?>(null) }
    var monthly by rememberSaveable { mutableStateOf("") }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { currency = it } }
    val minor = r.ledger.minorUnits(currency)
    ScreenScaffold("New goal", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextInput(name, { name = it }, "Goal name", maxLength = 80)
            Picker("Type", listOf("general", "travel", "house", "car", "education", "wedding", "hajj_umrah", "retirement", "other"), type, ::pretty, { type = it })
            TextInput(currency, { currency = it.uppercase().take(3) }, "Currency")
            AmountField(target, { target = it }, currency, "Target amount", minorUnits = minor)
            AmountField(opening, { opening = it }, currency, "Already saved", minorUnits = minor)
            DateField(date?.let(LocalDate::parse), { date = it.toString() }, "Target date (optional)")
            AmountField(monthly, { monthly = it }, currency, "Monthly saving target (optional)", minorUnits = minor)
            Picker("Linked savings account", accounts.filter { it.currency == currency && !it.isLiability }, accounts.firstOrNull { it.id == accountId }, { it.name },
                { accountId = it.id }, noneLabel = "Not linked", onNone = { accountId = null })
            ErrorMessage(error)
            PrimaryButton("Create goal", saving, {
                if (name.isBlank()) { error = "required"; return@PrimaryButton }
                val (t, e) = parseAmount(target, minor); if (t == null) { error = e; return@PrimaryButton }
                val (o, e2) = parseAmount(opening, minor, allowZero = true); if (o == null) { error = e2; return@PrimaryButton }
                val (m, e3) = parseOptionalAmount(monthly, minor); if (e3 != null) { error = e3; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("Goal created"); back() } else error = err }) {
                    r.planning.createGoal(name.trim(), type, currency, t, o, date?.let(LocalDate::parse), m, accountId)
                }
            })
        }
    }
}

/** Emergency fund: target = months × average monthly expenses (3 or 6 months, or manual). */
@Composable
fun EmergencyFundScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    var currency by rememberSaveable { mutableStateOf("PKR") }
    LaunchedEffect(Unit) { runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { currency = it } }
    val data = rememberLoad(currency) {
        val ef = r.planning.emergencyFund()
        Triple(ef, ef?.let { (_, g) -> r.planning.goalBalance(g, r.planning.contributions(g.id)) }, r.planning.avgMonthlyExpenses(currency, 3) to r.planning.avgMonthlyExpenses(currency, 6))
    }
    var months by rememberSaveable { mutableStateOf("6") }
    var basis by rememberSaveable { mutableStateOf("avg_3m") }
    var manual by rememberSaveable { mutableStateOf("") }
    var opening by rememberSaveable { mutableStateOf("") }
    var move by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var editFund by remember { mutableStateOf(false) }
    var deleteFund by remember { mutableStateOf(false) }
    val hasFund = (data.state as? com.promoney.app.data.Load.Ready)?.value?.first != null
    ScreenScaffold("Emergency fund", onBack = back, actions = {
        if (hasFund) {
            TextButton(onClick = { editFund = true }) { Text("Edit") }
            TextButton(onClick = { deleteFund = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (ef, balance, avgs) ->
            ListBody {
                if (ef == null) {
                    item {
                        SectionCard("Set up your emergency fund") {
                            Text("Keep 3–6 months of expenses for emergencies. Your average monthly expenses:")
                            KeyMoney("Last 3 months", avgs.first, currency); KeyMoney("Last 6 months", avgs.second, currency)
                            TextInput(months, { months = it }, "Months to cover", keyboard = KeyboardType.Decimal)
                            Chips(listOf("avg_3m", "avg_6m", "manual"), basis, { mapOf("avg_3m" to "3-month avg", "avg_6m" to "6-month avg", "manual" to "Manual")[it]!! }) { basis = it }
                            if (basis == "manual") AmountField(manual, { manual = it }, currency, "Monthly expenses", minorUnits = r.ledger.minorUnits(currency))
                            AmountField(opening, { opening = it }, currency, "Already set aside", minorUnits = r.ledger.minorUnits(currency))
                            ErrorMessage(error)
                            PrimaryButton("Create", false, {
                                val m = months.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: run { error = "invalid_amount"; return@PrimaryButton }
                                val base = when (basis) { "avg_6m" -> avgs.second; "manual" -> parseAmount(manual, r.ledger.minorUnits(currency)).first ?: run { error = "invalid_amount"; return@PrimaryButton }; else -> avgs.first }
                                val target = base.multiply(m).setScale(r.ledger.minorUnits(currency), RoundingMode.HALF_EVEN).max(BigDecimal.ONE)
                                val o = parseAmount(opening, r.ledger.minorUnits(currency), allowZero = true).first ?: BigDecimal.ZERO
                                r.write({ toast(if (it == null) "Emergency fund created" else "Failed: $it"); data.refresh() }) {
                                    r.planning.createEmergencyFund(currency, m, basis, if (basis == "manual") base else null, target, o)
                                }
                            })
                        }
                    }
                    return@ListBody
                }
                val (fund, goal) = ef
                val monthlyExp = when (fund.expenseBasis) { "avg_6m" -> avgs.second; "manual" -> fund.manualMonthlyExpense ?: avgs.first; else -> avgs.first }
                val covered = if (monthlyExp.signum() > 0) balance!!.divide(monthlyExp, 1, RoundingMode.HALF_EVEN) else BigDecimal.ZERO
                val targetMonths = fund.targetMonths ?: BigDecimal(6)
                item {
                    SectionCard("Months of expenses covered") {
                        Text("${covered.toPlainString()} of ${targetMonths.toPlainString()} months", style = MaterialTheme.typography.headlineSmall)
                        Progress((covered.toFloat() / targetMonths.toFloat()), label = "$covered of $targetMonths months")
                        KeyMoney("Balance", balance!!, goal.currencyCode)
                        KeyMoney("Monthly expenses (${pretty(fund.expenseBasis)})", monthlyExp, goal.currencyCode)
                        KeyMoney("Target", monthlyExp.multiply(targetMonths).setScale(r.ledger.minorUnits(goal.currencyCode), RoundingMode.HALF_EVEN), goal.currencyCode)
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Add money", false, { move = "contribution" }, Modifier.weight(1f))
                        RowButton("Use funds", { move = "withdrawal" }, Modifier.weight(1f))
                    }
                }
                move?.let { kind -> item {
                    MoveDialog(kind, goal.currencyCode, { move = null }) { amt, date, notes ->
                        move = null
                        r.write({ toast(if (it == null) "Saved" else "Failed: $it"); data.refresh() }) { r.planning.contribute(goal.id, kind, amt, date, notes) }
                    }
                } }
                if (editFund) item {
                    EditEmergencyFundDialog(fund, goal.currencyCode, avgs, r.ledger.minorUnits(goal.currencyCode), { editFund = false }) { m, b, manualExp, target ->
                        editFund = false
                        r.write({ toast(if (it == null) "Emergency fund updated" else "Failed: $it"); data.refresh() }) {
                            r.planning.updateEmergencyFund(fund, goal, m, b, manualExp, target)
                        }
                    }
                }
                if (deleteFund) item {
                    AlertDialog(onDismissRequest = { deleteFund = false }, title = { Text("Delete emergency fund?") },
                        text = { Text("The fund and its history are removed. No money moves: amounts you set aside stay wherever you keep them. You can set up a new fund at any time.") },
                        confirmButton = { TextButton(onClick = {
                            deleteFund = false
                            r.write({ toast(if (it == null) "Emergency fund deleted" else "Failed: $it"); data.refresh() }) { r.planning.deleteEmergencyFund(fund, goal) }
                        }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
                        dismissButton = { TextButton(onClick = { deleteFund = false }) { Text("Cancel") } })
                }
            }
        }
    }
}

@Composable
private fun EditEmergencyFundDialog(
    fund: com.promoney.app.data.remote.EmergencyFundDto, currency: String, avgs: Pair<BigDecimal, BigDecimal>, minor: Int,
    dismiss: () -> Unit, save: (BigDecimal, String, BigDecimal?, BigDecimal) -> Unit,
) {
    var months by remember { mutableStateOf((fund.targetMonths ?: BigDecimal(6)).stripTrailingZeros().toPlainString()) }
    var basis by remember { mutableStateOf(fund.expenseBasis) }
    var manual by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(fund.manualMonthlyExpense)) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Edit emergency fund") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(months, { months = it }, "Months to cover (1 to 24)", keyboard = KeyboardType.Decimal)
            Chips(listOf("avg_3m", "avg_6m", "manual"), basis, { mapOf("avg_3m" to "3-month avg", "avg_6m" to "6-month avg", "manual" to "Manual")[it]!! }) { basis = it }
            if (basis == "manual") AmountField(manual, { manual = it }, currency, "Monthly expenses", minorUnits = minor)
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val m = months.toBigDecimalOrNull()?.takeIf { it >= BigDecimal.ONE && it <= BigDecimal(24) && it.scale() <= 1 }
            ?: run { error = "invalid_amount"; return@TextButton }
        val manualExp = if (basis == "manual") parseAmount(manual, minor).first ?: run { error = "invalid_amount"; return@TextButton } else null
        val base = when (basis) { "avg_6m" -> avgs.second; "manual" -> manualExp!!; else -> avgs.first }
        save(m, basis, manualExp, base.multiply(m).setScale(minor, RoundingMode.HALF_EVEN).max(BigDecimal.ONE))
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
