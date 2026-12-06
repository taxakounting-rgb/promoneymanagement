package com.promoney.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.store by preferencesDataStore("promoney_prefs")

/** Non-secret device preferences (secrets live in EncryptedSharedPreferences). */
@Singleton
class Prefs @Inject constructor(@ApplicationContext private val context: Context) {
    /** v3: every notification type is OFF until the user turns it on. */
    enum class NotificationType(val key: String, val label: String) {
        BILL_7D("bill_7d", "Bill due in 7 days"),
        BILL_1D("bill_1d", "Bill due tomorrow"),
        BILL_OVERDUE("bill_overdue", "Bill overdue"),
        BUDGET("budget", "Budget reached 80% / 100%"),
        CARD_DUE("card_due", "Credit card payment due"),
        LOAN_DUE("loan_due", "Loan or EMI installment due"),
        UNUSUAL("unusual", "Unusual spending detected"),
        SAVINGS("savings", "Savings goal 50% / 100% reached"),
        SECURITY("security", "Security alert: new device login"),
        SUMMARY("summary", "Monthly financial summary ready"),
    }

    private fun k(t: NotificationType) = booleanPreferencesKey("notify_${t.key}")
    private val theme = stringPreferencesKey("theme")
    private val palette = stringPreferencesKey("palette")
    private val animations = booleanPreferencesKey("animations")
    private val dashboardLayout = stringPreferencesKey("dashboard_layout")
    private val updateDismissed = stringPreferencesKey("update_dismissed_version")
    private val quietStart = intPreferencesKey("quiet_start")
    private val quietEnd = intPreferencesKey("quiet_end")
    private val lakh = booleanPreferencesKey("lakh_grouping")
    private val installId = stringPreferencesKey("install_id")
    private val appLock = booleanPreferencesKey("app_lock")
    private val biometric = booleanPreferencesKey("biometric")
    private val verifyDismissed = booleanPreferencesKey("verify_dismissed")
    private val welcomeSeen = booleanPreferencesKey("welcome_seen")
    private val permissionsAsked = booleanPreferencesKey("permissions_asked")
    private val profileName = stringPreferencesKey("profile_name")

    val notificationToggles: Flow<Map<NotificationType, Boolean>> =
        context.store.data.map { p -> NotificationType.entries.associateWith { p[k(it)] ?: true } }
    suspend fun setNotification(t: NotificationType, on: Boolean) = context.store.edit { it[k(t)] = on }
    suspend fun isOn(t: NotificationType) = context.store.data.first()[k(t)] ?: true

    /** dark (default) · light · system */
    val themeFlow: Flow<String> = context.store.data.map { it[theme] ?: "dark" }
    suspend fun setTheme(v: String) = context.store.edit { it[theme] = v }

    /** Colour palette id (core Palettes). Only "midnight" exists now; older saved ids fall back to it. */
    val paletteFlow: Flow<String> = context.store.data.map { it[palette] ?: com.promoney.core.theme.Palettes.DEFAULT }
    suspend fun setPalette(v: String) = context.store.edit { it[palette] = v }

    val animationsFlow: Flow<Boolean> = context.store.data.map { it[animations] ?: true }
    suspend fun setAnimations(v: Boolean) = context.store.edit { it[animations] = v }

    /** Dashboard card order/visibility (see core DashboardLayout); per device. */
    val dashboardLayoutFlow: Flow<String?> = context.store.data.map { it[dashboardLayout] }
    suspend fun setDashboardLayout(v: String) = context.store.edit { it[dashboardLayout] = v }

    /** Latest version whose optional-update banner the user dismissed. */
    val updateDismissedFlow: Flow<String?> = context.store.data.map { it[updateDismissed] }
    suspend fun dismissUpdate(version: String) = context.store.edit { it[updateDismissed] = version }

    /** Quiet hours as hours of day (default 22 → 8). */
    val quietHours: Flow<Pair<Int, Int>> = context.store.data.map { (it[quietStart] ?: 22) to (it[quietEnd] ?: 8) }
    suspend fun setQuietHours(start: Int, end: Int) = context.store.edit { it[quietStart] = start; it[quietEnd] = end }
    suspend fun inQuietHours(hour: Int): Boolean {
        val (s, e) = quietHours.first()
        return if (s == e) false else if (s < e) hour in s until e else hour >= s || hour < e
    }

    val lakhGrouping: Flow<Boolean> = context.store.data.map { it[lakh] ?: false }
    suspend fun setLakh(v: Boolean) = context.store.edit { it[lakh] = v }

    val appLockEnabled: Flow<Boolean> = context.store.data.map { it[appLock] ?: false }
    suspend fun setAppLock(v: Boolean) = context.store.edit { it[appLock] = v }
    val biometricEnabled: Flow<Boolean> = context.store.data.map { it[biometric] ?: false }
    suspend fun setBiometric(v: Boolean) = context.store.edit { it[biometric] = v }

    val verifyBannerDismissed: Flow<Boolean> = context.store.data.map { it[verifyDismissed] ?: false }
    suspend fun dismissVerifyBanner() = context.store.edit { it[verifyDismissed] = true }

    val welcomeSeenFlow: Flow<Boolean> = context.store.data.map { it[welcomeSeen] ?: false }
    suspend fun setWelcomeSeen() = context.store.edit { it[welcomeSeen] = true }

    /** The first-launch permission prompt (notifications, camera) is shown once per install. */
    suspend fun permissionsAsked(): Boolean = context.store.data.first()[permissionsAsked] ?: false
    suspend fun setPermissionsAsked() = context.store.edit { it[permissionsAsked] = true }

    /** Last known display name, so the greeting and More › profile never fall back to a placeholder (cleared on sign-out). */
    val profileNameFlow: Flow<String?> = context.store.data.map { it[profileName] }
    suspend fun setProfileName(v: String?) = context.store.edit { if (v.isNullOrBlank()) it.remove(profileName) else it[profileName] = v }

    /** Stable per-install id used as user_devices.id. */
    suspend fun installId(): String = context.store.data.first()[installId] ?: UUID.randomUUID().toString().also { id -> context.store.edit { it[installId] = id } }

    /** Clears everything except the install id and the welcome flag. */
    suspend fun clear() = context.store.edit { p ->
        // Device-level look & feel survives sign-out; everything account-related is wiped.
        val id = p[installId]; val seen = p[welcomeSeen]; val asked = p[permissionsAsked]; val pal = p[palette]; val anim = p[animations]; val layout = p[dashboardLayout]
        p.clear(); id?.let { p[installId] = it }; seen?.let { p[welcomeSeen] = it }; asked?.let { p[permissionsAsked] = it }
        pal?.let { p[palette] = it }; anim?.let { p[animations] = it }; layout?.let { p[dashboardLayout] = it }
    }
}
