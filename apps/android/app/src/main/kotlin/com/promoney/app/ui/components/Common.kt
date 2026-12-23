package com.promoney.app.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import com.promoney.app.R
import com.promoney.app.ui.theme.LocalFinanceColors

/** Error code (shared with web + database) → user-facing string. */
@StringRes
fun errorText(code: String): Int = when (code) {
    "network" -> R.string.error_network
    "invalid_name" -> R.string.error_invalid_name
    "invalid_email" -> R.string.error_invalid_email
    "weak_password" -> R.string.error_weak_password
    "user_exists" -> R.string.error_user_exists
    "signups_closed" -> R.string.error_signups_closed
    "feature_disabled" -> R.string.error_feature_disabled
    "email_send_failed" -> R.string.error_email_send_failed
    "invalid_credentials" -> R.string.error_invalid_credentials
    "rate_limited" -> R.string.error_rate_limited
    "required" -> R.string.error_required
    "invalid_amount" -> R.string.error_invalid_amount
    "amount_precision_exceeded" -> R.string.error_amount_precision_exceeded
    "invalid_account_name" -> R.string.error_invalid_account_name
    "unsupported_currency" -> R.string.error_unsupported_currency
    "account_amount_mismatch" -> R.string.error_account_amount_mismatch
    "account_archived" -> R.string.error_account_archived
    "account_currency_locked" -> R.string.error_account_currency_locked
    "account_not_credit_card" -> R.string.error_account_not_credit_card
    "account_not_found" -> R.string.error_account_not_found
    "account_type_locked" -> R.string.error_account_type_locked
    "card_payment_target_not_card" -> R.string.error_card_payment_target_not_card
    "category_depth_exceeded" -> R.string.error_category_depth_exceeded
    "category_kind_mismatch" -> R.string.error_category_kind_mismatch
    "debt_account_currency_mismatch" -> R.string.error_debt_account_currency_mismatch
    "debt_has_no_schedule" -> R.string.error_debt_has_no_schedule
    "debt_has_payments" -> R.string.error_debt_has_payments
    "debt_not_active" -> R.string.error_debt_not_active
    "debt_not_found" -> R.string.error_debt_not_found
    "email_link_session_required" -> R.string.error_email_link_session_required
    "expense_has_refunds" -> R.string.error_expense_has_refunds
    "fx_account_amount_required" -> R.string.error_fx_account_amount_required
    "fx_to_amount_required" -> R.string.error_fx_to_amount_required
    "household_permission_denied" -> R.string.error_household_permission_denied
    "immutable_column" -> R.string.error_immutable_column
    "invalid_amortization_input" -> R.string.error_invalid_amortization_input
    "invalid_timezone" -> R.string.error_invalid_timezone
    "invitation_email_mismatch" -> R.string.error_invitation_email_mismatch
    "invitation_expired" -> R.string.error_invitation_expired
    "invitation_not_found" -> R.string.error_invitation_not_found
    "join_code_invalid" -> R.string.error_join_code_invalid
    "last_admin_cannot_leave" -> R.string.error_last_admin_cannot_leave
    "not_authenticated" -> R.string.error_not_authenticated
    "onboarding_account_type_not_allowed" -> R.string.error_onboarding_account_type_not_allowed
    "payer_not_household_member" -> R.string.error_payer_not_household_member
    "payment_exceeds_outstanding" -> R.string.error_payment_exceeds_outstanding
    "portions_do_not_sum_to_amount" -> R.string.error_portions_do_not_sum_to_amount
    "principal_exceeds_outstanding" -> R.string.error_principal_exceeds_outstanding
    "profile_not_found" -> R.string.error_profile_not_found
    "rate_precision_exceeded" -> R.string.error_rate_precision_exceeded
    "refund_currency_mismatch" -> R.string.error_refund_currency_mismatch
    "refund_exceeds_original" -> R.string.error_refund_exceeds_original
    "refund_target_invalid" -> R.string.error_refund_target_invalid
    "same_currency_amount_mismatch" -> R.string.error_same_currency_amount_mismatch
    "scope_not_accessible" -> R.string.error_scope_not_accessible
    "split_household_mismatch" -> R.string.error_split_household_mismatch
    "split_total_mismatch" -> R.string.error_split_total_mismatch
    "split_user_not_member" -> R.string.error_split_user_not_member
    "transfer_not_found" -> R.string.error_transfer_not_found
    "use_compound_operation_api" -> R.string.error_use_compound_operation_api
    "version_conflict" -> R.string.error_version_conflict
    "withdrawal_exceeds_goal_balance" -> R.string.error_withdrawal_exceeds_goal_balance
    "invalid_date" -> R.string.error_invalid_date
    "same_accounts" -> R.string.error_same_accounts
    "possible_duplicate" -> R.string.error_possible_duplicate
    "invalid_pin" -> R.string.error_invalid_pin
    "wrong_pin" -> R.string.error_wrong_pin
    "file_too_large" -> R.string.error_file_too_large
    "already_matches" -> R.string.error_already_matches
    "not_found" -> R.string.error_not_found
    "server_update_needed" -> R.string.error_server_update_needed
    "code_generation_failed" -> R.string.error_code_generation_failed
    "committee_not_found" -> R.string.error_committee_not_found
    "committee_not_active" -> R.string.error_committee_not_active
    "invalid_committee" -> R.string.error_invalid_committee
    "committee_currency_mismatch" -> R.string.error_committee_currency_mismatch
    "committee_round_already_paid" -> R.string.error_committee_round_already_paid
    "committee_payout_already_received" -> R.string.error_committee_payout_already_received
    "committee_date_before_start" -> R.string.error_committee_date_before_start
    "committee_payment_not_found" -> R.string.error_committee_payment_not_found
    "invalid_debt" -> R.string.error_invalid_debt
    "debt_charge_paid" -> R.string.error_debt_charge_paid
    "debt_payment_not_found" -> R.string.error_debt_payment_not_found
    "debt_charge_not_found" -> R.string.error_debt_charge_not_found
    "invalid_input" -> R.string.error_invalid_input
    else -> R.string.error_generic
}

