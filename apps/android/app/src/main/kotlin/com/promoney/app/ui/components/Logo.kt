package com.promoney.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.promoney.app.R
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.theme.LocalMotion

/**
 * The ProMoney wallet logo (same art as the app icon). It pops in with a spring on first
 * show; with [float] it also bobs gently. Both are skipped when motion is off.
 */
@Composable
fun LogoMark(size: Dp = 48.dp, float: Boolean = false, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val pop = remember { Animatable(if (motion) 0.6f else 1f) }
    LaunchedEffect(motion) { if (motion) pop.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)) }
    val bob = if (motion && float) {
        rememberInfiniteTransition(label = "logo").animateFloat(0f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "bob").value
    } else 0f
    Image(
        painterResource(R.drawable.logo_mark),
        contentDescription = null,
        modifier = modifier.size(size).graphicsLayer {
            scaleX = pop.value; scaleY = pop.value
            alpha = ((pop.value - 0.6f) / 0.4f).coerceIn(0f, 1f)
            translationY = -bob * 6.dp.toPx()
        },
    )
}

/** Mark + wordmark, used at the top of the sign-in / sign-up forms. */
@Composable
fun LogoLockup(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LogoMark(40.dp)
        Column {
            Text("ProMoney", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
            Text("Management", style = MaterialTheme.typography.labelMedium, color = LocalFinanceColors.current.muted)
        }
    }
}
