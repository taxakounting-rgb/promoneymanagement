package com.promoney.app.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.promoney.app.data.remote.ProfileDto
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.GroupCard
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.NavRow
import com.promoney.app.ui.components.Picker
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SegmentedControl
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.HeroGradient
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.theme.tint
import com.promoney.core.auth.SignupValidator
import java.util.Locale

private data class Country(val code: String, val name: String)

private val COUNTRIES: List<Country> by lazy {
    Locale.getISOCountries().map { Country(it, Locale("", it).getDisplayCountry(Locale.ENGLISH)) }.sortedBy { it.name }
}

/**
 * Profile: who you are (name, country, time zone), your main currency and look, and the account
 * actions people expect here — password, email verification, security, data export, sign out.
 */
@Composable
fun ProfileScreen(back: () -> Unit, go: (String) -> Unit = {}, signedOut: () -> Unit = {}) {
    val r = repos()
    val toast = LocalToaster.current
    val data = rememberLoad {
        val p = r.account.profile() ?: throw IllegalArgumentException("profile_not_found")
        Triple(p, runCatching { r.account.settings() }.getOrNull(), runCatching { r.ledger.currencies().map { it.code } }.getOrDefault(listOf("PKR", "USD")))
    }
    val theme by r.prefs.themeFlow.collectAsState(initial = "dark")
    var editDetails by remember { mutableStateOf(false) }
    var changePassword by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    ScreenScaffold("Profile", onBack = back) { pad ->
        LoadContent(data.state, data.refresh, pad, data.refreshing) { (p, settings, codes) ->
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                ProfileHeader(p, r.account.email)
                if (p.emailVerifiedAt == null) VerifyEmailCard(r.account.email) {
                    r.write({ toast(if (it == null) "Link sent. Open it on this phone to finish." else "Failed: $it") }) { r.auth.sendVerificationLink() }
                }

                GroupCard("Personal details") {
                    NavRow("Name", p.displayName?.takeIf { it.isNotBlank() } ?: "Add your name", Icons.Filled.Person, tint { blue(it) }) { editDetails = true }
                    NavRow("Country", COUNTRIES.firstOrNull { it.code == p.countryCode }?.name ?: p.countryCode, Icons.Filled.Public, tint { green(it) }) { editDetails = true }
                    NavRow("Time zone", p.timezone.replace('_', ' '), Icons.Filled.Schedule, tint { amber(it) }, divider = false) { editDetails = true }
                }

                GroupCard("Preferences") {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.DarkMode, null, tint = LocalFinanceColors.current.muted, modifier = Modifier.size(18.dp))
                            Text("  Appearance", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        }
                        val modes = listOf("dark", "light", "system")
                        SegmentedControl(listOf("Dark", "Light", "System"), modes.indexOf(theme).coerceAtLeast(0)) { i ->
                            val v = modes[i]; r.write { r.prefs.setTheme(v); settings?.let { r.account.setTheme(it, v) } }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                            Icon(Icons.Filled.CurrencyExchange, null, tint = LocalFinanceColors.current.muted, modifier = Modifier.size(18.dp))
                            Text("  Show totals in", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Picker("Main currency", codes, settings?.reportingCurrency ?: p.defaultCurrency, { it }, { c ->
                            r.write({ toast(if (it == null) "Main currency set to $c" else "Failed: $it") }) { settings?.let { s -> r.account.setReportingCurrency(s, c) } }
                        })
                    }
                    NavRow("Notifications and reminders", "Bills, budgets, quiet hours", Icons.Filled.Notifications, tint { red(it) }) { go(R.SETTINGS) }
                    NavRow("Categories", "Add or rename your categories", Icons.Filled.Category, tint { amber(it) }) { go(R.CATEGORIES) }
                    NavRow("Tags", "Label transactions your way", Icons.Filled.Sell, tint { violet(it) }, divider = false) { go(R.TAGS) }
                }

                GroupCard("Sign-in and security") {
                    NavRow("Change password", "At least ${SignupValidator.PASSWORD_MIN} characters", Icons.Filled.Key, tint { violet(it) }) { changePassword = true }
                    NavRow("App lock and devices", "PIN, fingerprint, signed-in devices", Icons.Filled.Lock, tint { blue(it) }, divider = false) { go(R.SECURITY) }
                }

                GroupCard("Your data") {
                    NavRow("Export transactions", "PDF, Excel or CSV", Icons.Filled.Download, tint { blue(it) }) { go(R.EXPORT) }
                    NavRow("Data and privacy", "Full backup, delete account", Icons.Filled.Description, tint { amber(it) }) { go(R.PRIVACY) }
                    NavRow("Privacy Policy", null, Icons.Filled.Policy, tint { green(it) }) { go(R.PRIVACY_POLICY) }
                    NavRow("Terms & Conditions", null, Icons.Filled.Gavel, tint { violet(it) }, divider = false) { go(R.TERMS) }
                }

                GroupCard(null) {
                    NavRow("Sign out", r.account.email, Icons.AutoMirrored.Filled.Logout, tint { red(it) }, divider = false, trailing = {}) { confirmSignOut = true }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (editDetails) EditDetailsDialog(p, { editDetails = false }) { name, country, tz ->
                editDetails = false
                r.write({ toast(if (it == null) "Profile saved" else "Failed: $it") }) { r.account.updateProfile(p, name, country, tz) }
            }
        }
    }
    if (changePassword) ChangePasswordDialog({ changePassword = false }) { changePassword = false; toast("Password changed") }
    if (confirmSignOut) AlertDialog(onDismissRequest = { confirmSignOut = false }, title = { Text("Sign out?") },
        text = { Text("Changes not yet synced on this device will be lost.") },
        confirmButton = { TextButton(onClick = { confirmSignOut = false; r.write({ signedOut() }) { r.auth.signOut(); r.prefs.clear() } }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } })
}

@Composable
internal fun ProfileHeader(p: ProfileDto, email: String?) {
    val name = p.displayName?.takeIf { it.isNotBlank() }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(HeroGradient)).padding(vertical = 24.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Always a white disc with blue initials: readable on the blue header in both dark and light mode.
        androidx.compose.foundation.layout.Box(Modifier.size(84.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White),
            contentAlignment = Alignment.Center) {
            Text(com.promoney.app.ui.components.initials(name), color = Color(0xFF0144EF), fontWeight = FontWeight.ExtraBold,
                style = MaterialTheme.typography.headlineMedium)
        }
        Spacer(Modifier.height(4.dp))
        Text(name ?: "Your name", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Color.White, textAlign = TextAlign.Center)
        if (email != null) Text(email, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .8f))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = .14f))
            .padding(horizontal = 12.dp, vertical = 5.dp)) {
            if (p.emailVerifiedAt != null) Icon(Icons.Filled.Verified, null, tint = Color(0xFF6EE7B7), modifier = Modifier.size(14.dp))
            Text((if (p.emailVerifiedAt != null) "  Email verified" else "Email not verified") + " · ${p.defaultCurrency} · ${p.countryCode}",
                style = MaterialTheme.typography.labelSmall, color = Color.White)
        }
    }
}

