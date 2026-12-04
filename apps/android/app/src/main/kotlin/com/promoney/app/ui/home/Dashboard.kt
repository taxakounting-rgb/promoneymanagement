package com.promoney.app.ui.home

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
import java.time.LocalDate

@Composable
fun SyncChip(go: (String) -> Unit) {
    val r = repos()
    val status by r.sync.status.collectAsState()
    val (icon, label) = when (val s = status) {
        SyncEngine.Status.Idle -> Icons.Filled.CloudDone to "Synced"
        SyncEngine.Status.Syncing -> Icons.Filled.Sync to "Syncing…"
        is SyncEngine.Status.Offline -> Icons.Filled.CloudOff to "Offline"
        is SyncEngine.Status.Error -> Icons.Filled.ErrorOutline to "Sync error"
        SyncEngine.Status.AuthRequired -> Icons.Filled.ErrorOutline to "Sign in"
    }
    AssistChip(onClick = { go(R.SYNC) }, label = { Text(label) }, leadingIcon = { Icon(icon, null) })
}

@Composable
fun DashboardScreen(go: (String) -> Unit) {
    val r = repos()
    val accounts by r.ledger.accounts.collectAsState(initial = null)
    val recent by r.ledger.recent(8).collectAsState(initial = emptyList())
    val categories by r.ledger.categories.collectAsState(initial = emptyList())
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
    LaunchedEffect(Unit) { r.write { r.ledger.currencies(); r.ledger.syncNow(); r.account.flushPendingReceipts { r.ledger.isSynced(it) } } }

    val profile = rememberLoad { r.account.profile() to r.account.settings() }
    val reporting = (profile.state as? Load.Ready)?.value?.second?.reportingCurrency ?: (profile.state as? Load.Ready)?.value?.first?.defaultCurrency ?: "PKR"
    val month = LocalDate.now()
    val extras = rememberLoad(reporting, recent.size) {
        Extras(
            flow = r.insights.monthTotals(reporting, month),
            netWorth = runCatching { r.account.netWorth(reporting) }.getOrNull(),
            cards = runCatching { r.planning.cardSummaries() }.getOrDefault(emptyList()),
            budget = runCatching { r.planning.budgets().firstOrNull { it.status == "active" }?.let { r.planning.budgetView(it) } }.getOrNull(),
            health = runCatching { r.insights.healthScore(reporting) }.getOrNull(),
        )
    }

    ScreenScaffold("ProMoney", actions = {
        SyncChip(go)
        IconButton(onClick = { go(R.NOTIFICATIONS) }) { Icon(Icons.Filled.Notifications, "Notifications") }
    }) { pad ->
        LoadContent(if (accounts == null) Load.Loading else Load.Ready(accounts!!), onRetry = { extras.refresh(); profile.refresh() }, padding = pad, refreshing = extras.refreshing) { accts ->
            val p = (profile.state as? Load.Ready)?.value?.first
            ListBody {
                if (p != null && p.emailVerifiedAt == null && !verifyDismissed) item {
                    SectionCard {
                        Text(if (verifySent) "Check your inbox for a link from ProMoney." else "Verify your email to make account recovery easier. This is optional.")
                        Row {
                            if (!verifySent) TextButton(onClick = { r.write({ if (it == null) verifySent = true }) { r.auth.sendVerificationLink() } }) { Text("Send link") }
                            TextButton(onClick = { r.write { r.prefs.dismissVerifyBanner() } }) { Text("Dismiss") }
                        }
                    }
                }
                if (accts.isEmpty()) {
                    item { EmptyState("Let’s set up your money", "Add your first account to start tracking.", "Add account") { go(R.ACCOUNT_NEW) } }
                    return@ListBody
                }
                val ex = (extras.state as? Load.Ready)?.value
                update?.let { (cfg, required) -> if (!required && dismissedUpdate != cfg.latestVersion) item(key = "update") {
                    SectionCard("Update available · ${cfg.latestVersion}") {
                        Text(cfg.updateMessage ?: "A newer version of ProMoney is available.", style = MaterialTheme.typography.bodyMedium)
                        Row {
                            cfg.storeUrl?.let { url -> TextButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }) { Text("Update") } }
                            TextButton(onClick = { r.write { r.prefs.dismissUpdate(cfg.latestVersion) } }) { Text("Later") }
                        }
                    }
                } }
                for (w in layout.filter { it.visible }) when (w.id) {
                    "net_worth" -> item(key = w.id) { NetWorthCard(accts, reporting, ex) }
                    "month" -> item(key = w.id) { MonthCard(ex?.flow, reporting, month) { go(R.TXNS) } }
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
                    "recent" -> item(key = w.id) {
                        SectionCard("Recent transactions", trailing = { TextButton(onClick = { go(R.TXNS) }) { Text("View all") } }) {
                            if (recent.isEmpty()) Text("No transactions yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            recent.forEach { t -> TxnRow(t, categories.firstOrNull { it.id == t.categoryId }?.name, accts.firstOrNull { it.id == t.accountId }?.name) { go(R.txn(t.id)) } }
                        }
                    }
                }
                item(key = "customize") { TextButton(onClick = { go(R.DASHBOARD_LAYOUT) }, modifier = Modifier.fillMaxWidth()) { Text("Customize dashboard") } }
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
private fun NetWorthCard(accts: List<AccountUi>, currency: String, ex: Extras?) {
    SectionCard("Net worth") {
        val nw = ex?.netWorth
        if (nw != null) {
            com.promoney.app.ui.components.AnimatedAmount(nw.netWorth, currency, style = MaterialTheme.typography.headlineMedium.copy(fontFamily = com.promoney.app.ui.theme.MoneyFont))
            KeyMoney("Assets", nw.assets, currency)
            KeyMoney("Liabilities", nw.liabilities, currency)
            if (!nw.missingRates.isNullOrEmpty()) Text("Not included — no exchange rate yet for: ${nw.missingRates.joinToString()}", style = MaterialTheme.typography.bodySmall, color = LocalFinanceColors.current.warning)
            if (nw.staleRates) Text("Some exchange rates are more than 3 days old.", style = MaterialTheme.typography.bodySmall, color = LocalFinanceColors.current.warning)
        } else {
            // Offline: same-currency accounts only, from the local ledger.
            val same = accts.filter { it.currency == currency && it.entity.includeInNetWorth && !it.archived }
            com.promoney.app.ui.components.AnimatedAmount(same.fold(BigDecimal.ZERO) { s, a -> s + a.balance }, currency, style = MaterialTheme.typography.headlineMedium.copy(fontFamily = com.promoney.app.ui.theme.MoneyFont))
            Text("Offline · $currency accounts only", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MonthCard(flow: com.promoney.app.data.repo.InsightsRepository.MonthTotals?, currency: String, month: LocalDate, open: () -> Unit) {
    SectionCard("This month (${month.month.name.lowercase().replaceFirstChar { it.uppercase() }})", trailing = { TextButton(onClick = open) { Text("Details") } }) {
        if (flow == null) { Text("Calculating…"); return@SectionCard }
        KeyMoney("Income", flow.income, currency, colorBySign = true)
        KeyMoney("Expenses (after refunds)", flow.netExpenses.negate(), currency, colorBySign = true)
        KeyMoney("Net cash flow", flow.income - flow.netExpenses, currency, colorBySign = true)
        Text("Transfers and card payments are not counted as income or expenses.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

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


private val WIDGET_NAMES = mapOf(
    "net_worth" to "Net worth", "month" to "This month", "health" to "Financial health", "accounts" to "Accounts",
    "cards" to "Credit cards", "budget" to "Budget", "recent" to "Recent transactions",
)

/** Show, hide and reorder dashboard cards (saved on this device). */
@Composable
fun DashboardLayoutScreen(back: () -> Unit) {
    val r = repos()
    val raw by r.prefs.dashboardLayoutFlow.collectAsState(initial = null)
    val items = com.promoney.core.ui.DashboardLayout.parse(raw)
    fun save(l: List<com.promoney.core.ui.DashboardLayout.Item>) = r.write { r.prefs.setDashboardLayout(com.promoney.core.ui.DashboardLayout.serialize(l)) }
    com.promoney.app.ui.components.ScreenScaffold("Customize dashboard", onBack = back) { pad ->
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Turn cards on or off and move them up or down. Saved on this device.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
