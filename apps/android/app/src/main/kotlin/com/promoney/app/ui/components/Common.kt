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
import androidx.compose.foundation.background
import com.promoney.app.R
import com.promoney.designsystem.ProMoneyTokens

/** Error code (shared with web + database) → user-facing string. */
@StringRes
fun errorText(code: String): Int = when (code) {
    "invalid_name" -> R.string.error_invalid_name
    "invalid_email" -> R.string.error_invalid_email
    "weak_password" -> R.string.error_weak_password
    "user_exists" -> R.string.error_user_exists
    "invalid_credentials" -> R.string.error_invalid_credentials
    "rate_limited" -> R.string.error_rate_limited
    "network" -> R.string.error_network
    "required" -> R.string.error_required
    "invalid_amount" -> R.string.error_invalid_amount
    "amount_precision_exceeded" -> R.string.error_amount_precision_exceeded
    "invalid_account_name" -> R.string.error_invalid_account_name
    "unsupported_currency" -> R.string.error_unsupported_currency
    else -> R.string.error_generic
}

@Composable
fun ErrorMessage(code: String?) {
    if (code == null) return
    Text(
        stringResource(errorText(code)),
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
            .background(Brush.verticalGradient(listOf(ProMoneyTokens.Dark.bgCanvas, ProMoneyTokens.Dark.bgGradientEnd)))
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
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, loading: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    Button(onClick = onClick, enabled = !loading, modifier = modifier.heightIn(min = 48.dp)) {
        if (loading) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.heightIn(max = 20.dp).widthIn(max = 20.dp))
        else Text(text)
    }
}
