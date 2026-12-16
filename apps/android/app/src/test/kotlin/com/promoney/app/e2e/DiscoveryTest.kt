package com.promoney.app.e2e

import com.promoney.app.data.remote.Remote
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

/** Walks the user's reported flows with the app's real code and prints every failure. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DiscoveryTest {
    @Test fun walk() = runBlocking {
        assumeTrue(E2E.available())
        val e = E2E.open()
        val today = LocalDate.now()
        e.signUp("walk${System.currentTimeMillis()}@example.com")
        e.step("onboarding") { e.remote.rpc("complete_onboarding", com.promoney.app.data.remote.row("p_default_currency" to "PKR", "p_account_name" to "Cash", "p_account_type" to "cash", "p_opening_balance" to BigDecimal("200000"), "p_monthly_budget" to null)) }
        e.step("sync") { e.ledger.syncNow() }
        val acct = e.ledger.accounts.first().firstOrNull()?.id
        e.log += "account=$acct"
        // Debts: every form combination the screen allows
        val d1 = e.step("debt family none + account") { e.planning.createDebt("borrowed", "family", "Ali", null, "PKR", BigDecimal("50000"), today, null, "none", null, null, null, acct, null, moveMoney = true) }
        suspend fun bal() = e.ledger.accounts.first().first { it.id == acct }.balance
        e.step("cash after borrowing 50000") { bal() }?.let { e.log += "  cash=$it (expect 250000)" }
        val d2 = e.step("debt friend simple 10% due") { e.planning.createDebt("lent", "friend", "Bilal", "b@x.com", "PKR", BigDecimal("20000"), today, today.plusMonths(3), "simple", BigDecimal("10"), null, null, null, "note") }
        val d3 = e.step("debt bank reducing 18% 12m") { e.planning.createDebt("borrowed", "bank_loan", "HBL", null, "PKR", BigDecimal("120000"), today, null, "reducing_balance", BigDecimal("18"), 12, today.plusMonths(1), acct, null) }
        val d4 = e.step("debt flat 12% 6m") { e.planning.createDebt("borrowed", "employer_advance", "Office", null, "PKR", BigDecimal("30000"), today, null, "flat", BigDecimal("12"), 6, today.plusMonths(1), null, null) }
        e.step("debt past start simple") { e.planning.createDebt("borrowed", "other", "Old", null, "PKR", BigDecimal("10000"), today.minusYears(1), null, "simple", BigDecimal("24"), null, null, null, null) }
        e.step("debt USD no account") { e.planning.createDebt("borrowed", "personal", "Sam", null, "USD", BigDecimal("100.50"), today, null, "none", null, null, null, null, null) }
        e.step("list debts") { e.planning.debts().size }
        e.step("debt balances") { e.planning.debtBalances().map { "${it.counterpartyName}:${it.totalOutstanding}" } }?.let { e.log += "  $it" }
        d1?.let { id ->
            e.step("edit d1 amount to 60000") { e.planning.updateDebt(id, "family", "Ali Khan", null, BigDecimal("60000"), today, null, "none", null, null, null, acct, "cousin") }
            e.step("cash after edit") { bal() }?.let { e.log += "  cash=$it (expect 260000)" }
            e.step("detail d1") { e.planning.debt(id)!!; e.planning.debtPayments(id) }
            e.step("pay d1 10000 from account") { e.planning.recordDebtPayment(id, BigDecimal("10000"), today, acct, false, null) }
            e.step("edit d1 amount after payment (expect debt_has_payments)") { e.planning.updateDebt(id, "family", "Ali Khan", null, BigDecimal("70000"), today, null, "none", null, null, null, acct, null) }
            e.step("edit d1 name after payment") { e.planning.updateDebt(id, "friend", "Ali Bhai", "ali@x.com", BigDecimal("60000"), today, today.plusMonths(6), "none", null, null, null, acct, null) }
            e.step("correct payment to 15000") { e.planning.updateDebtPayment(e.planning.debtPayments(id).first().id, BigDecimal("15000"), today, acct, false, "fixed") }
            e.step("cash after correction") { bal() }?.let { e.log += "  cash=$it (expect 245000)" }
            e.step("charge d1") { e.planning.addDebtCharge(id, BigDecimal("500"), today, "Late fee") }
            e.step("edit charge to 700") { e.planning.updateDebtCharge(e.planning.debtCharges(id).first().id, BigDecimal("700"), today, "Late fee x") }
            e.step("delete charge") { e.planning.deleteDebtCharge(e.planning.debtCharges(id).first().id) }
            e.step("charge again") { e.planning.addDebtCharge(id, BigDecimal("500"), today, "Late fee") }
            e.step("pay d1 rest early") { val b = e.planning.debtBalances().first { it.debtId == id }.totalOutstanding; e.log += "  outstanding=$b"; e.planning.recordDebtPayment(id, b, today, acct, true, null) }
            e.step("d1 status") { e.planning.debt(id)!!.status }?.let { e.log += "  status=$it" }
        }
        d3?.let { id ->
            e.step("schedule d3") { e.planning.debtSchedule(id).size }?.let { e.log += "  rows=$it" }
            e.step("edit d3 to 24 months") { e.planning.updateDebt(id, "bank_loan", "HBL", null, BigDecimal("120000"), today, null, "reducing_balance", BigDecimal("18"), 24, today.plusMonths(1), acct, null) }
            e.step("schedule d3 after edit") { e.planning.debtSchedule(id).size }?.let { e.log += "  rows=$it (expect 24)" }
            e.step("pay d3 installment") { val s = e.planning.debtSchedule(id).first(); e.planning.recordDebtPayment(id, s.totalDue ?: (s.principalDue + s.interestDue), today, acct, false, null) }
            e.step("delete d3 payment") { e.planning.deleteDebtPayment(e.planning.debtPayments(id).first().id) }
            e.step("cash before deleting d3") { bal() }?.let { e.log += "  cash=$it" }
            e.step("delete d3") { e.planning.deleteDebt(id) }
            e.step("cash after deleting d3") { bal() }?.let { e.log += "  cash=$it (unchanged: d3 moved no money)" }
        }
        d2?.let { id -> e.step("collect d2 5000 no account") { e.planning.recordDebtPayment(id, BigDecimal("5000"), today, null, false, "cash") } }
        d4?.let { id -> e.step("settle flag d4") { e.planning.setDebtStatus(e.planning.debt(id)!!, "written_off") } }
        e.step("payoff options") { e.insights.planOptions("PKR")?.map { "${it.name}:${it.balance}@${it.annualRatePct}/min${it.minPayment}" } }?.let { e.log += "  $it" }
        // Committees
        val c1 = e.step("committee new") { e.planning.createCommittee("Office BC", "PKR", BigDecimal("5000"), 10, "monthly", today.minusMonths(2), 5, "Sana", false, 2, false, null) }
        e.step("committee views") { e.planning.committeeViews().map { "${it.committee.name}:${it.summary}" } }?.let { e.log += "  $it" }
        c1?.let { id ->
            e.step("committee pay round 3") { e.planning.recordCommitteePayment(id, "contribution", 3, acct!!, BigDecimal("5000"), today, null) }
            e.step("committee edit") { e.planning.updateCommittee(id, "Office BC 2", BigDecimal("6000"), 12, "monthly", today.minusMonths(2), 6, null, true, "edited") }
            e.step("committee after edit") { e.planning.committee(id)!!.let { "${it.name}/${it.membersCount}/${it.myPayoutRound}/${it.installmentAmount}" } }?.let { e.log += "  $it" }
            e.step("committee payments") { e.planning.committeePayments(id).size }?.let { e.log += "  payments=$it" }
            e.step("committee delete payment") { e.planning.deleteCommitteePayment(e.planning.committeePayments(id).first { it.roundNo == 3 }.id) }
            e.step("committee complete") { e.planning.setCommitteeStatus(e.planning.committee(id)!!, "completed") }
            e.step("committee reopen") { e.planning.setCommitteeStatus(e.planning.committee(id)!!, "active") }
            e.step("committee delete") { e.planning.deleteCommittee(id) }
        }
        e.step("committee weekly organizer") { e.planning.createCommittee("Mohalla", "PKR", BigDecimal("1000"), 12, "weekly", today, 1, null, true, 0, false, "x") }
        d1?.let { id ->
            e.step("delete d1") { e.planning.deleteDebt(id) }
            e.step("cash after deleting d1") { bal() }?.let { e.log += "  cash=$it (expect 200000 + committee moves)" }
        }
        // Switching accounts on one phone: A's data (with a change not yet sent, as left by an older
        // version that recorded no owner) must never show for B.
        e.step("owner A") { e.sync.ensureOwner() }?.let { e.log += "  owner A=$it (expect SAME)" }
        e.db.kv().clear()
        acct?.let { e.step("A unsent change") { e.ledger.addTransaction(com.promoney.app.data.repo.LedgerRepository.NewTxn("expense", it, BigDecimal("10"), "PKR", today, null, "unsent")) } }
        val userA = e.uid; val mailA = e.email
        e.signUp("other${System.currentTimeMillis()}@example.com", "Other User")
        e.step("B signs in") { e.sync.ensureOwner() }?.let {
            e.log += "  owner B=$it accounts=${e.db.ledger().accounts().size} outbox=${e.db.outbox().ready(Long.MAX_VALUE).size} (expect UNKNOWN_WIPED 0 0)"
        }
        e.step("B sync") { e.ledger.syncNow() }
        e.step("B sees") { e.db.ledger().accounts().size }?.let { e.log += "  B accounts=$it (expect 0)" }
        e.signInAs(userA, mailA)
        e.step("back to A") { e.sync.ensureOwner() }?.let { e.log += "  owner A again=$it (expect OTHER_ACCOUNT_WIPED)" }
        e.step("A sync") { e.ledger.syncNow() }
        e.step("A sees") { e.db.ledger().accounts().size }?.let { e.log += "  A accounts=$it (expect >= 1)" }
        e.db.kv().clear()
        e.step("A own data, no owner recorded") { e.sync.ensureOwner() }?.let { e.log += "  owner A unrecorded=$it (expect SAME)" }
        // Clear all data: the account stays, the money records go, on this phone and on the others.
        e.step("before clear") { E2E.psql("select (select count(*) from public.accounts where user_id = '${e.uid}') || '/' || (select count(*) from public.transactions where user_id = '${e.uid}')").trim() }?.let { e.log += "  server accounts/txns before clear=$it" }
        val cleared = e.step("clear all data") { e.account.clearMyData().also { (u, at) -> e.sync.afterClear(u, at) } }
        e.step("sync after clear") { e.ledger.syncNow() }
        e.step("after clear (phone)") { "${e.db.ledger().accounts().size}/${e.db.ledger().transactionsBetween("0001-01-01", "9999-12-31").size}/${e.db.ledger().categories().size}" }?.let { e.log += "  local accounts/txns/categories=$it (expect 0/0/>0)" }
        e.step("after clear (server)") { E2E.psql("select (select count(*) from public.accounts where user_id = '${e.uid}') || '/' || (select count(*) from public.transactions where user_id = '${e.uid}') || '/' || (select count(*) from public.debts where user_id = '${e.uid}') || '/' || (select count(*) from public.committees where user_id = '${e.uid}') || '/' || (select count(*) from public.categories where user_id = '${e.uid}') || '/' || (select (onboarding_completed_at is null)::text from public.profiles where id = '${e.uid}') || '/' || (select count(*) from auth.users where id = '${e.uid}')").trim() }?.let { e.log += "  server accounts/txns/debts/committees/categories/onboarding_reset/user=$it (expect 0/0/0/0/>0/true/1)" }
        // Another phone that synced before the clear: its copy is dropped on its next sync.
        cleared?.let { (u, _) ->
            e.db.kv().put(com.promoney.app.data.local.KvEntity("data_cleared:$u", "before"))
            e.db.kv().put(com.promoney.app.data.local.KvEntity("stale_marker", "x"))
            e.step("other phone syncs") { e.sync.syncOnce() }
            e.step("other phone after") { "${e.db.kv().get("stale_marker")}/${e.db.kv().get("data_cleared:$u") == cleared.second}" }?.let { e.log += "  stale marker/caught up=$it (expect null/true)" }
            e.step("clear again is fine") { e.account.clearMyData().second.isNotEmpty() }?.let { e.log += "  clear twice=$it" }
        }
        // Account delete
        e.step("delete account now") { e.account.deleteAccountNow() }
        e.step("user gone") { E2E.psql("select count(*) from auth.users where id = '${e.uid}'").trim() }?.let { e.log += "  users_left=$it" }
        e.step("left behind") { E2E.psql("select (select count(*) from public.audit_logs where user_id = '${e.uid}' or actor_id = '${e.uid}') || '/' || (select count(*) from public.sync_changes where scope_id = '${e.uid}') || '/' || (select count(*) from public.profiles where id = '${e.uid}')").trim() }?.let { e.log += "  audit/sync/profile left=$it (expect 0/0/0)" }
        println("=== E2E DISCOVERY ===\n" + e.log.joinToString("\n") + "\n=== END ===")
        e.close()
    }
}
