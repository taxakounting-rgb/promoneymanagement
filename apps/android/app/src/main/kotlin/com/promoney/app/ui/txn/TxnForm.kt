package com.promoney.app.ui.txn

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.promoney.app.data.local.CategoryEntity
import com.promoney.app.data.repo.LedgerRepository
import com.promoney.app.ui.components.AmountField
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.DateField
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SwitchRow
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.theme.LocalFinanceColors
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.time.LocalDate

/** "Parent › Child" labels, parents first. */
fun categoryOptions(all: List<CategoryEntity>, kind: String): List<Pair<CategoryEntity, String>> {
    val ofKind = all.filter { it.kind == kind }
    return ofKind.filter { it.parentId == null }.sortedBy { it.name }.flatMap { p ->
        listOf(p to p.name) + ofKind.filter { it.parentId == p.id }.sortedBy { it.name }.map { it to "${p.name} › ${it.name}" }
    }
}

val PAYMENT_METHODS = listOf("cash", "debit_card", "credit_card", "bank_transfer", "digital_wallet", "cheque", "other")

/**
 * Add income / expense / refund, or edit one. Receipt-scan results arrive as [ocr]
 * JSON and only PRE-FILL the form: nothing is saved until the user taps Save.
 */
@Composable
fun TxnFormScreen(back: () -> Unit, initialKind: String = "expense", editId: String? = null, ocr: String? = null,
                  presetAccount: String? = null, refundOf: String? = null, go: ((String) -> Unit)? = null) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var kind by rememberSaveable { mutableStateOf(if (refundOf != null) "refund" else initialKind) }
    var accountId by rememberSaveable { mutableStateOf(presetAccount) }
    var amount by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var description by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var method by rememberSaveable { mutableStateOf<String?>(null) }
    var foreign by rememberSaveable { mutableStateOf(false) }
    var currency by rememberSaveable { mutableStateOf<String?>(null) }
    var charged by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var duplicateOf by remember { mutableStateOf<String?>(null) }
    var receiptPath by rememberSaveable { mutableStateOf<String?>(null) }
    var ocrJson by rememberSaveable { mutableStateOf<String?>(null) }
    var loaded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(accounts, editId, ocr) {
        if (loaded || accounts.isEmpty()) return@LaunchedEffect
        loaded = true
        if (accountId == null) accountId = accounts.firstOrNull { !it.archived && !it.isLiability }?.id ?: accounts.first().id
        if (editId != null) r.ledger.transaction(editId).let { flow ->
            flow.firstOrNull()?.let { t ->
                kind = t.kind; accountId = t.accountId; amount = com.promoney.app.ui.components.editAmount(t.amount, r.ledger.minorUnits(t.currencyCode)); date = t.txnDate; categoryId = t.categoryId
                description = t.description ?: ""; notes = t.notes ?: ""; method = t.paymentMethod
            }
        }
        if (ocr != null) runCatching { Json.parseToJsonElement(ocr).jsonObject }.getOrNull()?.let { o ->
            fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
            s("total")?.let { amount = it }; s("date")?.let { date = it }; s("merchant")?.let { description = it }
            s("tax")?.let { notes = "Tax ${it}" }; receiptPath = s("image"); ocrJson = ocr
            s("currency")?.let { c -> if (accounts.firstOrNull { it.id == accountId }?.currency != c) { foreign = true; currency = c } }
        }
    }
    LaunchedEffect(refundOf) {
        if (refundOf != null) r.ledger.transaction(refundOf).firstOrNull()?.let { o ->
            amount = com.promoney.app.ui.components.editAmount(o.amount, r.ledger.minorUnits(o.currencyCode)); categoryId = o.categoryId; description = "Refund: " + (o.description ?: ""); accountId = o.accountId
        }
    }

    val account = accounts.firstOrNull { it.id == accountId }
    val txnCurrency = if (foreign) currency ?: account?.currency ?: "PKR" else account?.currency ?: "PKR"
    val minor = r.ledger.minorUnits(txnCurrency)

    fun save(skipDuplicateCheck: Boolean) {
        val acct = account ?: run { error = "account_not_found"; return }
        val (amt, err) = parseAmount(amount, minor)
        if (amt == null) { error = err; return }
        var acctAmount: BigDecimal? = null
        if (txnCurrency != acct.currency) {
            val (c, e2) = parseAmount(charged, r.ledger.minorUnits(acct.currency))
            if (c == null) { error = e2 ?: "fx_account_amount_required"; return }
            acctAmount = c
        }
        val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: run { error = "invalid_date"; return }
        saving = true
        r.write({ e ->
            saving = false
            if (e == null) { toast(if (editId == null) "Transaction saved successfully" else "Transaction updated"); back() } else if (e == "possible_duplicate") Unit else error = e
        }) {
            if (editId != null) {
                r.ledger.updateTransaction(editId, amt, d, categoryId, description.ifBlank { null }, notes.ifBlank { null }, acct.id)
                return@write
            }
            if (!skipDuplicateCheck) {
                // Duplicate detection: same account, same amount, within ±1 day.
                val near = r.ledger.transactionsBetween(d.minusDays(1), d.plusDays(1))
                    .firstOrNull { it.accountId == acct.id && BigDecimal(it.amount).compareTo(amt) == 0 && it.kind == kind }
                if (near != null) { duplicateOf = near.description ?: near.txnDate; throw IllegalArgumentException("possible_duplicate") }
            }
            val id = r.ledger.addTransaction(LedgerRepository.NewTxn(kind, acct.id, amt, txnCurrency, d, categoryId, description.ifBlank { null },
                notes.ifBlank { null }, method, refundOf, acctAmount, if (ocrJson != null) "ocr" else "manual"))
            receiptPath?.let { p -> java.io.File(p).takeIf { it.exists() }?.let { f -> r.account.queueReceipt(id, f, ocrJson) } }
            runCatching { r.ledger.syncNow(); r.account.flushPendingReceipts { r.ledger.isSynced(it) } }
        }
    }

    var moreOpen by rememberSaveable { mutableStateOf(false) }
    ScreenScaffold(if (editId != null) "Edit Transaction" else if (kind == "refund") "Record Refund" else "New Transaction", onBack = back, actions = {
        if (editId == null && refundOf == null && go != null) IconButton(onClick = { go(com.promoney.app.ui.shell.R.SCAN) }) { Icon(Icons.Filled.DocumentScanner, "Scan a receipt") }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (ocrJson != null) Text("Scanned receipt — check every field before saving.", color = LocalFinanceColors.current.warning)
            if (editId == null && refundOf == null) {
                com.promoney.app.ui.components.SegmentedControl(listOf("Expense", "Income", "Transfer"), when (kind) { "income" -> 1; "transfer" -> 2; else -> 0 }) { i ->
                    when (i) {
                        0 -> if (kind != "expense") { kind = "expense"; categoryId = null; error = null }
                        1 -> if (kind != "income") { kind = "income"; categoryId = null; error = null }
                        2 -> { kind = "transfer"; error = null }
                    }
                }
            }
            if (kind == "transfer" && editId == null && refundOf == null) {
                // Between your own accounts (or paying a card): not income or expense.
                TransferFields(back, presetTo = null)
                Spacer(Modifier.height(24.dp))
                return@Column
            }
            BigAmountInput(amount, { amount = it; error = null }, txnCurrency)
            com.promoney.app.ui.components.PlainCard {
                TextInput(description, { description = it }, if (kind == "income") "Description (e.g. salary, client)" else "Description (e.g. shop or merchant)", maxLength = 500)
                Picker("Account", accounts.filter { !it.archived }, account, { "${it.name} · ${it.currency}" }, { accountId = it.id })
                if (account?.entity?.type == "credit_card" && kind == "expense") Text("Card purchase: counted once as an expense; paying the card bill later is a transfer.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                DateField(LocalDate.parse(date), { date = it.toString() })
            }
            val catKind = if (kind == "income") "income" else "expense"
            val opts = categoryOptions(categories, catKind)
            Text("Category", style = MaterialTheme.typography.titleSmall)
            CategoryGrid(gridCategories(categories, catKind), categoryId) { categoryId = if (categoryId == it) null else it }
            Picker("All categories", opts, opts.firstOrNull { it.first.id == categoryId }, { it.second }, { categoryId = it.first.id }, noneLabel = "Uncategorised", onNone = { categoryId = null })
            TextButton(onClick = { moreOpen = !moreOpen }) { Text(if (moreOpen) "Hide details" else "More details (currency, payment method, notes)") }
            androidx.compose.animation.AnimatedVisibility(moreOpen || foreign || notes.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (editId == null) SwitchRow("Different currency", foreign, "e.g. a USD purchase on a PKR card") { foreign = it; if (!it) currency = null }
                    if (foreign) {
                        val ccys = remember { mutableStateOf<List<String>>(emptyList()) }
                        LaunchedEffect(Unit) { ccys.value = runCatching { r.ledger.currencies().map { it.code } }.getOrDefault(listOf("PKR", "USD", "AED", "GBP", "EUR", "SAR")) }
                        Picker("Transaction currency", ccys.value, currency, { it }, { currency = it })
                        if (account != null && txnCurrency != account.currency) AmountField(charged, { charged = it }, account.currency, "Amount charged to account", minorUnits = r.ledger.minorUnits(account.currency))
                    }
                    if (kind == "expense") Picker("Payment method", PAYMENT_METHODS, method, ::pretty, { method = it }, noneLabel = "Not set", onNone = { method = null })
                    TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = 2000)
                }
            }
            ErrorMessage(error)
            GradientButton(if (editId != null) "Save Changes" else "Save Transaction", saving) { save(false) }
            Spacer(Modifier.height(24.dp))
        }
    }
    duplicateOf?.let { d ->
        AlertDialog(onDismissRequest = { duplicateOf = null }, title = { Text("Possible duplicate") },
            text = { Text("A transaction with the same amount on this account already exists around this date ($d). Save anyway?") },
            confirmButton = { TextButton(onClick = { duplicateOf = null; save(true) }) { Text("Save anyway") } },
            dismissButton = { TextButton(onClick = { duplicateOf = null }) { Text("Cancel") } })
    }
}

