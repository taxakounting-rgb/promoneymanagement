package com.promoney.app.ui.reports

import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.promoney.app.data.repo.ReportsRepository
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.DateField
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.export.Table
import java.math.BigDecimal
import java.time.LocalDate

private enum class Range(val label: String) { MONTH("This month"), LAST_MONTH("Last month"), SIX("6 months"), YEAR("This year"), CUSTOM("Custom") }

@Composable
private fun rememberParams(): Triple<ReportsRepository.Params, @Composable () -> Unit, String> {
    val r = repos()
    var range by rememberSaveable { mutableStateOf(Range.MONTH) }
    var from by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    var to by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var currency by rememberSaveable { mutableStateOf("PKR") }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    LaunchedEffect(Unit) { runCatching { r.account.settings()?.reportingCurrency }.getOrNull()?.let { currency = it } }
    val today = LocalDate.now()
    val (f, t) = when (range) {
        Range.MONTH -> today.withDayOfMonth(1) to today
        Range.LAST_MONTH -> today.minusMonths(1).withDayOfMonth(1) to today.withDayOfMonth(1).minusDays(1)
        Range.SIX -> today.minusMonths(5).withDayOfMonth(1) to today
        Range.YEAR -> today.withDayOfYear(1) to today
        Range.CUSTOM -> LocalDate.parse(from) to LocalDate.parse(to)
    }
    val controls: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chips(Range.entries, range, { it.label }) { range = it }
            if (range == Range.CUSTOM) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { DateField(LocalDate.parse(from), { from = it.toString() }, "From") }
                Box(Modifier.weight(1f)) { DateField(LocalDate.parse(to), { to = it.toString() }, "To") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { TextInput(currency, { currency = it.uppercase().take(3) }, "Currency") }
                Box(Modifier.weight(2f)) { Picker("Account (statements)", accounts, accounts.firstOrNull { it.id == accountId }, { it.name }, { accountId = it.id }, noneLabel = "All accounts", onNone = { accountId = null }) }
            }
        }
    }
    return Triple(ReportsRepository.Params(f, t, currency, accountId), controls, "${f}_$t")
}

@Composable
fun ReportsScreen(back: () -> Unit) {
    val r = repos()
    var kind by rememberSaveable { mutableStateOf(ReportsRepository.Kind.EXPENSES) }
    val (params, controls, _) = rememberParams()
    val data = rememberLoad(kind, params) { r.reports.build(kind, params) }
    ScreenScaffold("Reports", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Picker("Report", ReportsRepository.Kind.entries, kind, { it.title }, { kind = it })
            controls()
            LoadContent(data.state, data.refresh, refreshing = data.refreshing) { table ->
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (table.rows.isEmpty()) EmptyState("No data", "Nothing to report for this period.")
                    else {
                        Bars(table)
                        TableView(table)
                    }
                }
            }
        }
    }
}

/** Horizontal bars for the first numeric column; screen readers get the table below. */
@Composable
private fun Bars(t: Table) {
    val col = t.rows.firstOrNull()?.indexOfFirst { it is BigDecimal } ?: -1
    if (col < 0) return
    val rows = t.rows.filter { (it[col] as BigDecimal).signum() != 0 && it[0] != "Total" }.take(12)
    val max = rows.maxOfOrNull { (it[col] as BigDecimal).abs() } ?: return
    if (max.signum() == 0) return
    val fc = LocalFinanceColors.current
    SectionCard(t.header[col]) {
        rows.forEach { row ->
            val v = row[col] as BigDecimal
            val frac = v.abs().toFloat() / max.toFloat()
            Column(Modifier.semantics { contentDescription = "${row[0]}: ${v.toPlainString()}" }) {
                Text(Table.cellText(row[0]), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row {
                    Box(Modifier.fillMaxWidth(frac.coerceIn(0.02f, 1f)).height(10.dp).background(if (v.signum() < 0) fc.expense else fc.brand, RoundedCornerShape(5.dp)))
                }
            }
        }
    }
}

@Composable
fun TableView(t: Table) {
    SectionCard(t.title) {
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            Row { t.header.forEach { Text(it, Modifier.width(120.dp).padding(end = 8.dp), style = MaterialTheme.typography.labelMedium) } }
            t.rows.forEach { row ->
                Row { row.forEach { v -> Text(Table.cellText(v), Modifier.width(120.dp).padding(end = 8.dp, top = 4.dp),
                    style = if (v is BigDecimal) AmountStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize) else MaterialTheme.typography.bodySmall) } }
            }
        }
    }
}

/** Export any report (or all of them) as PDF, XLSX or CSV, then share. */
@Composable
fun ExportScreen(back: () -> Unit) {
    val r = repos()
    val context = LocalContext.current
    val toast = LocalToaster.current
    val (params, controls, _) = rememberParams()
    var kind by rememberSaveable { mutableStateOf<ReportsRepository.Kind?>(ReportsRepository.Kind.STATEMENT) }
    val ent by r.entitlements.state.collectAsState()
    // Only the file types the user's plan includes (admin panel); Export closes when none is left.
    val formats = Exporter.Format.entries.filter { ent.enabled(com.promoney.app.data.FeatureGate.exportKey(it.ext)) }
    var formatPick by rememberSaveable { mutableStateOf(Exporter.Format.PDF) }
    val format = if (formatPick in formats) formatPick else formats.firstOrNull() ?: Exporter.Format.PDF
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<java.io.File?>(null) }
    val baseName = (kind?.title ?: "ProMoney reports").replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')

    suspend fun build(): java.io.File {
        val tables = if (kind != null) listOf(r.reports.build(kind!!, params))
                     else ReportsRepository.Kind.entries.mapNotNull { k -> runCatching { r.reports.build(k, params) }.getOrNull() }
        return Exporter.export(context, tables, format, baseName)
    }
    // Android 8–9: the system "Save as" dialog picks the place.
    val saveAs = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument(format.mime)) { uri ->
        val f = pending; pending = null
        if (uri != null && f != null) runCatching { Exporter.copyTo(context, f, uri) }
            .onSuccess { toast("Saved ${f.name}") }.onFailure { toast("Could not save the file") }
    }

    ScreenScaffold("Export", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Picker("Report", ReportsRepository.Kind.entries, kind, { it.title }, { kind = it }, noneLabel = "All reports (one file)", onNone = { kind = null })
            controls()
            Text("File type", style = MaterialTheme.typography.labelLarge)
            Chips(formats, format, { if (it == Exporter.Format.XLSX) "Excel" else it.name }) { formatPick = it }
            Text("Amounts are written as stored, with 2 decimals.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.Button(onClick = {
                    busy = true
                    r.write({ e -> busy = false; if (e != null) toast("Export failed: $e") }) {
                        val file = build()
                        val uri = Exporter.saveToDownloads(context, file, format)
                        if (uri != null) { toast("Saved to Downloads/ProMoney"); Exporter.open(context, uri, format) }
                        else { pending = file; saveAs.launch(file.name) }
                    }
                }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp)) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Download, null)
                    Text("  Download")
                }
                OutlinedButton(onClick = {
                    busy = true
                    r.write({ e -> busy = false; if (e != null) toast("Export failed: $e") }) { Exporter.share(context, build(), format) }
                }, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp)) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Share, null)
                    Text("  Share")
                }
            }
            if (busy) Text("Preparing…", style = MaterialTheme.typography.bodySmall)
        }
    }
}
