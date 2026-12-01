package com.promoney.app.data

import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException

/**
 * Maps exceptions to stable error codes (the same codes the web app and the
 * database use). Raw server text is never shown to users.
 */
object ErrorCodes {
    private val dbCodes = listOf(
        "unsupported_currency", "invalid_account_name", "onboarding_account_type_not_allowed",
        "amount_precision_exceeded", "invalid_amount", "version_conflict",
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
        else -> "generic"
    }
}
