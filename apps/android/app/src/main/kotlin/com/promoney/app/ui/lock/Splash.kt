package com.promoney.app.ui.lock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.R
import com.promoney.app.ui.theme.Jakarta

/**
 * The animated launch splash (from the ProMoney splash design): the wallet "P" assembles from its
 * layers (body, top card, clasp with a click and a ring), a shine sweeps across it, the wordmark
 * wipes in, the tagline rises and a progress bar fills. It runs once per app start (about 3.5 s);
 * tap to skip. Light mode matches the design exactly; dark mode is the same animation on Midnight
 * black. With animations off it shows the finished frame briefly.
 */
@Composable
fun BrandSplash(dark: Boolean, motion: Boolean, onDone: () -> Unit) {
    val total = 3500f
    val time = remember { Animatable(if (motion) 0f else total) }
    LaunchedEffect(Unit) {
        if (motion) time.animateTo(total, tween(total.toInt(), easing = LinearEasing)) else kotlinx.coroutines.delay(700)
        onDone()
    }
    val t = time.value
    val bg = if (dark) Color(0xFF000000) else Color(0xFFF5F7FC)
    val tagColor = if (dark) Color(0xFFA1A1AA) else Color(0xFF5B6B8C)
    val proColor = if (dark) Color(0xFF8AB4FF) else Color(0xFF2563EB)
    val track = if (dark) Color(0xFF1C1C21) else Color(0xFFE1E7F3)

    Box(
        Modifier.fillMaxSize().background(bg)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Skip") { onDone() }
            .semantics { contentDescription = "ProMoney. Manage money like a pro." },
        contentAlignment = Alignment.Center,
    ) {
        // Soft brand light in the background, drifting slowly (blobIn .1s/1.2s, drift 9s alternate).
        val blobIn = progress(t, 100f, 1200f, FastOutSlowInEasing)
        val drift = if (t > 1300f) ((t - 1300f) / 9000f).coerceAtMost(1f) else 0f
        Box(Modifier.size(300.dp).align(Alignment.TopEnd)
            .graphicsLayer { translationX = 110.dp.toPx() - 24.dp.toPx() * drift; translationY = -90.dp.toPx() + 30.dp.toPx() * drift; scaleX = 1f + .08f * drift; scaleY = scaleX; alpha = blobIn }
            .blur(60.dp).clip(CircleShape).background(Color(0x212563EB)))
        Box(Modifier.size(280.dp).align(Alignment.BottomStart)
            .graphicsLayer { translationX = -120.dp.toPx() - 24.dp.toPx() * drift; translationY = 100.dp.toPx() + 30.dp.toPx() * drift; alpha = progress(t, 250f, 1200f, FastOutSlowInEasing) }
            .blur(60.dp).clip(CircleShape).background(Color(0x1C06B6D4)))

        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp)) {
            LogoMark(t, dark)
            Wordmark(t, dark)
            val rise = progress(t, 2000f, 700f, CubicBezierEasing(.2f, .8f, .2f, 1f))
            Text(
                buildAnnotatedString {
                    append("Manage money like a ")
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = proColor)) { append("pro") }
                    append(".")
                },
                color = tagColor, fontFamily = Jakarta, fontWeight = FontWeight.Medium, fontSize = 15.sp,
                modifier = Modifier.padding(top = 0.dp).graphicsLayer { alpha = rise; translationY = (1 - rise) * 12.dp.toPx() - 8.dp.toPx() },
            )
        }

        // Progress bar near the bottom (rise .5s @1.8s, fill 1.5s @2s).
        val barIn = progress(t, 1800f, 500f, FastOutSlowInEasing)
        val fill = progress(t, 2000f, 1500f, CubicBezierEasing(.6f, 0f, .2f, 1f))
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 118.dp).width(96.dp).height(4.dp)
            .graphicsLayer { alpha = barIn; translationY = (1 - barIn) * 12.dp.toPx() }
            .clip(RoundedCornerShape(9.dp)).background(track)
            .drawWithContent {
                drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF1E3A8A), Color(0xFF2563EB), Color(0xFF06B6D4)), endX = size.width),
                    size = Size(size.width * fill, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(9.dp.toPx()))
            })
    }
}

