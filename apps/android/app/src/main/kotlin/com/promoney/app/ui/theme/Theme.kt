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

val LocalFinanceColors = staticCompositionLocalOf { financeColors(Palettes.byId(Palettes.DEFAULT).light, false) }

/** False when the user turned animations off or the phone has "Remove animations" on. */
val LocalMotion = staticCompositionLocalOf { true }

/** Plus Jakarta Sans for everything (bundled in res/font, SIL OFL 1.1 — assets/licenses). */
val Jakarta = FontFamily(
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jakarta_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jakarta_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jakarta_semibold, FontWeight.SemiBold),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jakarta_bold, FontWeight.Bold),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jakarta_extrabold, FontWeight.ExtraBold),
    androidx.compose.ui.text.font.Font(com.promoney.app.R.font.jakarta_extrabold, FontWeight.Black),
)
/** Amounts use the same family with tabular (equal-width) digits so columns line up. */
val MoneyFont = Jakarta

private val AppTypography: Typography = Typography().let { t ->
    fun TextStyle.j(w: FontWeight? = null) = copy(fontFamily = Jakarta, fontWeight = w ?: fontWeight)
    Typography(
        displayLarge = t.displayLarge.j(FontWeight.ExtraBold), displayMedium = t.displayMedium.j(FontWeight.ExtraBold), displaySmall = t.displaySmall.j(FontWeight.ExtraBold),
        headlineLarge = t.headlineLarge.j(FontWeight.ExtraBold), headlineMedium = t.headlineMedium.j(FontWeight.ExtraBold), headlineSmall = t.headlineSmall.j(FontWeight.Bold),
        titleLarge = t.titleLarge.j(FontWeight.Bold), titleMedium = t.titleMedium.j(FontWeight.Bold), titleSmall = t.titleSmall.j(FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.j(FontWeight.Medium), bodyMedium = t.bodyMedium.j(), bodySmall = t.bodySmall.j(),
        labelLarge = t.labelLarge.j(FontWeight.SemiBold), labelMedium = t.labelMedium.j(FontWeight.SemiBold), labelSmall = t.labelSmall.j(FontWeight.SemiBold),
    )
}

/** Icon-container colours from the design brief: a strong hue on a pale background (dimmed in dark mode). */
@Immutable data class Tint(val fg: Color, val bg: Color)

object Tints {
    private fun t(fg: String, bg: String, dark: Boolean) =
        if (dark) Tint(hex(fg).copy(alpha = 1f).let { lerpToWhite(it, 0.35f) }, hex(fg).copy(alpha = 0.22f)) else Tint(hex(fg), hex(bg))
    private fun lerpToWhite(c: Color, f: Float) = Color(c.red + (1 - c.red) * f, c.green + (1 - c.green) * f, c.blue + (1 - c.blue) * f, 1f)
    fun blue(dark: Boolean) = t("#0050E6", "#EAF1FF", dark)   // logo royal blue
    fun violet(dark: Boolean) = t("#6626D9", "#F3EEFF", dark)
    fun amber(dark: Boolean) = t("#D97706", "#FFF8EC", dark)
    fun pink(dark: Boolean) = t("#C2185B", "#FFF0F5", dark)
    fun red(dark: Boolean) = t("#E03131", "#FFF0F0", dark)
    fun green(dark: Boolean) = t("#0A8C5A", "#EDFAF3", dark)
}

/** Shortcut: `tint { blue(it) }` picks the right variant for the current mode. */
@Composable
fun tint(pick: Tints.(Boolean) -> Tint): Tint = Tints.pick(LocalFinanceColors.current.isDark)

/** Logo gradients: navy → royal blue for the balance card, royal → bright blue for plans, blue for buttons. */
val HeroGradient = listOf(Color(0xFF00188D), Color(0xFF0144EF))
val PlanGradient = listOf(Color(0xFF0144EF), Color(0xFF0B7BE8))
val SplashGradient = listOf(Color(0xFF000814), Color(0xFF00188D), Color(0xFF0144EF))
val ActionGradient = listOf(Color(0xFF0A5BFF), Color(0xFF0033B8))

val AmountStyle = TextStyle(fontFamily = MoneyFont, fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold, fontSize = 16.sp)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

/**
 * The Midnight theme, dark (default) or light. Dynamic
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
