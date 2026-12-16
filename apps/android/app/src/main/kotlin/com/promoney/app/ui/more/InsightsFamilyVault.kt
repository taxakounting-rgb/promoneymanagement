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
    LaunchedEffect(Unit) { runCatching { r.account.settings() }.getOrNull()?.let { currency = it.reportingCurrency } }
    val data = rememberLoad(currency) { com.promoney.app.data.both({ r.insights.healthScore(currency) }, { r.insights.insights(currency) }) }
    ScreenScaffold("Smart insights", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (score, list) ->
            ListBody {
                if (list.isEmpty()) item { EmptyState("No insights yet", "Add your income and expenses for this month; insights appear as soon as there is something to say.") }
                items(list) { i -> InsightCard(i) }
                item { Text("Financial health", style = MaterialTheme.typography.titleMedium) }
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
                item { Text("Worked out on your phone from your own records, in $currency. Nothing is sent anywhere.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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

@Composable
fun InputDialog(title: String, label: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var v by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { TextInput(v, { v = it }, label) },
        confirmButton = { TextButton(onClick = { if (v.isNotBlank()) save(v.trim()) }) { Text("OK") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
