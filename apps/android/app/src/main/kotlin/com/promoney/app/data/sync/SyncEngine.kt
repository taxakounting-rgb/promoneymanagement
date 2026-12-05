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
    /** Rows pushed or pulled in the current cycle. */
    private var touched = 0
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val json = com.promoney.app.data.remote.AppJson

    val lastSyncedAt = db.kv().observe(KEY_LAST_SYNC)

    /** One full cycle. Returns true when everything that can be synced was synced. */
    suspend fun syncOnce(): Boolean = mutex.withLock {
        if (remote.userId == null) return false
        _status.value = Status.Syncing
        return try {
            db.outbox().resetInFlight()   // after a crash nothing is in flight (idempotency makes resend safe)
            touched = 0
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

    private suspend fun pendingCount() = db.outbox().ready(Long.MAX_VALUE, 10_000).size

    // ---------------------------------------------------------------- push
    private suspend fun push(): Boolean {
        var allOk = true
        while (true) {
            val batch = db.outbox().ready(System.currentTimeMillis())
            if (batch.isEmpty()) break
            for (e in batch) {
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

    /** 409: fetch the server row, three-way merge; money clashes are parked for the user (D-03). */
    private suspend fun resolveConflict(e: OutboxEntity) {
        if (e.op != "update" || e.base == null) {
            db.outbox().upsert(e.copy(state = Outbox.State.PARKED.name, errorCode = "version_conflict")); return
        }
        val server = remote.client.postgrestRow(e.target, e.recordId)
        if (server == null || server["deleted_at"] !is JsonNull && server["deleted_at"] != null) {
            db.outbox().upsert(e.copy(state = Outbox.State.PARKED.name, errorCode = "deleted_on_server")); return
        }
        val base = json.parseToJsonElement(e.base).jsonObject.flat()
        val client = base + json.parseToJsonElement(e.payload).jsonObject.flat()
        val merge = Outbox.merge(base, server.flat(), client)
        val serverVersion = server["version"]?.jsonPrimitive?.long?.toInt() ?: 1
        if (merge.merged == null) {
            db.outbox().upsert(e.copy(state = Outbox.State.PARKED.name, errorCode = "financial_field_conflict:" + merge.parkedFields.joinToString(",")))
        } else {
            val changed = json.parseToJsonElement(e.payload).jsonObject
            db.outbox().upsert(e.copy(state = Outbox.State.PENDING.name, version = serverVersion, attempts = 0, nextAttemptAt = 0,
                base = server.toString(), payload = changed.toString()))
        }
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
        rows.forEach { db.ledger().setBalance(it.accountId, it.balance.toPlainString()) }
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

    /** Wipes local data (sign-out of a different user, or the 10th failed PIN). */
    suspend fun wipe() = db.clearAllTables()

    companion object {
        const val KEY_LAST_SYNC = "last_synced_at"
    }
}

/** Raw row as JSON (for conflict merges). */
suspend fun io.github.jan.supabase.SupabaseClient.postgrestRow(table: String, id: String): JsonObject? {
    val res = this.from(table).select { filter { eq("id", id) } }
    return (Json.parseToJsonElement(res.data) as? JsonArray)?.firstOrNull()?.jsonObject
}
