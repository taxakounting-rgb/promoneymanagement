package com.promoney.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.core.theme.Palettes

/** Semantic colours Material 3 has no slot for (income/expense/transfer, canvas gradient…). */
@Immutable
data class FinanceColors(
    val income: Color, val expense: Color, val warning: Color, val info: Color, val transfer: Color,
    val muted: Color, val surface2: Color, val brand: Color, val brandSecondary: Color, val accent: Color,
    val canvas: Color, val gradientEnd: Color, val border: Color, val isDark: Boolean,
)

private fun hex(s: String) = Color(android.graphics.Color.parseColor(s))

fun financeColors(s: Palettes.Scheme, dark: Boolean) = FinanceColors(
    hex(s.income), hex(s.expense), hex(s.warning), hex(s.info), hex(s.transfer), hex(s.textMuted), hex(s.surface2),
    hex(s.brand), hex(s.brandSecondary), hex(s.accent), hex(s.canvas), hex(s.gradientEnd), hex(s.border), dark,
)

fun colorScheme(s: Palettes.Scheme, dark: Boolean): ColorScheme {
    val common: ColorScheme.() -> ColorScheme = { this }
    return if (dark) darkColorScheme(
        primary = hex(s.action), onPrimary = hex(s.onAction), primaryContainer = hex(s.surface2), onPrimaryContainer = hex(s.textPrimary),
        secondary = hex(s.brandSecondary), onSecondary = hex("#FFFFFF"), tertiary = hex(s.accent),
        background = hex(s.canvas), onBackground = hex(s.textPrimary), surface = hex(s.surface1), onSurface = hex(s.textPrimary),
        surfaceVariant = hex(s.surface2), onSurfaceVariant = hex(s.textSecondary), surfaceContainer = hex(s.surface1),
        surfaceContainerHigh = hex(s.surface2), surfaceContainerLow = hex(s.surface1), surfaceContainerHighest = hex(s.surface2),
        secondaryContainer = hex(s.surface2), onSecondaryContainer = hex(s.textPrimary),
        outline = hex(s.borderInteractive), outlineVariant = hex(s.border), error = hex(s.expense), onError = hex(s.canvas),
    ).common()
    else lightColorScheme(
        primary = hex(s.action), onPrimary = hex(s.onAction), primaryContainer = hex(s.surface2), onPrimaryContainer = hex(s.textPrimary),
        secondary = hex(s.brandSecondary), onSecondary = hex("#FFFFFF"), tertiary = hex(s.accent),
        background = hex(s.canvas), onBackground = hex(s.textPrimary), surface = hex(s.surface1), onSurface = hex(s.textPrimary),
        surfaceVariant = hex(s.surface2), onSurfaceVariant = hex(s.textSecondary), surfaceContainer = hex(s.surface1),
        surfaceContainerHigh = hex(s.surface2), surfaceContainerLow = hex(s.surface1), surfaceContainerHighest = hex(s.surface2),
        secondaryContainer = hex(s.surface2), onSecondaryContainer = hex(s.textPrimary),
        outline = hex(s.borderInteractive), outlineVariant = hex(s.border), error = hex(s.expense), onError = hex("#FFFFFF"),
    ).common()
}

val LocalFinanceColors = staticCompositionLocalOf { financeColors(Palettes.byId(Palettes.DEFAULT).dark, true) }

/** False when the user turned animations off or the phone has "Remove animations" on. */
val LocalMotion = staticCompositionLocalOf { true }

/** Amounts: monospace with tabular figures. */
/** Inter (UI text) and JetBrains Mono (amounts), bundled under res/font — SIL OFL 1.1 (assets/licenses). */
val Inter = FontFamily(
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.inter_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.inter_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.inter_semibold, FontWeight.SemiBold),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.inter_bold, FontWeight.Bold),
)
val MoneyFont = FontFamily(
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jetbrains_mono_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jetbrains_mono_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jetbrains_mono_bold, FontWeight.Bold),
)

private val AppTypography: Typography = Typography().let { t ->
    fun TextStyle.inter() = copy(fontFamily = Inter)
    Typography(
        displayLarge = t.displayLarge.inter(), displayMedium = t.displayMedium.inter(), displaySmall = t.displaySmall.inter(),
        headlineLarge = t.headlineLarge.inter(), headlineMedium = t.headlineMedium.inter(), headlineSmall = t.headlineSmall.inter(),
        titleLarge = t.titleLarge.inter(), titleMedium = t.titleMedium.inter(), titleSmall = t.titleSmall.inter(),
        bodyLarge = t.bodyLarge.inter(), bodyMedium = t.bodyMedium.inter(), bodySmall = t.bodySmall.inter(),
        labelLarge = t.labelLarge.inter(), labelMedium = t.labelMedium.inter(), labelSmall = t.labelSmall.inter(),
    )
}

val AmountStyle = TextStyle(fontFamily = MoneyFont, fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Dark-first with an accessible light variant, in the chosen palette. Dynamic
 * colour stays off so money semantics never change. Colour changes animate
 * smoothly when the user switches theme (unless motion is off).
 */
@Composable
fun ProMoneyTheme(
    darkTheme: Boolean = true,
    paletteId: String = Palettes.DEFAULT,
    motion: Boolean = true,
    content: @Composable () -> Unit,
) {
    val p = Palettes.byId(paletteId)
    val scheme = if (darkTheme) p.dark else p.light
    val target = colorScheme(scheme, darkTheme)
    val cs = if (motion) animated(target) else target
    CompositionLocalProvider(LocalFinanceColors provides financeColors(scheme, darkTheme), LocalMotion provides motion) {
        MaterialTheme(colorScheme = cs, typography = AppTypography, shapes = shapes, content = content)
    }
}

@Composable
private fun animated(t: ColorScheme): ColorScheme {
    @Composable fun a(c: Color) = animateColorAsState(c, tween(400), label = "theme").value
    return t.copy(
        primary = a(t.primary), background = a(t.background), surface = a(t.surface), surfaceVariant = a(t.surfaceVariant),
        onBackground = a(t.onBackground), onSurface = a(t.onSurface), onSurfaceVariant = a(t.onSurfaceVariant),
        secondary = a(t.secondary), tertiary = a(t.tertiary), outline = a(t.outline), outlineVariant = a(t.outlineVariant),
        surfaceContainer = a(t.surfaceContainer), surfaceContainerHigh = a(t.surfaceContainerHigh),
    )
}
