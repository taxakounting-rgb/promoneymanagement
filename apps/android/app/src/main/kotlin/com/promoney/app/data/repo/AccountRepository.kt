package com.promoney.app.data.repo

import com.promoney.app.data.remote.DeviceDto
import com.promoney.app.data.remote.ExportRequestDto
import com.promoney.app.data.remote.HouseholdDto
import com.promoney.app.data.remote.HouseholdMemberDto
import com.promoney.app.data.remote.NetWorthDto
import com.promoney.app.data.remote.NotificationDto
import com.promoney.app.data.remote.ProfileDto
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.remote.SessionDto
import com.promoney.app.data.remote.SettingsDto
import com.promoney.app.data.remote.SharedExpenseDto
import com.promoney.app.data.remote.row
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.storage
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours

private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? = if (this is kotlinx.serialization.json.JsonNull) null else content

/** Profile, settings, reports RPCs, security, family sharing, receipts, notifications, privacy. */
@Singleton
class AccountRepository @Inject constructor(
    private val remote: Remote,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val prefs: com.promoney.app.data.Prefs,
) {
    // ------------------------------------------------------------------ profile & settings
    suspend fun profile(): ProfileDto? = remote.userId?.let { remote.one<ProfileDto>("profiles", it) }?.also { prefs.setProfileName(it.displayName) }
    /** The user's name as last seen (works offline and while the profile is loading). */
    val profileName: kotlinx.coroutines.flow.Flow<String?> get() = prefs.profileNameFlow
    val email: String? get() = remote.userEmail
    val userId: String? get() = remote.userId
    suspend fun settings(): SettingsDto? = remote.list<SettingsDto>("user_settings").firstOrNull()
    suspend fun updateProfile(p: ProfileDto, name: String, country: String, timezone: String) {
        remote.update("profiles", p.id, p.version, row("display_name" to name, "country_code" to country, "timezone" to timezone))
        prefs.setProfileName(name)
    }
    suspend fun setReportingCurrency(s: SettingsDto, code: String) = remote.update("user_settings", s.id, s.version, row("reporting_currency" to code))
    suspend fun setTheme(s: SettingsDto, theme: String) = remote.update("user_settings", s.id, s.version, row("theme" to theme))
    suspend fun setQuietHours(s: SettingsDto, start: String?, end: String?) =
        remote.update("user_settings", s.id, s.version, row("quiet_hours_start" to start, "quiet_hours_end" to end))

    // ------------------------------------------------------------------ reports (server RPCs)
    suspend fun netWorth(currency: String, asOf: LocalDate = LocalDate.now()) =
        remote.rpcList<NetWorthDto>("net_worth", row("p_currency" to currency, "p_as_of" to asOf.toString())).firstOrNull()

    // ------------------------------------------------------------------ security
    suspend fun sessions() = remote.list<SessionDto>("user_sessions", live = false, orderBy = "last_active_at", ascending = false)
    suspend fun devices() = remote.list<DeviceDto>("user_devices", orderBy = "last_seen_at", ascending = false)
    suspend fun revokeDevice(d: DeviceDto) = remote.update("user_devices", d.id, d.version, row("revoked_at" to java.time.Instant.now().toString()))

    /** Registers this installation (id is stable per install) so it appears in Security › Devices. */
    suspend fun registerDevice(installId: String, name: String, model: String, osVersion: String, appVersion: String) {
        val now = java.time.Instant.now().toString()
        val existing = remote.one<DeviceDto>("user_devices", installId)
        if (existing == null) {
            remote.client.from("user_devices").upsert(row("id" to installId, "platform" to "android", "device_name" to name, "model" to model,
                "os_version" to osVersion, "app_version" to appVersion, "last_seen_at" to now)) { onConflict = "id"; ignoreDuplicates = true }
        } else if (existing.revokedAt == null) {
            // Keep "last seen" and the app version current (the insert above never updates an existing row).
            remote.update("user_devices", installId, existing.version, row("os_version" to osVersion, "app_version" to appVersion, "last_seen_at" to now))
        }
    }

    // ------------------------------------------------------------------ family sharing
    suspend fun households() = remote.list<HouseholdDto>("households")
    suspend fun members(householdId: String) = remote.list<HouseholdMemberDto>("household_members") { eq("household_id", householdId) }
    suspend fun sharedExpenses(householdId: String) = remote.list<SharedExpenseDto>("shared_expenses", orderBy = "expense_date", ascending = false) { eq("household_id", householdId) }

    suspend fun createHousehold(name: String, currency: String): String {
        val id = Remote.newId()
        remote.insert("households", row("id" to id, "name" to name, "base_currency" to currency))
        return id
    }

    /** Email invitation (no SMS). Returns the one-time token; the email itself is sent by /v1/household-invite. */
    suspend fun invite(householdId: String, email: String, role: String): String =
        remote.rpc("create_household_invitation", row("p_household_id" to householdId, "p_email" to email.trim().lowercase(), "p_role" to role)).jsonPrimitive.content

    /** Records the expense and splits it equally between the active members (one server call). */
    suspend fun addSharedExpense(householdId: String, description: String, amount: BigDecimal, currency: String, date: LocalDate, splitMethod: String = "equal") {
        remote.rpc("add_shared_expense", row("p_household_id" to householdId, "p_description" to description.trim(), "p_amount" to amount,
            "p_currency" to currency, "p_date" to date.toString(), "p_split" to splitMethod, "p_id" to Remote.newId()))
    }

    val myUserId: String? get() = remote.userId

    // ------------------------------------------------------------------ family: codes, balances, members
    /** The household's live 6-digit code, if one exists (admins only). */
    suspend fun joinCode(householdId: String): com.promoney.app.data.remote.JoinCodeDto? =
        remote.list<com.promoney.app.data.remote.JoinCodeDto>("household_join_codes", columns = "code,role,expires_at", live = false) {
            eq("household_id", householdId); exact("revoked_at", null); gt("expires_at", java.time.Instant.now().toString())
        }.firstOrNull()

    suspend fun newJoinCode(householdId: String, role: String = "member"): com.promoney.app.data.remote.JoinCodeDto =
        com.promoney.app.data.remote.AppJson.decodeFromJsonElement(com.promoney.app.data.remote.JoinCodeDto.serializer(),
            remote.rpc("create_household_join_code", row("p_household_id" to householdId, "p_role" to role)))

    /** Join with a 6-digit code. Wrong or expired codes fail with join_code_invalid. */
    suspend fun joinWithCode(code: String): String {
        val digits = code.filter { it.isDigit() }
        if (digits.length != 6) throw IllegalArgumentException("join_code_invalid")
        val r = remote.rpc("join_household_with_code", row("p_code" to digits))
        return (r as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNullSafe() ?: throw IllegalArgumentException("join_code_invalid")
    }

    suspend fun balances(householdId: String) =
        remote.rpcList<com.promoney.app.data.remote.HouseholdBalanceDto>("household_balances", row("p_household_id" to householdId))

    suspend fun settleUp(householdId: String, toUser: String, amount: BigDecimal, currency: String) {
        remote.rpc("settle_household_debt", row("p_household_id" to householdId, "p_to_user" to toUser, "p_amount" to amount, "p_currency" to currency, "p_id" to Remote.newId()))
    }

    suspend fun deleteSharedExpense(e: com.promoney.app.data.remote.SharedExpenseDto) = remote.softDelete("shared_expenses", e.id, e.version)
    suspend fun renameHousehold(h: HouseholdDto, name: String) = remote.update("households", h.id, h.version, row("name" to name.trim()))
    suspend fun setMemberRole(m: com.promoney.app.data.remote.HouseholdMemberDto, role: String) = remote.update("household_members", m.id, m.version, row("role" to role))
    suspend fun removeMember(m: com.promoney.app.data.remote.HouseholdMemberDto) = remote.update("household_members", m.id, m.version, row("status" to "removed"))
    suspend fun leaveHousehold(m: com.promoney.app.data.remote.HouseholdMemberDto) = remote.update("household_members", m.id, m.version, row("status" to "left"))

    private val pendingDir get() = java.io.File(context.filesDir, "pending_receipts").apply { mkdirs() }

    /**
     * Keep a scanned receipt for [transactionId]. The transaction may still be in the offline outbox
     * (the attachment row needs it on the server), so the photo is first copied into app storage and
     * uploaded by [flushPendingReceipts] once the transaction has synced. Nothing is lost offline.
     */
    fun queueReceipt(transactionId: String, photo: java.io.File, ocrJson: String?) {
        photo.copyTo(java.io.File(pendingDir, "$transactionId.jpg"), overwrite = true)
        if (ocrJson != null) java.io.File(pendingDir, "$transactionId.json").writeText(ocrJson)
    }

    /** Upload queued receipts whose transaction has reached the server. Safe to call repeatedly. */
    suspend fun flushPendingReceipts(isSynced: suspend (String) -> Boolean) {
        pendingDir.listFiles { f -> f.extension == "jpg" }?.forEach { jpg ->
            val txnId = jpg.nameWithoutExtension
            if (!isSynced(txnId)) return@forEach
            val json = java.io.File(pendingDir, "$txnId.json")
            runCatching { attachReceipt(txnId, jpg.readBytes(), json.takeIf { it.exists() }?.readText()) }
                .onSuccess { jpg.delete(); json.delete() }
        }
    }
    fun pendingReceipt(transactionId: String): java.io.File? = java.io.File(pendingDir, "$transactionId.jpg").takeIf { it.exists() }

    suspend fun attachments(transactionId: String) =
        remote.list<com.promoney.app.data.remote.AttachmentDto>("transaction_attachments", orderBy = "created_at") { eq("transaction_id", transactionId) }
    suspend fun attachmentBytes(a: com.promoney.app.data.remote.AttachmentDto): ByteArray =
        remote.client.storage.from(a.storageBucket).downloadAuthenticated(a.storagePath)
    suspend fun removeAttachment(a: com.promoney.app.data.remote.AttachmentDto) = remote.softDelete("transaction_attachments", a.id, a.version)

    /** Version policy for this platform (public, readable before sign-in). */
    /**
     * True when the Supabase project is older than this app (app_schema_version() missing or lower than
     * [REQUIRED_SCHEMA]): the owner has to run setup/supabase-upgrade.sql once. Offline errors are rethrown.
     */
    suspend fun serverNeedsUpgrade(): Boolean = try {
        val v = remote.rpc("app_schema_version")
        ((v as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0) < REQUIRED_SCHEMA
    } catch (t: io.github.jan.supabase.exceptions.RestException) {
        if (com.promoney.app.data.ErrorCodes.isMissingOnServer(t)) true else throw t
    }

    suspend fun appConfig(): com.promoney.app.data.remote.AppConfigDto? =
        remote.list<com.promoney.app.data.remote.AppConfigDto>("app_config", live = false) { eq("platform", "android") }.firstOrNull()

    // ------------------------------------------------------------------ tags
    suspend fun tags() = remote.list<com.promoney.app.data.remote.TagDto>("tags", orderBy = "name")
    suspend fun transactionTags(transactionId: String) =
        remote.list<com.promoney.app.data.remote.TransactionTagDto>("transaction_tags") { eq("transaction_id", transactionId) }
    suspend fun taggedTransactionIds(tagId: String) =
        remote.list<com.promoney.app.data.remote.TransactionTagDto>("transaction_tags") { eq("tag_id", tagId) }.map { it.transactionId }.toSet()
    /** Returns the id of the tag called [name] (case-insensitive), creating it if needed. */
    suspend fun ensureTag(name: String): String {
        val clean = name.trim().take(40)
        if (clean.isEmpty()) throw IllegalArgumentException("invalid_name")
        tags().firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return it.id }
        val id = Remote.newId(); remote.insert("tags", row("id" to id, "name" to clean)); return id
    }
    suspend fun addTag(transactionId: String, tagId: String) {
        if (transactionTags(transactionId).any { it.tagId == tagId }) return
        remote.insert("transaction_tags", row("id" to Remote.newId(), "transaction_id" to transactionId, "tag_id" to tagId))
    }
    suspend fun removeTag(tt: com.promoney.app.data.remote.TransactionTagDto) = remote.softDelete("transaction_tags", tt.id, tt.version)
    suspend fun deleteTag(t: com.promoney.app.data.remote.TagDto) {
        remote.list<com.promoney.app.data.remote.TransactionTagDto>("transaction_tags") { eq("tag_id", t.id) }.forEach { removeTag(it) }
        remote.softDelete("tags", t.id, t.version)
    }

    /** Receipt photo for a transaction (private `receipts` bucket) + attachment row with the confirmed OCR result. */
    suspend fun attachReceipt(transactionId: String, bytes: ByteArray, ocrJson: String?) {
        val uid = remote.userId ?: throw IllegalArgumentException("not_authenticated")
        val id = Remote.newId()
        val path = "$uid/$id.jpg"
        remote.client.storage.from("receipts").upload(path, bytes) { upsert = false }
        remote.insert("transaction_attachments", row("id" to id, "transaction_id" to transactionId, "kind" to "receipt", "storage_bucket" to "receipts",
            "storage_path" to path, "mime_type" to "image/jpeg", "size_bytes" to bytes.size,
            "ocr_status" to if (ocrJson != null) "confirmed" else "none", "ocr_engine" to if (ocrJson != null) "mlkit-v2" else null,
            "ocr_result" to ocrJson?.let { kotlinx.serialization.json.Json.parseToJsonElement(it) },
            "ocr_confirmed_at" to if (ocrJson != null) java.time.Instant.now().toString() else null))
    }

    // ------------------------------------------------------------------ notifications (server log, 30 days)
    suspend fun notifications() = remote.list<NotificationDto>("notification_log", live = false, orderBy = "created_at", ascending = false, limit = 200)
    suspend fun markRead(n: NotificationDto) = remote.update("notification_log", n.id, n.version, row("read_at" to java.time.Instant.now().toString()))

    // ------------------------------------------------------------------ privacy
    suspend fun requestExport(format: String) = remote.insert("user_data_exports", row("id" to Remote.newId(), "export_type" to "full_json", "format" to format))
    suspend fun exports() = remote.list<ExportRequestDto>("user_data_exports", live = false, orderBy = "created_at", ascending = false)
    suspend fun requestDeletion(): String = remote.rpc("request_account_deletion").jsonPrimitive.content
    suspend fun cancelDeletion() { remote.rpc("cancel_account_deletion") }
    /** Erases the signed-in account and all of its data right away (server function, scoped to auth.uid()). */
    /**
     * Erases the account and everything in it. The user's files (receipt photos, documents, avatar,
     * exports, all under "<user id>/") are removed through the Storage API first, then the server
     * erases every row. A file that cannot be removed does not stop the erase.
     */
    suspend fun deleteAccountNow() {
        remote.userId?.let { uid -> deleteMyFiles(uid) }
        remote.rpc("delete_account_now")
        runCatching { pendingDir.deleteRecursively() }
        runCatching { context.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
    }

    /**
     * "Clear all data": erases the user's money records on the server (accounts, transactions, budgets,
     * cards, debts, goals, bills, committees…) but keeps the sign-in, profile, settings and family groups.
     * Receipt photos, documents and exports go too (the profile photo stays). Returns the user id and when it happened.
     */
    suspend fun clearMyData(): Pair<String, String> {
        val uid = remote.userId ?: throw IllegalArgumentException("not_authenticated")
        deleteMyFiles(uid, listOf("receipts", "documents", "exports"))
        val at = (remote.rpc("clear_my_data") as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNullSafe()
            ?: throw IllegalArgumentException("generic")
        runCatching { pendingDir.deleteRecursively() }
        return uid to at
    }

    private suspend fun deleteMyFiles(uid: String, buckets: List<String> = listOf("receipts", "documents", "avatars", "exports")) {
        for (bucket in buckets) runCatching {
            val api = remote.client.storage.from(bucket)
            val paths = mutableListOf<String>()
            suspend fun walk(prefix: String, depth: Int) {
                api.list(prefix).forEach { f ->
                    val path = "$prefix/${f.name}"
                    if (f.id == null && depth < 3) walk(path, depth + 1) else paths += path   // no id = a folder
                }
            }
            walk(uid, 0)
            paths.chunked(100).forEach { api.delete(it) }
        }
    }

    /** True when this user's 30-day deletion date has passed and the server has now erased the account. */
    suspend fun processDueDeletion(): Boolean =
        (remote.rpc("process_due_account_deletions") as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"

}

/** Server schema this app needs (backend/supabase/migrations, public.app_schema_version()). */
const val REQUIRED_SCHEMA = 2500