@Composable
fun ErrorMessage(code: String?) {
    if (code == null) return
    Text(
        // Codes map to translated strings; a full sentence (screen-side validation) is shown as written.
        if (code.contains(' ')) code else stringResource(errorText(code)),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
    )
}

/** Gradient canvas + centred, scrollable, max-width column (phones and tablets). */
@Composable
fun FormScaffold(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(LocalFinanceColors.current.canvas, LocalFinanceColors.current.gradientEnd)))
            .safeDrawingPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LogoLockup()
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, loading: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    Button(onClick = onClick, enabled = !loading, modifier = modifier.heightIn(min = 48.dp), contentPadding = ButtonPadding) {
        if (loading) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.heightIn(max = 20.dp).widthIn(max = 20.dp))
        else OneLine(text)
    }
}

/** Button padding that leaves room for a label when two or three buttons share a row. */
val ButtonPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/** A button label that always stays on one line: the text shrinks a little instead of wrapping. */
@Composable
fun OneLine(text: String, color: androidx.compose.ui.graphics.Color = androidx.compose.material3.LocalContentColor.current) {
    val style = androidx.compose.material3.LocalTextStyle.current
    androidx.compose.foundation.text.BasicText(
        text, style = style.copy(color = color), maxLines = 1,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}

/** Outlined button for a row of actions; its label stays on one line. */
@Composable
fun RowButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, color: androidx.compose.ui.graphics.Color? = null) {
    androidx.compose.material3.OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled, contentPadding = ButtonPadding) {
        OneLine(text, color ?: androidx.compose.material3.LocalContentColor.current)
    }
}
