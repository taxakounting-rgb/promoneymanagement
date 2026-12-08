package com.promoney.app.ui.lock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.R
import com.promoney.app.ui.components.pressable
import com.promoney.app.ui.theme.LocalMotion
import com.promoney.app.ui.theme.SplashGradient
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private val Brand = Color(0xFF0A5BFF)
private val EaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val EaseIn = CubicBezierEasing(0.5f, 0f, 0.75f, 0f)
private val EaseInOut = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

/** Progress of [v] inside the window [a]..[b], clamped to 0..1. */
private fun seg(v: Float, a: Float, b: Float) = ((v - a) / (b - a)).coerceIn(0f, 1f)

/** Ease-out with a small overshoot, for things that pop in. */
private fun back(x: Float): Float { val c1 = 1.70158f; val c3 = c1 + 1f; val y = x - 1f; return 1f + c3 * y * y * y + c1 * y * y }

/**
 * First-launch welcome: blue gradient, cards + floating coins, "Get Started".
 *  - Proportional on every screen: the whole layout is designed for a 360 x 720 dp phone and scales
 *    with the screen (smaller on small phones, larger on big phones and tablets), so it always looks
 *    like the same design rather than a stretched or shrunken one.
 *  - Coins and cards float on a sine wave read only in the draw phase: no per-frame recomposition.
 *  - Entry is staggered: cards rise in, coins pop, then headline, subtitle and button.
 *  - Get Started: the button folds into a circle, cards lift away and coins scatter, then the circle
 *    expands from the button and fills the screen with the sign-up background.
 */
@Composable
fun WelcomeSlides(done: () -> Unit) {
    val base = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.linearGradient(SplashGradient))) {
        val k = minOf(maxWidth / 360.dp, maxHeight / 720.dp).coerceIn(0.78f, 1.5f)
        CompositionLocalProvider(LocalDensity provides Density(base.density * k, base.fontScale.coerceIn(1f, 1.1f))) { WelcomeBody(done) }
    }
}

@Composable
private fun WelcomeBody(done: () -> Unit) {
    val motion = LocalMotion.current
    val next = MaterialTheme.colorScheme.background
    val wave = if (motion)
        rememberInfiniteTransition(label = "float").animateFloat(0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart), label = "t")
    else remember { mutableFloatStateOf(0.125f) }
    val enter = remember { Animatable(if (motion) 0f else 1f) }
    val leave = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(1300, easing = LinearEasing)) }

    fun start() {
        if (leaving) return
        leaving = true
        if (!motion) { done(); return }
        scope.launch {
            enter.snapTo(1f)
            leave.animateTo(1f, tween(1000, easing = LinearEasing))
            done()
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { rootPos = it.positionInRoot() }) {
        Column(
            Modifier.fillMaxHeight().widthIn(max = 440.dp).fillMaxWidth().align(Alignment.Center)
                .safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val s = minOf(maxWidth / 300.dp, maxHeight / 260.dp, 1.15f).coerceAtLeast(0.45f)
                Box(Modifier.requiredSize(300.dp, 260.dp).graphicsLayer { scaleX = s; scaleY = s }) {
                    CardsIllustration({ wave.value }, { enter.value }, { leave.value })
                }
            }
            // Headline, subtitle and button: staggered in, fade down and away on leave.
            fun Modifier.stagger(a: Float, b: Float) = graphicsLayer {
                val t = EaseOut.transform(seg(enter.value, a, b))
                val out = EaseIn.transform(seg(leave.value, 0f, 0.32f))
                translationY = (1f - t) * 22.dp.toPx() + out * 14.dp.toPx()
            }.graphicsLayer {
                val t = EaseOut.transform(seg(enter.value, a, b))
                val out = EaseIn.transform(seg(leave.value, 0f, 0.32f))
                alpha = t * (1f - out); compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            Text("Managing your finances made easy", Modifier.stagger(0.30f, 0.80f), color = Color.White,
                fontSize = 30.sp, lineHeight = 36.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(12.dp))
            Text("Track spending, set goals, and grow your wealth", Modifier.stagger(0.40f, 0.90f),
                color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(30.dp))
            Box(
                Modifier.fillMaxWidth().height(56.dp)
                    .graphicsLayer {
                        val t = EaseOut.transform(seg(enter.value, 0.5f, 1f))
                        translationY = (1f - t) * 22.dp.toPx()
                    }
                    .graphicsLayer { alpha = EaseOut.transform(seg(enter.value, 0.5f, 1f)); compositingStrategy = CompositingStrategy.ModulateAlpha }
                    .onGloballyPositioned { origin = it.boundsInRoot().center },
                contentAlignment = Alignment.Center,
            ) {
                // The pill folds into a 56 dp circle (width animates in the layout phase only).
                Box(
                    Modifier
                        .layout { m, c ->
                            val full = c.maxWidth; val h = 56.dp.roundToPx()
                            val morph = EaseInOut.transform(seg(leave.value, 0f, 0.26f))
                            val w = (full + (h - full) * morph).roundToInt().coerceAtLeast(h)
                            val p = m.measure(Constraints.fixed(w, h))
                            layout(w, h) { p.place(0, 0) }
                        }
                        .clip(RoundedCornerShape(50)).background(Color.White)
                        .pressable(label = "Get started", onClick = ::start),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier.wrapContentWidth(unbounded = true).graphicsLayer {
                            alpha = 1f - seg(leave.value, 0f, 0.12f); compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Get Started", color = Brand, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Brand)
                    }
                    // While the pill folds, the arrow settles in the middle of the circle.
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Brand,
                        modifier = Modifier.graphicsLayer {
                            alpha = seg(leave.value, 0.06f, 0.18f); compositingStrategy = CompositingStrategy.ModulateAlpha
                        })
                }
            }
        }
        // Reveal: the folded button expands into a circle that covers the whole screen,
        // shading from white into the sign-up background as it grows.
        if (leaving) Canvas(Modifier.fillMaxSize()) {
            val l = leave.value
            if (l < 0.28f) return@Canvas
            val c = origin - rootPos
            val far = max(max(hypot(c.x, c.y), hypot(size.width - c.x, c.y)), max(hypot(c.x, size.height - c.y), hypot(size.width - c.x, size.height - c.y)))
            val r0 = 28.dp.toPx()
            val t = EaseInOut.transform(seg(l, 0.28f, 1f))
            drawCircle(lerp(Color.White, next, seg(l, 0.3f, 0.85f)), radius = r0 + (far - r0) * t, center = c)
        }
    }
}

