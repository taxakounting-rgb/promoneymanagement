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
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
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
            markAndroid()
        }
}

const val PLATFORM_HEADER = "x-pm-platform"

/** Marks every request as coming from the Android app: admin switches (feature on/off) apply to Android only. */
@OptIn(io.github.jan.supabase.annotations.SupabaseInternal::class)   // httpConfig is the only hook for a default header; library pinned in libs.versions.toml
fun io.github.jan.supabase.SupabaseClientBuilder.markAndroid() {
    httpConfig { defaultRequest { header(PLATFORM_HEADER, "android") } }
}