@Composable
private fun EditDetailsDialog(p: ProfileDto, dismiss: () -> Unit, save: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf(p.displayName ?: "") }
    var country by remember { mutableStateOf(p.countryCode) }
    var tz by remember { mutableStateOf(p.timezone) }
    var error by remember { mutableStateOf<String?>(null) }
    val zones = remember { java.time.ZoneId.getAvailableZoneIds().filter { it.contains('/') && !it.startsWith("Etc") && !it.startsWith("SystemV") }.sorted() }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Personal details") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(name, { name = it }, "Full name", maxLength = SignupValidator.NAME_MAX)
            Picker("Country", COUNTRIES, COUNTRIES.firstOrNull { it.code == country }, { it.name }, { country = it.code })
            Picker("Time zone", zones, tz, { it.replace('_', ' ') }, { tz = it })
            ErrorMessage(error)
        }
    }, confirmButton = { TextButton(onClick = {
        val n = name.trim().replace(Regex("\\s+"), " ")
        if (n.isEmpty()) error = "invalid_name" else save(n, country, tz)
    }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

/** Checks the current password first (signs in again with it), then sets the new one. */
@Composable
private fun ChangePasswordDialog(dismiss: () -> Unit, done: () -> Unit) {
    val r = repos()
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text("Change password") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SecretField(current, { current = it; error = null }, "Current password")
            SecretField(next, { next = it; error = null }, "New password (at least ${SignupValidator.PASSWORD_MIN} characters)")
            SecretField(repeat, { repeat = it; error = null }, "Repeat new password")
            ErrorMessage(error)
        }
    }, confirmButton = {
        PrimaryButton("Save", busy, {
            val email = r.account.email
            when {
                current.isEmpty() -> error = "required"
                next.codePointCount(0, next.length) < SignupValidator.PASSWORD_MIN -> error = "weak_password"
                next != repeat -> error = "The new passwords do not match."
                next == current -> error = "Choose a password different from the current one."
                email == null -> error = "not_authenticated"
                else -> { busy = true; r.write({ busy = false; if (it == null) done() else error = it }) { r.auth.signIn(email, current); r.auth.updatePassword(next) } }
            }
        }, Modifier)
    }, dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") } })
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = { IconButton(onClick = { visible = !visible }) {
            Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (visible) "Hide password" else "Show password")
        } })
}

/** Shown at the top of Profile only while the email is unverified; it disappears once the link is opened. */
@Composable
private fun VerifyEmailCard(email: String?, send: () -> Unit) {
    val warn = LocalFinanceColors.current.warning
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .background(warn.copy(alpha = 0.12f))
            .border(1.dp, warn.copy(alpha = 0.35f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.MarkEmailRead, null, tint = warn, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Verify your email", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text("We'll send a link to ${email ?: "your email"}. Open it on this phone to confirm.",
                style = MaterialTheme.typography.bodySmall, color = LocalFinanceColors.current.muted)
        }
        Spacer(Modifier.width(8.dp))
        androidx.compose.material3.FilledTonalButton(onClick = send) { Text("Verify") }
    }
}
