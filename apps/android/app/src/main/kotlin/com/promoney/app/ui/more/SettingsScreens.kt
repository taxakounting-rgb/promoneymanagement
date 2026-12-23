package com.promoney.app.ui.more

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.promoney.app.BuildConfig
import com.promoney.app.data.Prefs
import com.promoney.app.data.sync.SyncEngine
import com.promoney.app.notifications.Notifier
import com.promoney.app.ui.components.Chips
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.KeyValue
import com.promoney.app.ui.components.ListBody
import com.promoney.app.ui.components.ListRow
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.SwitchRow
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.pretty
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun ago(ms: Long) = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

@Composable
fun NotificationsScreen(back: () -> Unit, open: (String) -> Unit) {
    val r = repos()
    val local by r.notifications.observeAll().collectAsState(initial = emptyList())
    val server = rememberLoad { runCatching { r.account.notifications() }.getOrDefault(emptyList()) }
    val scope = rememberCoroutineScope()
    ScreenScaffold("Notifications", onBack = back, actions = {
        TextButton(onClick = { scope.launch { r.notifications.markAllRead(System.currentTimeMillis()) } }) { Text("Mark all read") }
    }) { pad ->
        LoadContent(server.state, server.refresh, pad, server.refreshing) { remote ->
            ListBody {
                if (local.isEmpty() && remote.isEmpty()) item { EmptyState("No notifications", "Reminders for bills, budgets and payments will show up here. You can change them in Settings › Notifications.") }
                items(local, key = { it.key }) { n ->
                    ListRow((if (n.readAt == null) "● " else "") + n.title, "${n.body} · ${ago(n.createdAt)}", {
                        scope.launch { r.notifications.markRead(n.key, System.currentTimeMillis()) }
                        n.deepLink?.let(open)
                    })
                }
                items(remote, key = { it.id }) { n ->
                    ListRow((if (n.readAt == null) "● " else "") + n.title, listOfNotNull(n.body, n.createdAt?.take(16)?.replace('T', ' ')).joinToString(" · "), {
                        r.write { r.account.markRead(n) }; n.deepLink?.let(open)
                    })
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(back: () -> Unit, go: (String) -> Unit) {
    val r = repos()
    val context = LocalContext.current
    val toast = LocalToaster.current
    val toggles by r.prefs.notificationToggles.collectAsState(initial = emptyMap())
    val theme by r.prefs.themeFlow.collectAsState(initial = "dark")
    val animations by r.prefs.animationsFlow.collectAsState(initial = true)
    val lakh by r.prefs.lakhGrouping.collectAsState(initial = false)
    val quiet by r.prefs.quietHours.collectAsState(initial = 22 to 8)
    val settings = rememberLoad { r.account.settings() to runCatching { r.ledger.currencies().map { it.code } }.getOrDefault(listOf("PKR", "USD")) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    ScreenScaffold("Settings", onBack = back) { pad ->
        LoadContent(settings.state, settings.refresh, pad, settings.refreshing) { (s, codes) ->
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionCard("Appearance") {
                    Text("Theme: Midnight", style = MaterialTheme.typography.labelLarge)
                    val modes = listOf("dark", "light", "system")
                    com.promoney.app.ui.components.SegmentedControl(listOf("Dark", "Light", "System"), modes.indexOf(theme).coerceAtLeast(0)) { i ->
                        val v = modes[i]; r.write { r.prefs.setTheme(v); s?.let { r.account.setTheme(it, v) } }
                    }
                    com.promoney.app.ui.components.ThemePreview()
                    SwitchRow("Animations", animations, "Smooth transitions and effects. Also off when your phone's “Remove animations” is on.") { v -> r.write { r.prefs.setAnimations(v) } }
                    SwitchRow("Lakh / crore grouping", lakh, "12,50,000 instead of 1,250,000") { v -> r.write { r.prefs.setLakh(v) } }
                    TextButton(onClick = { go(com.promoney.app.ui.shell.R.DASHBOARD_LAYOUT) }) { Text("Customize dashboard →") }
                    TextButton(onClick = { go(com.promoney.app.ui.shell.R.TAGS) }) { Text("Manage tags →") }
                }
                SectionCard("Currency") {
                    Picker("Show totals in", codes, s?.reportingCurrency, { it }, { c -> r.write({ toast(if (it == null) "Saved" else "Failed: $it"); settings.refresh() }) { s?.let { st -> r.account.setReportingCurrency(st, c) } } })
                    Text("Foreign-currency amounts convert at the rate on each transaction's date.", style = MaterialTheme.typography.bodySmall)
                }
                SectionCard("Notifications") {
                    Prefs.NotificationType.entries.forEach { t ->
                        SwitchRow(t.label, toggles[t] == true) { on ->
                            if (on && Build.VERSION.SDK_INT >= 33 && !Notifier.canPost(context)) permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            r.write { r.prefs.setNotification(t, on) }
                        }
                    }
                    Text("Quiet hours: no reminders between ${quiet.first}:00 and ${quiet.second}:00", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Picker("From", (0..23).toList(), quiet.first, { "$it:00" }, { v -> r.write { r.prefs.setQuietHours(v, quiet.second) } }, Modifier.weight(1f))
                        Picker("To", (0..23).toList(), quiet.second, { "$it:00" }, { v -> r.write { r.prefs.setQuietHours(quiet.first, v) } }, Modifier.weight(1f))
                    }
                    TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("System notification settings") }
                }
            }
        }
    }
}

@Composable
fun SecurityScreen(back: () -> Unit, signedOut: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val lock by r.prefs.appLockEnabled.collectAsState(initial = false)
    val bio by r.prefs.biometricEnabled.collectAsState(initial = false)
    val data = rememberLoad { com.promoney.app.data.both({ runCatching { r.account.devices() }.getOrDefault(emptyList()) }, { runCatching { r.account.sessions() }.getOrDefault(emptyList()) }) }
    var setPin by remember { mutableStateOf(false) }
    val ent by r.entitlements.state.collectAsState()
    var confirmSignOut by remember { mutableStateOf(false) }
    var gone by remember { mutableStateOf(setOf<String>()) }   // revoked here: off the list at once, before the reload
    ScreenScaffold("Security", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (allDevices, allSessions) ->
            val devices = allDevices.filter { it.revokedAt == null && it.id !in gone }
            val sessions = allSessions.filter { it.revokedAt == null }
            ListBody {
                item {
                    SectionCard("App lock") {
                        // A lock that is already on keeps working; only turning it on needs the plan to include it.
                        val lockAllowed = ent.enabled("app_lock") || (lock && r.pins.hasPin)
                        if (!lockAllowed) Text(com.promoney.app.data.FeatureGate.lockedMessage("app_lock"), style = MaterialTheme.typography.bodySmall)
                        SwitchRow("Require PIN to open ProMoney", lock && r.pins.hasPin) { on ->
                            if (on && !lockAllowed) toast(com.promoney.app.data.FeatureGate.lockedMessage("app_lock"))
                            else if (on && !r.pins.hasPin) setPin = true else r.write { r.prefs.setAppLock(on) }
                        }
                        SwitchRow("Unlock with fingerprint / face", bio, "Uses your phone's biometrics; the PIN is the fallback") { on -> r.write { r.prefs.setBiometric(on) } }
                        TextButton(onClick = { setPin = true }) { Text(if (r.pins.hasPin) "Change PIN" + (r.pins.pinLength?.let { " ($it digits)" } ?: "") else "Set PIN") }
                        if (r.pins.hasPin) TextButton(onClick = { r.pins.clearPin(); r.write { r.prefs.setAppLock(false) }; toast("PIN removed") }) { Text("Remove PIN") }
                        Text("After 5 wrong PINs the app waits 30 seconds (longer each time). After 10, this device is signed out and its data removed; sign in with your password.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                item { Text("Devices", style = MaterialTheme.typography.titleMedium) }
                if (devices.isEmpty()) item { Text("This device registers on first sync.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(devices, key = { it.id }) { d ->
                    ListRow(d.deviceName ?: pretty(d.platform), listOfNotNull(d.model, d.appVersion?.let { "v$it" }, d.lastSeenAt?.take(10)?.let { "seen $it" }).joinToString(" · "),
                        trailing = { TextButton(onClick = {
                            gone = gone + d.id
                            r.write({ err -> if (err == null) toast("Device removed") else { gone = gone - d.id; toast("Failed: $err") }; data.refresh() }) { r.account.revokeDevice(d) }
                        }) { Text("Revoke") } })
                }
                item { Text("Sessions", style = MaterialTheme.typography.titleMedium) }
                items(sessions, key = { it.id }) { s -> ListRow(s.userAgent ?: "Session", s.lastActiveAt?.take(16)?.replace('T', ' ')) }
                item { OutlinedButton(onClick = { confirmSignOut = true }) { Text("Sign out", color = MaterialTheme.colorScheme.error) } }
            }
        }
    }
    if (setPin) com.promoney.app.ui.lock.PinSetupScreen(changing = r.pins.hasPin, dismiss = { setPin = false }) { pin ->
        setPin = false; r.pins.setPin(pin); r.write { r.prefs.setAppLock(true) }; toast("${pin.length}-digit PIN set. App lock is on")
    }
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false }, title = { Text("Sign out?") },
        text = { Text("Changes not yet synced on this device will be lost.") },
        confirmButton = { TextButton(onClick = { confirmSignOut = false; r.write({ signedOut() }) { r.auth.signOut(); r.prefs.clear() } }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } })
}

@Composable
fun PrivacyScreen(back: () -> Unit, signedOut: () -> Unit = {}, cleared: () -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad { com.promoney.app.data.both({ r.account.profile() }, { runCatching { r.account.exports() }.getOrDefault(emptyList()) }) }
    var confirm by remember { mutableStateOf(false) }
    var confirmNow by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    ScreenScaffold("Data & privacy", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (p, exports) ->
            ListBody {
                item {
                    SectionCard("Export all your data") {
                        Text("We prepare a ZIP of everything you've stored, ready within 24 hours. You'll find the download here.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { r.write({ toast(if (it == null) "Export requested" else "Failed: $it"); data.refresh() }) { r.account.requestExport("zip") } }) { Text("Request ZIP export") }
                        }
                        exports.forEach { e -> KeyValue("${e.createdAt?.take(10) ?: ""} · ${e.format.uppercase()}", pretty(e.status)) }
                    }
                }
                item {
                    SectionCard("Clear all data") {
                        Text("Start fresh with the same account. Your accounts, transactions, budgets, cards, debts, goals, bills, subscriptions, committees and receipt photos are erased on every phone. Your sign-in, profile, settings and family groups stay.")
                        OutlinedButton(onClick = { typed = ""; confirmClear = true }, enabled = !clearing) {
                            Text(if (clearing) "Clearing..." else "Clear all data", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                item {
                    SectionCard("Delete account") {
                        if (p?.deletionScheduledFor != null) {
                            Text("Your account will be permanently deleted on ${p.deletionScheduledFor.take(10)}. You can still cancel.")
                            OutlinedButton(onClick = { r.write({ toast(if (it == null) "Deletion cancelled" else "Failed: $it"); data.refresh() }) { r.account.cancelDeletion() } }) { Text("Cancel deletion") }
                        } else {
                            Text("Your data is kept for a 30-day recovery window, then permanently erased.")
                            OutlinedButton(onClick = { confirm = true }) { Text("Delete in 30 days", color = MaterialTheme.colorScheme.error) }
                        }
                        Text("Or erase your account and all of its data right now. This cannot be undone.", style = MaterialTheme.typography.bodySmall)
                        androidx.compose.material3.Button(onClick = { typed = ""; confirmNow = true }, enabled = !deleting,
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                            Text(if (deleting) "Deleting..." else "Delete immediately")
                        }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete your account?") },
        text = { Text("You are signed out now and everything is permanently erased after 30 days. Until then you can sign in and cancel.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            r.write({ err -> if (err == null) { toast("Account will be deleted in 30 days. You are signed out; sign in before then to cancel."); signedOut() } else toast("Failed: $err") }) {
                r.account.requestDeletion()
                runCatching { r.auth.signOut() }; runCatching { r.prefs.clear() }; runCatching { r.pins.clearPin() }
            }
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep account") } })
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Clear all your data?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Every account, transaction, budget, card, debt, goal, bill, subscription and committee is erased, with receipt photos and exports. Categories go back to the defaults. This cannot be undone. Export your data first if you may need it.")
            Text("Afterwards you set up your first account again.", style = MaterialTheme.typography.bodySmall)
            TextInput(typed, { typed = it }, "Type CLEAR to confirm")
        } },
        confirmButton = { TextButton(enabled = typed.trim() == "CLEAR", onClick = {
            confirmClear = false; clearing = true
            r.write({ err -> clearing = false; if (err == null) { toast("All data cleared. Set up your first account."); cleared() } else toast("Failed: $err") }) {
                val (uid, at) = r.account.clearMyData()
                r.sync.afterClear(uid, at)
                runCatching { r.sync.syncOnce() }
            }
        }) { Text("Clear data", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
    if (confirmNow) AlertDialog(onDismissRequest = { confirmNow = false }, title = { Text("Delete everything now?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your account, accounts, transactions, budgets and all other data are erased immediately. There is no recovery window.")
            TextInput(typed, { typed = it }, "Type DELETE to confirm")
        } },
        confirmButton = { TextButton(enabled = typed.trim() == "DELETE", onClick = {
            confirmNow = false; deleting = true
            r.write({ err -> deleting = false; if (err == null) { toast("Account deleted"); signedOut() } else toast("Failed: $err") }) {
                r.account.deleteAccountNow()
                // The account is gone on the server: clearing this phone must not turn that into an error.
                runCatching { r.auth.signOut() }; runCatching { r.prefs.clear() }; runCatching { r.pins.clearPin() }
            }
        }) { Text("Delete now", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmNow = false }) { Text("Cancel") } })
}

@Composable
fun AboutScreen(back: () -> Unit, go: (String) -> Unit = {}) {
    val context = LocalContext.current
    ScreenScaffold("About", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            com.promoney.app.ui.components.LogoMark(72.dp, float = true, modifier = Modifier.align(Alignment.CenterHorizontally))
            SectionCard("ProMoney Management") {
                KeyValue("Version", BuildConfig.VERSION_NAME)
                Text("Personal finance tracker. Not a bank, lender, payment or investment service.", style = MaterialTheme.typography.bodySmall)
                Text("Amounts are exact (no floating point). Insights marked Estimate are projections, not account balances.", style = MaterialTheme.typography.bodySmall)
            }
            SectionCard("Legal") {
                ListRow("Privacy Policy", "What we collect and how it is used", { go(com.promoney.app.ui.shell.R.PRIVACY_POLICY) })
                ListRow("Terms & Conditions", "Rules for using ProMoney", { go(com.promoney.app.ui.shell.R.TERMS) })
            }
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("App permissions") }
            com.promoney.app.ui.components.AuraXpertsSignature(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
        }
    }
}

/**
 * Changes that could not be synced automatically (edited on two devices, or refused by the server).
 * Sync itself runs in the background; this screen is reached only from the Home banner when one needs a decision.
 */
@Composable
fun SyncScreen(back: () -> Unit) {
    val r = repos()
    val entries by r.outbox.observeAll().collectAsState(initial = emptyList())
    ScreenScaffold("Review changes", onBack = back) { pad ->
        androidx.compose.foundation.layout.Box(Modifier.padding(pad)) { ListBody {
            val attention = entries.filter { it.state == "PARKED" || it.state == "REJECTED" }
            if (attention.isEmpty()) item { Text("Everything is up to date. Nothing needs your attention.", style = MaterialTheme.typography.bodyMedium) }
            items(attention, key = { it.entryId }) { e ->
                SectionCard(e.label) {
                    Text(when {
                        e.errorCode?.startsWith("financial_field_conflict") == true -> "Changed on another device too (amount, date or account). Choose which version to keep."
                        e.errorCode == "deleted_on_server" -> "Deleted on another device."
                        else -> "This change could not be saved: " + com.promoney.app.ui.components.stringResourceSafe(e.errorCode ?: "generic")
                    })
                    val refused = e.state == "REJECTED"
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { r.write { r.sync.retry(e.entryId); r.sync.syncOnce() } }) { Text(if (refused) "Try again" else "Keep mine") }
                        OutlinedButton(onClick = { r.write { r.sync.discard(e.entryId) } }) { Text(if (refused) "Undo my change" else "Keep theirs") }
                    }
                }
            }
            item { HorizontalDivider() }
            item { Text("Changes are saved on this phone first and sent when you're online. Nothing is lost if the app closes mid-sync.", style = MaterialTheme.typography.bodySmall) }
        } }
    }
}

@Composable
fun CategoriesScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    var kind by remember { mutableStateOf("expense") }
    var add by remember { mutableStateOf<String?>(null) }   // parent id or "" for top level
    ScreenScaffold("Categories", onBack = back, onAdd = { add = "" }, addLabel = "Add category") { pad ->
        androidx.compose.foundation.layout.Box(Modifier.padding(pad)) { ListBody {
            item { Chips(listOf("expense", "income"), kind, ::pretty) { kind = it } }
            categories.filter { it.kind == kind && it.parentId == null }.sortedBy { it.name }.forEach { p ->
                item(key = p.id) {
                    SectionCard(p.name, trailing = { TextButton(onClick = { add = p.id }) { Text("Add sub") } }) {
                        categories.filter { it.parentId == p.id }.sortedBy { it.name }.forEach { c -> Text("• ${c.name}") }
                    }
                }
            }
        } }
    }
    add?.let { parent ->
        InputDialog(if (parent.isEmpty()) "New category" else "New subcategory", "Name", { add = null }) { name ->
            add = null
            r.write({ toast(if (it == null) "Category added" else "Failed: $it") }) { r.ledger.addCategory(name, kind, parent.ifEmpty { null }) }
        }
    }
}
