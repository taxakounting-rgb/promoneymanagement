package com.promoney.app.ui.txn

import androidx.compose.foundation.layout.Arrangement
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
                  presetAccount: String? = null, refundOf: String? = null) {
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
                kind = t.kind; accountId = t.accountId; amount = t.amount; date = t.txnDate; categoryId = t.categoryId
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
            amount = o.amount; categoryId = o.categoryId; description = "Refund: " + (o.description ?: ""); accountId = o.accountId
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
            if (e == null) { toast(if (editId == null) "Saved" else "Updated"); back() } else if (e == "possible_duplicate") Unit else error = e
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

    ScreenScaffold(if (editId != null) "Edit transaction" else if (kind == "refund") "Record refund" else if (kind == "income") "Add income" else "Add expense", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ocrJson != null) Text("Scanned receipt — check every field before saving.", color = LocalFinanceColors.current.warning)
            if (editId == null && refundOf == null) Chips(listOf("expense", "income"), kind, { if (it == "expense") "Expense" else "Income" }) { kind = it; categoryId = null }
            Picker("Account", accounts.filter { !it.archived }, account, { "${it.name} · ${it.currency}" }, { accountId = it.id })
            if (account?.entity?.type == "credit_card" && kind == "expense") Text("Card purchase: counted once as an expense; paying the card bill later is a transfer.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AmountField(amount, { amount = it; error = null }, txnCurrency, minorUnits = minor)
            if (editId == null) SwitchRow("Different currency", foreign, "e.g. a USD purchase on a PKR card") { foreign = it; if (!it) currency = null }
            if (foreign) {
                val ccys = remember { mutableStateOf<List<String>>(emptyList()) }
                LaunchedEffect(Unit) { ccys.value = runCatching { r.ledger.currencies().map { it.code } }.getOrDefault(listOf("PKR", "USD", "AED", "GBP", "EUR", "SAR")) }
                Picker("Transaction currency", ccys.value, currency, { it }, { currency = it })
                if (account != null && txnCurrency != account.currency) AmountField(charged, { charged = it }, account.currency, "Amount charged to account", minorUnits = r.ledger.minorUnits(account.currency))
            }
            DateField(LocalDate.parse(date), { date = it.toString() })
            val catKind = if (kind == "income") "income" else "expense"
            val opts = categoryOptions(categories, catKind)
            Picker("Category", opts, opts.firstOrNull { it.first.id == categoryId }, { it.second }, { categoryId = it.first.id }, noneLabel = "Uncategorised", onNone = { categoryId = null })
            TextInput(description, { description = it }, if (kind == "income") "Source / description" else "Merchant / description", maxLength = 500)
            if (kind == "expense") Picker("Payment method", PAYMENT_METHODS, method, ::pretty, { method = it }, noneLabel = "Not set", onNone = { method = null })
            TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = 2000)
            ErrorMessage(error)
            PrimaryButton("Save", saving, { save(false) })
        }
    }
    duplicateOf?.let { d ->
        AlertDialog(onDismissRequest = { duplicateOf = null }, title = { Text("Possible duplicate") },
            text = { Text("A transaction with the same amount on this account already exists around this date ($d). Save anyway?") },
            confirmButton = { TextButton(onClick = { duplicateOf = null; save(true) }) { Text("Save anyway") } },
            dismissButton = { TextButton(onClick = { duplicateOf = null }) { Text("Cancel") } })
    }
}
