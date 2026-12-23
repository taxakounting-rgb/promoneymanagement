package com.promoney.app.ui.home

import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.sp
import com.promoney.app.ui.components.pressable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.layout.fillMaxSize
import com.promoney.app.ui.theme.LocalMotion
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.promoney.app.data.Load
import com.promoney.app.data.repo.AccountUi
import com.promoney.app.data.sync.SyncEngine
import com.promoney.app.ui.components.EmptyState
import com.promoney.app.ui.components.KeyMoney
import com.promoney.app.ui.components.ListBody
import com.promoney.app.ui.components.LoadContent
import com.promoney.app.ui.components.MoneyText
import com.promoney.app.ui.components.Progress
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.SectionCard
import com.promoney.app.ui.components.rememberLoad
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.txn.TxnRow
import com.promoney.core.finance.Budgets
import java.math.BigDecimal
import kotlinx.coroutines.async
import java.time.LocalDate

@Composable
fun DashboardScreen(go: (String) -> Unit) {
    val r = repos()
    val fc = LocalFinanceColors.current
    val accounts by r.ledger.accounts.collectAsState(initial = null)
    val recent by r.ledger.recent(5).collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
    val unread by r.notifications.observeUnread().collectAsState(initial = 0)
    val verifyDismissed by r.prefs.verifyBannerDismissed.collectAsState(initial = true)
    var verifySent by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val layoutRaw by r.prefs.dashboardLayoutFlow.collectAsState(initial = null)
    val layout = remember(layoutRaw) { com.promoney.core.ui.DashboardLayout.parse(layoutRaw) }
    val dismissedUpdate by r.prefs.updateDismissedFlow.collectAsState(initial = null)
    val updateLoad = rememberLoad { r.account.appConfig()?.let { c ->
        when (com.promoney.core.ui.AppVersion.check(com.promoney.app.BuildConfig.VERSION_NAME, c.minSupportedVersion, c.latestVersion)) {
            com.promoney.core.ui.AppVersion.Update.NONE -> null
            com.promoney.core.ui.AppVersion.Update.OPTIONAL -> c to false
            com.promoney.core.ui.AppVersion.Update.REQUIRED -> c to true
        } } }
    val update = (updateLoad.state as? Load.Ready)?.value
    val serverOld = (com.promoney.app.ui.components.rememberStableLoad("home.schema", r.account.email) { r.account.serverNeedsUpgrade() }.state as? Load.Ready)?.value == true
    // Let the first frames draw (and the splash finish) before syncing; the sync itself runs off the main thread.
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(1_200); r.write { r.ledger.currencies(); r.ledger.syncNow(); r.account.flushPendingReceipts { r.ledger.isSynced(it) } } }

    val profile = com.promoney.app.ui.components.rememberStableLoad("home.profile", r.account.email) { r.account.profile() to r.account.settings() }
    val reporting = (profile.state as? Load.Ready)?.value?.let { (pr, st) -> st?.reportingCurrency ?: pr?.defaultCurrency }
        ?.also { HomeMemo.reporting = it } ?: HomeMemo.reporting.takeIf { HomeMemo.owner == r.account.email } ?: "PKR"
    val month = LocalDate.now()
    // Last good figures, kept for the whole app run: coming back to Home (or a failed / in-flight
    // reload) never blanks the budget, net worth, cards or health cards.
    val extras = com.promoney.app.ui.components.rememberStableLoad("home.extras", r.account.email, reporting) {
        val prev = HomeMemo.extras.takeIf { HomeMemo.owner == r.account.email }
        kotlinx.coroutines.coroutineScope {
            // Independent server calls run side by side, so a refresh takes as long as the slowest one.
            val flow = async { r.insights.monthTotals(reporting, month) }
            val netWorth = async { runCatching { r.account.netWorth(reporting) }.getOrElse { prev?.netWorth } }
            val cards = async { runCatching { r.planning.cardSummaries() }.getOrElse { prev?.cards ?: emptyList() } }
            val budget = async { runCatching { r.planning.budgets().firstOrNull { it.status == "active" }?.let { r.planning.budgetView(it) } }.getOrElse { prev?.budget } }
            val health = async { runCatching { r.insights.healthScore(reporting) }.getOrElse { prev?.health } }
            Extras(flow = flow.await(), netWorth = netWorth.await(), cards = cards.await(), budget = budget.await(), health = health.await())
        }.also { HomeMemo.owner = r.account.email; HomeMemo.extras = it }
    }
    val p = (profile.state as? Load.Ready)?.value?.first
    val cachedName by r.account.profileName.collectAsState(initial = null)
    val outbox by r.outbox.observeAll().collectAsState(initial = emptyList())
    val conflicts = outbox.count { it.state == "PARKED" || it.state == "REJECTED" }
    val ent by r.entitlements.state.collectAsState()

    androidx.compose.material3.Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        LoadContent(if (accounts == null) Load.Loading else Load.Ready(accounts!!), onRetry = { extras.refresh(); profile.refresh() }, padding = pad, refreshing = extras.refreshing) { accts ->
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item(key = "header") { HomeHeader(p?.displayName?.takeIf { it.isNotBlank() } ?: cachedName, unread, go) }
                // Messages from the ProMoney team (admin panel). Dismissing hides it on every phone.
                items(ent.unread, key = { "ann-" + it.id }) { a -> AnnouncementCard(a) { r.write { r.entitlements.markRead(a.id) } } }
                if (conflicts > 0) item(key = "conflicts") {
                    SectionCard {
                        Text(if (conflicts == 1) "1 change could not be saved to your account." else "$conflicts changes could not be saved to your account.")
                        TextButton(onClick = { go(R.SYNC) }) { Text("Review") }
                    }
                }
                if (serverOld) item(key = "server-upgrade") {
                    SectionCard("Server update needed") {
                        Text("Some features (Committees, Family code) need the latest database. In Supabase open SQL Editor, paste backend/supabase/setup/supabase-upgrade.sql and press Run. It is safe to run more than once.",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (p != null && p.emailVerifiedAt == null && !verifyDismissed) item(key = "verify") {
                    SectionCard {
                        Text(if (verifySent) "Check your inbox for a link from ProMoney." else "Verify your email to make account recovery easier. This is optional.")
                        Row {
                            if (!verifySent) TextButton(onClick = { r.write({ if (it == null) verifySent = true }) { r.auth.sendVerificationLink() } }) { Text("Send link") }
                            TextButton(onClick = { r.write { r.prefs.dismissVerifyBanner() } }) { Text("Dismiss") }
                        }
                    }
                }
                update?.let { (cfg, required) -> if (!required && dismissedUpdate != cfg.latestVersion) item(key = "update") {
                    SectionCard("Update available · ${cfg.latestVersion}") {
                        Text(cfg.updateMessage ?: "A newer version of ProMoney is available.", style = MaterialTheme.typography.bodyMedium)
                        Row {
                            cfg.storeUrl?.let { url -> TextButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }) { Text("Update") } }
                            TextButton(onClick = { r.write { r.prefs.dismissUpdate(cfg.latestVersion) } }) { Text("Later") }
                        }
                    }
                } }
                if (accts.isEmpty()) {
                    item { EmptyState("Let’s set up your money", "Add your first account to start tracking.", "Add account") { go(R.ACCOUNT_NEW) } }
                    return@LazyColumn
                }
                val ex = (extras.state as? Load.Ready)?.value ?: HomeMemo.extras.takeIf { HomeMemo.owner == r.account.email }
                item(key = "hero") { BalanceHero(accts, reporting, ex) { go(R.ACCOUNTS) } }
                item(key = "actions") { QuickActions(go) }
                item(key = "last-header") { com.promoney.app.ui.components.SectionHeader("Last Transactions", "See all") { go(R.TXNS) } }
                item(key = "last") {
                    com.promoney.app.ui.components.PlainCard(padding = 8.dp) {
                        if (recent.isEmpty()) Text("No transactions yet. Tap + to add your first one.", color = fc.muted, modifier = Modifier.padding(12.dp))
                        recent.forEach { t -> TxnRow(t, categories.firstOrNull { it.id == t.categoryId }?.name, accts.firstOrNull { it.id == t.accountId }?.name) { go(R.txn(t.id)) } }
                    }
                }
                for (w in layout.filter { it.visible }) when (w.id) {
                    "health" -> ex?.health?.score?.let { score -> item(key = w.id) {
                        SectionCard("Financial health", trailing = { TextButton(onClick = { go(R.INSIGHTS) }) { Text("Breakdown") } }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("$score", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                                Text(" / 100 · ${com.promoney.app.ui.components.pretty(ex.health.grade ?: "")}", modifier = Modifier.padding(start = 8.dp))
                            }
                            Progress(score / 100f, label = "Health score $score of 100")
                        }
                    } }
                    "accounts" -> item(key = w.id) {
                        SectionCard("Accounts", trailing = { TextButton(onClick = { go(R.ACCOUNTS) }) { Text("All") } }) {
                            accts.filter { !it.archived && !it.isLiability }.take(5).forEach { a ->
                                KeyMoney(a.name + if (a.pendingDelta.signum() != 0) " · pending" else "", a.balance, a.currency)
                            }
                        }
                    }
                    "cards" -> ex?.cards?.takeIf { it.isNotEmpty() }?.let { cards -> item(key = w.id) {
                        SectionCard("Credit cards", trailing = { TextButton(onClick = { go(R.CARDS) }) { Text("All") } }) {
                            cards.forEach { c ->
                                KeyMoney("${c.bankName} · owed", c.outstanding, c.currencyCode)
                                KeyMoney("Available", c.availableCredit, c.currencyCode)
                                Progress(((c.utilizationPct ?: BigDecimal.ZERO).toFloat() / 100f), if ((c.utilizationPct ?: BigDecimal.ZERO) > BigDecimal(30)) LocalFinanceColors.current.warning else LocalFinanceColors.current.brand,
                                    "Utilisation ${c.utilizationPct ?: 0}%")
                            }
                        }
                    } }
                    "budget" -> ex?.budget?.let { v -> item(key = w.id) {
                        SectionCard(v.budget.name, trailing = { TextButton(onClick = { go(R.budget(v.budget.id)) }) { Text("Open") } }) {
                            v.total?.let { BudgetBar("Total", it, v.budget.currencyCode) }
                            v.lines.take(4).forEach { BudgetBar(it.name, it.status, v.budget.currencyCode) }
                        }
                    } }
                }
                item(key = "customize") { TextButton(onClick = { go(R.DASHBOARD_LAYOUT) }, modifier = Modifier.fillMaxWidth()) { Text("Customize home") } }
            }
        }
    }
}

