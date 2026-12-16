package com.promoney.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CalendarViewMonth
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.promoney.app.data.Load
import com.promoney.app.ui.components.AnimatedAmount
import com.promoney.app.ui.components.Avatar
import com.promoney.app.ui.components.EnterAnimated
import com.promoney.app.ui.components.GroupCard
import com.promoney.app.ui.components.NavRow
import com.promoney.app.ui.components.cardSurface
import com.promoney.app.ui.components.pressable
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.theme.LocalMotion
import com.promoney.app.ui.theme.PlanGradient
import com.promoney.app.ui.theme.Tint
import com.promoney.app.ui.theme.Tints
import com.promoney.app.ui.theme.tint
import com.promoney.core.money.MoneyFormat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.promoney.app.ui.components.ListRow
import com.promoney.app.ui.components.ScreenScaffold

private data class Entry(val title: String, val subtitle: String, val icon: ImageVector, val route: String, val tint: Tints.(Boolean) -> Tint)

@Composable
private fun Hub(title: String, header: @Composable () -> Unit, groups: List<Pair<String, List<Entry>>>, go: (String) -> Unit,
                footer: (@Composable () -> Unit)? = null) {
    val ent by repos().entitlements.state.collectAsState()
    ScreenScaffold(title) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            header()
            groups.forEach { (group, items) ->
                GroupCard(group) {
                    items.forEachIndexed { i, e ->
                        // Switched off in the admin panel: still listed, so people know it exists, but marked.
                        val open = ent.canOpen(e.route)
                        NavRow(e.title, if (open) e.subtitle else "Not available on your plan", if (open) e.icon else Icons.Filled.Lock,
                            tint(e.tint), divider = i < items.lastIndex) { go(e.route) }
                    }
                }
            }
            footer?.invoke()
        }
    }
}

