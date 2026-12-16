package com.promoney.core.sync

import kotlin.random.Random

/**
 * Pure rules of the offline outbox (docs/architecture/sync-state-machine.md §2).
 * The Room + WorkManager engine on Android drives entries through these states.
 */
object Outbox {
    enum class State { PENDING, IN_FLIGHT, CONFIRMED, CONFLICT, PARKED, REJECTED, DISCARDED }

    sealed interface Response {
        data object Success : Response                 // 2xx, including an idempotent replay
        data object Conflict : Response                // 409 version_conflict
        data class Transient(val retryAfterSeconds: Long? = null) : Response   // network / 5xx / 429
        data class Rejected(val code: String) : Response                       // 400 / 422
        data object Unauthorized : Response            // 401 after refresh failed
    }

    /** Outcome for an IN_FLIGHT entry. */
    fun onResponse(r: Response): State = when (r) {
        Response.Success -> State.CONFIRMED
        Response.Conflict -> State.CONFLICT
        is Response.Transient, Response.Unauthorized -> State.PENDING
        is Response.Rejected -> State.REJECTED
    }

    /** After an app restart nothing is in flight any more; idempotency makes the resend safe. */
    fun onRestart(s: State): State = if (s == State.IN_FLIGHT) State.PENDING else s

    fun isRetriedAutomatically(s: State) = s == State.PENDING || s == State.IN_FLIGHT
    fun needsUser(s: State) = s == State.PARKED || s == State.REJECTED
    fun isTerminal(s: State) = s == State.CONFIRMED || s == State.DISCARDED

    /** v3 backoff: 1 s, 2 s, 4 s, 8 s, … capped at 60 s, ±20 % jitter; Retry-After wins when longer. */
    fun backoffMillis(attempt: Int, retryAfterSeconds: Long? = null, random: Random = Random.Default): Long {
        val base = minOf(60_000L, 1_000L shl minOf(attempt.coerceAtLeast(0), 6))
        val jitter = (base * 0.2 * (random.nextDouble() * 2 - 1)).toLong()
        val computed = (base + jitter).coerceAtLeast(0)
        val serverAsk = (retryAfterSeconds ?: 0) * 1000
        return maxOf(computed, serverAsk)
    }

    /** Last-write-wins for non-financial fields only (financial conflicts are parked — D-03). */
    val FINANCIAL_FIELDS = setOf("amount", "account_amount", "currency_code", "account_id", "kind", "txn_date", "status", "category_id")

    data class MergeResult(val merged: Map<String, Any?>?, val parkedFields: Set<String>)

    /**
     * Three-way merge: base B (what the client edited from), server S, client C.
     * Disjoint changes merge; the same non-financial field goes to the newer edit
     * ([clientIsNewer] = client edited_at > server updated_at); the same financial
     * field changed differently is never auto-resolved.
     */
    fun merge(base: Map<String, Any?>, server: Map<String, Any?>, client: Map<String, Any?>, clientIsNewer: Boolean = true): MergeResult {
        val clientChanged = client.keys.filter { client[it] != base[it] }.toSet()
        val serverChanged = server.keys.filter { server[it] != base[it] }.toSet()
        val both = clientChanged intersect serverChanged
        val financialClash = both.filter { it in FINANCIAL_FIELDS && client[it] != server[it] }.toSet()
        if (financialClash.isNotEmpty()) return MergeResult(null, financialClash)
        val merged = server.toMutableMap()
        clientChanged.filter { it !in both || clientIsNewer }.forEach { merged[it] = client[it] }
        return MergeResult(merged, emptySet())
    }
}
