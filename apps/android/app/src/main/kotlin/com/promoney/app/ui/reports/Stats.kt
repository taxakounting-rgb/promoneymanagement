package com.promoney.app.ui.reports

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.data.Load
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.PlainCard
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionHeader
import com.promoney.app.ui.components.SegmentedControl
import com.promoney.app.ui.components.pressable
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.Jakarta
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.theme.LocalMotion
import com.promoney.app.ui.txn.TxnRow
import com.promoney.core.money.MoneyFormat
import com.promoney.core.ui.StatsSeries
import java.math.BigDecimal
import java.time.LocalDate

/** Statistics (design brief screen 3): period, Income/Expenses chart with peak tooltip, totals, history. */
@Composable
fun StatsScreen(go: (String) -> Unit) {
    val r = repos()
    val fc = LocalFinanceColors.current
    var period by rememberSaveable { mutableStateOf(StatsSeries.Period.WEEK) }
    var chartTab by rememberSaveable { mutableIntStateOf(0) }     // 0 income, 1 expenses
    var historyTab by rememberSaveable { mutableIntStateOf(0) }
    var picked by rememberSaveable(period) { mutableStateOf<Int?>(null) }   // tapped point on the chart
    var menu by remember { mutableStateOf(false) }
    val currencyLoad = rememberLoad { r.account.settings()?.reportingCurrency ?: r.account.profile()?.defaultCurrency ?: "PKR" }
    val currency = (currencyLoad.state as? Load.Ready)?.value ?: "PKR"
    val today = LocalDate.now()
    val (from, to) = StatsSeries.range(period, today)
    val txns by r.ledger.transactions(from, to).collectAsState(initial = emptyList())
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    val inCurrency = txns.filter { it.currencyCode == currency }
    val series = remember(inCurrency, period) {
        StatsSeries.build(period, today, inCurrency.map { StatsSeries.Entry(LocalDate.parse(it.txnDate), it.kind, BigDecimal(it.amount)) })
    }
    val other = txns.map { it.currencyCode }.filter { it != currency }.distinct()

    ScreenScaffold("Statistics", actions = {
        Box {
            Row(Modifier.clip(RoundedCornerShape(50)).background(fc.surface2).pressable(label = "Change period") { menu = true }
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(period.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Icon(Icons.Filled.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
            }
            DropdownMenu(menu, { menu = false }) {
                StatsSeries.Period.entries.forEach { p -> DropdownMenuItem(text = { Text(p.label) }, onClick = { period = p; menu = false }) }
            }
        }
        Spacer(Modifier.width(12.dp))
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { SegmentedControl(listOf("Income", "Expenses"), chartTab) { chartTab = it } }
            item {
                PlainCard {
                    val values = if (chartTab == 0) series.income else series.expenses
                    Text(if (chartTab == 0) "Income" else "Expenses", style = MaterialTheme.typography.labelLarge, color = fc.muted)
                    Text(MoneyFormat.format(if (chartTab == 0) series.totalIncome else series.totalExpenses, currency), style = AmountStyle.copy(fontSize = 24.sp, fontWeight = FontWeight.ExtraBold))
                    LineChart(values, series.labels, MaterialTheme.colorScheme.primary, currency, chartTab, picked) { picked = it }
                    Text("Tap or slide on the chart to see a ${if (period == StatsSeries.Period.WEEK) "day" else if (period == StatsSeries.Period.MONTH) "week" else "month"}.",
                        style = MaterialTheme.typography.bodySmall, color = fc.muted)
                    if (other.isNotEmpty()) Text("Shows $currency only. Not included: ${other.joinToString()}.", style = MaterialTheme.typography.bodySmall, color = fc.muted)
                }
            }
            item {
                PlainCard {
                    SummaryRow("Total Income", MoneyFormat.signed(series.totalIncome, currency), fc.income)
                    SummaryRow("Total Expenses", MoneyFormat.signed(series.totalExpenses.negate(), currency), fc.expense)
                    androidx.compose.material3.HorizontalDivider(color = fc.border)
                    SummaryRow("Net Balance", MoneyFormat.format(series.net, currency), MaterialTheme.colorScheme.primary, bold = true)
                    Text("Transfers and card payments are not income or expenses.", style = MaterialTheme.typography.bodySmall, color = fc.muted)
                }
            }
            val sel = picked?.let { i -> series.ranges.getOrNull(i)?.let { i to it } }
            if (sel != null) {
                val (i, range) = sel
                val inRange = inCurrency.filter { LocalDate.parse(it.txnDate) in range.first..range.second }
                    .filter { it.kind == "income" || it.kind == "expense" || it.kind == "refund" }
                    .sortedWith(compareByDescending<com.promoney.app.data.local.TxnEntity> { it.txnDate }.thenByDescending { it.createdAt ?: "" })
                item(key = "picked") {
                    PlainCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(bucketTitle(period, range), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text("Close", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.clip(RoundedCornerShape(50)).pressable(label = "Close day details") { picked = null }.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                        SummaryRow("Income", MoneyFormat.signed(series.income[i], currency), fc.income)
                        SummaryRow("Expenses", MoneyFormat.signed(series.expenses[i].negate(), currency), fc.expense)
                        androidx.compose.material3.HorizontalDivider(color = fc.border)
                        SummaryRow("Net", MoneyFormat.format(series.income[i] - series.expenses[i], currency), MaterialTheme.colorScheme.primary, bold = true)
                        if (inRange.isEmpty()) Text("No income or expenses on ${if (period == StatsSeries.Period.WEEK) "this day" else "these dates"}.", style = MaterialTheme.typography.bodySmall, color = fc.muted)
                    }
                }
                if (inRange.isNotEmpty()) item(key = "picked-list") {
                    PlainCard(padding = 8.dp) {
                        inRange.take(50).forEach { t -> TxnRow(t, categories.firstOrNull { it.id == t.categoryId }?.name, accounts.firstOrNull { it.id == t.accountId }?.name) { go(R.txn(t.id)) } }
                        if (inRange.size > 50) Text("Showing 50 of ${inRange.size}. See all in Transactions.", style = MaterialTheme.typography.bodySmall, color = fc.muted, modifier = Modifier.padding(8.dp))
                    }
                }
            }
            item { SectionHeader("History", "Full reports") { go(R.REPORTS) } }
            item { SegmentedControl(listOf("Income", "Expenses"), historyTab) { historyTab = it } }
            val history = inCurrency.filter { if (historyTab == 0) it.kind == "income" else it.kind == "expense" || it.kind == "refund" }
                .sortedByDescending { it.txnDate }.take(30)
            if (history.isEmpty()) item { EmptyState(if (historyTab == 0) "No income in this period" else "No expenses in this period", "Add a transaction with the + button.") }
            else item {
                PlainCard(padding = 8.dp) {
                    history.forEach { t -> TxnRow(t, categories.firstOrNull { it.id == t.categoryId }?.name, accounts.firstOrNull { it.id == t.accountId }?.name) { go(R.txn(t.id)) } }
                }
            }
        }
    }
}

private val DAY = java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM", java.util.Locale.ENGLISH)
private val SHORT = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
private fun bucketTitle(p: StatsSeries.Period, r: Pair<LocalDate, LocalDate>) = when (p) {
    StatsSeries.Period.WEEK -> DAY.format(r.first)
    StatsSeries.Period.MONTH -> "${SHORT.format(r.first)} to ${SHORT.format(r.second)}"
    StatsSeries.Period.YEAR -> r.first.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + " ${r.first.year}"
}

@Composable
private fun SummaryRow(label: String, value: String, color: Color, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = AmountStyle.copy(fontWeight = if (bold) FontWeight.ExtraBold else FontWeight.Bold), color = color)
    }
}

/**
 * Smooth line with a gradient fill, a dot on the peak, a dashed guide down from it and a tooltip
 * with the peak amount. The line draws in on change (unless motion is off). Values are display-only.
 */
@Composable
internal fun LineChart(values: List<BigDecimal>, labels: List<String>, color: Color, currency: String, key: Int,
                       selected: Int? = null, onSelect: ((Int) -> Unit)? = null) {
    val fc = LocalFinanceColors.current
    val measurer = rememberTextMeasurer()
    val motion = LocalMotion.current
    val progress = remember { Animatable(1f) }
    LaunchedEffect(values, key) { if (motion) { progress.snapTo(0f); progress.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) } }
    val peakIndex = selected?.takeIf { it in values.indices } ?: values.indices.maxByOrNull { values[it] } ?: 0
    val peak = values.getOrNull(peakIndex) ?: BigDecimal.ZERO
    val tooltip = (if (selected != null) "${labels.getOrNull(peakIndex) ?: ""}  " else "") + MoneyFormat.format(peak, currency)
    val pick = rememberUpdatedState(onSelect)
    val count = rememberUpdatedState(values.size)
    fun indexAt(x: Float, width: Int): Int { val n = count.value.coerceAtLeast(2); return (x / (width.toFloat() / (n - 1))).roundToInt().coerceIn(0, count.value - 1) }
    val labelStyle = TextStyle(fontFamily = Jakarta, fontSize = 11.sp, color = fc.muted, fontWeight = FontWeight.SemiBold)
    val tipStyle = TextStyle(fontFamily = Jakarta, fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold)
    val desc = labels.zip(values).joinToString { (l, v) -> "$l ${MoneyFormat.format(v, currency)}" }
    val touch = if (onSelect == null) Modifier else Modifier
        .pointerInput(Unit) { detectTapGestures { o -> pick.value?.invoke(indexAt(o.x, size.width)) } }
        .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> pick.value?.invoke(indexAt(change.position.x, size.width)) } }
    Canvas(Modifier.fillMaxWidth().height(200.dp).then(touch).semantics { contentDescription = "Chart: $desc" }) {
        val top = 34.dp.toPx(); val bottom = size.height - 22.dp.toPx()
        val max = values.maxOfOrNull { it.toFloat() }?.takeIf { it > 0f } ?: 1f
        val n = values.size.coerceAtLeast(2)
        val stepX = size.width / (n - 1)
        val pts = values.mapIndexed { i, v -> Offset(i * stepX, bottom - (v.toFloat().coerceAtLeast(0f) / max) * (bottom - top)) }
        if (pts.size < 2) return@Canvas
        // Smooth path (cubic between midpoints).
        val line = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) {
                val p0 = pts[i - 1]; val p1 = pts[i]; val mx = (p0.x + p1.x) / 2
                cubicTo(mx, p0.y, mx, p1.y, p1.x, p1.y)
            }
        }
        val clipW = size.width * progress.value
        clipRect(right = clipW) {
            val fill = Path().apply { addPath(line); lineTo(pts.last().x, bottom); lineTo(pts.first().x, bottom); close() }
            drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0f)), startY = top, endY = bottom))
            drawPath(line, color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        }
        labels.forEachIndexed { i, l ->
            val m = measurer.measure(l, labelStyle)
            val x = (i * stepX - m.size.width / 2f).coerceIn(0f, size.width - m.size.width)
            drawText(m, topLeft = Offset(x, size.height - m.size.height))
        }
        if ((peak.signum() > 0 || selected != null) && progress.value > 0.99f) {
            val p = pts[peakIndex]
            drawLine(color.copy(alpha = 0.5f), Offset(p.x, p.y), Offset(p.x, bottom), strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            drawCircle(Color.White, 7.dp.toPx(), p); drawCircle(color, 5.dp.toPx(), p)
            val m = measurer.measure(tooltip, tipStyle)
            val w = m.size.width + 20.dp.toPx(); val h = m.size.height + 10.dp.toPx()
            val x = (p.x - w / 2).coerceIn(0f, size.width - w); val y = (p.y - h - 12.dp.toPx()).coerceAtLeast(0f)
            drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(10.dp.toPx()))
            drawText(m, topLeft = Offset(x + 10.dp.toPx(), y + 5.dp.toPx()))
        }
    }
}
