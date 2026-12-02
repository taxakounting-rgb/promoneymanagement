package com.promoney.app.ui.shell

import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Folder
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
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.promoney.app.ui.components.ListRow
import com.promoney.app.ui.components.ScreenScaffold

private data class Entry(val title: String, val subtitle: String, val icon: ImageVector, val route: String)

@Composable
private fun Hub(title: String, groups: List<Pair<String, List<Entry>>>, go: (String) -> Unit) {
    ScreenScaffold(title) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            groups.forEach { (group, items) ->
                Text(group, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
                items.forEach { e -> ListRow(e.title, e.subtitle, onClick = { go(e.route) }, leading = e.icon) }
                HorizontalDivider(Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
fun PlanHub(go: (String) -> Unit) = Hub("Plan", listOf(
    "Spending" to listOf(
        Entry("Budgets", "Monthly, weekly, annual and custom", Icons.Filled.PieChart, R.BUDGETS),
        Entry("Recurring transactions", "Salary, rent, transfers on a schedule", Icons.Filled.Repeat, R.RECURRING),
        Entry("Financial calendar", "Every due date in one view", Icons.Filled.CalendarMonth, R.CALENDAR),
    ),
    "Bills" to listOf(
        Entry("Bills", "Utilities, rent, school fees, insurance", Icons.AutoMirrored.Filled.ReceiptLong, R.BILLS),
        Entry("Subscriptions", "Streaming, software, memberships", Icons.Filled.Subscriptions, R.SUBS),
    ),
    "Saving" to listOf(
        Entry("Savings goals", "Targets, contributions, progress", Icons.Filled.Savings, R.SAVINGS),
        Entry("Emergency fund", "Months of expenses covered", Icons.Filled.HealthAndSafety, R.EMERGENCY),
    ),
    "Owing" to listOf(
        Entry("Debts & loans", "Borrowed and lent, schedules", Icons.Filled.Payments, R.DEBTS),
        Entry("Payoff planner", "Snowball vs Avalanche (estimate)", Icons.Filled.TrendingDown, R.PAYOFF),
        Entry("Credit cards", "Limits, statements, utilisation", Icons.Filled.CreditCard, R.CARDS),
        Entry("EMI plans", "Card installment plans", Icons.Filled.CreditCard, R.EMIS),
    ),
), go)

@Composable
fun MoreHub(go: (String) -> Unit) = Hub("More", listOf(
    "Money" to listOf(
        Entry("Accounts", "Cash, bank, wallets, foreign currency", Icons.Filled.AccountBalance, R.ACCOUNTS),
        Entry("Categories", "Income and expense categories", Icons.Filled.Category, R.CATEGORIES),
        Entry("Reports", "Income, expenses, cash flow, net worth", Icons.AutoMirrored.Filled.ShowChart, R.REPORTS),
        Entry("Export", "PDF, Excel (XLSX) and CSV", Icons.Filled.Download, R.EXPORT),
        Entry("Smart insights", "Health score, trends, warnings", Icons.Filled.AutoAwesome, R.INSIGHTS),
    ),
    "Together" to listOf(
        Entry("Family sharing", "Household, members, shared expenses", Icons.Filled.FamilyRestroom, R.FAMILY),
        Entry("Document vault", "IDs, tax, insurance, warranties", Icons.Filled.Folder, R.VAULT),
    ),
    "App" to listOf(
        Entry("Notifications", "Reminders and alerts", Icons.Filled.Notifications, R.NOTIFICATIONS),
        Entry("Sync", "Status, pending changes, sync now", Icons.Filled.Sync, R.SYNC),
        Entry("Settings", "Theme, currency, notifications", Icons.Filled.Settings, R.SETTINGS),
        Entry("Security", "PIN, biometrics, devices", Icons.Filled.Lock, R.SECURITY),
        Entry("Profile", "Name, country, time zone", Icons.Filled.Person, R.PROFILE),
        Entry("Data & privacy", "Export your data, delete account", Icons.Filled.Description, R.PRIVACY),
        Entry("About", "Version and licences", Icons.Filled.Info, R.ABOUT),
    ),
), go)

