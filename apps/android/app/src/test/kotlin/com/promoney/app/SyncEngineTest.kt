package com.promoney.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.promoney.app.data.local.AccountEntity
import com.promoney.app.data.local.AppDatabase
import com.promoney.app.data.local.TxnEntity
import com.promoney.app.data.remote.AppJson
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.repo.LedgerRepository
import com.promoney.app.data.sync.SyncEngine
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The offline guarantees of docs/architecture/sync-state-machine.md, exercised
 * through the real Room database, LedgerRepository and SyncEngine against a
 * mocked PostgREST: nothing is lost, nothing is duplicated, a conflicting edit is
 * applied on top of the server's latest version, and pulls never overwrite pending local edits.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SyncEngineTest {
    private val uid = "6b75382e-c398-4ddb-8804-d63db9c8edcf"
    private val acct = "7ab16c8c-2da2-4740-8da2-c0311c54bb06"
    private lateinit var ctx: Context
    private lateinit var db: AppDatabase
    private val requests = mutableListOf<Pair<HttpRequestData, String>>()
    private var handler: suspend MockRequestHandleScope.(HttpRequestData, String) -> HttpResponseData = { _, _ -> ok("[]") }

    private fun MockRequestHandleScope.ok(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun emptyFeed(cursor: Long = 0) = """{"scope":"$uid","changes":[],"next_cursor":$cursor,"has_more":false,"households":[],"server_time":"2026-12-02T00:00:00Z"}"""

    private suspend fun engine(): Pair<SyncEngine, LedgerRepository> {
        val client = createSupabaseClient("https://test.supabase.co", "anon") {
            httpEngine = MockEngine { req ->
                val body = (req.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString() ?: ""
                requests += req to body
                handler(req, body)
            }
            install(Auth) { sessionManager = MemorySessionManager(); codeVerifierCache = io.github.jan.supabase.auth.MemoryCodeVerifierCache(); autoLoadFromStorage = false; alwaysAutoRefresh = false }
            install(Postgrest)
            defaultSerializer = KotlinXSerializer(AppJson)
        }
        client.auth.importSession(UserSession("access", "refresh", expiresIn = 3600, tokenType = "bearer", user = UserInfo(aud = "authenticated", id = uid)))
        val remote = Remote(client)
        val sync = SyncEngine(db, remote)
        return sync to LedgerRepository(ctx, db, remote, sync)
    }

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        kotlinx.coroutines.runBlocking {
            db.ledger().upsertAccounts(listOf(AccountEntity(acct, "HBL Current", "bank_current", "PKR", false, true, "150000.50", "2026-12-01", null, null, null, null, "150000.50", 1)))
            db.kv().put(com.promoney.app.data.local.KvEntity(SyncEngine.KEY_OWNER, uid))   // this phone's data is the test user's
        }
    }

    @After fun tearDown() = db.close()

    private fun path(r: HttpRequestData) = r.url.encodedPath

    @Test fun offlineWriteSyncsExactlyOnceWithExactAmounts() = runTest {
        val (sync, ledger) = engine()
        handler = { r, _ -> when {
            path(r).endsWith("/rest/v1/transactions") && r.method == HttpMethod.Post -> ok("", HttpStatusCode.Created)
            path(r).endsWith("/rpc/sync_pull") -> ok(emptyFeed())
            path(r).endsWith("/account_balances") -> ok("""[{"account_id":"$acct","name":"HBL Current","type":"bank_current","currency_code":"PKR","is_liability":false,"balance":148750.0000}]""")
            else -> ok("[]")
        } }
        val id = ledger.addTransaction(LedgerRepository.NewTxn("expense", acct, BigDecimal("1250.50"), "PKR", LocalDate.of(2026, 12, 2), null, "Groceries"))
        // Before sync: visible locally, balance already reflects it, marked pending.
        assertTrue(db.ledger().transaction(id)!!.pending)
        assertEquals(BigDecimal("148750.00"), ledger.accounts.first().single().balance)

        assertTrue(sync.syncOnce())
        val posts = requests.filter { path(it.first).endsWith("/rest/v1/transactions") && it.first.method == HttpMethod.Post }
        assertEquals(1, posts.size)
        // PostgREST upserts are sent as a one-element JSON array.
        val sent = AppJson.parseToJsonElement(posts.single().second)
        val body = (sent as? kotlinx.serialization.json.JsonArray)?.single()?.jsonObject ?: sent.jsonObject
        assertEquals("1250.50", body["amount"]!!.jsonPrimitive.content)      // money sent as an exact string
        assertTrue(body["amount"]!!.jsonPrimitive.isString)
        assertEquals(id, body["id"]!!.jsonPrimitive.content)                   // client UUID = idempotency key
        assertTrue(posts.single().first.headers["Prefer"]!!.contains("resolution=ignore-duplicates"))
        assertEquals(0, db.outbox().ready(Long.MAX_VALUE).size)
        assertFalse(db.ledger().transaction(id)!!.pending)
        // A second sync sends nothing again.
        requests.clear(); sync.syncOnce()
        assertTrue(requests.none { it.first.method == HttpMethod.Post && path(it.first).endsWith("/rest/v1/transactions") })
    }

    @Test fun networkFailureKeepsTheWriteAndBacksOff() = runTest {
        val (sync, ledger) = engine()
        handler = { _, _ -> throw IOException("offline") }
        val id = ledger.addTransaction(LedgerRepository.NewTxn("income", acct, BigDecimal("50000"), "PKR", LocalDate.of(2026, 12, 1), null, "Salary"))
        assertFalse(sync.syncOnce())
        val entry = db.outbox().get(db.outbox().ready(Long.MAX_VALUE).single().entryId)!!
        assertEquals("PENDING", entry.state)
        assertEquals(1, entry.attempts)
        assertTrue("backs off before retrying", entry.nextAttemptAt > System.currentTimeMillis())
        assertTrue(db.ledger().transaction(id)!!.pending)                    // never lost
        assertTrue(sync.status.value is SyncEngine.Status.Offline)
    }

    private suspend fun seedConfirmed(id: String) = db.ledger().upsertTransactions(listOf(TxnEntity(id, acct, "expense", "posted", "100.00", "PKR", "100.00",
        "2026-12-01", "Fuel", null, null, null, null, null, null, "manual", null, 1, pending = false)))

    private fun serverRow(id: String, amount: String, description: String, version: Int) =
        """[{"id":"$id","account_id":"$acct","kind":"expense","status":"posted","amount":$amount,"currency_code":"PKR","account_amount":$amount,"txn_date":"2026-12-01","description":"$description","notes":null,"version":$version,"deleted_at":null}]"""

    @Test fun moneyConflictAppliesYourLatestEditWithoutAsking() = runTest {
        val (sync, ledger) = engine()
        val id = "70000000-0000-0000-0000-0000000000aa"
        seedConfirmed(id)
        var patches = 0
        handler = { r, body -> when {
            path(r).endsWith("/rest/v1/transactions") && r.method == HttpMethod.Patch -> {
                patches++
                if (patches == 1) ok("""{"code":"PM409","message":"version_conflict","details":null,"hint":null}""", HttpStatusCode.Conflict)
                else {
                    val sent = AppJson.parseToJsonElement(body).jsonObject
                    assertEquals("2", sent["version"]!!.jsonPrimitive.content)       // sent on top of the server's latest version
                    assertEquals("150.00", sent["amount"]!!.jsonPrimitive.content)   // your edit wins
                    ok("", HttpStatusCode.NoContent)
                }
            }
            path(r).endsWith("/rest/v1/transactions") && r.method == HttpMethod.Get -> ok(serverRow(id, "120.00", "Fuel", 2))   // other device changed the amount
            path(r).endsWith("/rpc/sync_pull") -> ok(emptyFeed())
            else -> ok("[]")
        } }
        ledger.updateTransaction(id, BigDecimal("150.00"), LocalDate.of(2026, 12, 1), null, "Fuel", null, acct)
        sync.syncOnce()   // 409 → re-queued with the server version, no "needs your decision"
        assertTrue(db.outbox().observeAll().first().none { it.state == "PARKED" })
        sync.syncOnce()
        assertEquals(2, patches)
        assertEquals(0, db.outbox().observeAll().first().size)
        assertEquals("150.00", db.ledger().transaction(id)!!.amount)
    }

    @Test fun editedAmountAlsoSendsAccountAmountAndOldRefusedEditsAreRepaired() = runTest {
        val (sync, ledger) = engine()
        val id = "70000000-0000-0000-0000-0000000000cc"
        seedConfirmed(id)
        val sentBodies = mutableListOf<kotlinx.serialization.json.JsonObject>()
        handler = { r, body -> when {
            path(r).endsWith("/rest/v1/transactions") && r.method == HttpMethod.Patch -> {
                val b = AppJson.parseToJsonElement(body).jsonObject; sentBodies += b
                // The server rule: same currency means amount == account_amount.
                if (b["account_amount"]?.jsonPrimitive?.content != b["amount"]?.jsonPrimitive?.content)
                    ok("""{"code":"PM422","message":"account_amount_mismatch"}""", HttpStatusCode.BadRequest)
                else ok("", HttpStatusCode.NoContent)
            }
            path(r).endsWith("/rpc/sync_pull") -> ok(emptyFeed())
            else -> ok("[]")
        } }
        ledger.updateTransaction(id, BigDecimal("175.00"), LocalDate.of(2026, 12, 1), null, "Fuel", null, acct)
        assertTrue(sync.syncOnce())
        assertEquals("175.00", sentBodies.single()["account_amount"]!!.jsonPrimitive.content)
        assertEquals(0, db.outbox().observeAll().first().size)

        // An edit saved by an older version (amount only) that the server refused is fixed and sent again.
        db.outbox().upsert(com.promoney.app.data.local.OutboxEntity("old-entry", id, "update", "transactions", """{"amount":"180.00"}""", null, 1,
            "REJECTED", 1, 0, "account_amount_mismatch", 0, "Edit transaction"))
        sentBodies.clear()
        assertTrue(sync.syncOnce())
        assertEquals("180.00", sentBodies.single()["account_amount"]!!.jsonPrimitive.content)
        assertEquals(0, db.outbox().observeAll().first().size)
    }

    @Test fun nonFinancialConflictMergesAndRetries() = runTest {
        val (sync, ledger) = engine()
        val id = "70000000-0000-0000-0000-0000000000bb"
        seedConfirmed(id)
        var patches = 0
        handler = { r, body -> when {
            path(r).endsWith("/rest/v1/transactions") && r.method == HttpMethod.Patch -> {
                patches++
                if (patches == 1) ok("""{"code":"PM409","message":"version_conflict"}""", HttpStatusCode.Conflict)
                else { assertEquals("2", AppJson.parseToJsonElement(body).jsonObject["version"]!!.jsonPrimitive.content); ok("", HttpStatusCode.NoContent) }
            }
            path(r).endsWith("/rest/v1/transactions") && r.method == HttpMethod.Get -> ok(serverRow(id, "100.00", "Fuel (Shell)", 2))   // other device: description only
            path(r).endsWith("/rpc/sync_pull") -> ok(emptyFeed())
            else -> ok("[]")
        } }
        ledger.updateTransaction(id, BigDecimal("100.00"), LocalDate.of(2026, 12, 1), null, "Fuel", "paid with card", acct)   // this device: notes only
        sync.syncOnce()   // 409 → merged, re-queued with the server version
        sync.syncOnce()   // retried and accepted
        assertEquals(2, patches)
        assertEquals(0, db.outbox().observeAll().first().size)
    }

    @Test fun pullNeverOverwritesPendingEditsAndMovesTheCursor() = runTest {
        val (sync, ledger) = engine()
        handler = { _, _ -> throw IOException("offline") }
        val mine = ledger.addTransaction(LedgerRepository.NewTxn("expense", acct, BigDecimal("100"), "PKR", LocalDate.of(2026, 12, 2), null, "Mine"))
        sync.syncOnce()   // stays pending (offline)
        val other = "70000000-0000-0000-0000-0000000000cc"
        handler = { r, _ -> when {
            path(r).endsWith("/rest/v1/transactions") && r.method == HttpMethod.Post -> throw IOException("still flaky")
            path(r).endsWith("/rpc/sync_pull") -> ok("""{"changes":[
                {"table":"transactions","seq":41,"row":${serverRow(mine, "999.00", "Server", 3).trim('[', ']')}},
                {"table":"transactions","seq":42,"row":${serverRow(other, "75.00", "Other device", 1).trim('[', ']')}}],
                "next_cursor":42,"has_more":false}""")
            else -> ok("[]")
        } }
        // Force the outbox entry to be retried later so the pull runs in this cycle.
        db.outbox().ready(Long.MAX_VALUE).forEach { db.outbox().upsert(it.copy(nextAttemptAt = Long.MAX_VALUE)) }
        sync.syncOnce()
        assertEquals("100", db.ledger().transaction(mine)!!.amount)            // pending local edit untouched
        assertEquals("75.00", db.ledger().transaction(other)!!.amount)         // other device's row applied
        assertEquals("42", db.kv().get("cursor:$uid"))
    }

    @Test fun anotherAccountsDataIsWipedWhenADifferentAccountSignsIn() = runTest {
        val (sync, _) = engine()
        db.kv().put(com.promoney.app.data.local.KvEntity(SyncEngine.KEY_OWNER, "11111111-1111-1111-1111-111111111111"))
        assertEquals(1, db.ledger().accounts().size)
        assertEquals(SyncEngine.OwnerCheck.OTHER_ACCOUNT_WIPED, sync.ensureOwner())
        assertEquals(0, db.ledger().accounts().size)                               // the previous account's figures are gone
        assertEquals(uid, db.kv().get(SyncEngine.KEY_OWNER))
        assertEquals(SyncEngine.OwnerCheck.SAME, sync.ensureOwner())                // same account next time: nothing wiped
    }

    @Test fun anOlderAccountsDataWithUnsentChangesIsWipedWhenTheServerDoesNotKnowIt() = runTest {
        // Data left by an older version: no owner recorded, a change still waiting ("Cash · pending").
        val (sync, ledger) = engine()
        db.kv().clear()
        handler = { r, _ -> if (r.method == HttpMethod.Post) throw IOException("offline") else ok("[]") }
        ledger.addTransaction(LedgerRepository.NewTxn("expense", acct, BigDecimal("10"), "PKR", LocalDate.of(2026, 12, 2), null, "Tea"))
        db.kv().clear()
        assertTrue(db.outbox().ready(Long.MAX_VALUE).isNotEmpty())
        // The signed-in account cannot see these accounts on the server: they belong to someone else.
        assertEquals(SyncEngine.OwnerCheck.UNKNOWN_WIPED, sync.ensureOwner())
        assertEquals(0, db.ledger().accounts().size)
        assertTrue(db.outbox().ready(Long.MAX_VALUE).isEmpty())
        assertEquals(uid, db.kv().get(SyncEngine.KEY_OWNER))
    }

    @Test fun ownDataFromAnOlderVersionIsKept() = runTest {
        val (sync, _) = engine()
        db.kv().clear()
        handler = { r, _ -> if (path(r).endsWith("/rest/v1/accounts")) ok("""[{"id":"$acct"}]""") else ok("[]") }
        assertEquals(SyncEngine.OwnerCheck.SAME, sync.ensureOwner())
        assertEquals(1, db.ledger().accounts().size)
        assertEquals(uid, db.kv().get(SyncEngine.KEY_OWNER))
    }

    @Test fun nothingIsSentOrPulledWhileTheOwnerCannotBeChecked() = runTest {
        val (sync, _) = engine()
        db.kv().clear()
        requests.clear()
        handler = { _, _ -> throw IOException("offline") }
        assertEquals(SyncEngine.OwnerCheck.UNVERIFIED, sync.ensureOwner())
        assertFalse(sync.syncOnce())
        assertTrue(requests.none { it.first.method == HttpMethod.Post })   // no push, no pull
        assertEquals(null, db.kv().get(SyncEngine.KEY_OWNER))              // checked again next time
    }

    @Test fun aNewSignUpNeverKeepsWhatIsOnThePhone() = runTest {
        val (sync, _) = engine()
        db.kv().clear()
        handler = { _, _ -> ok("""[{"id":"$acct"}]""") }
        assertEquals(SyncEngine.OwnerCheck.OTHER_ACCOUNT_WIPED, sync.ensureOwner(newAccount = true))
        assertEquals(0, db.ledger().accounts().size)
        assertEquals(SyncEngine.OwnerCheck.SAME, sync.ensureOwner(newAccount = true))   // same account again: kept
    }

    @Test fun aSyncRunningDuringSignOutWritesNothingAfterTheWipe() = runTest {
        val (sync, _) = engine()
        val other = "70000000-0000-0000-0000-0000000000dd"
        handler = { r, _ -> when {
            path(r).endsWith("/rpc/sync_pull") -> {
                sync.wipe()   // the user signs out while this page is on its way
                ok("""{"changes":[{"table":"transactions","seq":7,"row":${serverRow(other, "75.00", "Old account", 1).trim('[', ']')}}],"next_cursor":7,"has_more":false}""")
            }
            else -> ok("[]")
        } }
        assertFalse(sync.syncOnce())
        assertEquals(null, db.ledger().transaction(other))
        assertEquals(0, db.ledger().accounts().size)
        assertEquals(null, db.kv().get("cursor:$uid"))
    }
}
