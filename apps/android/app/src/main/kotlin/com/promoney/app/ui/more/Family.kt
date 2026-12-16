package com.promoney.app.ui.more

import com.promoney.app.ui.components.RowButton
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.data.remote.HouseholdBalanceDto
import com.promoney.app.data.remote.HouseholdDto
import com.promoney.app.data.remote.HouseholdMemberDto
import com.promoney.app.data.remote.JoinCodeDto
import com.promoney.app.data.remote.SharedExpenseDto
import com.promoney.app.ui.components.AmountField
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.DateField
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.KeyMoney
import com.promoney.app.ui.components.ListBody
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.MoneyText
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.parseAmount
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.core.money.MoneyFormat
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class FamilyData(
    val house: HouseholdDto,
    val members: List<HouseholdMemberDto>,
    val expenses: List<SharedExpenseDto>,
    val balances: List<HouseholdBalanceDto>,
    val me: String?,
) {
    val mine: HouseholdMemberDto? get() = members.firstOrNull { it.userId == me }
    val isAdmin: Boolean get() = mine?.role == "admin"
    val canAdd: Boolean get() = mine?.role == "admin" || mine?.role == "member"
    fun name(userId: String): String = when (userId) {
        me -> "You"
        else -> members.firstOrNull { it.userId == userId }?.displayName?.takeIf { it.isNotBlank() }
            ?: balances.firstOrNull { it.userId == userId }?.displayName?.takeIf { it.isNotBlank() } ?: "Former member"
    }
    val debts: List<Debt> get() = FamilyMath.settle(balances.map { Triple(it.userId, it.currencyCode, it.net) })
}

private val EXPIRY = DateTimeFormatter.ofPattern("d MMM, h:mm a")
private fun expiryText(iso: String) = runCatching { EXPIRY.format(Instant.parse(iso).atZone(ZoneId.systemDefault())) }.getOrDefault("")

private fun inviteMessage(house: String, code: String, expires: String) =
    "Join my family \"$house\" on ProMoney.\n\nOpen ProMoney > More > Family sharing > Join with code and enter:\n\n$code\n\nThe code works until $expires."

