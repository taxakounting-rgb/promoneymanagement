package com.promoney.app.ui.more

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.Progress
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.SwitchRow
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.insights.Insights
import java.time.LocalDate

private val COMPONENT_LABELS = mapOf(
    "savings_rate" to "Savings rate (full marks at 20%+)",
    "budget_adherence" to "Budget adherence",
    "debt_to_income" to "Debt-to-income (full at ≤10%, zero at ≥50%)",
    "emergency_fund" to "Emergency fund coverage",
    "credit_utilization" to "Credit utilisation (full at <30%)",
    "bill_consistency" to "Bills paid on time",
)

/** Health score with every component shown (never just the total) + rules/statistics insights. */
@Composable
fun InsightsScreen(back: () -> Unit) {
    val r = repos()
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var aiOptIn by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { r.account.settings() }.getOrNull()?.let { currency = it.reportingCurrency; aiOptIn = it.aiInsightsOptIn } }
    val data = rememberLoad(currency) { r.insights.healthScore(currency) to r.insights.insights(currency) }
    ScreenScaffold("Smart insights", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (score, list) ->
            ListBody {
                item {
                    SectionCard("Financial health score") {
                        if (score.score == null) Text("Not enough data yet — at least half of the components need your records (${score.availablePoints}/100 measurable).")
                        else {
                            Row { Text("${score.score}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold); Text("  / 100 · ${pretty(score.grade ?: "")}", Modifier.padding(top = 12.dp)) }
                            Text("Based on the last 3 full months, in $currency. Measured out of ${score.availablePoints} points available.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                items(score.components) { c ->
                    SectionCard(COMPONENT_LABELS[c.key] ?: c.key) {
                        if (c.available) {
                            Row { Text("${c.points?.toPlainString()} / ${c.max}", Modifier.weight(1f)); Text(c.detail, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            Progress((c.points?.toFloat() ?: 0f) / c.max, label = "${c.key} ${c.points} of ${c.max}")
                        } else Text("Not measured — ${c.detail}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item { Text("Insights", style = MaterialTheme.typography.titleMedium) }
                if (list.isEmpty()) item { Text("No insights right now. Keep adding transactions.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(list) { i -> InsightCard(i) }
                item {
                    SectionCard("AI monthly summary") {
                        SwitchRow("Allow an AI-written monthly summary", aiOptIn,
                            "Only aggregated totals (category sums, changes, rates) are sent — never transactions, names or notes.") { on ->
                            aiOptIn = on
                            r.write { r.account.settings()?.let { s -> r.account.setAiOptIn(s, on) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InsightCard(i: Insights.Insight) {
    val fc = LocalFinanceColors.current
    SectionCard(i.title, trailing = { EstimateBadge(if (i.label == Insights.Label.ESTIMATE) "Estimate" else "Insight") }) {
        Text(i.body, color = when (i.severity) { Insights.Severity.CRITICAL -> fc.expense; Insights.Severity.WARNING -> fc.warning; else -> MaterialTheme.colorScheme.onSurface })
    }
}

// ---------------------------------------------------------------- family

@Composable
fun FamilyScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad { r.account.households().map { h -> FamilyData(h, r.account.members(h.id), runCatching { r.account.invitations(h.id) }.getOrDefault(emptyList()), r.account.sharedExpenses(h.id)) } }
    var create by remember { mutableStateOf(false) }
    var invite by remember { mutableStateOf<String?>(null) }
    var join by remember { mutableStateOf(false) }
    var expense by remember { mutableStateOf<com.promoney.app.data.remote.HouseholdDto?>(null) }
    ScreenScaffold("Family sharing", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { houses ->
            ListBody {
                item { Text("Only what you add to a household is shared. Your personal accounts and transactions stay private.", style = MaterialTheme.typography.bodySmall) }
                if (houses.isEmpty()) item { EmptyState("No household yet", "Create one and invite family by email, or join with an invitation code.") }
                items(houses, key = { it.house.id }) { f ->
                    SectionCard(f.house.name) {
                        Text("Members", style = MaterialTheme.typography.labelLarge)
                        f.members.forEach { m -> KeyValue(m.displayName ?: "Member", pretty(m.role) + if (m.status != "active") " · ${m.status}" else "") }
                        if (f.invites.any { it.status == "pending" }) {
                            Text("Pending invitations", style = MaterialTheme.typography.labelLarge)
                            f.invites.filter { it.status == "pending" }.forEach { KeyValue(it.email, pretty(it.role)) }
                        }
                        Text("Shared expenses", style = MaterialTheme.typography.labelLarge)
                        if (f.expenses.isEmpty()) Text("None yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        f.expenses.take(10).forEach { e -> KeyMoney("${e.expenseDate} · ${e.description}", e.amount, e.currencyCode) }
                        f.expenses.groupBy { it.currencyCode }.forEach { (c, l) -> KeyMoney("Total shared", l.fold(java.math.BigDecimal.ZERO) { s, e -> s + e.amount }, c) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { invite = f.house.id }, modifier = Modifier.weight(1f)) { Text("Invite") }
                            OutlinedButton(onClick = { expense = f.house }, modifier = Modifier.weight(1f)) { Text("Add expense") }
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Create household", false, { create = true }, Modifier.weight(1f))
                        OutlinedButton(onClick = { join = true }, modifier = Modifier.weight(1f)) { Text("Join with code") }
                    }
                }
            }
        }
    }
    if (create) InputDialog("Create household", "Household name", { create = false }) { name ->
        create = false
        r.write({ toast(if (it == null) "Household created" else "Failed: $it"); data.refresh() }) {
            r.account.createHousehold(name, r.account.settings()?.reportingCurrency ?: "PKR")
        }
    }
    invite?.let { hid ->
        var email by remember { mutableStateOf("") }
        var role by remember { mutableStateOf("member") }
        var token by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { invite = null }, title = { Text("Invite by email") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (token == null) {
                    TextInput(email, { email = it }, "Email", keyboard = KeyboardType.Email)
                    Chips(listOf("admin", "member", "viewer"), role, ::pretty) { role = it }
                    Text("Admin: manage members · Member: add shared expenses · Viewer: read only.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Invitation created. Share this code with $email (it is also emailed when email sending is configured):")
                    Text(token!!, style = MaterialTheme.typography.titleMedium)
                }
            }
        }, confirmButton = { TextButton(onClick = {
            if (token != null) { invite = null; data.refresh() }
            else r.write({ if (it != null) toast("Failed: $it") }) { token = r.account.invite(hid, email, role) }
        }) { Text(if (token == null) "Invite" else "Done") } }, dismissButton = { TextButton(onClick = { invite = null }) { Text("Close") } })
    }
    if (join) InputDialog("Join a household", "Invitation code", { join = false }) { code ->
        join = false
        r.write({ toast(if (it == null) "Joined" else "Failed: $it"); data.refresh() }) { r.account.acceptInvitation(code) }
    }
    expense?.let { h ->
        var desc by remember { mutableStateOf("") }
        var amount by remember { mutableStateOf("") }
        var date by remember { mutableStateOf(LocalDate.now()) }
        var split by remember { mutableStateOf("equal") }
        var error by remember { mutableStateOf<String?>(null) }
        val ccy = h.baseCurrency ?: "PKR"
        AlertDialog(onDismissRequest = { expense = null }, title = { Text("Shared expense") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(desc, { desc = it }, "Description"); AmountField(amount, { amount = it }, ccy, minorUnits = r.ledger.minorUnits(ccy))
                DateField(date, { date = it }); Chips(listOf("equal", "pooled"), split, ::pretty) { split = it }; ErrorMessage(error)
            }
        }, confirmButton = { TextButton(onClick = {
            val (a, e) = parseAmount(amount, r.ledger.minorUnits(ccy))
            when { desc.isBlank() -> error = "required"; a == null -> error = e
                else -> { expense = null; r.write({ toast(if (it == null) "Added" else "Failed: $it"); data.refresh() }) { r.account.addSharedExpense(h.id, desc, a, ccy, date, split) } } }
        }) { Text("Add") } }, dismissButton = { TextButton(onClick = { expense = null }) { Text("Cancel") } })
    }
}

data class FamilyData(
    val house: com.promoney.app.data.remote.HouseholdDto,
    val members: List<com.promoney.app.data.remote.HouseholdMemberDto>,
    val invites: List<com.promoney.app.data.remote.InvitationDto>,
    val expenses: List<com.promoney.app.data.remote.SharedExpenseDto>,
)

@Composable
fun InputDialog(title: String, label: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var v by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { TextInput(v, { v = it }, label) },
        confirmButton = { TextButton(onClick = { if (v.isNotBlank()) save(v.trim()) }) { Text("OK") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

// ---------------------------------------------------------------- document vault

@Composable
fun VaultScreen(back: () -> Unit) {
    val r = repos()
    val context = LocalContext.current
    val toast = LocalToaster.current
    val data = rememberLoad { r.account.documents() }
    var pending by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pending = uri }
    ScreenScaffold("Document vault", onBack = back, onAdd = { picker.launch(arrayOf("image/*", "application/pdf")) }, addLabel = "Upload document") { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { docs ->
            ListBody {
                item { Text("Private storage: files are only reachable through links that expire after 1 hour.", style = MaterialTheme.typography.bodySmall) }
                if (docs.isEmpty()) item { EmptyState("No documents", "Keep CNIC, tax returns, insurance policies and warranties in one private place.") }
                items(docs, key = { it.id }) { d ->
                    ListRow(d.title, listOfNotNull(pretty(d.docType), d.expiresOn?.let { "expires $it" }, "${d.sizeBytes / 1024} KB").joinToString(" · "), {
                        r.write({ if (it != null) toast("Could not open: $it") }) {
                            val url = r.account.documentUrl(d)
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }, trailing = { TextButton(onClick = { r.write({ toast("Deleted"); data.refresh() }) { r.account.deleteDocument(d) } }) { Text("Delete") } })
                }
            }
        }
    }
    pending?.let { uri ->
        var title by remember { mutableStateOf("") }
        var type by remember { mutableStateOf("other") }
        var expires by remember { mutableStateOf<LocalDate?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Upload document") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(title, { title = it }, "Title")
                Picker("Type", listOf("id_document", "tax", "insurance", "property", "vehicle", "bank", "loan", "warranty", "receipt", "education", "medical", "other"), type, ::pretty, { type = it })
                DateField(expires, { expires = it }, "Expires (optional)"); ErrorMessage(error)
            }
        }, confirmButton = { TextButton(onClick = {
            if (title.isBlank()) { error = "required"; return@TextButton }
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            when {
                bytes == null -> error = "generic"
                bytes.size > 25 * 1024 * 1024 -> error = "file_too_large"
                else -> { pending = null; r.write({ toast(if (it == null) "Uploaded" else "Upload failed: $it"); data.refresh() }) { r.account.uploadDocument(title, type, mime, bytes, expires, null) } }
            }
        }) { Text("Upload") } }, dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } })
    }
}

