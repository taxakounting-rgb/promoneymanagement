package com.promoney.app.data.repo

import android.content.Context
import com.promoney.app.data.local.AccountEntity
import com.promoney.app.data.local.AppDatabase
import com.promoney.app.data.local.CategoryEntity
import com.promoney.app.data.local.OutboxEntity
import com.promoney.app.data.local.TxnEntity
import com.promoney.app.data.local.signedAccountAmount
import com.promoney.app.data.remote.CurrencyDto
import com.promoney.app.data.remote.Remote
import com.promoney.app.data.remote.row
import com.promoney.app.data.sync.SyncEngine
import com.promoney.app.data.sync.SyncWorker
import com.promoney.core.sync.Outbox
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.JsonObject
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import androidx.room.withTransaction

data class AccountUi(val entity: AccountEntity, val balance: BigDecimal, val pendingDelta: BigDecimal) {
    val id get() = entity.id
    val name get() = entity.name
    val currency get() = entity.currencyCode
    val isLiability get() = entity.isLiability
    val archived get() = entity.archivedAt != null
}

/**
 * Offline-first ledger. Every write is applied locally and queued in the outbox
 * in ONE local transaction (invariant 1), then pushed by SyncEngine. Transfers
 * and card payments go through create_transfer and are never income/expense.
 */
