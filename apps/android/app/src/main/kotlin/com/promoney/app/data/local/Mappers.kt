package com.promoney.app.data.local

import com.promoney.app.data.remote.AccountDto
import com.promoney.app.data.remote.CategoryDto
import com.promoney.app.data.remote.TransactionDto
import java.math.BigDecimal

fun TransactionDto.toEntity(pending: Boolean = false) = TxnEntity(
    id, accountId, kind, status, amount.toPlainString(), currencyCode, (accountAmount ?: amount).toPlainString(), txnDate,
    description, notes, categoryId, paymentMethod, transferId, refundOfId, debtId, source, reconciledAt, version, pending, createdAt,
)

fun AccountDto.toEntity(serverBalance: String) = AccountEntity(
    id, name, type, currencyCode, isLiability, includeInNetWorth, openingBalance.toPlainString(), openingDate,
    institutionName, last4, notes, archivedAt, serverBalance, version,
)

fun CategoryDto.toEntity() = CategoryEntity(id, parentId, kind, name, icon, color, sortOrder, archivedAt, version)

/** Effect on the account balance, from the owner's perspective (calc-spec §3). */
fun TxnEntity.signedAccountAmount(): BigDecimal {
    val a = BigDecimal(accountAmount)
    return when (kind) {
        "income", "refund", "transfer_in", "adjustment_in", "debt_in" -> a
        else -> a.negate()
    }
}

val TxnEntity.isTransfer get() = kind == "transfer_in" || kind == "transfer_out"
val TxnEntity.amountDec: BigDecimal get() = BigDecimal(amount)