/** "PKR" label over a large (52 sp) amount entry, as in the design brief. */
@Composable
internal fun BigAmountInput(value: String, onChange: (String) -> Unit, currency: String) {
    val fc = LocalFinanceColors.current
    com.promoney.app.ui.components.PlainCard(padding = 20.dp) {
        Text(currency, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.CenterHorizontally))
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = { raw -> if (raw.all { it.isDigit() || it == '.' || it == ',' } && raw.count { it == '.' } <= 1) onChange(raw.take(18)) },
            singleLine = true,
            textStyle = com.promoney.app.ui.theme.AmountStyle.copy(fontSize = 52.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Amount in $currency" },
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (value.isEmpty()) Text("0", style = com.promoney.app.ui.theme.AmountStyle.copy(fontSize = 52.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold), color = fc.muted)
                    inner()
                }
            },
        )
    }
}

/**
 * Up to 8 categories for the 4×2 grid. Picks the user's categories that match the design's set
 * (Food, Bills, Shopping, Transport, Health, Fun, Work, Other — or the income equivalents),
 * then fills with their other top-level categories. The full list stays in "All categories".
 */
fun gridCategories(all: List<CategoryEntity>, kind: String): List<CategoryEntity> {
    val parents = all.filter { it.kind == kind && it.parentId == null }.sortedBy { it.name }
    val wanted = if (kind == "income") listOf(listOf("salary"), listOf("business", "freelance"), listOf("gift"), listOf("invest", "profit", "return"),
        listOf("bonus"), listOf("rent"), listOf("refund", "cashback"), listOf("other"))
    else listOf(listOf("food", "grocer", "dining"), listOf("bill", "utilit"), listOf("shop"), listOf("transport", "fuel"), listOf("health", "medic"),
        listOf("entertain", "fun", "leisure"), listOf("work", "business", "office"), listOf("other", "misc"))
    val picked = LinkedHashSet<CategoryEntity>()
    wanted.forEach { keys -> parents.firstOrNull { p -> p !in picked && keys.any { it in p.name.lowercase() } }?.let { picked += it } }
    parents.forEach { if (picked.size < 8) picked += it }
    return picked.take(8)
}

