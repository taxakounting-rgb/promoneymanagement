package com.promoney.app.ui.lock

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import com.promoney.app.ui.components.pressable
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.repos
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.security.PinLockoutPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Full-screen app lock: biometric (if enabled and available) with the PIN as fallback. */
@Composable
fun LockScreen(biometric: Boolean, onUnlocked: () -> Unit, onAccountLocked: () -> Unit) {
    val r = repos()
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var until by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(until) { while (until > System.currentTimeMillis()) { now = System.currentTimeMillis(); delay(500) }; now = System.currentTimeMillis() }
    LaunchedEffect(Unit) {
        (r.pins.check() as? PinLockoutPolicy.Decision.TemporarilyLocked)?.let { until = it.untilEpochMs }
        val activity = context as? FragmentActivity
        if (biometric && activity != null && BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS) {
            BiometricPrompt(activity, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()
            }).authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock ProMoney").setNegativeButtonText("Use PIN")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build())
        }
    }
    fun submit() {
        when (val d = r.pins.verify(pin)) {
            PinLockoutPolicy.Decision.Allowed -> onUnlocked()
            PinLockoutPolicy.Decision.AccountLocked -> onAccountLocked()
            is PinLockoutPolicy.Decision.TemporarilyLocked -> {
                pin = ""
                val rec = r.pins.record()
                if (d.untilEpochMs > System.currentTimeMillis()) { until = d.untilEpochMs; message = "Too many attempts." }
                else message = "Wrong PIN. ${PinLockoutPolicy.HARD_LOCK_AT - rec.failedAttempts} tries left before this device is signed out."
            }
        }
    }
    val waiting = until > now
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("ProMoney is locked", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.semantics { contentDescription = "${pin.length} digits entered" }) {
                repeat(6) { i -> Box(Modifier.size(14.dp).padding(1.dp)) { Surface(shape = MaterialTheme.shapes.extraLarge, color = if (i < pin.length) LocalFinanceColors.current.brand else LocalFinanceColors.current.surface2, modifier = Modifier.fillMaxSize()) {} } }
            }
            Spacer(Modifier.height(12.dp))
            Text(if (waiting) "Try again in ${(until - now) / 1000 + 1} s" else message ?: "Enter your PIN", color = if (message != null || waiting) LocalFinanceColors.current.warning else MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK")).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { k ->
                        FilledTonalButton(onClick = {
                            when (k) { "⌫" -> pin = pin.dropLast(1); "OK" -> if (pin.length >= 4) submit(); else -> if (pin.length < 6) pin += k }
                        }, enabled = !waiting, modifier = Modifier.size(76.dp).padding(4.dp)) { Text(k, style = MaterialTheme.typography.titleLarge) }
                    }
                }
            }
        }
    }
}

/** First-launch splash (design brief screen 1): blue gradient, cards + coins illustration, "Get Started". */
@Composable
fun WelcomeSlides(done: () -> Unit) {
    val motion = com.promoney.app.ui.theme.LocalMotion.current
    val float = if (motion) androidx.compose.animation.core.rememberInfiniteTransition(label = "coins")
        .animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(2200), androidx.compose.animation.core.RepeatMode.Reverse), label = "f").value else 0.5f
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()
        .background(androidx.compose.ui.graphics.Brush.linearGradient(com.promoney.app.ui.theme.SplashGradient))
        .safeDrawingPadding()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CardsIllustration(float) }
            com.promoney.app.ui.components.EnterAnimated {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Managing your finances made easy", style = MaterialTheme.typography.headlineLarge, color = androidx.compose.ui.graphics.Color.White,
                        textAlign = TextAlign.Center, fontWeight = androidx.compose.ui.text.font.FontWeight.ExtraBold)
                    Spacer(Modifier.height(12.dp))
                    Text("Track spending, set goals, and grow your wealth", style = MaterialTheme.typography.bodyLarge,
                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(32.dp))
                    Row(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(50)).background(androidx.compose.ui.graphics.Color.White)
                        .pressable(label = "Get started", onClick = done), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Text("Get Started", color = androidx.compose.ui.graphics.Color(0xFF1A56DB), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = androidx.compose.ui.graphics.Color(0xFF1A56DB))
                    }
                }
            }
        }
    }
}

/** Three stacked, tilted cards and three floating coins, drawn with shapes only (no images). */
@Composable
private fun CardsIllustration(t: Float) {
    val white = androidx.compose.ui.graphics.Color.White
    androidx.compose.foundation.layout.Box(Modifier.size(300.dp, 260.dp)) {
        listOf(Triple(-14f, 0xFF6626D9, 40.dp), Triple(-6f, 0xFF2C6CF8, 70.dp), Triple(4f, 0xFF0F3AAF, 100.dp)).forEachIndexed { i, (rot, color, top) ->
            androidx.compose.foundation.layout.Box(Modifier.align(Alignment.TopCenter).padding(top = top).size(230.dp, 140.dp)
                .graphicsLayer { rotationZ = rot }
                .clip(RoundedCornerShape(20.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(color), androidx.compose.ui.graphics.Color(color).copy(alpha = 0.75f))))
                .padding(18.dp)) {
                if (i == 2) {
                    androidx.compose.foundation.layout.Box(Modifier.size(36.dp, 26.dp).clip(RoundedCornerShape(6.dp)).background(androidx.compose.ui.graphics.Color(0xFFFFD166)))
                    Row(Modifier.align(Alignment.BottomStart), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(4) { androidx.compose.foundation.layout.Box(Modifier.size(28.dp, 6.dp).clip(RoundedCornerShape(3.dp)).background(white.copy(alpha = 0.7f))) }
                    }
                    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.promoney.app.R.drawable.ic_shield_logo), null,
                        Modifier.align(Alignment.TopEnd).size(26.dp))
                }
            }
        }
        // Coins: gold discs with an inner ring, bobbing at different phases.
        listOf(Triple(Alignment.TopStart, 46.dp, 0f), Triple(Alignment.TopEnd, 38.dp, 0.5f), Triple(Alignment.BottomEnd, 30.dp, 0.25f)).forEach { (align, size, phase) ->
            val dy = (((t + phase) % 1f) - 0.5f) * 14f
            androidx.compose.foundation.layout.Box(Modifier.align(align).padding(8.dp).graphicsLayer { translationY = dy * density }
                .size(size).clip(androidx.compose.foundation.shape.CircleShape)
                .background(androidx.compose.ui.graphics.Brush.radialGradient(listOf(androidx.compose.ui.graphics.Color(0xFFFFE08A), androidx.compose.ui.graphics.Color(0xFFF5B301)))),
                contentAlignment = Alignment.Center) {
                androidx.compose.foundation.layout.Box(Modifier.size(size * 0.62f).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(androidx.compose.ui.graphics.Color(0xFFE0A200).copy(alpha = 0.55f)))
            }
        }
    }
}

/** Shown instead of the app when this version is no longer supported (app_config.min_supported_version). */
@Composable
fun UpdateRequiredScreen(cfg: com.promoney.app.data.remote.AppConfigDto) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            com.promoney.app.ui.components.LogoMark(96.dp, float = true)
            Spacer(Modifier.height(24.dp))
            Text("Update required", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text(cfg.updateMessage ?: "This version of ProMoney is no longer supported. Please install version ${cfg.latestVersion} to continue. Your data is safe on the server.",
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
            cfg.storeUrl?.let { url -> PrimaryButton("Get the update", false, {
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
            }) }
        }
    }
}
