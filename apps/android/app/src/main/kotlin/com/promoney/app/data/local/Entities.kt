package com.promoney.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Money columns are TEXT holding exact decimal strings (never REAL).

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String,
    val currencyCode: String,
    val isLiability: Boolean,
    val includeInNetWorth: Boolean,
    val openingBalance: String,
    val openingDate: String,
    val institutionName: String?,
    val last4: String?,
    val notes: String?,
    val archivedAt: String?,
    /** Balance from the server's account_balances view at last refresh. */
    val serverBalance: String,
    val version: Int,
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val parentId: String?,
    val kind: String,
    val name: String,
    val icon: String?,
    val color: String?,
    val sortOrder: Int,
    val archivedAt: String?,
    val version: Int,
)

@Entity(tableName = "transactions", indices = [Index("accountId"), Index("txnDate"), Index("categoryId")])
data class TxnEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val kind: String,
    val status: String,
    val amount: String,
    val currencyCode: String,
    val accountAmount: String,
    val txnDate: String,
    val description: String?,
    val notes: String?,
    val categoryId: String?,
    val paymentMethod: String?,
    val transferId: String?,
    val refundOfId: String?,
    val debtId: String?,
    val source: String?,
    val reconciledAt: String?,
    val version: Int,
    /** True until the server confirms this write (shown as "Pending sync"). */
    val pending: Boolean,
    /** When the row was entered (server created_at, or the device clock for a new local row). Orders rows within a day. */
    val createdAt: String? = null,
)

@Entity(tableName = "outbox", indices = [Index("state"), Index("recordId")])
data class OutboxEntity(
    @PrimaryKey val entryId: String,
    /** Record the entry writes (idempotency key). */
    val recordId: String,
    /** insert · update · delete · rpc */
    val op: String,
    /** Table name, or RPC name for op = rpc. */
    val target: String,
    /** JSON body (insert/update values or RPC parameters). */
    val payload: String,
    /** JSON of the row the user edited from (update only), for three-way merge. */
    val base: String?,
    val version: Int?,
    val state: String,
    val attempts: Int,
    val nextAttemptAt: Long,
    val errorCode: String?,
    val createdAt: Long,
    /** Human description for the Sync screen. */
    val label: String,
)

@Entity(tableName = "kv")
data class KvEntity(@PrimaryKey val key: String, val value: String)

/** In-app notification centre (kept 30 days, like the server notification_log). */
@Entity(tableName = "notifications", indices = [Index("createdAt")])
data class LocalNotificationEntity(
    @PrimaryKey val key: String,
    val type: String,
    val title: String,
    val body: String,
    val deepLink: String?,
    val createdAt: Long,
    val readAt: Long?,
)
