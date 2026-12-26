package com.promoney.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface LedgerDao {
    @Query("SELECT * FROM accounts ORDER BY archivedAt IS NOT NULL, name")
    fun observeAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts")
    suspend fun accounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun account(id: String): AccountEntity?

    @Upsert suspend fun upsertAccounts(rows: List<AccountEntity>)
    @Query("DELETE FROM accounts WHERE id = :id") suspend fun deleteAccount(id: String)
    @Query("UPDATE accounts SET serverBalance = :balance WHERE id = :id") suspend fun setBalance(id: String, balance: String)

    @Query("SELECT * FROM categories WHERE archivedAt IS NULL ORDER BY kind, sortOrder, name")
    fun observeCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories") suspend fun categories(): List<CategoryEntity>
    @Upsert suspend fun upsertCategories(rows: List<CategoryEntity>)
    @Query("DELETE FROM categories WHERE id = :id") suspend fun deleteCategory(id: String)

    @Query("SELECT * FROM transactions WHERE txnDate BETWEEN :from AND :to ORDER BY txnDate DESC, createdAt DESC, id DESC")
    fun observeTransactions(from: String, to: String): Flow<List<TxnEntity>>

    @Query("SELECT * FROM transactions WHERE accountId = :accountId") suspend fun accountTransactions(accountId: String): List<TxnEntity>

    @Query("SELECT * FROM transactions WHERE accountId = :accountId ORDER BY txnDate DESC, createdAt DESC, id DESC LIMIT :limit")
    fun observeAccountTransactions(accountId: String, limit: Int = 500): Flow<List<TxnEntity>>

    @Query("SELECT * FROM transactions ORDER BY txnDate DESC, createdAt DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TxnEntity>>

    /** Every cached transaction, newest first (for statement running balances). */
    @Query("SELECT * FROM transactions ORDER BY txnDate DESC, createdAt DESC, id DESC")
    fun observeAllTransactions(): Flow<List<TxnEntity>>

    @Query("SELECT * FROM transactions WHERE txnDate BETWEEN :from AND :to")
    suspend fun transactionsBetween(from: String, to: String): List<TxnEntity>

    @Query("SELECT * FROM transactions WHERE id = :id") suspend fun transaction(id: String): TxnEntity?
    @Query("SELECT * FROM transactions WHERE id = :id") fun observeTransaction(id: String): Flow<TxnEntity?>
    @Query("SELECT * FROM transactions WHERE pending = 1") fun observePending(): Flow<List<TxnEntity>>
    @Upsert suspend fun upsertTransactions(rows: List<TxnEntity>)
    @Query("DELETE FROM transactions WHERE id = :id") suspend fun deleteTransaction(id: String)
    @Query("DELETE FROM transactions WHERE transferId = :transferId") suspend fun deleteTransferLegs(transferId: String)
    @Query("UPDATE transactions SET pending = 0 WHERE id = :id") suspend fun confirm(id: String)
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox WHERE state = 'PENDING' AND nextAttemptAt <= :now ORDER BY createdAt LIMIT :limit")
    suspend fun ready(now: Long, limit: Int = 50): List<OutboxEntity>

    @Query("SELECT * FROM outbox ORDER BY createdAt") fun observeAll(): Flow<List<OutboxEntity>>
    @Query("SELECT COUNT(*) FROM outbox WHERE state IN ('PENDING','IN_FLIGHT')") fun observePendingCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM outbox WHERE state IN ('PENDING','IN_FLIGHT','CONFLICT','PARKED','REJECTED') AND recordId = :recordId")
    suspend fun openFor(recordId: String): Int
    @Query("SELECT MIN(nextAttemptAt) FROM outbox WHERE state = 'PENDING'") suspend fun nextAttempt(): Long?
    @Upsert suspend fun upsert(e: OutboxEntity)
    @Query("DELETE FROM outbox WHERE entryId = :id") suspend fun delete(id: String)
    @Query("UPDATE outbox SET state = 'PENDING' WHERE state = 'IN_FLIGHT'") suspend fun resetInFlight()
    /** Edits parked by older versions ("needs your decision") go out again: your latest edit wins. */
    @Query("UPDATE outbox SET state = 'PENDING', attempts = 0, nextAttemptAt = 0, errorCode = NULL WHERE state = 'PARKED' AND op IN ('update','delete') AND (errorCode LIKE 'financial_field_conflict%' OR errorCode = 'version_conflict')")
    suspend fun unparkConflicts()
    @Query("SELECT * FROM outbox WHERE entryId = :id") suspend fun get(id: String): OutboxEntity?
    @Query("SELECT * FROM outbox WHERE state IN ('REJECTED','PARKED') AND errorCode = :code")
    suspend fun stuckWith(code: String): List<OutboxEntity>
}

@Dao
interface KvDao {
    @Query("SELECT value FROM kv WHERE `key` = :key") suspend fun get(key: String): String?
    @Query("SELECT value FROM kv WHERE `key` = :key") fun observe(key: String): Flow<String?>
    @Upsert suspend fun put(e: KvEntity)
    @Query("DELETE FROM kv") suspend fun clear()
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAt DESC") fun observeAll(): Flow<List<LocalNotificationEntity>>
    @Query("SELECT COUNT(*) FROM notifications WHERE readAt IS NULL") fun observeUnread(): Flow<Int>
    @Query("SELECT COUNT(*) FROM notifications WHERE `key` = :key") suspend fun exists(key: String): Int
    @Upsert suspend fun upsert(n: LocalNotificationEntity)
    @Query("UPDATE notifications SET readAt = :at WHERE readAt IS NULL") suspend fun markAllRead(at: Long)
    @Query("UPDATE notifications SET readAt = :at WHERE `key` = :key") suspend fun markRead(key: String, at: Long)
    @Query("DELETE FROM notifications WHERE createdAt < :before") suspend fun purge(before: Long)
}
