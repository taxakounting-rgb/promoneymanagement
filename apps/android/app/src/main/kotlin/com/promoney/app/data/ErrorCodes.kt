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
        "feature_disabled",
        "debt_payment_not_found",
        "debt_charge_not_found",
        "debt_charge_paid",
        "invalid_debt",
        "committee_payout_already_received",
        "committee_payment_not_found",
        "committee_round_already_paid",
        "committee_date_before_start",
        "committee_currency_mismatch",
        "code_generation_failed",
        "committee_not_active",
        "committee_not_found",
        "invalid_committee",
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
        "join_code_invalid",
        "rate_limited",
    )

    /** PostgREST / Postgres codes for "this function, table or column does not exist" — the Supabase project is on an older schema. */
    private val missingCodes = setOf("PGRST202", "PGRST204", "PGRST205", "42883", "42P01", "42703")

    fun isMissingOnServer(t: RestException): Boolean =
        (t as? io.github.jan.supabase.postgrest.exception.PostgrestRestException)?.code in missingCodes ||
            missingCodes.any { t.message.orEmpty().contains(it) } ||
            t.message.orEmpty().let { it.contains("Could not find the", true) || it.contains("schema cache", true) || it.contains("does not exist", true) }

    /** Supabase Auth codes for "this email already has an account". */
    private val existsCodes = setOf("user_already_exists", "email_exists", "identity_already_exists")

    private fun alreadyExists(m: String?) = m.orEmpty().let {
        it.contains("already registered", true) || it.contains("already been registered", true) ||
            it.contains("user already exists", true) || it.contains("email_exists") || it.contains("user_already_exists")
    }

    /** Supabase Auth could not hand the email to its mail server (SMTP settings). */
    private fun emailNotSent(m: String?) = m.orEmpty().let { it.contains("sending", true) && it.contains("email", true) }

    private fun isAuthCall(t: RestException) = t.message.orEmpty().contains("/auth/v1/")

    /** Postgres codes for "a value broke a rule" (check, not-null, foreign key, bad number or date). */
    private val invalidInputCodes = setOf("23514", "23502", "23503", "22P02", "22003", "22007", "22008")

    fun from(t: Throwable): String = when (t) {
        is HttpRequestException -> "network"
        is AuthRestException -> when {
            t.errorCode?.value in existsCodes || alreadyExists(t.message) -> "user_exists"
            t.errorCode?.value == "invalid_credentials" -> "invalid_credentials"
            t.errorCode?.value == "weak_password" -> "weak_password"
            t.errorCode?.value == "email_address_invalid" -> "invalid_email"
            t.statusCode == 429 -> "rate_limited"
            emailNotSent(t.message) -> "email_send_failed"
            else -> "generic"
        }
        is RestException -> if (isAuthCall(t) && alreadyExists(t.message)) "user_exists"
            else if (isAuthCall(t) && emailNotSent(t.message)) "email_send_failed"
            else dbCodes.firstOrNull { t.message.orEmpty().contains(it) }
            ?: if (t.statusCode == 429) "rate_limited" else if (isMissingOnServer(t)) "server_update_needed"
            else if ((t as? io.github.jan.supabase.postgrest.exception.PostgrestRestException)?.code in invalidInputCodes) "invalid_input" else "generic"
        is IllegalArgumentException -> t.message?.takeIf { it.matches(Regex("[a-z_]+")) } ?: "generic"
        else -> if (t is java.io.IOException) "network" else "generic"
    }
}
