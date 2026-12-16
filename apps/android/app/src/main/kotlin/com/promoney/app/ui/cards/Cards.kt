package com.promoney.app.ui.cards

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import com.promoney.app.ui.components.RowButton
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.promoney.app.data.remote.CardStatementDto
import com.promoney.app.data.remote.InstallmentPlanDto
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
import com.promoney.app.ui.components.Progress
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.finance.Amortization
import java.math.BigDecimal
import java.time.LocalDate

/** Cards with outstanding, available credit and utilisation (< 30 % is healthy). */
@Composable
fun CardsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val data = rememberLoad { r.planning.cardSummaries() }
    ScreenScaffold("Credit cards", onBack = back, onAdd = { go(R.ACCOUNT_NEW) }, addLabel = "Add card") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { cards ->
            ListBody {
                if (cards.isEmpty()) item { EmptyState("No credit cards", "Add a card as an account of type Credit card, with its limit and statement day.", "Add card") { go(R.ACCOUNT_NEW) } }
                items(cards, key = { it.cardId }) { c ->
                    SectionCard("${c.bankName}${c.last4?.let { " •••• $it" } ?: ""}", trailing = { TextButton(onClick = { go(R.card(c.cardId)) }) { Text("Open") } }) {
                        KeyMoney("Outstanding", c.outstanding, c.currencyCode)
                        KeyMoney("Available credit", c.availableCredit, c.currencyCode)
                        KeyMoney("Limit", c.creditLimit, c.currencyCode)
                        val u = c.utilizationPct ?: BigDecimal.ZERO
                        Progress(u.toFloat() / 100f, if (u > BigDecimal(30)) LocalFinanceColors.current.warning else LocalFinanceColors.current.brand, "Utilisation $u%")
                        Text("Utilisation ${u.toPlainString()}%" + if (u > BigDecimal(30)) " — above 30% lowers your health score" else "", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
fun CardDetailScreen(id: String, back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(id) {
        val card = r.planning.card(id) ?: throw IllegalArgumentException("account_not_found")
        Triple(card, r.planning.cardSummaries().firstOrNull { it.cardId == id }, r.planning.statements(id) to r.planning.plans(id))
    }
    var edit by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    ScreenScaffold("Card", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (card, sum, rest) ->
            val (statements, plans) = rest
            ListBody {
                item {
                    SectionCard("${card.bankName} ${card.cardName ?: ""}".trim()) {
                        if (sum != null) {
                            MoneyText(sum.outstanding, sum.currencyCode, style = MaterialTheme.typography.headlineMedium)
                            Text("Outstanding", style = MaterialTheme.typography.bodySmall)
                            KeyMoney("Available credit", sum.availableCredit, sum.currencyCode)
                            KeyMoney("Credit limit", sum.creditLimit, sum.currencyCode)
                            sum.pendingCharges?.takeIf { it.signum() != 0 }?.let { KeyMoney("Pending charges", it, sum.currencyCode) }
                        }
                        KeyValue("Statement day", "${card.statementDay} of each month")
                        KeyValue("Payment due", "${card.paymentDueDays ?: 20} days after statement")
                        card.interestRateApr?.let { KeyValue("APR", "${it.toPlainString()}%") }
                        card.minPaymentPercent?.let { KeyValue("Minimum payment", "${it.toPlainString()}% of balance") }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Pay bill", false, { go(R.transfer("card_payment", card.accountId)) }, Modifier.weight(1f))
                        RowButton("Add purchase", { go(R.txnNew("expense", accountId = card.accountId)) }, Modifier.weight(1f))
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RowButton("Convert to EMI", { go(R.emiNew(card.id)) }, Modifier.weight(1f))
                        RowButton("Edit card", { edit = true }, Modifier.weight(1f))
                    }
                }
                item { Text("Paying the bill is a transfer: it lowers your bank balance and the card's outstanding, and is never counted as a new expense.", style = MaterialTheme.typography.bodySmall) }
                item { Text("Statements", style = MaterialTheme.typography.titleMedium) }
                if (statements.isEmpty()) item { Text("Statements appear after the first statement date.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(statements, key = { it.id }) { s -> StatementCard(s, sum?.currencyCode ?: "PKR") }
                item { Text("EMI plans", style = MaterialTheme.typography.titleMedium) }
                if (plans.isEmpty()) item { Text("No installment plans on this card.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(plans, key = { it.id }) { p -> PlanRow(p, sum?.currencyCode ?: "PKR") { go(R.emi(p.id)) } }
                item {
                    TextButton(onClick = { confirmDelete = true }, enabled = !deleting, modifier = Modifier.fillMaxWidth()) {
                        Text(if (deleting) "Deleting…" else "Delete card", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            if (confirmDelete) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmDelete = false },
                title = { Text("Delete ${"${card.bankName} ${card.cardName ?: ""}".trim()}?") },
                text = { Text("The card, its purchases, payments, statements and EMI plans are removed. Bills and subscriptions charged to it are unlinked. Bank payments made to the card are removed from both sides. This cannot be undone.") },
                confirmButton = { TextButton(onClick = {
                    confirmDelete = false; deleting = true
                    r.write({ deleting = false; toast(if (it == null) "Card deleted" else "Failed: $it"); if (it == null) back() }) { r.ledger.deleteAccount(card.accountId) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
            if (edit) EditCardDialog(card, sum?.currencyCode ?: "PKR", { edit = false }) { lim, day, due, apr, minPct ->
                edit = false
                r.write({ toast(if (it == null) "Card updated" else "Failed: $it"); data.refresh() }) { r.planning.updateCard(card, lim, day, due, apr, minPct) }
            }
        }
    }
}

@Composable
private fun StatementCard(s: CardStatementDto, ccy: String) {
    var open by remember { mutableStateOf(false) }
    SectionCard("${s.periodStart} – ${s.statementDate}", trailing = { TextButton(onClick = { open = !open }) { Text(if (open) "Less" else "More") } }) {
        KeyValue("Status", pretty(s.status))
        s.closingBalance?.let { KeyMoney("Closing balance", it, ccy) }
        s.minimumDue?.let { KeyMoney("Minimum due", it, ccy) }
        KeyValue("Due date", s.dueDate)
        if (open) {
            s.openingBalance?.let { KeyMoney("Previous balance", it, ccy) }
            s.purchases?.let { KeyMoney("Purchases", it, ccy) }
            s.fees?.let { KeyMoney("Fees", it, ccy) }
            s.interest?.let { KeyMoney("Interest", it, ccy) }
            s.emiBilled?.let { KeyMoney("EMI billed", it, ccy) }
            s.refundsCredits?.let { KeyMoney("Refunds & credits", it.negate(), ccy) }
            s.payments?.let { KeyMoney("Payments", it.negate(), ccy) }
            Text("Outstanding = previous + purchases + fees + interest − refunds − payments", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PlanRow(p: InstallmentPlanDto, ccy: String, open: () -> Unit) = ListRow(
    "${com.promoney.core.money.MoneyFormat.format(p.monthlyInstallment, ccy)} × ${p.tenureMonths} months",
    "Principal ${com.promoney.core.money.MoneyFormat.format(p.principal, ccy)} · ${pretty(p.status)} · from ${p.firstDueDate}", open)

@Composable
private fun EditCardDialog(c: com.promoney.app.data.remote.CreditCardDto, ccy: String, dismiss: () -> Unit,
                           save: (BigDecimal, Int, Int?, BigDecimal?, BigDecimal?) -> Unit) {
    val r = repos()
    var limit by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(c.creditLimit)) }
    var day by remember { mutableStateOf(c.statementDay.toString()) }
    var due by remember { mutableStateOf((c.paymentDueDays ?: 20).toString()) }
    var apr by remember { mutableStateOf(c.interestRateApr?.toPlainString() ?: "") }
    var minPct by remember { mutableStateOf(c.minPaymentPercent?.toPlainString() ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Edit card") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AmountField(limit, { limit = it }, ccy, "Credit limit", minorUnits = r.ledger.minorUnits(ccy))
            TextInput(day, { day = it.filter(Char::isDigit).take(2) }, "Statement day", keyboard = KeyboardType.Number)
            TextInput(due, { due = it.filter(Char::isDigit).take(2) }, "Days to due date", keyboard = KeyboardType.Number)
            TextInput(apr, { apr = it }, "APR %", keyboard = KeyboardType.Decimal)
            TextInput(minPct, { minPct = it }, "Minimum payment %", keyboard = KeyboardType.Decimal)
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (l, e) = parseAmount(limit, r.ledger.minorUnits(ccy))
        val d = day.toIntOrNull()?.takeIf { it in 1..31 }
        when { l == null -> error = e; d == null -> error = "required"
            else -> save(l, d, due.toIntOrNull(), apr.toBigDecimalOrNull(), minPct.toBigDecimalOrNull()) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

// ---------------------------------------------------------------- EMI

@Composable
fun EmiListScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val data = rememberLoad { r.planning.plans() to r.planning.cardSummaries() }
    ScreenScaffold("EMI plans", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (plans, cards) ->
            ListBody {
                if (plans.isEmpty()) item { EmptyState("No EMI plans", "Open a credit card and choose “Convert to EMI” on a purchase.", "Credit cards") { go(R.CARDS) } }
                val active = plans.filter { it.status == "active" }
                if (active.isNotEmpty()) item {
                    SectionCard("Active") {
                        active.groupBy { p -> cards.firstOrNull { it.cardId == p.cardId }?.currencyCode ?: "PKR" }.forEach { (ccy, l) ->
                            KeyMoney("Monthly EMIs", l.fold(BigDecimal.ZERO) { s, p -> s + p.monthlyInstallment }, ccy)
                        }
                    }
                }
                items(plans, key = { it.id }) { p ->
                    val c = cards.firstOrNull { it.cardId == p.cardId }
                    PlanRow(p, c?.currencyCode ?: "PKR") { go(R.emi(p.id)) }
                }
            }
        }
    }
}

@Composable
fun EmiDetailScreen(id: String, back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad(id) {
        val p = r.planning.plan(id) ?: throw IllegalArgumentException("not_found")
        Triple(p, r.planning.installments(id), r.planning.cardSummaries().firstOrNull { it.cardId == p.cardId }?.currencyCode ?: "PKR")
    }
    var settle by remember { mutableStateOf(false) }
    ScreenScaffold("EMI plan", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (p, rows, ccy) ->
            val remainingPrincipal = rows.filter { it.status == "scheduled" }.fold(BigDecimal.ZERO) { s, i -> s + i.principalComponent }
            ListBody {
                item {
                    SectionCard {
                        MoneyText(p.monthlyInstallment, ccy, style = MaterialTheme.typography.headlineMedium)
                        Text("per month for ${p.tenureMonths} months · ${pretty(p.rateMethod)}", style = MaterialTheme.typography.bodySmall)
                        KeyMoney("Principal", p.principal, ccy)
                        p.totalMarkup?.let { KeyMoney("Total markup", it, ccy) }
                        p.processingFee?.takeIf { it.signum() > 0 }?.let { KeyMoney("Processing fee", it, ccy) }
                        p.annualRate?.let { KeyValue("Rate", "${it.toPlainString()}% a year") }
                        KeyValue("Status", pretty(p.status))
                        KeyMoney("Principal remaining", remainingPrincipal, ccy)
                        Text("The purchase was counted once as an expense; markup is counted as each installment is billed.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (p.status == "active") item { OutlinedButton(onClick = { settle = true }, modifier = Modifier.padding(0.dp)) { Text("Settle early") } }
                item { Text("Schedule", style = MaterialTheme.typography.titleMedium) }
                items(rows, key = { it.id }) { i ->
                    ListRow("${i.seqNo}. ${i.dueDate}", "Principal ${com.promoney.core.money.MoneyFormat.format(i.principalComponent, ccy)} · markup ${com.promoney.core.money.MoneyFormat.format(i.markupComponent, ccy)} · ${pretty(i.status)}",
                        trailing = { MoneyText(i.amount ?: (i.principalComponent + i.markupComponent), ccy) })
                }
            }
            if (settle) {
                var amt by remember { mutableStateOf(com.promoney.app.ui.components.editAmount(remainingPrincipal)) }
                AlertDialog(onDismissRequest = { settle = false }, title = { Text("Settle early") }, text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Pay the remaining principal (plus any bank fee). Future markup is cancelled. Then record the payment as a card payment.")
                        AmountField(amt, { amt = it }, ccy, "Settlement amount", minorUnits = r.ledger.minorUnits(ccy))
                    }
                }, confirmButton = { TextButton(onClick = {
                    val (v, _) = parseAmount(amt, r.ledger.minorUnits(ccy))
                    if (v != null) { settle = false; r.write({ toast(if (it == null) "Plan settled" else "Failed: $it"); data.refresh() }) { r.planning.settlePlanEarly(p, v) } }
                }) { Text("Settle") } }, dismissButton = { TextButton(onClick = { settle = false }) { Text("Cancel") } })
            }
        }
    }
}

/** Convert a card purchase to EMI. The schedule preview comes from the shared amortisation engine. */
@Composable
fun EmiFormScreen(cardId: String, back: () -> Unit, go: (String) -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val cardLoad = rememberLoad(cardId) { r.planning.card(cardId) ?: throw IllegalArgumentException("account_not_found") }
    val card = (cardLoad.state as? com.promoney.app.data.Load.Ready)?.value
    val loaded by r.ledger.accountTransactions(card?.accountId ?: "-").collectAsState(initial = null)
    val purchases = loaded.orEmpty()
    val choices = purchases.filter { it.kind == "expense" && !it.pending }
    var purchaseId by rememberSaveable { mutableStateOf<String?>(null) }
    var rate by rememberSaveable { mutableStateOf("0") }
    var months by rememberSaveable { mutableStateOf("12") }
    var method by rememberSaveable { mutableStateOf("reducing_balance") }
    var fee by rememberSaveable { mutableStateOf("0") }
    var firstDue by rememberSaveable { mutableStateOf(LocalDate.now().plusMonths(1).toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val purchase = purchases.firstOrNull { it.id == purchaseId }
    val ccy = purchase?.currencyCode ?: "PKR"
    val places = r.ledger.minorUnits(ccy)
    val preview = runCatching {
        Amortization.schedule(BigDecimal(purchase!!.amount), BigDecimal(rate), months.toInt(), LocalDate.parse(firstDue), places,
            if (method == "flat") Amortization.Method.FLAT else Amortization.Method.REDUCING_BALANCE)
    }.getOrNull()

    ScreenScaffold("Convert to EMI", onBack = back) { pad ->
        if (card != null && loaded != null && choices.isEmpty()) {
            // Nothing to convert yet: point to adding the purchase first.
            Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No purchases on this card yet", style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text("Add the purchase you want to pay in installments, then come back to convert it to EMI.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                PrimaryButton("Add purchase", false, { go(R.txnNew("expense", accountId = card.accountId)) })
            }
            return@ScreenScaffold
        }
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Picker("Purchase", choices, purchase,
                { "${it.txnDate} · ${it.description ?: "Purchase"} · ${com.promoney.core.money.MoneyFormat.format(BigDecimal(it.amount), it.currencyCode)}" }, { purchaseId = it.id })
            Chips(listOf("reducing_balance", "flat"), method, ::pretty) { method = it }
            TextInput(rate, { rate = it }, "Annual rate % (0 for interest-free)", keyboard = KeyboardType.Decimal)
            TextInput(months, { months = it.filter(Char::isDigit).take(3) }, "Months", keyboard = KeyboardType.Number)
            AmountField(fee, { fee = it }, ccy, "Processing fee", minorUnits = places)
            DateField(LocalDate.parse(firstDue), { firstDue = it.toString() }, "First installment due")
            if (preview != null) SectionCard("Preview") {
                EstimateBadge("Calculated")
                KeyMoney("Monthly installment", preview.first().installment, ccy)
                KeyMoney("Total markup", preview.fold(BigDecimal.ZERO) { s, x -> s + x.interest }, ccy)
                KeyMoney("Total payable", preview.fold(BigDecimal.ZERO) { s, x -> s + x.installment }, ccy)
                Text("EMI = P × r × (1+r)^n / ((1+r)^n − 1)", style = MaterialTheme.typography.bodySmall)
            }
            ErrorMessage(error)
            PrimaryButton("Create plan", saving, {
                val p = purchase ?: run { error = "required"; return@PrimaryButton }
                val n = months.toIntOrNull()?.takeIf { it in 1..120 } ?: run { error = "invalid_amortization_input"; return@PrimaryButton }
                val rt = rate.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 } ?: run { error = "invalid_amortization_input"; return@PrimaryButton }
                val (f, e) = parseAmount(fee, places, allowZero = true); if (f == null) { error = e; return@PrimaryButton }
                saving = true
                r.write({ err -> saving = false; if (err == null) { toast("EMI plan created"); back() } else error = err }) {
                    r.planning.createPlan(cardId, p.id, BigDecimal(p.amount), rt, n, LocalDate.parse(firstDue),
                        if (method == "flat") Amortization.Method.FLAT else Amortization.Method.REDUCING_BALANCE, f, ccy)
                }
            })
        }
    }
}
