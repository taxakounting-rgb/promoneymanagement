package com.promoney.app.data.repo

import com.promoney.app.data.remote.CashFlowDto
import com.promoney.app.data.remote.DeviceDto
import com.promoney.app.data.remote.DocumentDto
import com.promoney.app.data.remote.ExportRequestDto
import com.promoney.app.data.remote.HouseholdDto
import com.promoney.app.data.remote.HouseholdMemberDto
import com.promoney.app.data.remote.InvitationDto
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

/** Profile, settings, reports RPCs, security, family sharing, document vault, notifications, privacy. */
@Singleton
class AccountRepository @Inject constructor(
    private val remote: Remote,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) {
    // ------------------------------------------------------------------ profile & settings
    suspend fun profile(): ProfileDto? = remote.userId?.let { remote.one<ProfileDto>("profiles", it) }
    val email: String? get() = remote.userEmail
    suspend fun settings(): SettingsDto? = remote.list<SettingsDto>("user_settings").firstOrNull()
    suspend fun updateProfile(p: ProfileDto, name: String, country: String, timezone: String) =
        remote.update("profiles", p.id, p.version, row("display_name" to name, "country_code" to country, "timezone" to timezone))
    suspend fun setReportingCurrency(s: SettingsDto, code: String) = remote.update("user_settings", s.id, s.version, row("reporting_currency" to code))
    suspend fun setTheme(s: SettingsDto, theme: String) = remote.update("user_settings", s.id, s.version, row("theme" to theme))
    suspend fun setAiOptIn(s: SettingsDto, on: Boolean) = remote.update("user_settings", s.id, s.version, row("ai_insights_opt_in" to on))
    suspend fun setQuietHours(s: SettingsDto, start: String?, end: String?) =
        remote.update("user_settings", s.id, s.version, row("quiet_hours_start" to start, "quiet_hours_end" to end))

    // ------------------------------------------------------------------ reports (server RPCs)
    suspend fun cashFlow(from: LocalDate, to: LocalDate) = remote.rpcList<CashFlowDto>("cash_flow_summary", row("p_from" to from.toString(), "p_to" to to.toString()))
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
    suspend fun invitations(householdId: String) = remote.list<InvitationDto>("household_invitations", live = false) { eq("household_id", householdId) }
    suspend fun sharedExpenses(householdId: String) = remote.list<SharedExpenseDto>("shared_expenses", orderBy = "expense_date", ascending = false) { eq("household_id", householdId) }

    suspend fun createHousehold(name: String, currency: String): String {
        val id = Remote.newId()
        remote.insert("households", row("id" to id, "name" to name, "base_currency" to currency))
        return id
    }

    /** Email invitation (no SMS). Returns the one-time token; the email itself is sent by /v1/household-invite. */
    suspend fun invite(householdId: String, email: String, role: String): String =
        remote.rpc("create_household_invitation", row("p_household_id" to householdId, "p_email" to email.trim().lowercase(), "p_role" to role)).jsonPrimitive.content

    suspend fun acceptInvitation(token: String): String = remote.rpc("accept_household_invitation", row("p_token" to token.trim())).jsonPrimitive.content

    suspend fun addSharedExpense(householdId: String, description: String, amount: BigDecimal, currency: String, date: LocalDate, splitMethod: String = "equal") {
        remote.insert("shared_expenses", row("id" to Remote.newId(), "household_id" to householdId, "paid_by" to remote.userId, "description" to description,
            "amount" to amount, "currency_code" to currency, "expense_date" to date.toString(), "split_method" to splitMethod))
    }

    // ------------------------------------------------------------------ document vault (private bucket, signed URLs 1 h)
    suspend fun documents() = remote.list<DocumentDto>("documents", orderBy = "created_at", ascending = false)

    suspend fun uploadDocument(title: String, type: String, mime: String, bytes: ByteArray, expiresOn: LocalDate?, notes: String?, bucket: String = "documents"): String {
        val uid = remote.userId ?: throw IllegalArgumentException("not_authenticated")
        val id = Remote.newId()
        val ext = when (mime) { "application/pdf" -> "pdf"; "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
        val path = "$uid/$id.$ext"   // storage policies only allow the user's own folder
        remote.client.storage.from(bucket).upload(path, bytes) { upsert = false }
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        remote.insert("documents", row("id" to id, "title" to title, "doc_type" to type, "storage_bucket" to bucket, "storage_path" to path,
            "mime_type" to mime, "size_bytes" to bytes.size, "sha256" to sha, "expires_on" to expiresOn?.toString(), "notes" to notes))
        return id
    }

    suspend fun documentUrl(d: DocumentDto): String = remote.client.storage.from(d.storageBucket).createSignedUrl(d.storagePath, 1.hours)
    suspend fun deleteDocument(d: DocumentDto) = remote.softDelete("documents", d.id, d.version)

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

}
