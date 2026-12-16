package com.promoney.app.di

import com.promoney.app.BuildConfig
import com.promoney.app.data.SecureSessionManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.github.jan.supabase.storage.Storage
import com.promoney.app.data.remote.AppJson
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SupabaseModule {
    /**
     * Only the PUBLIC anon key ships in the app. Every query is authorised by
     * Row Level Security with the signed-in user's JWT.
     */
    @Provides
    @Singleton
    fun supabase(sessionManager: SecureSessionManager): SupabaseClient =
        createSupabaseClient(supabaseUrl = BuildConfig.SUPABASE_URL, supabaseKey = BuildConfig.SUPABASE_ANON_KEY) {
            install(Auth) {
                this.sessionManager = sessionManager   // tokens in EncryptedSharedPreferences (Keystore-backed)
                flowType = FlowType.PKCE
                scheme = "promoney"
                host = "auth-callback"
                alwaysAutoRefresh = true               // 1 h access token, rotating refresh token
                autoLoadFromStorage = true
            }
            install(Postgrest)
            install(Storage)
            defaultSerializer = KotlinXSerializer(AppJson)
        }
}
