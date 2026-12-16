package com.promoney.app.e2e

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.promoney.app.data.ErrorCodes
import com.promoney.app.data.local.AppDatabase
import com.promoney.app.data.remote.AppJson
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.repo.AccountRepository
import com.promoney.app.data.repo.AutomationRepository
import com.promoney.app.data.repo.InsightsRepository
import com.promoney.app.data.repo.LedgerRepository
import com.promoney.app.data.repo.PlanningRepository
import com.promoney.app.data.sync.SyncEngine
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.serializer.KotlinXSerializer
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Local end-to-end harness: the app's real repositories against Postgres + PostgREST with every
 * migration applied (a stand-in for a Supabase project). Runs only when E2E_URL is set.
 */
class E2E(val ctx: Context, val url: String) {
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
    lateinit var client: SupabaseClient
    lateinit var remote: Remote
    lateinit var ledger: LedgerRepository
    lateinit var planning: PlanningRepository
    lateinit var account: AccountRepository
    lateinit var insights: InsightsRepository
    lateinit var uid: String
    val log = mutableListOf<String>()

    lateinit var sync: SyncEngine
    lateinit var email: String

    suspend fun signUp(email: String, name: String = "E2E User") {
        signInAs(psql("insert into auth.users (email, raw_user_meta_data) values ('$email', '{\"display_name\":\"$name\"}') returning id").trim(), email)
    }

    /** Signs this phone (same local database) in as an existing user. */
    suspend fun signInAs(id: String, mail: String) {
        uid = id; email = mail
        client = createSupabaseClient(url, "anon-key") {
            install(Auth) { sessionManager = MemorySessionManager(); codeVerifierCache = io.github.jan.supabase.auth.MemoryCodeVerifierCache(); autoLoadFromStorage = false; alwaysAutoRefresh = false }
            install(Postgrest)
            defaultSerializer = KotlinXSerializer(AppJson)
        }
        client.auth.importSession(UserSession(jwt(uid, email), "refresh", expiresIn = 3600, tokenType = "bearer",
            user = UserInfo(aud = "authenticated", id = uid, email = email)))
        remote = Remote(client)
        sync = SyncEngine(db, remote)
        ledger = LedgerRepository(ctx, db, remote, sync)
        planning = PlanningRepository(remote, ledger)
        account = AccountRepository(remote, ctx, com.promoney.app.data.Prefs(ctx))
        insights = InsightsRepository(ledger, planning, AutomationRepository(remote, ledger, planning))
    }

    /** Runs a step the way a screen does (attempt -> error code) and records the outcome. */
    suspend fun <T> step(name: String, block: suspend () -> T): T? = try {
        block().also { log += "OK   $name" }
    } catch (t: Throwable) {
        log += "FAIL $name -> ${ErrorCodes.from(t)} :: ${t::class.simpleName}: ${t.message?.lineSequence()?.take(3)?.joinToString(" | ")}"
        null
    }

    fun close() = db.close()

    companion object {
        const val SECRET = "e2e-local-test-secret-that-is-at-least-32-chars"
        fun available() = System.getenv("E2E_URL") != null
        fun open(): E2E {
            val ctx = ApplicationProvider.getApplicationContext<Context>()
            WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
            return E2E(ctx, System.getenv("E2E_URL"))
        }
        fun psql(sql: String): String {
            val p = ProcessBuilder("su", "postgres", "-c", "PGHOST=/var/run/postgresql psql -X -q -t -A -d promoney_e2e")
                .redirectErrorStream(true).start()
            p.outputStream.bufferedWriter().use { it.write(sql + ";\n") }
            return p.inputStream.bufferedReader().readText().also { p.waitFor() }
        }
        fun jwt(sub: String, email: String): String {
            val enc = Base64.getUrlEncoder().withoutPadding()
            val now = System.currentTimeMillis() / 1000
            val h = enc.encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
            val p = enc.encodeToString("""{"sub":"$sub","role":"authenticated","aud":"authenticated","email":"$email","iat":$now,"exp":${now + 3600}}""".toByteArray())
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(SECRET.toByteArray(), "HmacSHA256")) }
            return "$h.$p." + enc.encodeToString(mac.doFinal("$h.$p".toByteArray()))
        }
    }
}
