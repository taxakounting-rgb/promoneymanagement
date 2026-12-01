package com.promoney.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.promoney.designsystem.ProMoneyTokens

/** Semantic colours Material 3 has no slot for (income/expense/transfer). */
@Immutable
data class FinanceColors(
    val income: Color, val expense: Color, val warning: Color, val transfer: Color,
    val muted: Color, val surface2: Color, val brand: Color, val accent: Color,
)

val LocalFinanceColors = staticCompositionLocalOf {
    with(ProMoneyTokens.Dark) {
        FinanceColors(incomeText, expenseText, warningText, transferPrimary, textMuted, bgSurface2, brandPrimary, brandAccent)
    }
}

/** Amounts: monospace with tabular figures (JetBrains Mono when bundled; system mono until then). */
val AmountStyle = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)

private val dark = with(ProMoneyTokens.Dark) {
    darkColorScheme(
        primary = actionPrimaryBg, onPrimary = actionPrimaryFg,
        secondary = brandSecondary, tertiary = brandAccent,
        background = bgCanvas, onBackground = textPrimary,
        surface = bgSurface1, onSurface = textPrimary,
        surfaceVariant = bgSurface2, onSurfaceVariant = textSecondary,
        outline = borderInteractive, outlineVariant = borderSubtle,
        error = expenseText, onError = bgCanvas,
    )
}
private val light = with(ProMoneyTokens.Light) {
    lightColorScheme(
        primary = actionPrimaryBg, onPrimary = actionPrimaryFg,
        secondary = brandSecondary, tertiary = brandAccent,
        background = bgCanvas, onBackground = textPrimary,
        surface = bgSurface1, onSurface = textPrimary,
        surfaceVariant = bgSurface2, onSurfaceVariant = textSecondary,
        outline = borderInteractive, outlineVariant = borderSubtle,
        error = expenseText, onError = bgSurface1,
    )
}

/**
 * Dark-first (the default) with an accessible light theme. Dynamic colour is
 * deliberately off so financial semantics (income green / expense rose) never change.
 */
@Composable
fun ProMoneyTheme(
    // Dark is the product default; Settings (Phase 2) passes the user's Dark / Light / System choice.
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val finance = if (darkTheme) {
        with(ProMoneyTokens.Dark) { FinanceColors(incomeText, expenseText, warningText, transferPrimary, textMuted, bgSurface2, brandPrimary, brandAccent) }
    } else {
        with(ProMoneyTokens.Light) { FinanceColors(incomeText, expenseText, warningText, transferPrimary, textMuted, bgSurface2, brandPrimary, brandAccent) }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalFinanceColors provides finance) {
        MaterialTheme(colorScheme = if (darkTheme) dark else light, typography = Typography(), content = content)
    }
}
