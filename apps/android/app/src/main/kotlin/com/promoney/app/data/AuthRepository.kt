package com.promoney.app.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val supabase: SupabaseClient,
    private val sync: com.promoney.app.data.sync.SyncEngine,
) {
    val sessionStatus: StateFlow<SessionStatus> get() = supabase.auth.sessionStatus

    /**
     * v3 direct signup. With "Confirm email" off in Supabase Auth the user is
     * signed in immediately; returns false only if the server still requires
     * confirmation (misconfiguration, surfaced to the user).
     */
    suspend fun signUp(name: String, email: String, password: String): Boolean {
        if (!signupsOpen()) throw IllegalArgumentException("signups_closed")
        val user = try {
            supabase.auth.signUpWith(Email, redirectUrl = REDIRECT_VERIFY) {
                this.email = email
                this.password = password
                data = buildJsonObject { put("display_name", name); put("platform", "android") }   // read by on_auth_user_created; platform: sign-up switch applies to Android only
            }
        } catch (t: io.github.jan.supabase.exceptions.RestException) {
            // Closed in the admin panel after the check above: Supabase only says "Database error saving new user".
            if (ErrorCodes.from(t) != "user_exists" && !signupsOpen()) throw IllegalArgumentException("signups_closed")
            throw t
        }
        val hasSession = supabase.auth.currentSessionOrNull() != null
        // With "Confirm email" on, Supabase answers an existing email with a stand-in user that has no identities.
        if (!hasSession && user != null && user.identities?.isEmpty() == true) throw IllegalArgumentException("user_exists")
        return hasSession
    }

    /** The admin panel can close sign-ups; unknown (offline, older server) counts as open. */
    private suspend fun signupsOpen(): Boolean = runCatching {
        val cfg = supabase.postgrest.rpc("app_public_config").data
        (com.promoney.app.data.remote.AppJson.parseToJsonElement(cfg) as? kotlinx.serialization.json.JsonObject)
            ?.get("signups_open")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } != "false"
    }.getOrDefault(true)

    suspend fun signIn(email: String, password: String) {
        supabase.auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
    }

    /** Email LINK (not a code) that opens the app's set-new-password screen. */
    suspend fun sendPasswordReset(email: String) {
        supabase.auth.resetPasswordForEmail(email, redirectUrl = REDIRECT_RESET)
    }

    suspend fun updatePassword(newPassword: String) {
        supabase.auth.updateUser { password = newPassword }
    }

    /** Optional verification: emails a sign-in link; returning through it marks the email verified. */
    suspend fun sendVerificationLink() {
        val email = supabase.auth.currentUserOrNull()?.email ?: return
        supabase.auth.signInWith(OTP, redirectUrl = REDIRECT_VERIFY) {
            this.email = email
            createUser = false
        }
    }

    /** Called after returning through the emailed link; the database checks the session's amr claim. */
    suspend fun markEmailVerified() {
        supabase.postgrest.rpc("mark_email_verified")
    }

    /** Signs out and wipes the local cache + outbox (unsynced changes are lost — the UI warns first). */
    suspend fun signOut() {
        runCatching { supabase.auth.signOut() }
        // If the server call failed (offline, or the account was just deleted) the saved session must still go.
        runCatching { supabase.auth.clearSession() }
        runCatching { sync.wipe() }
    }

    /** 10th wrong PIN: revoke this device's session and wipe local data (D-02). */
    suspend fun lockAccountOnDevice() {
        runCatching { supabase.auth.signOut(io.github.jan.supabase.auth.SignOutScope.LOCAL) }
        sync.wipe()
    }

    companion object {
        const val REDIRECT_VERIFY = "promoney://auth-callback?verify=1"
        const val REDIRECT_RESET = "promoney://auth-callback?next=reset"
    }
}
