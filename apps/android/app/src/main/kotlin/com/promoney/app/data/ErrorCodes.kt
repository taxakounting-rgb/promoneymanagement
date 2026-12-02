package com.promoney.app.data

import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException

/**
 * Maps exceptions to stable error codes (the same codes the web app and the
 * database use). Raw server text is never shown to users.
 */
object ErrorCodes {
    /** Stable machine codes raised by the database (PM4xx `message`). */
    val dbCodes = listOf(
        "onboarding_account_type_not_allowed",
        "withdrawal_exceeds_goal_balance",
        "debt_account_currency_mismatch",
        "portions_do_not_sum_to_amount",
        "principal_exceeds_outstanding",
        "same_currency_amount_mismatch",
        "card_payment_target_not_card",
        "email_link_session_required",
        "household_permission_denied",
        "payment_exceeds_outstanding",
        "fx_account_amount_required",
        "invalid_amortization_input",
        "payer_not_household_member",
        "use_compound_operation_api",
        "amount_precision_exceeded",
        "invitation_email_mismatch",
        "refund_currency_mismatch",
        "split_household_mismatch",
        "account_amount_mismatch",
        "account_currency_locked",
        "account_not_credit_card",
        "category_depth_exceeded",
        "last_admin_cannot_leave",
        "rate_precision_exceeded",
        "refund_exceeds_original",
        "category_kind_mismatch",
        "fx_to_amount_required",
        "refund_target_invalid",
        "split_user_not_member",
        "debt_has_no_schedule",
        "invalid_account_name",
        "invitation_not_found",
        "scope_not_accessible",
        "split_total_mismatch",
        "unsupported_currency",
        "account_type_locked",
        "expense_has_refunds",
        "invitation_expired",
        "transfer_not_found",
        "account_not_found",
        "debt_has_payments",
        "not_authenticated",
        "profile_not_found",
        "account_archived",
        "immutable_column",
        "invalid_timezone",
        "version_conflict",
        "debt_not_active",
        "debt_not_found",
        "invalid_amount",
        "invalid_email",
    )

    fun from(t: Throwable): String = when (t) {
        is HttpRequestException -> "network"
        is AuthRestException -> when {
            t.errorCode?.value == "user_already_exists" || t.message.orEmpty().contains("already registered", true) -> "user_exists"
            t.errorCode?.value == "invalid_credentials" -> "invalid_credentials"
            t.errorCode?.value == "weak_password" -> "weak_password"
            t.errorCode?.value == "email_address_invalid" -> "invalid_email"
            t.statusCode == 429 -> "rate_limited"
            else -> "generic"
        }
        is RestException -> dbCodes.firstOrNull { t.message.orEmpty().contains(it) } ?: if (t.statusCode == 429) "rate_limited" else "generic"
        is IllegalArgumentException -> t.message?.takeIf { it.matches(Regex("[a-z_]+")) } ?: "generic"
        else -> if (t is java.io.IOException) "network" else "generic"
    }
}
