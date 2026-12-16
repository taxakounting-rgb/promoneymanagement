package com.promoney.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.promoney.app.data.AuthRepository
import com.promoney.app.data.ErrorCodes
import com.promoney.app.data.local.AppDatabase
import com.promoney.app.data.remote.AppJson
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.sync.SyncEngine
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Signing up with an email that already has an account says so (never "Something went wrong"),
 * whichever way Supabase Auth answers, and a mail-server failure gets its own message.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SignupErrorsTest {
    private lateinit var ctx: Context
    private lateinit var db: AppDatabase

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() = db.close()

    private fun auth(status: HttpStatusCode, body: String): AuthRepository {
        val client = createSupabaseClient("https://test.supabase.co", "anon") {
            httpEngine = MockEngine { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }
            install(Auth) { sessionManager = MemorySessionManager(); codeVerifierCache = io.github.jan.supabase.auth.MemoryCodeVerifierCache(); autoLoadFromStorage = false; alwaysAutoRefresh = false }
            install(Postgrest)
            defaultSerializer = KotlinXSerializer(AppJson)
        }
        return AuthRepository(client, SyncEngine(db, Remote(client)))
    }

    private suspend fun codeOf(a: AuthRepository): String =
        try { a.signUp("Sara", "sara@example.com", "a-long-password"); "no error" } catch (t: Throwable) { ErrorCodes.from(t) }

    @Test fun existingEmailWithConfirmEmailOff() = runTest {
        assertEquals("user_exists", codeOf(auth(HttpStatusCode.UnprocessableEntity,
            """{"code":422,"error_code":"user_already_exists","msg":"User already registered"}""")))
    }

    @Test fun existingEmailWithTheNewerEmailExistsCode() = runTest {
        assertEquals("user_exists", codeOf(auth(HttpStatusCode.UnprocessableEntity,
            """{"code":422,"error_code":"email_exists","msg":"A user with this email address has already been registered"}""")))
    }

    @Test fun existingEmailWithConfirmEmailOn() = runTest {
        // Supabase answers with a stand-in user that has no identities (and no session).
        assertEquals("user_exists", codeOf(auth(HttpStatusCode.OK,
            """{"id":"6b75382e-c398-4ddb-8804-d63db9c8edcf","aud":"authenticated","role":"authenticated","email":"sara@example.com","identities":[],"user_metadata":{},"app_metadata":{},"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z"}""")))
    }

    @Test fun mailServerFailure() = runTest {
        assertEquals("email_send_failed", codeOf(auth(HttpStatusCode.InternalServerError,
            """{"code":500,"error_code":"unexpected_failure","msg":"Error sending confirmation email"}""")))
    }
}
