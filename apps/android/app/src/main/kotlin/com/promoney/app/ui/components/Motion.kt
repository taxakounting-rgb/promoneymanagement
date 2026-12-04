package com.promoney.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.theme.LocalMotion
import com.promoney.core.money.MoneyFormat
import java.math.BigDecimal
import java.math.RoundingMode

/** animateContentSize only when motion is on. */
@Composable
fun Modifier.motionSize(): Modifier = if (LocalMotion.current) this.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)) else this

/** Fades and lifts content in the first time it appears (no-op when motion is off). */
@Composable
fun EnterAnimated(content: @Composable () -> Unit) {
    if (!LocalMotion.current) { content(); return }
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(state, enter = fadeIn(tween(350)) + slideInVertically(tween(350, easing = FastOutSlowInEasing)) { it / 8 }) { content() }
}

/**
 * Counts smoothly from the previous value to the new one. Intermediate frames
 * are display-only; the final frame is always the exact stored amount.
 */
@Composable
fun AnimatedAmount(amount: BigDecimal, currency: String, style: TextStyle = AmountStyle, colorBySign: Boolean = false, minorUnits: Int = 2,
                   fixedColor: androidx.compose.ui.graphics.Color? = null) {
    val fc = LocalFinanceColors.current
    val color = when {
        fixedColor != null -> fixedColor
        !colorBySign -> MaterialTheme.colorScheme.onSurface
        amount.signum() > 0 -> fc.income
        amount.signum() < 0 -> fc.expense
        else -> MaterialTheme.colorScheme.onSurface
    }
    if (!LocalMotion.current) { Text(MoneyFormat.format(amount, currency, minorUnits), style = style, color = color, maxLines = 1); return }
    var from by remember { mutableStateOf(BigDecimal.ZERO) }
    val progress = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(amount) }
    LaunchedEffect(amount) {
        val start = shown
        from = start
        progress.snapTo(0f)
        progress.animateTo(1f, tween(800, easing = FastOutSlowInEasing)) {
            shown = if (value >= 1f) amount
                    else start + (amount - start).multiply(BigDecimal(value.toDouble())).setScale(minorUnits, RoundingMode.HALF_EVEN)
        }
        shown = amount
    }
    Text(MoneyFormat.format(shown, currency, minorUnits), style = style, color = color, maxLines = 1)
}
