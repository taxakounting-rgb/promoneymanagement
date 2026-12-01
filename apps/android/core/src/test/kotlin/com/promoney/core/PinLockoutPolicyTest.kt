package com.promoney.core

import com.promoney.core.security.PinLockoutPolicy
import com.promoney.core.security.PinLockoutPolicy.Decision
import com.promoney.core.security.PinLockoutPolicy.Record
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PinLockoutPolicyTest {
    @Test
    fun `5 failures lock for 30 seconds, 10 lock the account`() {
        var r = Record()
        val now = 1_000_000L
        repeat(4) {
            val (next, d) = PinLockoutPolicy.onFailure(r, now)
            assertEquals(Decision.Allowed, d); r = next
        }
        val (fifth, d5) = PinLockoutPolicy.onFailure(r, now)
        assertEquals(Decision.TemporarilyLocked(now + 30_000), d5)
        assertEquals(Decision.TemporarilyLocked(now + 30_000), PinLockoutPolicy.check(fifth, now + 29_999))
        assertEquals(Decision.Allowed, PinLockoutPolicy.check(fifth, now + 30_000))
        r = fifth
        val (sixth, d6) = PinLockoutPolicy.onFailure(r, now)
        assertEquals(Decision.TemporarilyLocked(now + 60_000), d6)
        r = sixth
        repeat(3) { r = PinLockoutPolicy.onFailure(r, now).first }
        assertEquals(9, r.failedAttempts)
        val (tenth, d10) = PinLockoutPolicy.onFailure(r, now)
        assertEquals(Decision.AccountLocked, d10)
        assertEquals(Decision.AccountLocked, PinLockoutPolicy.check(tenth, now + 10 * 60 * 60_000))
    }

    @Test
    fun `success resets`() {
        assertEquals(Record(), PinLockoutPolicy.onSuccess())
    }
}