/** WhatsApp first (personal, then Business); any other app through the share sheet. */
private fun shareText(context: Context, text: String, whatsapp: Boolean) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    if (whatsapp) {
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try { context.startActivity(Intent(send).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: ActivityNotFoundException) { }
        }
    }
    context.startActivity(Intent.createChooser(send, "Share code").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun copy(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ProMoney family code", text))
}

@Composable
fun FamilyScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad {
        val me = r.account.myUserId
        r.account.households().map { h ->
            FamilyData(h, r.account.members(h.id).filter { it.status == "active" }.sortedWith(compareBy({ it.userId != me }, { it.role != "admin" }, { it.displayName ?: "" })),
                r.account.sharedExpenses(h.id), runCatching { r.account.balances(h.id) }.getOrDefault(emptyList()), me)
        }
    }
    var create by remember { mutableStateOf(false) }
    var join by remember { mutableStateOf(false) }
    var codeFor by remember { mutableStateOf<HouseholdDto?>(null) }
    var expense by remember { mutableStateOf<FamilyData?>(null) }
    var member by remember { mutableStateOf<Pair<FamilyData, HouseholdMemberDto>?>(null) }
    var removeExpense by remember { mutableStateOf<SharedExpenseDto?>(null) }
    var settle by remember { mutableStateOf<Pair<FamilyData, Debt>?>(null) }
    var rename by remember { mutableStateOf<HouseholdDto?>(null) }
    var leave by remember { mutableStateOf<FamilyData?>(null) }

    ScreenScaffold("Family sharing", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { houses ->
            ListBody {
                item { Text("Only what you add to a household is shared. Your personal accounts and transactions stay private.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (houses.isEmpty()) item { EmptyState("No household yet", "Create a household and tap Get code, then send the 6-digit code to your family on WhatsApp. Or join a family with the code they sent you.") }
                items(houses, key = { it.house.id }) { f ->
                    HouseholdCard(f,
                        getCode = { codeFor = f.house },
                        addExpense = { expense = f },
                        onMember = { m -> member = f to m },
                        onExpense = { e -> removeExpense = e },
                        onSettle = { d -> settle = f to d },
                        rename = { rename = f.house },
                        leave = { leave = f })
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Create household", false, { create = true }, Modifier.weight(1f))
                        OutlinedButton(onClick = { join = true }, modifier = Modifier.weight(1f).padding(top = 0.dp)) { Text("Join with code") }
                    }
                }
            }
        }
    }

    if (create) InputDialog("Create household", "Household name", { create = false }) { name ->
        create = false
        r.write({ toast(if (it == null) "Household created. Tap Get code to invite your family." else "Failed: $it"); data.refresh() }) {
            r.account.createHousehold(name, r.account.settings()?.reportingCurrency ?: "PKR")
        }
    }
    if (join) JoinDialog(dismiss = { join = false }) { code, done ->
        r.write({ err -> done(err); if (err == null) { join = false; toast("You joined the household"); data.refresh() } }) { r.account.joinWithCode(code) }
    }
    codeFor?.let { h -> CodeDialog(h) { codeFor = null } }
    expense?.let { f -> ExpenseDialog(f, dismiss = { expense = null }) { desc, amount, date, split ->
        expense = null
        r.write({ toast(if (it == null) "Shared expense added" else "Failed: $it"); data.refresh() }) { r.account.addSharedExpense(f.house.id, desc, amount, f.house.baseCurrency ?: "PKR", date, split) }
    } }
    member?.let { (f, m) ->
        val self = m.userId == f.me
        AlertDialog(onDismissRequest = { member = null }, title = { Text(f.name(m.userId)) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Role", style = MaterialTheme.typography.labelLarge)
                Chips(listOf("admin", "member", "viewer"), m.role, ::pretty) { role ->
                    if (role != m.role) { member = null; r.write({ toast(if (it == null) "Role changed" else "Failed: $it"); data.refresh() }) { r.account.setMemberRole(m, role) } }
                }
                Text("Admin: manage members and codes. Member: add shared expenses. Viewer: can only look.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = {
            if (!self) TextButton(onClick = { member = null; r.write({ toast(if (it == null) "Member removed" else "Failed: $it"); data.refresh() }) { r.account.removeMember(m) } }) {
                Text("Remove from household", color = MaterialTheme.colorScheme.error)
            }
        }, dismissButton = { TextButton(onClick = { member = null }) { Text("Close") } })
    }
    removeExpense?.let { e ->
        AlertDialog(onDismissRequest = { removeExpense = null }, title = { Text("Delete this entry?") },
            text = { Text("${e.description} will be removed for everyone in the household, and balances will update.") },
            confirmButton = { TextButton(onClick = { removeExpense = null; r.write({ toast(if (it == null) "Deleted" else "Failed: $it"); data.refresh() }) { r.account.deleteSharedExpense(e) } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removeExpense = null }) { Text("Cancel") } })
    }
    settle?.let { (f, d) ->
        AlertDialog(onDismissRequest = { settle = null }, title = { Text("Settle up") },
            text = { Text("Record that you paid ${f.name(d.to)} ${MoneyFormat.format(d.amount, d.currency)}? Pay them in cash or by bank first; this only records it so the balances clear.") },
            confirmButton = { TextButton(onClick = { settle = null; r.write({ toast(if (it == null) "Payment recorded" else "Failed: $it"); data.refresh() }) { r.account.settleUp(f.house.id, d.to, d.amount, d.currency) } }) { Text("Record payment") } },
            dismissButton = { TextButton(onClick = { settle = null }) { Text("Cancel") } })
    }
    rename?.let { h ->
        InputDialog("Rename household", "Household name", { rename = null }) { name ->
            rename = null
            r.write({ toast(if (it == null) "Renamed" else "Failed: $it"); data.refresh() }) { r.account.renameHousehold(h, name) }
        }
    }
    leave?.let { f ->
        AlertDialog(onDismissRequest = { leave = null }, title = { Text("Leave ${f.house.name}?") },
            text = { Text("You will stop seeing this household's shared expenses. Your personal data is not affected.") },
            confirmButton = { TextButton(onClick = { leave = null; val m = f.mine ?: return@TextButton
                r.write({ toast(if (it == null) "You left the household" else "Failed: $it"); data.refresh() }) { r.account.leaveHousehold(m) } }) { Text("Leave", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { leave = null }) { Text("Cancel") } })
    }
}

@Composable
private fun HouseholdCard(
    f: FamilyData, getCode: () -> Unit, addExpense: () -> Unit, onMember: (HouseholdMemberDto) -> Unit,
    onExpense: (SharedExpenseDto) -> Unit, onSettle: (Debt) -> Unit, rename: () -> Unit, leave: () -> Unit,
) {
    SectionCard(f.house.name, trailing = { if (f.isAdmin) TextButton(onClick = rename) { Text("Rename") } }) {
        if (f.isAdmin) {
            PrimaryButton("Get code", false, getCode)
            Text("Send the 6-digit code to your family on WhatsApp. They tap Join with code and enter it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Text("Members (${f.members.size})", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        f.members.forEach { m ->
            val clickable = f.isAdmin && m.userId != f.me
            Row(Modifier.fillMaxWidth().then(if (clickable) Modifier.clickableRow { onMember(m) } else Modifier).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (m.userId == f.me) "${m.displayName?.takeIf { it.isNotBlank() } ?: "You"} (you)" else f.name(m.userId), Modifier.weight(1f))
                Text(pretty(m.role), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (clickable) Text("  Manage", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
        }

        Text("Who owes whom", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        val debts = f.debts
        if (debts.isEmpty()) Text(if (f.expenses.isEmpty()) "No shared expenses yet." else "Everyone is settled up.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        debts.forEach { d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${f.name(d.from)} owes ${if (d.to == f.me) "you" else f.name(d.to)}", Modifier.weight(1f))
                MoneyText(d.amount, d.currency)
            }
            if (d.from == f.me) TextButton(onClick = { onSettle(d) }) { Text("Settle up with ${f.name(d.to)}") }
        }
        f.balances.filter { it.userId == f.me }.forEach { b ->
            KeyMoney("Your share so far (${b.currencyCode})", b.share, b.currencyCode)
            KeyMoney("You paid", b.paid, b.currencyCode)
        }

        Text("Shared expenses", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        if (f.expenses.isEmpty()) Text("Add the first one with Add expense.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        f.expenses.take(15).forEach { e ->
            val canDelete = f.isAdmin || e.createdBy == f.me
            Row(Modifier.fillMaxWidth().then(if (canDelete) Modifier.clickableRow { onExpense(e) } else Modifier).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (e.entryType == "settlement") "Payment: ${f.name(e.paidBy)} paid back" else e.description, maxLines = 1)
                    Text("${e.expenseDate} · paid by ${f.name(e.paidBy)}${if (e.splitMethod == "pooled") " · pooled" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MoneyText(e.amount, e.currencyCode)
            }
        }
        if (f.expenses.size > 15) Text("Showing the latest 15 of ${f.expenses.size}.", style = MaterialTheme.typography.bodySmall)
        f.expenses.filter { it.entryType != "settlement" }.groupBy { it.currencyCode }.forEach { (c, l) -> KeyMoney("Total shared", l.fold(BigDecimal.ZERO) { s, e -> s + e.amount }, c) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            if (f.canAdd) RowButton("Add expense", addExpense, Modifier.weight(1f))
            RowButton("Leave", leave, Modifier.weight(1f))
        }
    }
}

private fun Modifier.clickableRow(onClick: () -> Unit) = this.clickable(onClick = onClick)

/** Shows the household's live code (or makes one) with WhatsApp, Share, Copy and New code. */
@Composable
private fun CodeDialog(h: HouseholdDto, dismiss: () -> Unit) {
    val r = repos()
    val context = LocalContext.current
    val toast = LocalToaster.current
    var code by remember { mutableStateOf<JoinCodeDto?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(h.id) {
        r.write({ error = it; busy = false }) { code = runCatching { r.account.joinCode(h.id) }.getOrNull() ?: r.account.newJoinCode(h.id) }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Family code") }, text = {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val c = code
            when {
                busy -> Text("Getting your code...")
                c == null -> ErrorMessage(error ?: "generic")
                else -> {
                    Text(c.code.chunked(3).joinToString(" "), style = AmountStyle.copy(fontSize = 38.sp, letterSpacing = 4.sp), textAlign = TextAlign.Center)
                    Text("Valid until ${expiryText(c.expiresAt)}. Anyone with this code joins ${h.name} as ${pretty(c.role).lowercase()}.",
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val msg = inviteMessage(h.name, c.code, expiryText(c.expiresAt))
                    PrimaryButton("Share on WhatsApp", false, { shareText(context, msg, whatsapp = true) })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RowButton("Share", { shareText(context, msg, whatsapp = false) }, Modifier.weight(1f))
                        RowButton("Copy", { copy(context, c.code); toast("Code copied") }, Modifier.weight(1f))
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } }, dismissButton = {
        if (code != null) TextButton(onClick = {
            busy = true
            r.write({ error = it; busy = false; if (it == null) toast("New code made. The old code no longer works.") }) { code = r.account.newJoinCode(h.id) }
        }) { Text("New code") }
        else if (!busy) TextButton(onClick = {
            busy = true; error = null
            r.write({ error = it; busy = false }) { code = r.account.newJoinCode(h.id) }
        }) { Text("Try again") }
    })
}

@Composable
private fun JoinDialog(dismiss: () -> Unit, join: (String, (String?) -> Unit) -> Unit) {
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Join with code") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Enter the 6-digit code your family sent you.", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(code, { v -> code = v.filter(Char::isDigit).take(6); error = null }, singleLine = true,
                textStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 8.sp, textAlign = TextAlign.Center),
                placeholder = { Text("000000", Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
            ErrorMessage(error)
        }
    }, confirmButton = {
        TextButton(enabled = code.length == 6 && !busy, onClick = { busy = true; join(code) { err -> busy = false; error = err } }) { Text(if (busy) "Joining..." else "Join") }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun ExpenseDialog(f: FamilyData, dismiss: () -> Unit, save: (String, BigDecimal, LocalDate, String) -> Unit) {
    val r = repos()
    var desc by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var split by remember { mutableStateOf("equal") }
    var error by remember { mutableStateOf<String?>(null) }
    val ccy = f.house.baseCurrency ?: "PKR"
    val people = f.members.size.coerceAtLeast(1)
    AlertDialog(onDismissRequest = dismiss, title = { Text("Shared expense") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(desc, { desc = it }, "What was it for")
            AmountField(amount, { amount = it }, ccy, minorUnits = r.ledger.minorUnits(ccy))
            DateField(date, { date = it })
            Chips(listOf("equal", "pooled"), split, { if (it == "equal") "Split equally" else "Pooled (no split)" }) { split = it }
            Text(if (split == "equal") "You paid; it is split equally between all $people members." else "Recorded for the household total only; nobody owes anybody for it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val (a, e) = parseAmount(amount, r.ledger.minorUnits(ccy))
        when { desc.isBlank() -> error = "required"; a == null -> error = e; else -> save(desc, a, date, split) }
    }) { Text("Add") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
