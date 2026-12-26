package com.promoney.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.promoney.app.data.AuthRepository
import com.promoney.app.data.local.AppDatabase
import com.promoney.app.data.remote.AppJson
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.sync.SyncEngine
import com.promoney.app.di.PLATFORM_HEADER
import com.promoney.app.di.markAndroid
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The server applies admin switches to the Android app only, so every Android request must say it is Android. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlatformMarkTest {
    private lateinit var ctx: Context
    private lateinit var db: AppDatabase
    private val seen = mutableListOf<HttpRequestData>()

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun client(body: String) = createSupabaseClient("https://test.supabase.co", "anon") {
        httpEngine = MockEngine { req -> seen += req; respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json")) }
        install(Auth) { sessionManager = MemorySessionManager(); codeVerifierCache = io.github.jan.supabase.auth.MemoryCodeVerifierCache(); autoLoadFromStorage = false; alwaysAutoRefresh = false }
        install(Postgrest)
        defaultSerializer = KotlinXSerializer(AppJson)
        markAndroid()
    }

    @Test fun databaseRequestsCarryTheAndroidHeader() = runTest {
        client("[]").from("bills").select()
        assertEquals("android", seen.single().headers[PLATFORM_HEADER])
    }

    @Test fun signUpMarksTheAccountAsAndroid() = runTest {
        val c = client("""{"id":"6b75382e-c398-4ddb-8804-d63db9c8edcf","aud":"authenticated","role":"authenticated","email":"sara@example.com","identities":[{"id":"x","user_id":"6b75382e-c398-4ddb-8804-d63db9c8edcf","identity_id":"x","provider":"email","identity_data":{},"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z","last_sign_in_at":"2026-12-01T00:00:00Z"}],"user_metadata":{},"app_metadata":{},"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z"}""")
        runCatching { AuthRepository(c, SyncEngine(db, Remote(c))).signUp("Sara", "sara@example.com", "a-long-password") }
        val signup = seen.first { it.url.encodedPath.endsWith("/signup") }
        assertEquals("android", signup.headers[PLATFORM_HEADER])
        val body = String((signup.body as OutgoingContent.ByteArrayContent).bytes())
        assertTrue(body, body.contains("\"platform\":\"android\""))
    }
}
