package com.promoney.app.data

import android.content.Context
import com.promoney.app.data.remote.AppJson
import com.promoney.app.data.remote.Remote
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the signed-in user may use, as set in the admin panel: plan, feature switches, announcements,
 * maintenance mode and sign-ups. Read from `my_entitlements()` (signed in) or `app_public_config()`
 * (before sign-in), cached on the phone so it also works offline.
 *
 * Until anything is known every feature counts as on, so a slow or old server never locks people out.
 */
@Singleton
class Entitlements @Inject constructor(
    private val remote: Remote,
    @ApplicationContext context: Context,
) {
    data class Plan(val code: String, val name: String, val status: String, val expiresAt: String?, val assigned: Boolean)
    data class Announcement(val id: String, val title: String, val body: String, val level: String, val read: Boolean)
    data class State(
        val plan: Plan? = null,
        val features: Map<String, Boolean> = emptyMap(),
        val maintenance: Boolean = false,
        val maintenanceMessage: String = "",
        val signupsOpen: Boolean = true,
        val supportEmail: String = "",
        val blocked: Boolean = false,
        val announcements: List<Announcement> = emptyList(),
    ) {
        /** Unknown features (older server, nothing loaded yet) are on. */
        fun enabled(key: String): Boolean = features[key] ?: true
        fun canOpen(route: String): Boolean =
            if (route.substringBefore('?') == "export") listOf("export_pdf", "export_excel", "export_csv").any { enabled(it) }
            else FeatureGate.featureFor(route)?.let { enabled(it) } ?: true
        val unread: List<Announcement> get() = announcements.filterNot { it.read }
    }

    private val cache = context.getSharedPreferences("promoney_entitlements", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    init {
        // Last known state for the last signed-in user (checked against the user in refresh()).
        cache.getString(KEY, null)?.let { raw ->
            runCatching { _state.value = parse(AppJson.parseToJsonElement(raw.substringAfter('|')) as JsonObject) }
        }
    }

    /** Settings that exist before sign-in (maintenance, sign-ups). Keeps the rest of the state. */
    suspend fun refreshPublic() {
        val cfg = remote.rpc("app_public_config") as? JsonObject ?: return
        _state.value = applyConfig(_state.value, cfg)
    }

    /** Signed in: the full picture. Signed out: public settings only. Errors are thrown to the caller. */
    suspend fun refresh() {
        val uid = remote.userId ?: return refreshPublic()
        val json = remote.rpc("my_entitlements") as? JsonObject ?: return
        _state.value = parse(json)
        cache.edit().putString(KEY, "$uid|$json").apply()
    }

    /** Hides an announcement for this user (on every phone). */
    suspend fun markRead(id: String) {
        _state.value = _state.value.copy(announcements = _state.value.announcements.map { if (it.id == id) it.copy(read = true) else it })
        remote.rpc("mark_announcement_read", buildJsonObject { put("p_id", id) })
    }

    /** Signed out: forget the account's plan and messages, keep public settings. */
    fun clear() {
        cache.edit().remove(KEY).apply()
        val s = _state.value
        _state.value = State(maintenance = s.maintenance, maintenanceMessage = s.maintenanceMessage, signupsOpen = s.signupsOpen, supportEmail = s.supportEmail)
    }

    /** True when the cached state belongs to [uid] (or nothing is cached). */
    fun cachedFor(uid: String?): Boolean = cache.getString(KEY, null)?.substringBefore('|')?.let { it == uid } ?: true

    companion object {
        private const val KEY = "state"

        private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
        private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

        fun applyConfig(s: State, cfg: JsonObject): State = s.copy(
            maintenance = cfg["maintenance_mode"].bool() ?: false,
            maintenanceMessage = cfg["maintenance_message"].str().orEmpty(),
            signupsOpen = cfg["signups_open"].bool() ?: true,
            supportEmail = cfg["support_email"].str().orEmpty(),
        )

        /** Parses the `my_entitlements()` answer. Missing parts fall back to "allowed". */
        fun parse(o: JsonObject): State {
            val plan = (o["plan"] as? JsonObject)?.let {
                Plan(it["code"].str().orEmpty(), it["name"].str().orEmpty(), it["status"].str().orEmpty(), it["expires_at"].str(), it["assigned"].bool() ?: false)
            }
            val features = (o["features"] as? JsonObject)?.mapNotNull { (k, v) -> v.bool()?.let { k to it } }?.toMap().orEmpty()
            val ann = (o["announcements"] as? JsonArray)?.mapNotNull { e ->
                val a = e as? JsonObject ?: return@mapNotNull null
                Announcement(a["id"].str() ?: return@mapNotNull null, a["title"].str().orEmpty(), a["body"].str().orEmpty(),
                    a["level"].str() ?: "info", a["read"].bool() ?: false)
            }.orEmpty()
            val base = State(plan = plan, features = features, blocked = o["blocked"].bool() ?: false, announcements = ann)
            return (o["config"] as? JsonObject)?.let { applyConfig(base, it) } ?: base
        }
    }
}

/** Which admin-controlled feature a screen belongs to. Screens not listed are always available. */
object FeatureGate {
    private val byHead = mapOf(
        "budgets" to "budgets", "budget" to "budgets",
        "bills" to "bills", "bill" to "bills",
        "subscriptions" to "subscriptions", "subscription" to "subscriptions",
        "calendar" to "calendar",
        "savings" to "goals",
        "emergency" to "emergency_fund",
        "debts" to "debts", "debt" to "debts",
        "payoff" to "payoff_planner",
        "cards" to "credit_cards", "card" to "credit_cards",
        "emi" to "emi",
        "committees" to "committees", "committee" to "committees",
        "family" to "family",
        "scan" to "receipt_scan",
        "insights" to "insights",
        "reports" to "reports",
    )

    /** Works for real routes ("budget/abc"), route patterns ("budget/{id}") and in-app links ("promoney://budgets/abc"). */
    fun featureFor(route: String): String? {
        val path = route.removePrefix("promoney://").substringBefore('?')
        return byHead[path.substringBefore('/')]
    }

    /** The export formats the user may use (Export is closed when none is left). */
    fun exportKey(ext: String): String = when (ext) { "pdf" -> "export_pdf"; "xlsx" -> "export_excel"; else -> "export_csv" }

    val NAMES = mapOf(
        "budgets" to "Budgets", "bills" to "Bills", "subscriptions" to "Subscriptions", "calendar" to "Financial calendar",
        "goals" to "Savings goals", "emergency_fund" to "Emergency fund", "debts" to "Debts and loans",
        "payoff_planner" to "Payoff planner", "credit_cards" to "Credit cards", "emi" to "EMI plans",
        "committees" to "Committees", "family" to "Family sharing", "receipt_scan" to "Receipt scan",
        "insights" to "Smart insights", "reports" to "Reports", "app_lock" to "App lock",
    )

    fun lockedMessage(key: String): String = "${NAMES[key] ?: "This feature"} is not available on your plan."
}