/**
 * Three stacked, tilted cards and three coins, drawn with shapes. All motion is read in graphicsLayer:
 * [wave] (0..1 looping) floats them, [enter] (0..1) brings them in, [leave] (0..1) sends them away.
 */
@Composable
private fun CardsIllustration(wave: () -> Float, enter: () -> Float, leave: () -> Float) {
    val white = Color.White
    Box(Modifier.size(300.dp, 260.dp)) {
        listOf(Triple(-14f, 0xFF00ABFC, 40.dp), Triple(-6f, 0xFF0897FF, 70.dp), Triple(4f, 0xFF0144EF, 100.dp)).forEachIndexed { i, (rot, color, top) ->
            Box(Modifier.align(Alignment.TopCenter).padding(top = top).size(230.dp, 140.dp)
                .graphicsLayer {
                    val p = sin(2 * PI * (wave() + i * 0.12)).toFloat()
                    val inT = EaseOut.transform(seg(enter(), i * 0.08f, 0.55f + i * 0.08f))
                    val outT = EaseIn.transform(seg(leave(), 0.02f + (2 - i) * 0.04f, 0.42f + (2 - i) * 0.04f))
                    rotationZ = rot + p * 0.8f + (1f - inT) * -10f + outT * (i - 1) * 7f
                    translationY = p * 3.dp.toPx() + (1f - inT) * 48.dp.toPx() - outT * (90 + i * 20).dp.toPx()
                    val sc = 0.92f + 0.08f * inT + 0.06f * outT
                    scaleX = sc; scaleY = sc
                }
                // Alpha on an inner layer, so the fade happens in the card's own (rotated) space.
                .graphicsLayer {
                    val inT = EaseOut.transform(seg(enter(), i * 0.08f, 0.55f + i * 0.08f))
                    val outT = EaseIn.transform(seg(leave(), 0.02f + (2 - i) * 0.04f, 0.42f + (2 - i) * 0.04f))
                    alpha = inT * (1f - outT); compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(Color(color), Color(color).copy(alpha = 0.75f))))
                .padding(18.dp)) {
                if (i == 2) {
                    Box(Modifier.size(36.dp, 26.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFFFD166)))
                    Row(Modifier.align(Alignment.BottomStart), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(4) { Box(Modifier.size(28.dp, 6.dp).clip(RoundedCornerShape(3.dp)).background(white.copy(alpha = 0.7f))) }
                    }
                    Image(painterResource(R.drawable.logo_white), null, Modifier.align(Alignment.TopEnd).size(26.dp))
                }
            }
        }
        // Coins: gold discs bobbing on a sine wave; they pop in after the cards and scatter outward on leave.
        data class Coin(val align: Alignment, val size: androidx.compose.ui.unit.Dp, val phase: Float, val dx: Float, val dy: Float)
        listOf(
            Coin(Alignment.TopStart, 46.dp, 0f, -1f, -0.8f),
            Coin(Alignment.TopEnd, 38.dp, 0.33f, 1f, -1f),
            Coin(Alignment.BottomEnd, 30.dp, 0.66f, 1f, 0.5f),
        ).forEachIndexed { i, c ->
            Box(Modifier.align(c.align).padding(8.dp)
                .graphicsLayer {
                    val p = sin(2 * PI * (wave() + c.phase)).toFloat()
                    val inT = seg(enter(), 0.35f + i * 0.09f, 0.7f + i * 0.09f)
                    val pop = if (inT >= 1f) 1f else back(inT)
                    val outT = EaseIn.transform(seg(leave(), i * 0.03f, 0.34f + i * 0.03f))
                    translationX = c.dx * outT * 110.dp.toPx()
                    translationY = p * 8.dp.toPx() + c.dy * outT * 110.dp.toPx()
                    rotationZ = p * 8f + outT * 90f * c.dx
                    scaleX = pop * (1f + 0.25f * outT); scaleY = scaleX
                }
                .graphicsLayer {
                    val inT = seg(enter(), 0.35f + i * 0.09f, 0.7f + i * 0.09f)
                    val outT = EaseIn.transform(seg(leave(), i * 0.03f, 0.34f + i * 0.03f))
                    alpha = (inT * 8f).coerceAtMost(1f) * (1f - outT); compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .size(c.size).clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xFFFFE08A), Color(0xFFF5B301)))),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(c.size * 0.62f).clip(CircleShape).background(Color(0xFFE0A200).copy(alpha = 0.55f)))
            }
        }
    }
}