@Singleton
class LedgerRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val remote: Remote,
    private val sync: SyncEngine,
) {
    private val dao = db.ledger()

    val accounts: Flow<List<AccountUi>> = combine(dao.observeAccounts(), dao.observePending()) { accts, pending ->
        accts.map { a ->
            val delta = pending.filter { it.accountId == a.id }.fold(BigDecimal.ZERO) { s, t -> s + t.signedAccountAmount() }
            AccountUi(a, BigDecimal(a.serverBalance) + delta, delta)
        }
    }
    val categories: Flow<List<CategoryEntity>> = dao.observeCategories()
    fun transactions(from: LocalDate, to: LocalDate) = dao.observeTransactions(from.toString(), to.toString())
    /** All cached transactions, newest first. */
    val allTransactions = dao.observeAllTransactions()
    fun accountTransactions(accountId: String) = dao.observeAccountTransactions(accountId)
    fun recent(limit: Int = 10) = dao.observeRecent(limit)
    fun transaction(id: String) = dao.observeTransaction(id)
    suspend fun transactionsBetween(from: LocalDate, to: LocalDate) = dao.transactionsBetween(from.toString(), to.toString())
    suspend fun accountsNow() = dao.accounts()
    suspend fun categoriesNow() = dao.categories()

    private var currencyCache: List<CurrencyDto>? = null
    suspend fun currencies(): List<CurrencyDto> = currencyCache ?: remote.list<CurrencyDto>("currencies", "code,name,symbol,minor_units,display_decimals", live = false, orderBy = "sort_order") {
        eq("is_active", true)
    }.also { currencyCache = it }

    fun minorUnits(code: String): Int = currencyCache?.firstOrNull { it.code == code }?.minorUnits ?: DEFAULT_MINOR[code] ?: 2

    // ------------------------------------------------------------------ writes
    private suspend fun enqueue(recordId: String, op: String, target: String, payload: JsonObject, label: String, version: Int? = null, base: String? = null) {
        db.outbox().upsert(OutboxEntity(Remote.newId(), recordId, op, target, payload.toString(), base, version,
            Outbox.State.PENDING.name, 0, 0, null, System.currentTimeMillis(), label))
    }

    private fun kick() = SyncWorker.requestNow(context)

    data class NewTxn(
        val kind: String,                 // income · expense · refund
        val accountId: String,
        val amount: BigDecimal,
        val currency: String,
        val date: LocalDate,
        val categoryId: String?,
        val description: String?,
        val notes: String? = null,
        val paymentMethod: String? = null,
        val refundOfId: String? = null,
        val accountAmount: BigDecimal? = null,   // required when currency ≠ account currency
        val source: String = "manual",
        val id: String? = null,                  // fixed id makes the insert idempotent (bill/subscription occurrences)
        val recurringRuleId: String? = null,
    )

    /** Income, expense or refund. Card purchases are expenses on the card account — counted once. */
    suspend fun addTransaction(t: NewTxn): String {
        val id = t.id ?: Remote.newId()
        if (t.id != null && dao.transaction(t.id) != null) return t.id   // already recorded on this device
        val account = dao.account(t.accountId) ?: throw IllegalArgumentException("account_not_found")
        if (t.currency != account.currencyCode && t.accountAmount == null) throw IllegalArgumentException("fx_account_amount_required")
        val entity = TxnEntity(id, t.accountId, t.kind, "posted", t.amount.toPlainString(), t.currency,
            (t.accountAmount ?: t.amount).toPlainString(), t.date.toString(), t.description, t.notes, t.categoryId, t.paymentMethod,
            null, t.refundOfId, null, t.source, null, 1, pending = true, createdAt = java.time.Instant.now().toString())
        val payload = row(
            "id" to id, "account_id" to t.accountId, "kind" to t.kind, "amount" to t.amount, "currency_code" to t.currency,
            "account_amount" to t.accountAmount, "txn_date" to t.date.toString(), "description" to t.description, "notes" to t.notes,
            "category_id" to t.categoryId, "payment_method" to t.paymentMethod, "refund_of_id" to t.refundOfId, "source" to t.source,
            "recurring_rule_id" to t.recurringRuleId,
        )
        db.withTransaction {
            dao.upsertTransactions(listOf(entity))
            enqueue(id, "insert", "transactions", payload, "${t.kind.replaceFirstChar { it.uppercase() }} ${t.currency} ${t.amount.toPlainString()}")
        }
        kick()
        return id
    }

    suspend fun updateTransaction(id: String, amount: BigDecimal, date: LocalDate, categoryId: String?, description: String?, notes: String?, accountId: String) {
        val cur = dao.transaction(id) ?: throw IllegalArgumentException("transaction_not_found")
        if (cur.transferId != null) throw IllegalArgumentException("use_compound_operation_api")
        val newAccountCurrency = dao.account(accountId)?.currencyCode ?: throw IllegalArgumentException("account_not_found")
        val oldAccountCurrency = dao.account(cur.accountId)?.currencyCode
        // The server keeps amount (transaction currency) and account_amount (account currency) in step:
        // in the same currency they must be equal, so both are always sent together.
        val accountAmount: BigDecimal = when {
            newAccountCurrency == cur.currencyCode -> amount
            newAccountCurrency == oldAccountCurrency && BigDecimal(cur.amount).signum() != 0 ->
                // Foreign-currency purchase: keep the charged rate when the amount is edited.
                BigDecimal(cur.accountAmount).multiply(amount).divide(BigDecimal(cur.amount), minorUnits(newAccountCurrency), java.math.RoundingMode.HALF_EVEN)
            else -> throw IllegalArgumentException("fx_account_amount_required")
        }
        val base = row("amount" to BigDecimal(cur.amount), "account_amount" to BigDecimal(cur.accountAmount), "txn_date" to cur.txnDate, "category_id" to cur.categoryId,
            "description" to cur.description, "notes" to cur.notes, "account_id" to cur.accountId)
        val changes = row("amount" to amount, "account_amount" to accountAmount, "txn_date" to date.toString(), "category_id" to categoryId,
            "description" to description, "notes" to notes, "account_id" to accountId)
        db.withTransaction {
            dao.upsertTransactions(listOf(cur.copy(amount = amount.toPlainString(), accountAmount = accountAmount.toPlainString(),
                txnDate = date.toString(), categoryId = categoryId, description = description, notes = notes, accountId = accountId, pending = true)))
            enqueue(id, "update", "transactions", changes, "Edit transaction", cur.version, base.toString())
        }
        kick()
    }

    /** Soft delete. Transfers are deleted as a whole (both legs) on the server. */
    suspend fun deleteTransaction(id: String) {
        val cur = dao.transaction(id) ?: return
        if (cur.transferId != null) {
            val tr = remote.one<kotlinx.serialization.json.JsonObject>("transfers", cur.transferId, "id,version")
            val version = tr?.get("version")?.let { (it as kotlinx.serialization.json.JsonPrimitive).content.toInt() } ?: 1
            remote.rpc("delete_transfer", row("p_id" to cur.transferId, "p_version" to version))
            dao.deleteTransferLegs(cur.transferId)
            return
        }
        db.withTransaction {
            dao.deleteTransaction(id)
            // If the insert has not reached the server yet, it is still queued ahead of this delete (outbox order).
            enqueue(id, "delete", "transactions", JsonObject(emptyMap()), "Delete transaction", cur.version)
        }
        kick()
    }

    /**
     * Account-to-account transfer, card bill payment, savings deposit… One RPC,
     * two legs, never income or expense. Card payment = transfer to the card
     * account (reduces bank balance and card outstanding; no new expense).
     */
    suspend fun transfer(from: String, to: String, amount: BigDecimal, date: LocalDate, purpose: String = "transfer",
                         toAmount: BigDecimal? = null, description: String? = null, fee: BigDecimal = BigDecimal.ZERO) {
        val src = dao.account(from) ?: throw IllegalArgumentException("account_not_found")
        val dst = dao.account(to) ?: throw IllegalArgumentException("account_not_found")
        if (from == to) throw IllegalArgumentException("same_accounts")
        if (src.currencyCode != dst.currencyCode && toAmount == null) throw IllegalArgumentException("fx_to_amount_required")
        if (purpose == "card_payment" && dst.type != "credit_card") throw IllegalArgumentException("card_payment_target_not_card")
        val id = Remote.newId(); val outId = Remote.newId(); val inId = Remote.newId()
        val received = toAmount ?: amount
        val now = java.time.Instant.now()
        val legs = listOf(
            TxnEntity(outId, from, "transfer_out", "posted", amount.toPlainString(), src.currencyCode, amount.toPlainString(), date.toString(),
                description, null, null, null, id, null, null, "manual", null, 1, true, now.toString()),
            TxnEntity(inId, to, "transfer_in", "posted", received.toPlainString(), dst.currencyCode, received.toPlainString(), date.toString(),
                description, null, null, null, id, null, null, "manual", null, 1, true, now.plusMillis(1).toString()),
        )
        val params = row("p_id" to id, "p_from_account" to from, "p_to_account" to to, "p_from_amount" to amount, "p_date" to date.toString(),
            "p_to_amount" to toAmount, "p_purpose" to purpose, "p_description" to description, "p_fee_amount" to fee,
            "p_out_txn_id" to outId, "p_in_txn_id" to inId, "p_fee_txn_id" to if (fee.signum() > 0) Remote.newId() else null)
        db.withTransaction {
            dao.upsertTransactions(legs)
            enqueue(outId, "rpc", "create_transfer", params, if (purpose == "card_payment") "Card payment" else "Transfer")
        }
        // Confirmation of the rpc entry clears the out leg; the in leg is confirmed by the pull.
        kick()
    }

    data class NewAccount(
        val name: String, val type: String, val currency: String, val opening: BigDecimal, val openingDate: LocalDate,
        val institution: String? = null, val last4: String? = null,
        val creditLimit: BigDecimal? = null, val statementDay: Int? = null, val paymentDueDays: Int? = null, val apr: BigDecimal? = null,
    )

    suspend fun addAccount(a: NewAccount): String {
        val id = Remote.newId()
        val liability = a.type in setOf("credit_card", "loan", "other_liability")
        // Liabilities are stored negative while money is owed (calc-spec §3.2); the user types what is owed.
        val signed = if (liability) a.opening.negate() else a.opening
        val entity = AccountEntity(id, a.name, a.type, a.currency, liability, true, signed.toPlainString(), a.openingDate.toString(),
            a.institution, if (a.type == "credit_card") null else a.last4, null, null, signed.toPlainString(), 1)
        db.withTransaction {
            dao.upsertAccounts(listOf(entity))
            enqueue(id, "insert", "accounts", row("id" to id, "name" to a.name, "type" to a.type, "currency_code" to a.currency,
                "opening_balance" to signed, "opening_date" to a.openingDate.toString(), "institution_name" to a.institution,
                "account_last4" to if (a.type == "credit_card") null else a.last4), "New account ${a.name}")
            if (a.type == "credit_card") {
                val cardId = Remote.newId()
                enqueue(cardId, "insert", "credit_cards", row("id" to cardId, "account_id" to id, "bank_name" to (a.institution ?: a.name),
                    "card_name" to a.name, "credit_limit" to (a.creditLimit ?: BigDecimal.ZERO), "statement_day" to (a.statementDay ?: 1),
                    "payment_due_days" to (a.paymentDueDays ?: 20), "interest_rate_apr" to a.apr, "last4" to a.last4), "New card ${a.name}")
            }
        }
        kick()
        return id
    }

    suspend fun updateAccount(id: String, name: String, institution: String?, notes: String?) {
        val cur = dao.account(id) ?: return
        db.withTransaction {
            dao.upsertAccounts(listOf(cur.copy(name = name, institutionName = institution, notes = notes)))
            enqueue(id, "update", "accounts", row("name" to name, "institution_name" to institution, "notes" to notes), "Edit account",
                cur.version, row("name" to cur.name, "institution_name" to cur.institutionName, "notes" to cur.notes).toString())
        }
        kick()
    }

    suspend fun archiveAccount(id: String, archive: Boolean = true) {
        val cur = dao.account(id) ?: return
        val at = if (archive) java.time.Instant.now().toString() else null
        db.withTransaction {
            dao.upsertAccounts(listOf(cur.copy(archivedAt = at)))
            enqueue(id, "update", "accounts", row("archived_at" to at), if (archive) "Archive account" else "Restore account",
                cur.version, row("archived_at" to cur.archivedAt).toString())
        }
        kick()
    }

    /**
     * Removes an account that was added by mistake. Its transactions are deleted (transfers through
     * the server so both legs go), bills / subscriptions / recurring rules that pointed at it are
     * unlinked, a linked credit card is removed, and the account itself is soft-deleted.
     */
    suspend fun deleteAccount(id: String) {
        val cur = dao.account(id) ?: return
        val txns = dao.accountTransactions(id)
        txns.filter { it.transferId != null }.distinctBy { it.transferId }.forEach { deleteTransaction(it.id) }
        db.withTransaction {
            txns.filter { it.transferId == null }.forEach { t ->
                dao.deleteTransaction(t.id)
                enqueue(t.id, "delete", "transactions", JsonObject(emptyMap()), "Delete transaction", t.version)
            }
            dao.deleteAccount(id)
            enqueue(id, "update", "accounts", row("deleted_at" to java.time.Instant.now().toString()), "Delete account ${cur.name}",
                cur.version, row("deleted_at" to null).toString())
        }
        // Links held elsewhere: best effort while online; a later edit of those items can fix the rest.
        runCatching {
            for (table in listOf("recurring_rules", "bills", "subscriptions")) {
                remote.list<JsonObject>(table, "id,version") { eq("account_id", id) }.forEach { r ->
                    val rid = (r["id"] as kotlinx.serialization.json.JsonPrimitive).content
                    val ver = (r["version"] as kotlinx.serialization.json.JsonPrimitive).content.toInt()
                    val values = if (table == "recurring_rules") row("account_id" to null, "auto_post" to false) else row("account_id" to null)
                    runCatching { remote.update(table, rid, ver, values) }
                }
            }
            remote.list<JsonObject>("credit_cards", "id,version") { eq("account_id", id) }.forEach { c ->
                runCatching {
                    remote.softDelete("credit_cards", (c["id"] as kotlinx.serialization.json.JsonPrimitive).content,
                        (c["version"] as kotlinx.serialization.json.JsonPrimitive).content.toInt())
                }
            }
        }
        kick()
    }

    /**
     * Reconciliation: the statement says [statementBalance]; post the difference as an
     * adjustment (never as income/expense) so the ledger matches the bank.
     */
    suspend fun reconcile(accountId: String, statementBalance: BigDecimal, date: LocalDate): BigDecimal {
        val acct = dao.account(accountId) ?: throw IllegalArgumentException("account_not_found")
        val pending = dao.transactionsBetween("0001-01-01", "9999-12-31").filter { it.pending && it.accountId == accountId }
        val current = BigDecimal(acct.serverBalance) + pending.fold(BigDecimal.ZERO) { s, t -> s + t.signedAccountAmount() }
        val diff = statementBalance - current
        if (diff.signum() == 0) return diff
        addTransaction(NewTxn(if (diff.signum() > 0) "adjustment_in" else "adjustment_out", accountId, diff.abs(), acct.currencyCode, date,
            null, "Reconciliation adjustment", source = "manual"))
        return diff
    }

    suspend fun addCategory(name: String, kind: String, parentId: String?): String {
        val id = Remote.newId()
        db.withTransaction {
            dao.upsertCategories(listOf(CategoryEntity(id, parentId, kind, name, null, null, 100, null, 1)))
            enqueue(id, "insert", "categories", row("id" to id, "name" to name, "kind" to kind, "parent_id" to parentId), "New category $name")
        }
        kick()
        return id
    }

    suspend fun syncNow() = sync.syncOnce()

    /** True when the transaction exists on the server (no open outbox entry and confirmed locally). */
    suspend fun isSynced(id: String): Boolean = db.outbox().openFor(id) == 0 && dao.transaction(id)?.pending == false

    companion object {
        val DEFAULT_MINOR = mapOf("PKR" to 2, "USD" to 2, "AED" to 2, "GBP" to 2, "EUR" to 2, "SAR" to 2, "CAD" to 2, "AUD" to 2, "INR" to 2,
            "JPY" to 0, "KWD" to 3, "BHD" to 3, "OMR" to 3)
    }
}