/** Plan hero (blue → violet): emergency-fund balance, progress and target — real data, or a set-up prompt. */
@Composable
private fun PlanHero(go: (String) -> Unit) {
    val r = repos()
    val data = rememberLoad { r.planning.emergencyFund()?.let { (_, g) -> Triple(g, r.planning.goalBalance(g, r.planning.contributions(g.id)), g.targetAmount) } }
    val white = Color.White
    val soft = Color(0xFFE5DCFF)
    EnterAnimated {
        Column(Modifier.fillMaxWidth()
            .shadow(16.dp, RoundedCornerShape(24.dp), ambientColor = Color(0x556626D9), spotColor = Color(0x666626D9))
            .clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(PlanGradient))
            .pressable(label = "Open emergency fund") { go(R.EMERGENCY) }.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.HealthAndSafety, null, tint = soft, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Emergency Fund", color = soft, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(6.dp))
            when (val st = data.state) {
                is Load.Ready -> {
                    val v = st.value
                    if (v == null) {
                        Text("Build your safety net", color = white, style = MaterialTheme.typography.headlineSmall)
                        Text("Aim for 3–6 months of expenses. Tap to set it up.", color = soft, style = MaterialTheme.typography.bodyMedium)
                    } else {
                        val (g, saved, target) = v
                        AnimatedAmount(saved, g.currencyCode, style = AmountStyle.copy(fontSize = 32.sp, fontWeight = FontWeight.Black), fixedColor = white)
                        val pct = if (target.signum() > 0) saved.multiply(java.math.BigDecimal(100)).divide(target, 0, java.math.RoundingMode.DOWN).toInt() else 0
                        Spacer(Modifier.height(12.dp))
                        val f = (pct / 100f).coerceIn(0f, 1f)
                        val anim = if (LocalMotion.current) androidx.compose.animation.core.animateFloatAsState(f, androidx.compose.animation.core.tween(900), label = "ef").value else f
                        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(white.copy(alpha = 0.25f))) {
                            Box(Modifier.fillMaxWidth(anim).height(10.dp).clip(RoundedCornerShape(50)).background(white))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row {
                            Text("${MoneyFormat.format(saved, g.currencyCode)} saved · Target: ${MoneyFormat.format(target, g.currencyCode)}", color = soft,
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Text("$pct%", color = white, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                is Load.Error -> Text("Emergency fund needs a connection.", color = soft, style = MaterialTheme.typography.bodyMedium)
                else -> Text("…", color = white, style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}

@Composable
fun PlanHub(go: (String) -> Unit) = Hub("Plan", { PlanHero(go) }, listOf(
    "Spending" to listOf(
        Entry("Budgets", "Monthly, weekly, annual and custom", Icons.Filled.PieChart, R.BUDGETS) { blue(it) },
        Entry("Recurring", "Salary, rent, transfers on a schedule", Icons.Filled.Repeat, R.RECURRING) { violet(it) },
        Entry("Financial calendar", "Every due date in one view", Icons.Filled.CalendarMonth, R.CALENDAR) { amber(it) },
    ),
    "Bills" to listOf(
        Entry("Bills", "Utilities, rent, school fees, insurance", Icons.AutoMirrored.Filled.ReceiptLong, R.BILLS) { blue(it) },
        Entry("Subscriptions", "Streaming, software, memberships", Icons.Filled.Subscriptions, R.SUBS) { pink(it) },
    ),
    "Saving" to listOf(
        Entry("Savings Goals", "Targets, contributions, progress", Icons.Filled.Savings, R.SAVINGS) { green(it) },
        Entry("Emergency Fund", "Months of expenses covered", Icons.Filled.HealthAndSafety, R.EMERGENCY) { violet(it) },
    ),
    "Owing" to listOf(
        Entry("Debts & Loans", "Borrowed and lent, schedules", Icons.Filled.Payments, R.DEBTS) { red(it) },
        Entry("Payoff Planner", "Snowball vs Avalanche (estimate)", Icons.Filled.TrendingDown, R.PAYOFF) { amber(it) },
        Entry("Credit Cards", "Limits, statements, utilisation", Icons.Filled.CreditCard, R.CARDS) { blue(it) },
        Entry("EMI Plans", "Card installment plans", Icons.Filled.CalendarViewMonth, R.EMIS) { violet(it) },
        Entry("Committees", "BC / committee installments and your turn", Icons.Filled.Groups, R.COMMITTEES) { green(it) },
    ),
), go)

/** Profile card: initials avatar, name and email (tap for Profile). */
@Composable
private fun ProfileCard(go: (String) -> Unit) {
    val r = repos()
    val profile = rememberLoad { r.account.profile() }
    val cachedName by r.account.profileName.collectAsState(initial = null)
    // Never show a placeholder instead of the name: use the last known name while loading or offline.
    val name = (profile.state as? Load.Ready)?.value?.displayName?.takeIf { it.isNotBlank() } ?: cachedName
    EnterAnimated {
        Row(Modifier.fillMaxWidth().cardSurface().pressable(label = "Open profile") { go(R.PROFILE) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(name, 56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                Text(r.account.email ?: "Tap to edit your name and country", style = MaterialTheme.typography.bodySmall, color = LocalFinanceColors.current.muted)
                val p = (profile.state as? Load.Ready)?.value
                val ent by r.entitlements.state.collectAsState()
                ent.plan?.let { plan ->
                    val until = plan.expiresAt?.let { runCatching {
                        java.time.OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))
                    }.getOrNull() }
                    Text(plan.name + " plan" + (if (plan.status == "trial") " (trial)" else "") + (until?.let { " · until $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                }
                if (p != null && p.emailVerifiedAt == null)
                    Text("Not verified", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = LocalFinanceColors.current.warning)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = LocalFinanceColors.current.muted)
        }
    }
}

@Composable
fun MoreHub(go: (String) -> Unit) = Hub("More", { ProfileCard(go) }, listOf(
    "Money" to listOf(
        Entry("Accounts", "Bank, cash and wallet balances", Icons.Filled.AccountBalance, R.ACCOUNTS) { blue(it) },
        Entry("Transactions", "Every transaction, search and filters", Icons.AutoMirrored.Filled.List, R.TXNS) { violet(it) },
        Entry("Categories", "Income and expense categories", Icons.Filled.Category, R.CATEGORIES) { amber(it) },
        Entry("Reports", "Income, expenses, cash flow, net worth", Icons.AutoMirrored.Filled.ShowChart, R.REPORTS) { green(it) },
        Entry("Export Data", "PDF, Excel (XLSX) and CSV", Icons.Filled.Download, R.EXPORT) { blue(it) },
        Entry("Smart Insights", "Health score, trends, warnings", Icons.Filled.AutoAwesome, R.INSIGHTS) { pink(it) },
    ),
    "Together" to listOf(
        Entry("Family Sharing", "Household, members, shared expenses", Icons.Filled.FamilyRestroom, R.FAMILY) { violet(it) },
    ),
    "App" to listOf(
        Entry("Notifications", "Reminders and alerts", Icons.Filled.Notifications, R.NOTIFICATIONS) { red(it) },
        Entry("Settings", "Theme, currency, notifications, tags", Icons.Filled.Settings, R.SETTINGS) { blue(it) },
        Entry("Security", "PIN, biometrics, devices", Icons.Filled.Lock, R.SECURITY) { violet(it) },
        Entry("Data & Privacy", "Export your data, delete account", Icons.Filled.Description, R.PRIVACY) { amber(it) },
        Entry("About", "Version, privacy policy, terms", Icons.Filled.Info, R.ABOUT) { blue(it) },
    ),
), go, footer = {
    com.promoney.app.ui.components.AuraXpertsSignature(Modifier.fillMaxWidth().padding(top = 8.dp))
})
