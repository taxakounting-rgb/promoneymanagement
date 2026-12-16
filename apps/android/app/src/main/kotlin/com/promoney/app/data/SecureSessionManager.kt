package com.promoney.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the Supabase session (access + refresh token) in
 * EncryptedSharedPreferences whose master key lives in the Android Keystore.
 * Never in plain SharedPreferences, never in backups (see data_extraction_rules).
 */
@Singleton
class SecureSessionManager @Inject constructor(
    @ApplicationContext private val context: Context,
) : SessionManager {
    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences by lazy {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            context,
            "promoney_secure_session",
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override suspend fun saveSession(session: UserSession) = withContext(Dispatchers.IO) {
        prefs.edit { putString(KEY, json.encodeToString(UserSession.serializer(), session)) }
    }

    override suspend fun loadSession(): UserSession? = withContext(Dispatchers.IO) {
        prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString(UserSession.serializer(), it) }.getOrNull() }
    }

    override suspend fun deleteSession() = withContext(Dispatchers.IO) {
        prefs.edit { remove(KEY) }
    }

    private companion object { const val KEY = "session" }
}
