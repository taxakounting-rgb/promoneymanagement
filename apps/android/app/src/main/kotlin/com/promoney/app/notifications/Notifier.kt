package com.promoney.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.promoney.app.MainActivity
import com.promoney.app.R

/** Channels per notification family; every notification opens its screen via a promoney:// deep link. */
object Notifier {
    enum class Channel(val id: String, val title: String) {
        BILLS("bills", "Bills & payments"), BUDGETS("budgets", "Budgets"), CARDS_LOANS("cards_loans", "Cards & loans"),
        SAVINGS("savings", "Savings"), INSIGHTS("insights", "Insights"), SECURITY("security", "Security"),
    }

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        Channel.entries.forEach { nm.createNotificationChannel(NotificationChannel(it.id, it.title, NotificationManager.IMPORTANCE_DEFAULT)) }
    }

    fun canPost(c: Context) = android.os.Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun post(c: Context, id: Int, channel: Channel, title: String, body: String, deepLink: String) {
        if (!canPost(c)) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink), c, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(c, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, channel.id)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(c).notify(id, n) } catch (_: SecurityException) { }
    }
}
