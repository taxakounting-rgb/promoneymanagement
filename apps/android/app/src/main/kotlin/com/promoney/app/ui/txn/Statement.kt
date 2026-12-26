package com.promoney.app.ui.txn

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.data.local.TxnEntity
import com.promoney.app.data.local.signedAccountAmount
import com.promoney.app.ui.components.pressable
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.finance.Statement
import com.promoney.core.money.MoneyFormat
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A transaction as a statement line (signed in the account's currency; pending rows do not move the balance). */
fun TxnEntity.statementLine() = Statement.Line(id, txnDate, createdAt, signedAccountAmount(), posted = status == "posted")

private val dayFmt = DateTimeFormatter.ofPattern("dd", Locale.ENGLISH)
private val monFmt = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

/** Plain number for a statement column (no currency code: it is in the header). */
private fun num(v: BigDecimal, currency: String) = MoneyFormat.format(v, currency, withCode = false)

/** Opening · money in · money out · closing for the period, like the top of a bank statement. */
@Composable
fun StatementSummary(s: Statement.Summary, currency: String, title: String) {
    val fc = LocalFinanceColors.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = fc.muted)
        Row {
            SummaryCell("Opening balance", s.opening, currency, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            SummaryCell("Closing balance", s.closing, currency, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f), end = true)
        }
        HorizontalDivider(color = fc.border)
        Row {
            SummaryCell("Money in (credit)", s.moneyIn, currency, fc.income, Modifier.weight(1f))
            SummaryCell("Money out (debit)", s.moneyOut, currency, fc.expense, Modifier.weight(1f), end = true)
        }
    }
}

@Composable
private fun SummaryCell(label: String, v: BigDecimal, currency: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier, end: Boolean = false) {
    Column(modifier, horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = LocalFinanceColors.current.muted)
        Text(MoneyFormat.format(v, currency), style = AmountStyle.copy(fontSize = 17.sp), color = color, maxLines = 1)
    }
}

/**
 * Statement table rows: Date | Details | Amount (debit in red, credit in green) | Balance.
 * [balances] is null when a running balance cannot be shown (mixed currencies); the column is then hidden.
 */
fun LazyListScope.statementRows(
    rows: List<TxnEntity>,
    balances: Map<String, BigDecimal>?,
    currency: String?,
    categoryName: (TxnEntity) -> String?,
    accountName: (TxnEntity) -> String?,
    open: (TxnEntity) -> Unit,
) {
    item(key = "stmt-head") { StatementHeader(balances != null, currency) }
    itemsIndexed(rows, key = { _, t -> t.id }) { i, t ->
        StatementRow(t, balances?.get(t.id), categoryName(t), accountName(t), last = i == rows.lastIndex) { open(t) }
    }
}

@Composable
private fun StatementHeader(withBalance: Boolean, currency: String?) {
    val fc = LocalFinanceColors.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(fc.surface2).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val st = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
        Text("DATE", style = st, color = fc.muted, modifier = Modifier.width(DATE_W))
        Text("DETAILS", style = st, color = fc.muted, modifier = Modifier.weight(1f))
        Text("AMOUNT" + (currency?.let { " ($it)" } ?: ""), style = st, color = fc.muted, textAlign = TextAlign.End, modifier = Modifier.width(AMOUNT_W))
        if (withBalance) Text("BALANCE", style = st, color = fc.muted, textAlign = TextAlign.End, modifier = Modifier.width(BAL_W))
    }
}

private val DATE_W = 40.dp
private val AMOUNT_W = 92.dp
private val BAL_W = 96.dp

@Composable
private fun StatementRow(t: TxnEntity, balance: BigDecimal?, category: String?, account: String?, last: Boolean, onClick: () -> Unit) {
    val fc = LocalFinanceColors.current
    val date = runCatching { LocalDate.parse(t.txnDate) }.getOrNull()
    val signed = t.signedAccountAmount()
    val transfer = t.kind.startsWith("transfer")
    val title = t.description?.takeIf { it.isNotBlank() } ?: when (t.kind) {
        "transfer_in" -> "Transfer in"; "transfer_out" -> "Transfer out"; "refund" -> "Refund"
        "adjustment_in", "adjustment_out" -> "Balance adjustment"; else -> category ?: com.promoney.app.ui.components.pretty(t.kind)
    }
    val details = listOfNotNull(category?.takeIf { it != title }, account, "Pending sync".takeIf { t.pending }, "Uncleared".takeIf { t.status != "posted" })
        .joinToString(" · ")
    val drCr = if (signed.signum() < 0) "Dr" else "Cr"
    val spoken = "${date ?: t.txnDate}, $title, ${if (signed.signum() < 0) "debit" else "credit"} ${MoneyFormat.format(signed.abs(), t.currencyCode)}" +
        (balance?.let { ", balance ${MoneyFormat.format(it, t.currencyCode)}" } ?: "")
    // Clip before painting so the last row's rounded bottom corners actually show.
    Column(Modifier.fillMaxWidth()
        .let { if (last) it.clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)) else it }
        .background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().pressable(label = title, onClick = onClick).clearAndSetSemantics { contentDescription = spoken }
            .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.width(DATE_W)) {
                Text(date?.format(dayFmt) ?: "", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
                Text(date?.format(monFmt)?.uppercase() ?: "", style = MaterialTheme.typography.labelSmall, color = fc.muted)
            }
            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.labelSmall, color = if (t.pending) fc.warning else fc.muted,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Column(Modifier.width(AMOUNT_W), horizontalAlignment = Alignment.End) {
                Text(num(signed.abs(), t.currencyCode), style = AmountStyle.copy(fontSize = 14.sp),
                    color = if (transfer) fc.transfer else if (signed.signum() < 0) fc.expense else fc.income, maxLines = 1, softWrap = false)
                Text(drCr, style = MaterialTheme.typography.labelSmall, color = fc.muted)
            }
            if (balance != null) Column(Modifier.width(BAL_W), horizontalAlignment = Alignment.End) {
                Text(num(balance, t.currencyCode), style = AmountStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    color = if (balance.signum() < 0) fc.expense else MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
            }
        }
        if (!last) HorizontalDivider(Modifier.padding(start = 12.dp), color = fc.border.copy(alpha = .6f))
        else Spacer(Modifier.height(4.dp))
    }
}
