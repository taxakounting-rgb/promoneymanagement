package com.promoney.app.data

import com.promoney.core.money.CurrencyInfo
import com.promoney.core.onboarding.OnboardingSubmission
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class ProfileRow(
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("default_currency") val defaultCurrency: String = "PKR",
    @SerialName("onboarding_completed_at") val onboardingCompletedAt: String? = null,
    @SerialName("email_verified_at") val emailVerifiedAt: String? = null,
)

@Serializable
private data class CurrencyRow(val code: String, @SerialName("minor_units") val minorUnits: Int)

@Singleton
class OnboardingRepository @Inject constructor(private val supabase: SupabaseClient) {
    suspend fun profile(): ProfileRow? {
        val uid = supabase.auth.currentUserOrNull()?.id ?: return null
        return supabase.from("profiles")
            .select(Columns.list("display_name", "default_currency", "onboarding_completed_at", "email_verified_at")) {
                filter { eq("id", uid) }
            }
            .decodeSingleOrNull<ProfileRow>()
    }

    /** Pinned currencies first, then every other active ISO 4217 currency. */
    suspend fun currencies(): List<CurrencyInfo> {
        val rows = supabase.from("currencies").select(Columns.list("code", "minor_units")) {
            filter { eq("is_active", true) }
        }.decodeList<CurrencyRow>()
        val all = rows.map { CurrencyInfo(it.code, it.minorUnits) }
        val pinned = PINNED.mapNotNull { code -> all.firstOrNull { it.code == code } }
        return pinned + all.filter { it.code !in PINNED }.sortedBy { it.code }
    }

    /**
     * One atomic, idempotent call (public.complete_onboarding). Amounts are sent
     * as plain decimal strings so no binary floating point is ever involved.
     */
    suspend fun complete(s: OnboardingSubmission) {
        supabase.postgrest.rpc(
            "complete_onboarding",
            buildJsonObject {
                put("p_default_currency", s.currencyCode)
                put("p_account_name", s.accountName)
                put("p_account_type", s.accountType.apiValue)
                put("p_opening_balance", s.openingBalance.toPlainString())
                put("p_monthly_budget", s.monthlyBudget?.toPlainString())   // null = budget step skipped
            },
        )
    }

    companion object {
        val PINNED = listOf("PKR", "USD", "AED", "GBP", "EUR", "SAR", "CAD", "AUD", "INR")
    }
}
