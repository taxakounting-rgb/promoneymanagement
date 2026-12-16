package com.promoney.app.data.sync

import com.promoney.app.data.ErrorCodes
import com.promoney.app.data.local.AppDatabase
import com.promoney.app.data.local.KvEntity
import com.promoney.app.data.local.OutboxEntity
import com.promoney.app.data.local.toEntity
import com.promoney.app.data.remote.AccountBalanceDto
import com.promoney.app.data.remote.AccountDto
import com.promoney.app.data.remote.CategoryDto
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.remote.TransactionDto
import com.promoney.core.sync.Outbox
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import androidx.room.withTransaction

/**
 * Implements docs/architecture/sync-state-machine.md on Android:
 * push the outbox (oldest first, idempotent, version-checked), resolve
 * conflicts with the pure rules in :core Outbox, then pull the commit-ordered
 * change feed (public.sync_pull) and refresh balances.
 */
@Singleton
class SyncEngine @Inject constructor(
    private val db: AppDatabase,
    private val remote: Remote,
) {
    sealed interface Status {
        data object Idle : Status
        data object Syncing : Status
        data class Offline(val pending: Int) : Status
        data class Error(val code: String, val retryAt: Long?) : Status
        data object AuthRequired : Status
    }

    private val mutex = Mutex()
    private val ownerMutex = Mutex()
    /** Bumped by [wipe]: a sync cycle that started before it must not write anything afterwards. */
    @Volatile private var generation = 0
    private var cycleGeneration = 0
    private class StaleSync : RuntimeException("local data was wiped during sync")
    private fun ensureCurrent() { if (cycleGeneration != generation) throw StaleSync() }
    /** Rows pushed or pulled in the current cycle. */
    private var touched = 0
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val json = com.promoney.app.data.remote.AppJson

    val lastSyncedAt = db.kv().observe(KEY_LAST_SYNC)

    /** One full cycle. Returns true when everything that can be synced was synced. */
    suspend fun syncOnce(): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        // Never send or pull until this phone's data is known to belong to the signed-in account.
        if (remote.userId != null && ensureOwner() == OwnerCheck.UNVERIFIED) return@withContext false
        // "Clear all data" on any phone: copies made before it are dropped, unsent changes included.
        remote.userId?.let { uid -> clearedSince(uid)?.let { afterClear(uid, it) } }
        mutex.withLock { syncLocked() }
    }

    // Runs off the main thread: parsing and saving pulled rows never blocks the UI (smooth start-up).
    private suspend fun syncLocked(): Boolean {
        if (remote.userId == null) return false
        cycleGeneration = generation
        _status.value = Status.Syncing
        return try {
            db.outbox().resetInFlight()   // after a crash nothing is in flight (idempotency makes resend safe)
            db.outbox().unparkConflicts()
            repairAccountAmount()
            touched = 0
            ensureCurrent()
            val pushedAll = push()
            pull()
            refreshBalances()
            db.kv().put(KvEntity(KEY_LAST_SYNC, Instant.now().toString()))
            _status.value = if (pushedAll) Status.Idle else Status.Error("retrying", db.outbox().nextAttempt())
            // Something was pushed or pulled: server totals (net worth, budgets…) changed, so open screens reload.
            if (touched > 0) com.promoney.app.data.DataBus.changed()
            pushedAll
        } catch (c: CancellationException) {
            throw c
        } catch (s: StaleSync) {
            _status.value = Status.Idle
            false
        } catch (t: Throwable) {
            val code = ErrorCodes.from(t)
            _status.value = when (code) {
                "network" -> Status.Offline(pendingCount())
                "not_authenticated" -> Status.AuthRequired
                else -> Status.Error(code, db.outbox().nextAttempt())
            }
            false
        }
    }

    /**
     * Edits saved by 0.7.0 and earlier sent a new amount without account_amount, which the server
     * refuses (account_amount_mismatch). Add the matching account_amount and send them again.
     */
    private suspend fun repairAccountAmount() {
        for (e in db.outbox().stuckWith("account_amount_mismatch")) {
            if (e.op != "update" || e.target != "transactions") continue
            val body = json.parseToJsonElement(e.payload).jsonObject
            val local = db.ledger().transaction(e.recordId)
            val amount = body["amount"] ?: local?.amount?.let { kotlinx.serialization.json.JsonPrimitive(java.math.BigDecimal(it)) } ?: continue
            val accountId = (body["account_id"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: local?.accountId
            val sameCurrency = local != null && accountId != null && db.ledger().account(accountId)?.currencyCode == local.currencyCode
            if (!sameCurrency) continue
            val fixed = kotlinx.serialization.json.JsonObject(body + ("account_amount" to amount))
            db.outbox().upsert(e.copy(payload = fixed.toString(), state = Outbox.State.PENDING.name, attempts = 0, nextAttemptAt = 0, errorCode = null))
        }
    }

    private suspend fun pendingCount() = db.outbox().ready(Long.MAX_VALUE, 10_000).size

    // ---------------------------------------------------------------- push
    private suspend fun push(): Boolean {
        var allOk = true
        while (true) {
            val batch = db.outbox().ready(System.currentTimeMillis())
            if (batch.isEmpty()) break
            for (e in batch) {
                ensureCurrent()
                db.outbox().upsert(e.copy(state = Outbox.State.IN_FLIGHT.name))
                val response = execute(e)
                when (val state = Outbox.onResponse(response)) {
                    Outbox.State.CONFIRMED -> {
                        touched++
                        db.outbox().delete(e.entryId)
                        if (db.outbox().openFor(e.recordId) == 0) db.ledger().confirm(e.recordId)
                    }
                    Outbox.State.CONFLICT -> resolveConflict(e)
                    Outbox.State.REJECTED -> {
                        db.outbox().upsert(e.copy(state = state.name, errorCode = (response as Outbox.Response.Rejected).code))
                        allOk = false
                    }
                    else -> {   // transient / unauthorised: back off and stop this cycle
                        val retryAfter = (response as? Outbox.Response.Transient)?.retryAfterSeconds
                        db.outbox().upsert(e.copy(state = Outbox.State.PENDING.name, attempts = e.attempts + 1,
                            nextAttemptAt = System.currentTimeMillis() + Outbox.backoffMillis(e.attempts, retryAfter)))
                        if (response == Outbox.Response.Unauthorized) throw IllegalArgumentException("not_authenticated")
                        throw IOException("transient")
                    }
                }
            }
        }
        return allOk
    }

    private suspend fun execute(e: OutboxEntity): Outbox.Response = try {
        val body = json.parseToJsonElement(e.payload).jsonObject
        when (e.op) {
            "insert" -> remote.insert(e.target, body)
            "update" -> remote.update(e.target, e.recordId, e.version ?: 1, body)
            "delete" -> remote.softDelete(e.target, e.recordId, e.version ?: 1)
            "rpc" -> remote.rpc(e.target, body)
        }
        Outbox.Response.Success
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        classify(t)
    }

    private fun classify(t: Throwable): Outbox.Response {
        val msg = t.message.orEmpty()
        return when {
            msg.contains("version_conflict") -> Outbox.Response.Conflict
            t is HttpRequestException || t is IOException -> Outbox.Response.Transient()
            t is RestException && t.statusCode == 401 -> Outbox.Response.Unauthorized
            t is RestException && (t.statusCode == 429 || t.statusCode >= 500) -> Outbox.Response.Transient()
            else -> Outbox.Response.Rejected(ErrorCodes.from(t))
        }
    }

    /**
     * 409 (the row changed on the server since this device last saw it): your edit is applied on top of the
     * latest server version. Fields you did not touch keep the server's values, fields you changed take yours —
     * no "needs your decision" step. Deleted-on-server rows and repeated clashes are the only things parked.
     */
    private suspend fun resolveConflict(e: OutboxEntity) {
        if ((e.op != "update" && e.op != "delete") || e.attempts >= 5) {
            db.outbox().upsert(e.copy(state = Outbox.State.PARKED.name, errorCode = "version_conflict")); return
        }
        val server = remote.client.postgrestRow(e.target, e.recordId)
        val deleted = server == null || (server["deleted_at"] != null && server["deleted_at"] !is JsonNull)
        if (deleted) {
            if (e.op == "delete") { db.outbox().delete(e.entryId); db.ledger().confirm(e.recordId); return }   // already gone: done
            db.outbox().upsert(e.copy(state = Outbox.State.PARKED.name, errorCode = "deleted_on_server")); return
        }
        val serverVersion = server!!["version"]?.jsonPrimitive?.long?.toInt() ?: 1
        db.outbox().upsert(e.copy(state = Outbox.State.PENDING.name, version = serverVersion, attempts = e.attempts + 1, nextAttemptAt = 0,
            base = if (e.op == "update") server.toString() else e.base, errorCode = null))
    }

    private fun JsonObject.flat(): Map<String, Any?> = mapValues { (_, v) -> if (v is JsonPrimitive) v.contentOrNull else v.toString() }

    // ---------------------------------------------------------------- pull
    private suspend fun pull() {
        val uid = remote.userId ?: return
        val key = "cursor:$uid"
        var cursor = db.kv().get(key)?.toLongOrNull() ?: 0L
        while (true) {
            val page = remote.rpc("sync_pull", kotlinx.serialization.json.buildJsonObject {
                put("p_cursor", JsonPrimitive(cursor)); put("p_limit", JsonPrimitive(500))
            }).jsonObject
            val changes = page["changes"]?.jsonArray ?: JsonArray(emptyList())
            val next = page["next_cursor"]?.jsonPrimitive?.long ?: cursor
            db.withTransaction {
                ensureCurrent()   // inside the transaction: either it commits before a wipe, or it sees the wipe and writes nothing
                for (c in changes) apply(c.jsonObject)
                db.kv().put(KvEntity(key, next.toString()))   // cursor moves only with its data (invariant 5)
            }
            cursor = next
            touched += changes.size
            if (page["has_more"]?.jsonPrimitive?.boolean != true) break
        }
    }

    private suspend fun apply(change: JsonObject) {
        val table = change["table"]?.jsonPrimitive?.contentOrNull ?: return
        val row = change["row"]?.jsonObject ?: return
        val id = row["id"]?.jsonPrimitive?.contentOrNull ?: return
        val deleted = row["deleted_at"].let { it != null && it !is JsonNull }
        when (table) {
            "transactions" -> {
                if (db.outbox().openFor(id) > 0) return   // never overwrite a pending local edit (invariant 4)
                if (deleted) db.ledger().deleteTransaction(id)
                else db.ledger().upsertTransactions(listOf(json.decodeFromJsonElement<TransactionDto>(row).toEntity()))
            }
            "accounts" -> {
                if (deleted) db.ledger().deleteAccount(id) else {
                    val dto = json.decodeFromJsonElement<AccountDto>(row)
                    val bal = db.ledger().account(id)?.serverBalance ?: dto.openingBalance.toPlainString()
                    db.ledger().upsertAccounts(listOf(dto.toEntity(bal)))
                }
            }
            "categories" -> if (deleted) db.ledger().deleteCategory(id) else db.ledger().upsertCategories(listOf(json.decodeFromJsonElement<CategoryDto>(row).toEntity()))
        }
    }

    private suspend fun refreshBalances() {
        val rows = remote.list<AccountBalanceDto>("account_balances", live = false)
        db.withTransaction {
            ensureCurrent()
            rows.forEach { db.ledger().setBalance(it.accountId, it.balance.toPlainString()) }
        }
    }

    /** User chose "retry" on a parked/rejected change. */
    suspend fun retry(entryId: String) {
        val e = db.outbox().get(entryId) ?: return
        db.outbox().upsert(e.copy(state = Outbox.State.PENDING.name, attempts = 0, nextAttemptAt = 0, errorCode = null))
    }

    /** User chose "keep theirs / discard mine": drop the change and restore the server's row locally. */
    suspend fun discard(entryId: String) {
        val e = db.outbox().get(entryId) ?: return
        db.outbox().delete(entryId)
        if (e.target == "transactions" || e.op == "rpc") {
            val server = runCatching { remote.client.postgrestRow("transactions", e.recordId) }.getOrNull()
            if (server == null || (server["deleted_at"] != null && server["deleted_at"] !is JsonNull)) db.ledger().deleteTransaction(e.recordId)
            else db.ledger().upsertTransactions(listOf(json.decodeFromJsonElement<TransactionDto>(server).toEntity()))
        }
    }

    /**
     * Wipes local data (sign-out, account deleted, another account signs in, or the 10th failed PIN).
     * A sync still running for the previous account stops before writing anything more.
     */
    suspend fun wipe() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        generation++
        com.promoney.app.data.LoadCache.clear()
        // Give a running cycle a moment to notice and stop; its writes are refused either way.
        kotlinx.coroutines.withTimeoutOrNull(3_000) { mutex.withLock { } }
        db.clearAllTables()
        com.promoney.app.data.LoadCache.clear()
    }

    /**
     * The data on this phone belongs to one account. It is checked before anything is shown or synced:
     *  - a different account than the one recorded  -> wiped;
     *  - no account recorded (data from an older version) -> the server is asked whether the local
     *    accounts are visible to the signed-in user; if none are, the data belongs to someone else and
     *    is wiped, unsent changes included (they could never be sent under this account anyway);
     *  - the server cannot be reached to decide -> UNVERIFIED: nothing is wiped or synced yet.
     */
    suspend fun ensureOwner(newAccount: Boolean = false): OwnerCheck = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        ownerMutex.withLock { checkOwner(newAccount) }
    }

    private suspend fun checkOwner(newAccount: Boolean): OwnerCheck {
        val uid = remote.userId ?: return OwnerCheck.SAME
        val owner = db.kv().get(KEY_OWNER)
        if (owner == uid) return OwnerCheck.SAME
        // A brand-new account owns nothing on this phone yet; another account recorded is never kept.
        if (owner != null || newAccount) {
            wipe(); db.kv().put(KvEntity(KEY_OWNER, uid))
            return OwnerCheck.OTHER_ACCOUNT_WIPED
        }
        val local = db.ledger().accounts().map { it.id }
        if (local.isEmpty()) {
            // Nothing to show from anyone; leftovers (outbox, notifications) still go.
            wipe(); db.kv().put(KvEntity(KEY_OWNER, uid))
            return OwnerCheck.SAME
        }
        val mine = run {
            val seen = runCatching { visibleAccounts(local.take(100)) }.getOrElse { e ->
                if (e is CancellationException) throw e
                return OwnerCheck.UNVERIFIED
            }
            seen.isNotEmpty()
        }
        if (!mine) wipe()
        db.kv().put(KvEntity(KEY_OWNER, uid))
        return if (mine) OwnerCheck.SAME else OwnerCheck.UNKNOWN_WIPED
    }

    /**
     * When the user last used "Clear all data", if this phone has not caught up with it yet (null otherwise,
     * and when the server cannot be asked: the check simply runs again on the next sync).
     */
    private suspend fun clearedSince(uid: String): String? {
        val server = runCatching {
            val res = remote.client.from("profiles").select(io.github.jan.supabase.postgrest.query.Columns.raw("data_cleared_at")) { filter { eq("id", uid) } }
            ((Json.parseToJsonElement(res.data) as? JsonArray)?.firstOrNull()?.jsonObject?.get("data_cleared_at") as? JsonPrimitive)?.contentOrNull
        }.getOrNull() ?: return null
        return server.takeIf { db.kv().get(clearedKey(uid)) != it }
    }

    /** After "Clear all data" (here or on another phone): this phone starts again from the server's fresh state. */
    suspend fun afterClear(uid: String, clearedAt: String) {
        wipe()
        db.kv().put(KvEntity(KEY_OWNER, uid))
        db.kv().put(KvEntity(clearedKey(uid), clearedAt))
    }

    private fun clearedKey(uid: String) = "data_cleared:$uid"

    /** Which of these account ids the signed-in user can see on the server (deleted ones included). */
    private suspend fun visibleAccounts(ids: List<String>): Set<String> {
        val res = remote.client.from("accounts").select(io.github.jan.supabase.postgrest.query.Columns.raw("id")) {
            filter { isIn("id", ids) }
        }
        return (Json.parseToJsonElement(res.data) as? JsonArray).orEmpty()
            .mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }.toSet()
    }

    enum class OwnerCheck { SAME, UNKNOWN_WIPED, OTHER_ACCOUNT_WIPED, UNVERIFIED }

    companion object {
        const val KEY_LAST_SYNC = "last_synced_at"
        const val KEY_OWNER = "data_owner_v2"
    }
}

/** Raw row as JSON (for conflict merges). */
suspend fun io.github.jan.supabase.SupabaseClient.postgrestRow(table: String, id: String): JsonObject? {
    val res = this.from(table).select { filter { eq("id", id) } }
    return (Json.parseToJsonElement(res.data) as? JsonArray)?.firstOrNull()?.jsonObject
}
