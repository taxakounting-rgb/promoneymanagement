package com.promoney.app.security

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.promoney.core.security.PinLockoutPolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App PIN (4 or 6 digits; the user picks the length). Stored only as a salted PBKDF2 hash in
 * EncryptedSharedPreferences (Android Keystore master key). The failure counter
 * and lockout deadline are persisted, so killing the app does not reset them.
 * Policy (shared with iOS): 5 failures → 30 s lockout (doubling), 10 → account locked on this device.
 */
@Singleton
class PinStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs: SharedPreferences by lazy {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context, "promoney_secure_pin", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    val hasPin: Boolean get() = prefs.contains(HASH)

    /**
     * Digits in the saved PIN, so the lock screen opens as soon as that many are typed.
     * Null for a PIN saved before the length was kept (it is learnt at the next correct entry).
     */
    val pinLength: Int? get() = prefs.getInt(LEN, 0).takeIf { it in 4..6 }

    fun setPin(pin: String) {
        require(pin.matches(Regex("^([0-9]{4}|[0-9]{6})$"))) { "invalid_pin" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit {
            putString(SALT, salt.toHex()); putString(HASH, hash(pin, salt).toHex()); putInt(LEN, pin.length)
            putInt(FAILS, 0); putLong(UNTIL, 0)
        }
    }

    fun clearPin() = prefs.edit { remove(HASH); remove(SALT); remove(LEN); putInt(FAILS, 0); putLong(UNTIL, 0) }

    fun record() = PinLockoutPolicy.Record(prefs.getInt(FAILS, 0), prefs.getLong(UNTIL, 0))

    fun check(now: Long = System.currentTimeMillis()) = PinLockoutPolicy.check(record(), now)

    /** Verifies the PIN and applies the lockout policy. */
    fun verify(pin: String, now: Long = System.currentTimeMillis()): PinLockoutPolicy.Decision {
        val gate = check(now)
        if (gate != PinLockoutPolicy.Decision.Allowed) return gate
        val salt = prefs.getString(SALT, null)?.fromHex() ?: return PinLockoutPolicy.Decision.Allowed
        val expected = prefs.getString(HASH, null)?.fromHex() ?: return PinLockoutPolicy.Decision.Allowed
        if (MessageDigest.isEqual(hash(pin, salt), expected)) {
            val ok = PinLockoutPolicy.onSuccess()
            prefs.edit { putInt(FAILS, ok.failedAttempts); putLong(UNTIL, ok.lockedUntilEpochMs); if (!prefs.contains(LEN)) putInt(LEN, pin.length) }
            return PinLockoutPolicy.Decision.Allowed
        }
        val (rec, decision) = PinLockoutPolicy.onFailure(record(), now)
        prefs.edit { putInt(FAILS, rec.failedAttempts); putLong(UNTIL, rec.lockedUntilEpochMs) }
        return if (decision == PinLockoutPolicy.Decision.Allowed) PinLockoutPolicy.Decision.TemporarilyLocked(0) else decision
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)).encoded

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    private fun String.fromHex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private companion object {
        const val HASH = "pin_hash"; const val SALT = "pin_salt"; const val FAILS = "pin_failures"; const val UNTIL = "pin_locked_until"; const val LEN = "pin_length"
    }
}
