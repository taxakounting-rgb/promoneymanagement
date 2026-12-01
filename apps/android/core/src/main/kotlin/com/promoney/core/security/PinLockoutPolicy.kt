package com.promoney.core.security

/**
 * App PIN brute-force policy (same on Android and iOS):
 *  * 1–4 failures: retry immediately.
 *  * 5–9 failures: 30-second lockout after the 5th, doubling after each
 *    further failure (30 s, 60 s, 120 s, …, capped at 15 min).
 *  * 10 failures: the app account on this device is LOCKED. The PIN can no
 *    longer unlock it; the user must sign in again with email + password,
 *    the device session is revoked, and a security notification is sent
 *    (see docs/planning/open-decisions.md D-02 for why this is not a global
 *    server-side lock).
 * A correct PIN resets the counter. The counter and lockout deadline are
 * persisted in encrypted storage so killing the app does not reset them.
 */
object PinLockoutPolicy {
    const val SOFT_LOCK_AT = 5
    const val HARD_LOCK_AT = 10
    const val BASE_LOCKOUT_MS = 30_000L
    const val MAX_LOCKOUT_MS = 15 * 60_000L

    sealed interface Decision {
        data object Allowed : Decision
        data class TemporarilyLocked(val untilEpochMs: Long) : Decision
        data object AccountLocked : Decision
    }

    data class Record(val failedAttempts: Int = 0, val lockedUntilEpochMs: Long = 0L)

    /** May the user try a PIN now? */
    fun check(r: Record, nowMs: Long): Decision = when {
        r.failedAttempts >= HARD_LOCK_AT -> Decision.AccountLocked
        r.lockedUntilEpochMs > nowMs -> Decision.TemporarilyLocked(r.lockedUntilEpochMs)
        else -> Decision.Allowed
    }

    /** Record a wrong PIN; returns the new record and what the UI must do. */
    fun onFailure(r: Record, nowMs: Long): Pair<Record, Decision> {
        val attempts = r.failedAttempts + 1
        if (attempts >= HARD_LOCK_AT) return Record(attempts, 0L) to Decision.AccountLocked
        if (attempts < SOFT_LOCK_AT) return Record(attempts, 0L) to Decision.Allowed
        val doublings = attempts - SOFT_LOCK_AT
        val duration = minOf(BASE_LOCKOUT_MS shl doublings, MAX_LOCKOUT_MS)
        val until = nowMs + duration
        return Record(attempts, until) to Decision.TemporarilyLocked(until)
    }

    fun onSuccess(): Record = Record()
}
