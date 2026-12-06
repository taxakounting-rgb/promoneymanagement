package com.promoney.app.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard

/** One titled section of a legal document. */
internal data class LegalSection(val title: String, val body: List<String>)

internal const val LEGAL_EFFECTIVE = "6 December 2026"

internal val PRIVACY_POLICY = listOf(
    LegalSection("Who we are", listOf(
        "ProMoney Management (\"ProMoney\", \"we\") is a personal finance tracker. It is not a bank, lender, payment service or investment adviser, and it never moves money.",
    )),
    LegalSection("What we collect", listOf(
        "Account details: your full name, email address and a password (stored only as a secure hash by our authentication provider). We do not ask for a phone number.",
        "Finance records you enter: accounts, transactions, categories, tags, budgets, bills, subscriptions, cards, loans, savings goals and notes.",
        "Receipt photos you choose to scan. Text is read on your phone; the photo is uploaded only if you attach it to a transaction.",
        "Device information: phone model, Android version and app version, used to list your signed-in devices and keep your account secure.",
        "Your settings, such as theme, currency and notification choices.",
    )),
    LegalSection("What we never collect", listOf(
        "Card numbers, CVV codes, card or banking PINs, online-banking passwords or SMS codes. ProMoney does not connect to your bank and never needs them.",
    )),
    LegalSection("How we use your data", listOf(
        "To store and sync your records across your devices, calculate balances, budgets and reports, and send the reminders you have switched on.",
        "To protect your account, for example by recording sign-ins and new devices.",
        "We do not sell your data and we do not use it for advertising.",
    )),
    LegalSection("Where it is stored", listOf(
        "Your data is stored with our cloud infrastructure provider, which hosts the database, sign-in and file storage, and is encrypted in transit (TLS) and at rest.",
        "On your phone, a local copy is kept so the app works offline. It is removed when you sign out.",
    )),
    LegalSection("Family sharing", listOf(
        "If you join a household, only the shared items you create there (shared expenses and budgets) are visible to its members. Your personal accounts and transactions stay private.",
    )),
    LegalSection("How long we keep it", listOf(
        "Your records are kept for as long as you have an account.",
        "Notifications are kept for 30 days and security logs for up to 2 years.",
        "If you schedule deletion, your account is erased after 30 days. If you choose Delete immediately, it is erased at once.",
    )),
    LegalSection("Your rights and choices", listOf(
        "Edit your profile at any time from More › Profile.",
        "Export your data from More › Data & privacy, or export statements from Reports.",
        "Delete your account from More › Data & privacy, either after 30 days or immediately.",
        "Turn individual notifications on or off in More › Settings, or block them in your phone's settings.",
    )),
    LegalSection("Permissions", listOf(
        "Notifications: to remind you about bills, budgets and payments. Camera: to scan receipts. Both are optional and can be changed in your phone's settings.",
    )),
    LegalSection("Children", listOf(
        "ProMoney is intended for people aged 13 and over.",
    )),
    LegalSection("Changes", listOf(
        "If this policy changes, we will update the date below and show the new version in the app.",
    )),
)

internal val TERMS = listOf(
    LegalSection("Agreement", listOf(
        "By creating an account or using ProMoney you agree to these Terms and to the Privacy Policy. If you do not agree, please do not use the app.",
    )),
    LegalSection("What ProMoney is", listOf(
        "ProMoney is a tool for recording and understanding your own finances. It is not a bank, lender, payment, tax or investment service, and nothing in the app is financial advice.",
        "Insights marked Estimate are projections, not account balances.",
    )),
    LegalSection("Your account", listOf(
        "Keep your password and app PIN private. You are responsible for activity on your account.",
        "Use a real email address so you can verify it and recover your account.",
    )),
    LegalSection("Your data", listOf(
        "Everything you enter belongs to you. You give us permission to store and process it only to run the service for you.",
        "Balances and reports are calculated from what you enter. Please check them against your bank and card statements.",
    )),
    LegalSection("Acceptable use", listOf(
        "Do not misuse the service, try to access other people's data, upload unlawful content or interfere with the app or its servers.",
    )),
    LegalSection("Family sharing", listOf(
        "Only invite people you trust. Members can see the shared items in a household, and admins can remove members.",
    )),
    LegalSection("Availability", listOf(
        "We work to keep ProMoney available and your data safe, but the service is provided as is, without guarantees that it will always be available or error-free. Export your data regularly if you need a separate copy.",
    )),
    LegalSection("Liability", listOf(
        "To the extent the law allows, we are not responsible for financial decisions you make, or for losses resulting from wrong data entry, missed reminders or service interruptions.",
    )),
    LegalSection("Ending your account", listOf(
        "You can delete your account at any time from More › Data & privacy. We may suspend accounts that break these Terms.",
    )),
    LegalSection("Changes", listOf(
        "We may update these Terms. The date below shows the latest version; continuing to use the app means you accept it.",
    )),
)

@Composable
fun PrivacyPolicyScreen(back: () -> Unit) = LegalScreen("Privacy Policy", PRIVACY_POLICY, back)

@Composable
fun TermsScreen(back: () -> Unit) = LegalScreen("Terms & Conditions", TERMS, back)

@Composable
private fun LegalScreen(title: String, sections: List<LegalSection>, back: () -> Unit) {
    ScreenScaffold(title, onBack = back) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(sections, key = { it.title }) { s ->
                SectionCard(s.title) {
                    s.body.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            item { Text("Effective $LEGAL_EFFECTIVE", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