@Composable
internal fun CategoryGrid(items: List<CategoryEntity>, selected: String?, onPick: (String) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val fc = LocalFinanceColors.current
    items.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { c ->
                val isSel = c.id == selected
                val v = com.promoney.app.ui.components.categoryVisual(c.name, c.kind)
                val border by androidx.compose.animation.animateColorAsState(if (isSel) primary else fc.border, label = "catBorder")
                val bg by androidx.compose.animation.animateColorAsState(if (isSel) com.promoney.app.ui.theme.tint { blue(it) }.bg else MaterialTheme.colorScheme.surface, label = "catBg")
                Column(Modifier.weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(bg)
                    .border(if (isSel) 2.dp else 1.dp, border, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                    .semantics { this.selected = isSel }
                    .then(com.promoney.app.ui.components.pressableModifier(c.name) { onPick(c.id) })
                    .padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    com.promoney.app.ui.components.IconTile(v.icon, com.promoney.app.ui.theme.tint(v.pick), size = 40.dp, iconSize = 20.dp)
                    Text(c.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = if (isSel) primary else MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 6.dp))
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Full-width blue gradient button ("Save Transaction"). */
@Composable
fun GradientButton(text: String, loading: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(56.dp)
        .shadow(12.dp, androidx.compose.foundation.shape.RoundedCornerShape(16.dp), ambientColor = androidx.compose.ui.graphics.Color(0x550A5BFF), spotColor = androidx.compose.ui.graphics.Color(0x880A5BFF))
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(com.promoney.app.ui.theme.ActionGradient))
        .then(com.promoney.app.ui.components.pressableModifier(text, enabled = !loading, onClick = onClick)), contentAlignment = Alignment.Center) {
        if (loading) androidx.compose.material3.CircularProgressIndicator(color = androidx.compose.ui.graphics.Color.White, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        else Text(text, color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleMedium)
    }
}