/** The wallet "P", built from its layers like the design (190 dp wide, 480:463). */
@Composable
private fun LogoMark(t: Float, dark: Boolean) {
    val body = painterResource(R.drawable.splash_body)
    val page = painterResource(R.drawable.splash_page)
    val clasp = painterResource(R.drawable.splash_clasp)
    val mask = painterResource(R.drawable.splash_mask)
    val density = LocalDensity.current
    Box(Modifier.width(190.dp).aspectRatio(480f / 463f)) {
        // body: bodyIn .8s, from translateY(34px) scale(.7) and transparent.
        val b = progress(t, 0f, 800f, CubicBezierEasing(.22f, 1.2f, .36f, 1f))
        Layer(body, Modifier.graphicsLayer {
            alpha = b.coerceIn(0f, 1f); translationY = (1 - b) * with(density) { 34.dp.toPx() }; scaleX = .7f + .3f * b; scaleY = scaleX
        })
        // top card: cardIn .75s @.55s, from translate(-10,-80) rotate(-14deg); opaque by 60 %.
        val c = progress(t, 550f, 750f, CubicBezierEasing(.25f, 1.3f, .4f, 1f))
        val cLin = progress(t, 550f, 750f, LinearEasing)
        Layer(page, Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(.7f, .6f)
            alpha = (cLin / .6f).coerceIn(0f, 1f)
            translationX = (1 - c) * with(density) { -10.dp.toPx() }; translationY = (1 - c) * with(density) { -80.dp.toPx() }; rotationZ = (1 - c) * -14f
        })
        // ring: 64 dp circle at the clasp, expands and fades (.8s @1.55s).
        val r = progress(t, 1550f, 800f, LinearEasing)
        if (r > 0f && r < 1f) androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width * .867f, size.height * .575f)
            val radius = 32.dp.toPx() * (.4f + 1.7f * r)
            val a = if (r < .12f) r / .12f * .9f else .9f * (1 - (r - .12f) / .88f)
            drawCircle(Color(0xFF2563EB).copy(alpha = .55f * a), radius, center, style = Stroke(2.dp.toPx()))
        }
        // clasp: claspIn .55s @1.05s from translateX(-46px) scaleX(.6); then "click" pulse .35s @1.6s.
        val k = progress(t, 1050f, 550f, CubicBezierEasing(.3f, 1.5f, .5f, 1f))
        val click = progress(t, 1600f, 350f, FastOutSlowInEasing).let { if (it <= 0f || it >= 1f) 0f else (if (it < .5f) it * 2 else (1 - it) * 2) }
        Layer(clasp, Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(.85f, .55f)
            alpha = k.coerceIn(0f, 1f); translationX = (1 - k) * with(density) { -46.dp.toPx() }
            scaleX = (.6f + .4f * k) * (1f + .12f * click); scaleY = 1f + .12f * click
        })
        // shine: a soft white band sweeps across the logo, masked to its shape (1s @1.9s).
        val s = progress(t, 1900f, 1000f, FastOutSlowInEasing)
        if (s > 0f && s < 1f) Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            val bandW = size.width * .38f
            val left = size.width * (-.6f + 1.85f * s)
            rotate(-20f, Offset(left + bandW / 2, size.height / 2)) {
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = if (dark) .45f else .75f), Color.Transparent), startX = left, endX = left + bandW),
                    topLeft = Offset(left, -size.height * .2f), size = Size(bandW, size.height * 1.4f))
            }
            // Keep the band only where the logo is (destination-in with the mask).
            drawIntoMask(mask)
        })
    }
}

/** Draws [mask] with DstIn so earlier drawing survives only inside the logo's shape. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawIntoMask(mask: Painter) {
    drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), androidx.compose.ui.graphics.Paint().apply { blendMode = BlendMode.DstIn })
    with(mask) { draw(size) }
    drawContext.canvas.restore()
}

/** Wordmark wipes in from the left (.9s @1.45s); in dark mode it is redrawn in light blues so it stays readable. */
@Composable
private fun Wordmark(t: Float, dark: Boolean) {
    val p = progress(t, 1450f, 900f, CubicBezierEasing(.6f, 0f, .2f, 1f))
    Image(
        painterResource(R.drawable.splash_word), contentDescription = null,
        modifier = Modifier.width(230.dp).aspectRatio(600f / 122f)
            .graphicsLayer { alpha = .2f + .8f * p; translationY = (1 - p) * 8.dp.toPx(); if (dark) compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                clipRect(right = size.width * p) {
                    this@drawWithContent.drawContent()
                    if (dark) drawRect(Brush.horizontalGradient(listOf(Color(0xFFE0E7FF), Color(0xFF93C5FD), Color(0xFF67E8F9))), blendMode = BlendMode.SrcIn)
                }
            },
    )
}

@Composable
private fun Layer(p: Painter, modifier: Modifier) = Image(p, contentDescription = null, modifier = Modifier.fillMaxSize().then(modifier))

/** 0→1 over [duration] ms starting at [delay] ms, eased (may overshoot for springy curves). */
private fun progress(t: Float, delay: Float, duration: Float, easing: Easing): Float {
    if (t <= delay) return 0f
    if (t >= delay + duration) return 1f
    return easing.transform((t - delay) / duration)
}
