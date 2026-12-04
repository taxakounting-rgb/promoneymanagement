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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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

/** First-launch introduction (3 slides) before signup. */
@Composable
fun WelcomeSlides(done: () -> Unit) {
    val slides = listOf(
        "All your money in one place" to "Cash, bank accounts, JazzCash/Easypaisa wallets, credit cards, loans and savings — in PKR or any currency.",
        "Numbers you can trust" to "Exact calculations. Card bill payments are never double-counted. Transfers are never income or expenses.",
        "Private and works offline" to "Your data is protected by your account. Add transactions offline; they sync when you're back online.",
    )
    val pager = rememberPagerState { slides.size }
    val scope = rememberCoroutineScope()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(24.dp)) {
            Row { Spacer(Modifier.weight(1f)); TextButton(onClick = done) { Text("Skip") } }
            HorizontalPager(pager, Modifier.weight(1f)) { i ->
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    com.promoney.app.ui.components.LogoMark(if (i == 0) 112.dp else 72.dp, float = true)
                    Spacer(Modifier.height(32.dp))
                    Text(slides[i].first, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Text(slides[i].second, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 16.dp)) {
                repeat(slides.size) { i -> Surface(shape = MaterialTheme.shapes.extraLarge, color = if (pager.currentPage == i) LocalFinanceColors.current.brand else LocalFinanceColors.current.surface2, modifier = Modifier.size(8.dp)) {} }
            }
            PrimaryButton(if (pager.currentPage == slides.size - 1) "Get started" else "Next", false, {
                if (pager.currentPage == slides.size - 1) done() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
            })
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
