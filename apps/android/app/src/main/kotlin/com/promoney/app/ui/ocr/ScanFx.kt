package com.promoney.app.ui.ocr

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.theme.LocalMotion

private val Laser = Color(0xFF3DA9FF)      // logo bright blue
private val LaserGlow = Color(0xFF22D3EE)  // cyan edge

/**
 * The receipt photo inside a scanner frame. While [scanning], a glowing line sweeps up and down
 * with a light trail, the corner brackets breathe and the photo is slightly dimmed outside the
 * line. When [done] turns true a check mark pops in the middle. Static when animations are off.
 */
@Composable
fun ScannerFrame(image: ImageBitmap, scanning: Boolean, done: Boolean, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val loop = rememberInfiniteTransition(label = "scan")
    val sweep by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweep")
    val breathe by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "breathe")
    val pop = remember { Animatable(0f) }
    LaunchedEffect(done) { if (done) { pop.snapTo(0f); pop.animateTo(1f, if (motion) spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow) else tween(0)) } else pop.snapTo(0f) }
    val y = if (motion && scanning) sweep else .5f

    Box(modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF05080F)), contentAlignment = Alignment.Center) {
        Image(image, "Receipt photo", Modifier.fillMaxSize().padding(18.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
        Canvas(Modifier.fillMaxSize()) {
            val inset = 10.dp.toPx()
            if (scanning) {
                // Dim everything except a band around the line, then the trail and the line itself.
                val lineY = inset + (size.height - 2 * inset) * y
                drawRect(Color.Black.copy(alpha = .28f))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Laser.copy(alpha = .28f), Color.Transparent),
                    startY = lineY - 70.dp.toPx(), endY = lineY + 70.dp.toPx()), topLeft = Offset(0f, lineY - 70.dp.toPx()), size = Size(size.width, 140.dp.toPx()))
                drawLine(Brush.horizontalGradient(listOf(Color.Transparent, LaserGlow, Laser, LaserGlow, Color.Transparent)),
                    Offset(inset, lineY), Offset(size.width - inset, lineY), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                drawLine(Laser.copy(alpha = .35f), Offset(inset, lineY), Offset(size.width - inset, lineY), strokeWidth = 12.dp.toPx(), cap = StrokeCap.Round)
            }
            brackets(inset, if (motion && scanning) 22.dp.toPx() + 6.dp.toPx() * breathe else 24.dp.toPx(), if (done) Color(0xFF34D399) else Laser)
        }
        if (pop.value > 0f) Box(Modifier.size(76.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value; alpha = pop.value.coerceIn(0f, 1f) }
            .clip(CircleShape).background(Color(0xFF10B981)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, "Receipt read", tint = Color.White, modifier = Modifier.size(44.dp))
        }
    }
}

/** Four rounded viewfinder corners. */
private fun DrawScope.brackets(inset: Float, len: Float, color: Color) {
    val w = 4.dp.toPx(); val r = 14.dp.toPx()
    val l = inset; val t = inset; val rr = size.width - inset; val b = size.height - inset
    val st = Stroke(w, cap = StrokeCap.Round)
    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(x, y + dy * len); lineTo(x, y + dy * r)
            quadraticTo(x, y, x + dx * r, y); lineTo(x + dx * len, y)
        }
        drawPath(p, color, style = st)
    }
    corner(l, t, 1f, 1f); corner(rr, t, -1f, 1f); corner(l, b, 1f, -1f); corner(rr, b, -1f, -1f)
}

/** "Reading receipt" with steps that change while ML Kit works, plus three bouncing dots. */
@Composable
fun ScanningStatus() {
    val fc = LocalFinanceColors.current
    val steps = listOf("Finding the merchant", "Reading the date", "Finding the total", "Checking tax and currency")
    var i by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(650); i = (i + 1) % steps.size } }
    val loop = rememberInfiniteTransition(label = "dots")
    val phase by loop.animateFloat(0f, 3f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "phase")
    val motion = LocalMotion.current
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Reading receipt", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            repeat(3) { d ->
                val lift = if (motion) (1f - kotlin.math.abs(((phase - d + 3f) % 3f) - .5f).coerceAtMost(1f)) else 0f
                Box(Modifier.padding(top = 4.dp).size(6.dp).graphicsLayer { translationY = -5.dp.toPx() * lift }.clip(CircleShape).background(Laser))
            }
        }
        Text(steps[i] + "…", style = MaterialTheme.typography.bodySmall, color = fc.muted)
    }
}

/** Empty state before a photo: a receipt icon with a gentle scan line looping over it. */
@Composable
fun ScanIdleHero() {
    val fc = LocalFinanceColors.current
    val motion = LocalMotion.current
    val loop = rememberInfiniteTransition(label = "idle")
    val y by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "y")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(110.dp).clip(RoundedCornerShape(28.dp)).background(fc.surface2), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.DocumentScanner, null, tint = Laser, modifier = Modifier.size(56.dp))
            Canvas(Modifier.fillMaxSize()) {
                val ly = size.height * (.18f + .64f * (if (motion) y else .5f))
                drawLine(Brush.horizontalGradient(listOf(Color.Transparent, LaserGlow, Color.Transparent)), Offset(size.width * .12f, ly), Offset(size.width * .88f, ly),
                    strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                drawRoundRect(Laser.copy(alpha = .25f), style = Stroke(2.dp.toPx()), cornerRadius = CornerRadius(28.dp.toPx()))
            }
        }
        Text("Scan a receipt", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text("Take a photo or pick one. We fill in the merchant, date and total for you to check.",
            style = MaterialTheme.typography.bodySmall, color = fc.muted, modifier = Modifier.padding(horizontal = 24.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
