package com.promoney.app.ui.txn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.promoney.app.ui.components.AmountField
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.DateField
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.parseOptionalAmount
import com.promoney.app.ui.components.repos
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Transfer between own accounts, or credit-card bill payment. Neither is income
 * nor expense: a card payment reduces the bank balance AND the card outstanding,
 * and creates no new expense (the purchases already were).
 */
@Composable
fun TransferScreen(back: () -> Unit, initialPurpose: String = "transfer", presetTo: String? = null) {
    var title by remember { mutableStateOf(if (initialPurpose == "card_payment") "Pay credit card" else "Transfer") }
    ScreenScaffold(title, onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TransferFields(back, initialPurpose, presetTo) { title = if (it == "card_payment") "Pay credit card" else "Transfer" }
        }
    }
}

/** The transfer form itself; also shown inside New Transaction when "Transfer" is picked. */
@Composable
fun TransferFields(done: () -> Unit, initialPurpose: String = "transfer", presetTo: String? = null, onPurpose: (String) -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val accounts by r.ledger.accounts.collectAsState(initial = emptyList())
    var purpose by rememberSaveable { mutableStateOf(initialPurpose) }
    var from by rememberSaveable { mutableStateOf<String?>(null) }
    var to by rememberSaveable { mutableStateOf(presetTo) }
    var amount by rememberSaveable { mutableStateOf("") }
    var received by rememberSaveable { mutableStateOf("") }
    var fee by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var description by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(accounts) { if (from == null) from = accounts.firstOrNull { !it.isLiability && !it.archived }?.id }

    val src = accounts.firstOrNull { it.id == from }
    val dst = accounts.firstOrNull { it.id == to }
    val targets = accounts.filter { !it.archived && it.id != from && (purpose != "card_payment" || it.entity.type == "credit_card") }

    Chips(listOf("transfer", "card_payment", "savings_deposit", "cash_withdrawal"), purpose,
        { mapOf("transfer" to "Transfer", "card_payment" to "Card payment", "savings_deposit" to "To savings", "cash_withdrawal" to "Cash withdrawal")[it]!! }) { purpose = it; onPurpose(it) }
    Picker("From", accounts.filter { !it.archived && it.entity.type != "credit_card" }, src, { "${it.name} · ${it.currency}" }, { from = it.id })
    Picker("To", targets, dst, { "${it.name} · ${it.currency}" }, { to = it.id })
    AmountField(amount, { amount = it; error = null }, src?.currency ?: "PKR", minorUnits = r.ledger.minorUnits(src?.currency ?: "PKR"))
    if (src != null && dst != null && src.currency != dst.currency)
        AmountField(received, { received = it }, dst.currency, "Amount received", minorUnits = r.ledger.minorUnits(dst.currency))
    AmountField(fee, { fee = it }, src?.currency ?: "PKR", "Bank fee (optional)", minorUnits = r.ledger.minorUnits(src?.currency ?: "PKR"))
    DateField(LocalDate.parse(date), { date = it.toString() })
    TextInput(description, { description = it }, "Description (optional)")
    Text(if (purpose == "card_payment") "Paying a credit card is a transfer — it is not counted as an expense (the purchases already were)."
         else "Transfers are not counted as income or expenses.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ErrorMessage(error)
    PrimaryButton("Save", saving, {
        val s = src ?: run { error = "account_not_found"; return@PrimaryButton }
        val d = dst ?: run { error = "required"; return@PrimaryButton }
        val (amt, e) = parseAmount(amount, r.ledger.minorUnits(s.currency))
        if (amt == null) { error = e; return@PrimaryButton }
        val (rec, e2) = if (s.currency != d.currency) parseAmount(received, r.ledger.minorUnits(d.currency)) else null to null
        if (s.currency != d.currency && rec == null) { error = e2 ?: "fx_to_amount_required"; return@PrimaryButton }
        val (f, e3) = parseOptionalAmount(fee, r.ledger.minorUnits(s.currency))
        if (e3 != null) { error = e3; return@PrimaryButton }
        saving = true
        r.write({ err -> saving = false; if (err == null) { toast("Transfer saved"); done() } else error = err }) {
            r.ledger.transfer(s.id, d.id, amt, LocalDate.parse(date), purpose, rec, description.ifBlank { null }, f ?: BigDecimal.ZERO)
        }
    })
}
