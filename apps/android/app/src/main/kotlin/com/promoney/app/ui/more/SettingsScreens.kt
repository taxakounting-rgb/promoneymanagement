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
                if (local.isEmpty() && remote.isEmpty()) item { EmptyState("No notifications", "Turn on reminders in Settings › Notifications. Everything is off by default.") }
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
    val palette by r.prefs.paletteFlow.collectAsState(initial = com.promoney.core.theme.Palettes.DEFAULT)
    val animations by r.prefs.animationsFlow.collectAsState(initial = true)
    val isDark = com.promoney.app.ui.theme.LocalFinanceColors.current.isDark
    val lakh by r.prefs.lakhGrouping.collectAsState(initial = false)
    val quiet by r.prefs.quietHours.collectAsState(initial = 22 to 8)
    val settings = rememberLoad { r.account.settings() to runCatching { r.ledger.currencies().map { it.code } }.getOrDefault(listOf("PKR", "USD")) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    ScreenScaffold("Settings", onBack = back) { pad ->
        LoadContent(settings.state, settings.refresh, pad, settings.refreshing) { (s, codes) ->
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionCard("Appearance") {
                    Text("Colour theme", style = MaterialTheme.typography.labelLarge)
                    com.promoney.app.ui.components.PalettePicker(palette, isDark) { v -> r.write { r.prefs.setPalette(v) } }
                    Text("Mode", style = MaterialTheme.typography.labelLarge)
                    Chips(listOf("dark", "light", "system"), theme, ::pretty) { v -> r.write { r.prefs.setTheme(v); s?.let { r.account.setTheme(it, v) } } }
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
                SectionCard("Notifications (all off by default)") {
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
                SectionCard("Data") {
                    ListRow("Sync", "Status, pending changes, sync now", { go(com.promoney.app.ui.shell.R.SYNC) })
                    ListRow("Categories", "Add your own categories and subcategories", { go(com.promoney.app.ui.shell.R.CATEGORIES) })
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
    val data = rememberLoad { runCatching { r.account.devices() }.getOrDefault(emptyList()) to runCatching { r.account.sessions() }.getOrDefault(emptyList()) }
    var setPin by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val pending by r.sync.lastSyncedAt.collectAsState(initial = null)
    ScreenScaffold("Security", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (devices, sessions) ->
            ListBody {
                item {
                    SectionCard("App lock") {
                        SwitchRow("Require PIN to open ProMoney", lock && r.pins.hasPin) { on ->
                            if (on && !r.pins.hasPin) setPin = true else r.write { r.prefs.setAppLock(on) }
                        }
                        SwitchRow("Unlock with fingerprint / face", bio, "Uses your phone's biometrics; the PIN is the fallback") { on -> r.write { r.prefs.setBiometric(on) } }
                        TextButton(onClick = { setPin = true }) { Text(if (r.pins.hasPin) "Change PIN" else "Set PIN") }
                        if (r.pins.hasPin) TextButton(onClick = { r.pins.clearPin(); r.write { r.prefs.setAppLock(false) }; toast("PIN removed") }) { Text("Remove PIN") }
                        Text("After 5 wrong PINs the app waits 30 seconds (longer each time). After 10, this device is signed out and its data removed; sign in with your password.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                item { Text("Devices", style = MaterialTheme.typography.titleMedium) }
                if (devices.isEmpty()) item { Text("This device registers on first sync.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(devices, key = { it.id }) { d ->
                    ListRow(d.deviceName ?: pretty(d.platform), listOfNotNull(d.model, d.appVersion?.let { "v$it" }, d.lastSeenAt?.take(10)?.let { "seen $it" }, "revoked".takeIf { d.revokedAt != null }).joinToString(" · "),
                        trailing = { if (d.revokedAt == null) TextButton(onClick = { r.write({ toast("Device revoked"); data.refresh() }) { r.account.revokeDevice(d) } }) { Text("Revoke") } })
                }
                item { Text("Sessions", style = MaterialTheme.typography.titleMedium) }
                items(sessions, key = { it.id }) { s -> ListRow(s.userAgent ?: "Session", listOfNotNull(s.lastActiveAt?.take(16)?.replace('T', ' '), "revoked".takeIf { s.revokedAt != null }).joinToString(" · ")) }
                item { OutlinedButton(onClick = { confirmSignOut = true }) { Text("Sign out", color = MaterialTheme.colorScheme.error) } }
                item { Text("Last synced: ${pending ?: "never"}", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
    if (setPin) PinSetupDialog({ setPin = false }) { pin -> setPin = false; r.pins.setPin(pin); r.write { r.prefs.setAppLock(true) }; toast("PIN set — app lock on") }
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false }, title = { Text("Sign out?") },
        text = { Text("Changes not yet synced on this device will be lost.") },
        confirmButton = { TextButton(onClick = { confirmSignOut = false; r.write({ signedOut() }) { r.auth.signOut(); r.prefs.clear() } }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } })
}

@Composable
fun PinSetupDialog(dismiss: () -> Unit, save: (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Set app PIN") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(a, { a = it.filter(Char::isDigit).take(6) }, "New PIN (4–6 digits)", keyboard = KeyboardType.NumberPassword)
            TextInput(b, { b = it.filter(Char::isDigit).take(6) }, "Repeat PIN", keyboard = KeyboardType.NumberPassword)
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        when { a.length !in 4..6 -> error = "invalid_pin"; a != b -> error = "wrong_pin"; else -> save(a) }
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun ProfileScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad { r.account.profile() ?: throw IllegalArgumentException("profile_not_found") }
    ScreenScaffold("Profile", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { p ->
            var name by remember(p) { mutableStateOf(p.displayName ?: "") }
            var country by remember(p) { mutableStateOf(p.countryCode) }
            var tz by remember(p) { mutableStateOf(p.timezone) }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextInput(name, { name = it }, "Full name", maxLength = 100)
                TextInput(country, { country = it.uppercase().take(2) }, "Country (2-letter code)")
                Picker("Time zone", java.time.ZoneId.getAvailableZoneIds().sorted(), tz, { it }, { tz = it })
                KeyValue("Main currency", p.defaultCurrency)
                KeyValue("Email verified", if (p.emailVerifiedAt != null) "Yes" else "No (optional)")
                PrimaryButton("Save", false, { r.write({ toast(if (it == null) "Profile saved" else "Failed: $it"); data.refresh() }) { r.account.updateProfile(p, name.trim(), country, tz) } })
            }
        }
    }
}

@Composable
fun PrivacyScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad { r.account.profile() to runCatching { r.account.exports() }.getOrDefault(emptyList()) }
    var confirm by remember { mutableStateOf(false) }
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
                    SectionCard("Delete account") {
                        if (p?.deletionScheduledFor != null) {
                            Text("Your account will be permanently deleted on ${p.deletionScheduledFor.take(10)}. You can still cancel.")
                            OutlinedButton(onClick = { r.write({ toast(if (it == null) "Deletion cancelled" else "Failed: $it"); data.refresh() }) { r.account.cancelDeletion() } }) { Text("Cancel deletion") }
                        } else {
                            Text("Your data is kept for a 30-day recovery window, then permanently erased.")
                            OutlinedButton(onClick = { confirm = true }) { Text("Delete my account", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete your account?") },
        text = { Text("Everything is permanently erased after 30 days. Until then you can sign in and cancel.") },
        confirmButton = { TextButton(onClick = { confirm = false; r.write({ toast(if (it == null) "Deletion scheduled" else "Failed: $it"); data.refresh() }) { r.account.requestDeletion() } }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep account") } })
}

@Composable
fun AboutScreen(back: () -> Unit) {
    val context = LocalContext.current
    ScreenScaffold("About", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            com.promoney.app.ui.components.LogoMark(72.dp, float = true, modifier = Modifier.align(Alignment.CenterHorizontally))
            SectionCard("ProMoney Management") {
                KeyValue("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                KeyValue("Server", Uri.parse(BuildConfig.SUPABASE_URL).host ?: "—")
                Text("Personal finance tracker. Not a bank, lender, payment or investment service.", style = MaterialTheme.typography.bodySmall)
                Text("Amounts are exact (no floating point). Insights marked Estimate are projections, not account balances.", style = MaterialTheme.typography.bodySmall)
            }
            SectionCard("Open-source libraries") {
                Text("Jetpack Compose, Material 3, Room, WorkManager, Hilt, supabase-kt, Ktor, kotlinx.serialization, Google ML Kit Text Recognition (Apache 2.0). Fonts: Inter and JetBrains Mono (SIL Open Font License 1.1).", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("App permissions") }
        }
    }
}

@Composable
fun SyncScreen(back: () -> Unit) {
    val r = repos()
    val toast = LocalToaster.current
    val status by r.sync.status.collectAsState()
    val last by r.sync.lastSyncedAt.collectAsState(initial = null)
    val entries by r.outbox.observeAll().collectAsState(initial = emptyList())
    ScreenScaffold("Sync", onBack = back) { pad ->
        androidx.compose.foundation.layout.Box(Modifier.padding(pad)) { ListBody {
            item {
                SectionCard("Status") {
                    KeyValue("State", when (val s = status) {
                        SyncEngine.Status.Idle -> "Synced ✓"; SyncEngine.Status.Syncing -> "Syncing…"
                        is SyncEngine.Status.Offline -> "Offline — ${s.pending} pending"; is SyncEngine.Status.Error -> "Error ✗ (${s.code})"
                        SyncEngine.Status.AuthRequired -> "Sign in again"
                    })
                    KeyValue("Last synced", last?.take(19)?.replace('T', ' ') ?: "never")
                    KeyValue("Pending changes", "${entries.count { it.state == "PENDING" || it.state == "IN_FLIGHT" }}")
                    PrimaryButton("Sync now", status == SyncEngine.Status.Syncing, { r.write({ toast(if (it == null) "Sync finished" else "Sync failed: $it") }) { r.sync.syncOnce() } })
                }
            }
            val attention = entries.filter { it.state == "PARKED" || it.state == "REJECTED" }
            if (attention.isNotEmpty()) item { Text("Needs your attention", style = MaterialTheme.typography.titleMedium) }
            items(attention, key = { it.entryId }) { e ->
                SectionCard(e.label) {
                    Text(when {
                        e.errorCode?.startsWith("financial_field_conflict") == true -> "Changed on another device too (amount, date or account). Choose which version to keep."
                        e.errorCode == "deleted_on_server" -> "Deleted on another device."
                        else -> "The server refused this change (${e.errorCode})."
                    })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { r.write { r.sync.retry(e.entryId); r.sync.syncOnce() } }) { Text("Keep mine") }
                        OutlinedButton(onClick = { r.write { r.sync.discard(e.entryId) } }) { Text("Keep theirs") }
                    }
                }
            }
            val queued = entries.filter { it.state == "PENDING" || it.state == "IN_FLIGHT" }
            if (queued.isNotEmpty()) item { Text("Waiting to sync", style = MaterialTheme.typography.titleMedium) }
            items(queued, key = { it.entryId }) { e -> ListRow(e.label, "${pretty(e.state.lowercase())} · tries ${e.attempts} · ${ago(e.createdAt)}") }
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
