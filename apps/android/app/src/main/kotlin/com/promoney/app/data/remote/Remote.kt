package com.promoney.app.data.remote

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.PostgrestFilterBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Small, uniform access to PostgREST. Row Level Security authorises every call
 * with the user's JWT; nothing here bypasses it.
 *  - inserts use client-generated UUIDs and ignore duplicates (idempotent replays)
 *  - updates always send the version being edited (stale → version_conflict)
 *  - deletes are soft (deleted_at) — clients have no DELETE privilege
 */
@Singleton
class Remote @Inject constructor(val client: SupabaseClient) {
    val userId: String? get() = client.auth.currentUserOrNull()?.id
    val userEmail: String? get() = client.auth.currentUserOrNull()?.email

    suspend inline fun <reified T : Any> list(
        table: String,
        columns: String = "*",
        live: Boolean = true,
        orderBy: String? = null,
        ascending: Boolean = true,
        limit: Long? = null,
        crossinline filter: PostgrestFilterBuilder.() -> Unit = {},
    ): List<T> = client.from(table).select(Columns.raw(columns)) {
        filter {
            if (live) exact("deleted_at", null)
            filter()
        }
        orderBy?.let { order(it, if (ascending) Order.ASCENDING else Order.DESCENDING) }
        limit?.let { limit(it) }
    }.decodeList<T>()

    suspend inline fun <reified T : Any> one(table: String, id: String, columns: String = "*"): T? =
        client.from(table).select(Columns.raw(columns)) { filter { eq("id", id) } }.decodeList<T>().firstOrNull()

    /** Idempotent insert: replays with the same id are ignored by the server. */
    suspend fun insert(table: String, row: JsonObject) {
        client.from(table).upsert(row) {
            onConflict = "id"
            ignoreDuplicates = true
        }
    }

    suspend fun update(table: String, id: String, version: Int, values: JsonObject) {
        val body = buildJsonObject {
            values.forEach { (k, v) -> put(k, v) }
            put("version", version)
        }
        client.from(table).update(body) { filter { eq("id", id) } }
    }

    suspend fun softDelete(table: String, id: String, version: Int) =
        update(table, id, version, buildJsonObject { put("deleted_at", Instant.now().toString()) })

    /**
     * Calls a database function. Functions that return nothing (void) answer with an empty body:
     * that is success, not an error, so it comes back as JsonNull instead of failing to parse.
     */
    suspend fun rpc(name: String, params: JsonObject = JsonObject(emptyMap())): JsonElement {
        val body = client.postgrest.rpc(name, params).data
        return if (body.isBlank()) kotlinx.serialization.json.JsonNull else AppJson.parseToJsonElement(body)
    }

    suspend inline fun <reified T : Any> rpcList(name: String, params: JsonObject = JsonObject(emptyMap())): List<T> =
        client.postgrest.rpc(name, params).decodeList<T>()

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
    }
}

/** JSON helpers: money always as exact strings. */
fun money(v: BigDecimal?): JsonElement = if (v == null) kotlinx.serialization.json.JsonNull else JsonPrimitive(v.toPlainString())

fun row(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
    pairs.forEach { (k, v) ->
        when (v) {
            null -> put(k, kotlinx.serialization.json.JsonNull)
            is BigDecimal -> put(k, money(v))
            is String -> put(k, v)
            is Number -> put(k, v)
            is Boolean -> put(k, v)
            is JsonElement -> put(k, v)
            is List<*> -> put(k, kotlinx.serialization.json.JsonArray(v.map { e ->
                when (e) { is Number -> JsonPrimitive(e); is String -> JsonPrimitive(e); else -> JsonPrimitive(e.toString()) }
            }))
            else -> put(k, v.toString())
        }
    }
}