/** Avatar with initials, "Hello, <first name> / Welcome Back" and the bell (red dot when unread). Sync runs silently in the background. */
@Composable
private fun HomeHeader(name: String?, unread: Int, go: (String) -> Unit) {
    val fc = LocalFinanceColors.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape).pressable(label = "Profile") { go(R.PROFILE) }) {
            com.promoney.app.ui.components.Avatar(name, 46.dp)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Hello, ${name?.trim()?.substringBefore(' ')?.ifBlank { null } ?: "there"}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
            Text("Welcome Back", style = MaterialTheme.typography.bodySmall, color = fc.muted)
        }
        androidx.compose.foundation.layout.Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
            .pressable(label = if (unread > 0) "Notifications, $unread unread" else "Notifications") { go(R.NOTIFICATIONS) }, contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.NotificationsNone, null, tint = MaterialTheme.colorScheme.onSurface)
            if (unread > 0) androidx.compose.foundation.layout.Box(Modifier.align(Alignment.TopEnd).padding(11.dp).size(9.dp)
                .clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color(0xFFE03131)))
        }
    }
}

/** Hero card: deep navy gradient, balance (net worth), brand row, and Income | Expenses | Budget strip. */
@Composable
internal fun BalanceHero(accts: List<AccountUi>, currency: String, ex: Extras?, open: () -> Unit) {
    val white = androidx.compose.ui.graphics.Color.White
    val soft = androidx.compose.ui.graphics.Color(0xFFC7D9FF)
    val nw = ex?.netWorth
    val balance = nw?.netWorth ?: accts.filter { it.currency == currency && it.entity.includeInNetWorth && !it.archived }.fold(BigDecimal.ZERO) { s, a -> s + a.balance }
    com.promoney.app.ui.components.EnterAnimated {
        Column(Modifier.fillMaxWidth()
            .shadow(18.dp, RoundedCornerShape(24.dp), ambientColor = androidx.compose.ui.graphics.Color(0x550A5BFF), spotColor = androidx.compose.ui.graphics.Color(0x660A5BFF))
            .clip(RoundedCornerShape(24.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(com.promoney.app.ui.theme.HeroGradient))
            .pressable(label = "Open accounts", onClick = open)
            .padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CreditCard, null, tint = soft, modifier = Modifier.size(18.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                Text("Your Balance", color = soft, style = MaterialTheme.typography.labelLarge)
            }
            androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
            com.promoney.app.ui.components.AnimatedAmount(balance, currency,
                style = com.promoney.app.ui.theme.AmountStyle.copy(fontSize = 40.sp, fontWeight = FontWeight.Black, lineHeight = 46.sp), fixedColor = white)
            if (nw == null) Text("Offline · $currency accounts only", color = soft, style = MaterialTheme.typography.bodySmall)
            else if (!nw.missingRates.isNullOrEmpty()) Text("Not included (no exchange rate yet): ${nw.missingRates.joinToString()}", color = soft, style = MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.layout.Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.promoney.app.R.drawable.logo_white), null, Modifier.size(22.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                Text("ProMoney", color = white, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold)
            }
            androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 14.dp), color = white.copy(alpha = 0.18f))
            val flow = ex?.flow
            val budgetPct = ex?.budget?.total?.percentUsed
            Row(Modifier.fillMaxWidth()) {
                HeroStat(Icons.Filled.ArrowDownward, "Income", flow?.let { "+" + com.promoney.core.money.MoneyFormat.compact(it.income) } ?: "—", Modifier.weight(1f))
                HeroStat(Icons.Filled.ArrowUpward, "Expenses", flow?.let { "−" + com.promoney.core.money.MoneyFormat.compact(it.netExpenses) } ?: "—", Modifier.weight(1f))
                HeroStat(Icons.Filled.PieChart, "Budget", budgetPct?.let { "${it.setScale(0, java.math.RoundingMode.HALF_EVEN).toPlainString()}%" } ?: "—", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeroStat(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String, modifier: Modifier) {
    val soft = androidx.compose.ui.graphics.Color(0xFFC7D9FF)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = soft, modifier = Modifier.size(14.dp))
            androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
            Text(label, color = soft, style = MaterialTheme.typography.labelMedium)
        }
        Text(value, color = androidx.compose.ui.graphics.Color.White, style = com.promoney.app.ui.theme.AmountStyle.copy(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold), maxLines = 1)
    }
}

/** Shortcuts to real app features: Accounts · Savings goals · Budgets · Bills. */
@Composable
internal fun QuickActions(go: (String) -> Unit) {
    data class A(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val tint: com.promoney.app.ui.theme.Tint, val route: String, val spoken: String = label)
    val actions = listOf(
        A("Accounts", Icons.Filled.AccountBalance, com.promoney.app.ui.theme.tint { blue(it) }, R.ACCOUNTS),
        A("Goals", Icons.Filled.Savings, com.promoney.app.ui.theme.tint { green(it) }, R.SAVINGS, "Savings goals"),
        A("Budgets", Icons.Filled.PieChart, com.promoney.app.ui.theme.tint { amber(it) }, R.BUDGETS),
        A("Bills", Icons.Filled.EventNote, com.promoney.app.ui.theme.tint { pink(it) }, R.BILLS),
    )
    com.promoney.app.ui.components.PlainCard(padding = 12.dp) {
        Row(Modifier.fillMaxWidth()) {
            actions.forEach { a ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).pressable(label = a.spoken) { go(a.route) }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    com.promoney.app.ui.components.IconTile(a.icon, a.tint)
                    Text(a.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

data class Extras(
    val flow: com.promoney.app.data.repo.InsightsRepository.MonthTotals,
    val netWorth: com.promoney.app.data.remote.NetWorthDto?,
    val cards: List<com.promoney.app.data.remote.CardSummaryDto>,
    val budget: com.promoney.app.data.repo.PlanningRepository.BudgetView?,
    val health: com.promoney.core.finance.HealthScore.Result?,
)

@Composable
fun BudgetBar(name: String, s: Budgets.Status, currency: String) {
    val fc = LocalFinanceColors.current
    val color = when (s.level) { Budgets.Level.EXCEEDED -> fc.expense; Budgets.Level.WARNING -> fc.warning; else -> fc.brand }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row { Text(name, Modifier.weight(1f)); Text("${s.percentUsed.toPlainString()}%", color = color) }
        Progress(s.percentUsed.toFloat() / 100f, color, "$name ${s.percentUsed}% used")
        Row {
            Text("Spent ", style = MaterialTheme.typography.bodySmall); MoneyText(s.spent, currency, style = MaterialTheme.typography.bodySmall)
            Text("  ·  left ", style = MaterialTheme.typography.bodySmall); MoneyText(s.remaining, currency, style = MaterialTheme.typography.bodySmall, colorBySign = s.remaining.signum() < 0)
        }
    }
}


private val WIDGET_NAMES = mapOf("health" to "Financial health", "accounts" to "Accounts", "cards" to "Credit cards", "budget" to "Budget")

/** Show, hide and reorder dashboard cards (saved on this device). */
@Composable
fun DashboardLayoutScreen(back: () -> Unit) {
    val r = repos()
    val raw by r.prefs.dashboardLayoutFlow.collectAsState(initial = null)
    val items = com.promoney.core.ui.DashboardLayout.parse(raw)
    fun save(l: List<com.promoney.core.ui.DashboardLayout.Item>) = r.write { r.prefs.setDashboardLayout(com.promoney.core.ui.DashboardLayout.serialize(l)) }
    com.promoney.app.ui.components.ScreenScaffold("Customize home", onBack = back) { pad ->
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Your balance, quick actions and last transactions are always shown. Turn the cards below them on or off and move them up or down. Saved on this device.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(items.size, key = { items[it].id }) { i ->
                val w = items[i]
                androidx.compose.material3.Card(Modifier.fillMaxWidth().then(if (LocalMotion.current) Modifier.animateItem() else Modifier)) {
                    Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(WIDGET_NAMES[w.id] ?: w.id, Modifier.weight(1f), color = if (w.visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { save(com.promoney.core.ui.DashboardLayout.move(items, i, -1)) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move ${WIDGET_NAMES[w.id]} up") }
                        IconButton(onClick = { save(com.promoney.core.ui.DashboardLayout.move(items, i, 1)) }, enabled = i < items.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, "Move ${WIDGET_NAMES[w.id]} down") }
                        androidx.compose.material3.Switch(w.visible, { save(com.promoney.core.ui.DashboardLayout.toggle(items, w.id)) })
                    }
                }
            }
            item { TextButton(onClick = { r.write { r.prefs.setDashboardLayout("") } }) { Text("Reset to default") } }
        }
    }
}

/** Home's last figures for this app run (cleared when the process ends; never written to disk). */
internal object HomeMemo {
    /** Whose figures these are, so a different account never sees them. */
    @Volatile var owner: String? = null
    @Volatile var extras: Extras? = null
    @Volatile var reporting: String? = null
}

/** One announcement from the admin panel, with a Dismiss button. */
@Composable
private fun AnnouncementCard(a: com.promoney.app.data.Entitlements.Announcement, dismiss: () -> Unit) {
    val fc = LocalFinanceColors.current
    val accent = when (a.level) { "warning" -> fc.warning; "success" -> fc.income; else -> MaterialTheme.colorScheme.primary }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Campaign, null, tint = accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(a.title, style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        if (a.body.isNotBlank()) Text(a.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = dismiss) { Text("Dismiss") }
    }
}
