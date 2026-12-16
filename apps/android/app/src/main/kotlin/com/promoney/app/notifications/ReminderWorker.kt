package com.promoney.app.notifications

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.promoney.app.data.Prefs
import com.promoney.app.data.Prefs.NotificationType
import com.promoney.app.data.local.LocalNotificationEntity
import com.promoney.app.data.local.NotificationDao
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.repo.AutomationRepository
import com.promoney.app.data.repo.AutomationRepository.EventKind
import com.promoney.app.data.repo.PlanningRepository
import com.promoney.core.finance.Budgets
import com.promoney.core.money.MoneyFormat
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Daily on-device reminders (works with no push server): bills every day from 7 days
 * before the due date and while overdue (and due bills are recorded as expenses), card and loan/EMI dues, budgets at 80 % / 100 %, savings
 * milestones. Respects per-type toggles (all ON by default) and quiet hours;
 * each reminder is posted once (keyed) and kept in the in-app notification centre.
 */
@HiltWorker
class ReminderWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val prefs: Prefs,
    private val automation: AutomationRepository,
    private val planning: PlanningRepository,
    private val remote: Remote,
    private val inbox: NotificationDao,
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        if (remote.userId == null) return Result.success()
        inbox.purge(System.currentTimeMillis() - 30L * 24 * 3600 * 1000)
        val today = LocalDate.now()
        // Bills/subscriptions due today (or missed) with an amount and account become expenses, even in quiet hours.
        runCatching { automation.processDue(today) }
        if (prefs.inQuietHours(LocalTime.now().hour)) return Result.retry()
        runCatching { dueReminders(today) }
        runCatching { budgetAlerts(today) }
        runCatching { savingsMilestones() }
        return Result.success()
    }

    private suspend fun notify(key: String, type: NotificationType, channel: Notifier.Channel, title: String, body: String, link: String) {
        if (!prefs.isOn(type) || inbox.exists(key) > 0) return
        inbox.upsert(LocalNotificationEntity(key, type.key, title, body, link, System.currentTimeMillis(), null))
        Notifier.post(applicationContext, key.hashCode(), channel, title, body, link)
    }

    private suspend fun dueReminders(today: LocalDate) {
        for (e in automation.calendar(today.minusDays(3), today.plusDays(7))) {
            val amount = e.amount?.let { " · " + MoneyFormat.format(it, e.currency ?: "") } ?: ""
            val days = java.time.temporal.ChronoUnit.DAYS.between(today, e.date)
            when (e.kind) {
                // One reminder every day from 7 days before the due date until the due date, then daily while overdue (3 days).
                EventKind.BILL, EventKind.SUBSCRIPTION -> {
                    val key = "billday:${e.title}:${e.date}:$today"
                    val title = when (days) { 0L -> "${e.title} is due today"; 1L -> "${e.title} is due tomorrow"; else -> "${e.title} is due in $days days" }
                    when (days) {
                        in 2L..7L -> notify(key, NotificationType.BILL_7D, Notifier.Channel.BILLS, title, "Due ${e.date}$amount", e.deepLink)
                        in 0L..1L -> notify(key, NotificationType.BILL_1D, Notifier.Channel.BILLS, title, "Due ${e.date}$amount", e.deepLink)
                        in -3L..-1L -> notify(key, NotificationType.BILL_OVERDUE, Notifier.Channel.BILLS, "${e.title} is overdue", "Was due ${e.date}$amount · tap to mark it paid", e.deepLink)
                        else -> Unit
                    }
                }
                EventKind.CARD_DUE -> if (days in 0L..3L) notify("card:${e.title}:${e.date}", NotificationType.CARD_DUE, Notifier.Channel.CARDS_LOANS, e.title, "Pay by ${e.date}", e.deepLink)
                EventKind.COMMITTEE -> if (!e.inflow && days in 0L..2L) notify("committee:${e.title}:${e.date}", NotificationType.LOAN_DUE, Notifier.Channel.CARDS_LOANS,
                    if (days == 0L) "${e.title} is due today" else "${e.title} due ${e.date}", "Committee installment$amount", e.deepLink)
                EventKind.LOAN, EventKind.EMI -> if (days in 0L..3L) notify("loan:${e.title}:${e.date}", NotificationType.LOAN_DUE, Notifier.Channel.CARDS_LOANS, "${e.title} due ${e.date}", "Installment$amount", e.deepLink)
                else -> Unit
            }
        }
    }

    private suspend fun budgetAlerts(today: LocalDate) {
        for (b in planning.budgets().filter { it.status == "active" }) {
            val v = planning.budgetView(b, today)
            val period = v.period.first
            (listOfNotNull(v.total?.let { "Total" to it }) + v.lines.map { it.name to it.status }).forEach { (name, st) ->
                val level = when (st.level) { Budgets.Level.EXCEEDED -> 100; Budgets.Level.WARNING -> 80; else -> return@forEach }
                notify("budget:${b.id}:$name:$period:$level", NotificationType.BUDGET, Notifier.Channel.BUDGETS,
                    "${b.name}: $name at ${st.percentUsed.toPlainString()}%",
                    "Spent ${MoneyFormat.format(st.spent, b.currencyCode)} of ${MoneyFormat.format(st.limit, b.currencyCode)}", "promoney://budgets/${b.id}")
            }
        }
    }

    private suspend fun savingsMilestones() {
        for (g in planning.goals().filter { it.status == "active" || it.status == "achieved" }) {
            val bal = planning.goalBalance(g, planning.contributions(g.id))
            if (g.targetAmount.signum() <= 0) continue
            val pct = bal.multiply(java.math.BigDecimal(100)).divide(g.targetAmount, 0, java.math.RoundingMode.DOWN).toInt()
            val milestone = when { pct >= 100 -> 100; pct >= 50 -> 50; else -> continue }
            notify("savings:${g.id}:$milestone", NotificationType.SAVINGS, Notifier.Channel.SAVINGS,
                if (milestone == 100) "Goal reached: ${g.name}" else "${g.name} is halfway there",
                "Saved ${MoneyFormat.format(bal, g.currencyCode)} of ${MoneyFormat.format(g.targetAmount, g.currencyCode)}", "promoney://savings/${g.id}")
        }
    }

    companion object {
        fun scheduleDaily(c: Context) {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("promoney-reminders", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS).build())
        }

        /** Run once now (app opened): records due bills and posts today's reminders; each reminder still shows once a day. */
        fun runNow(c: Context) {
            WorkManager.getInstance(c).enqueueUniqueWork("promoney-reminders-now", androidx.work.ExistingWorkPolicy.KEEP,
                // A short delay keeps start-up network and CPU for the first screen.
                androidx.work.OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(10, TimeUnit.SECONDS).build())
        }
    }
}
