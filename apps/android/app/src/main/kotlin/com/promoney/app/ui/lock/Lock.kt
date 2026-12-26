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
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import com.promoney.app.ui.components.LogoMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-screen app lock: biometric (if enabled and available) with the PIN as fallback.
 * With a 4-digit PIN the app opens as soon as the 4th digit is typed (6 for a 6-digit PIN). There is no
 * Unlock button: a PIN saved by an older version, whose length is not known yet, is checked as soon as the
 * 6th digit is typed, or when typing pauses after at least 4 digits; after that the length is remembered.
 */
@Composable
fun LockScreen(biometric: Boolean, onUnlocked: () -> Unit, onAccountLocked: () -> Unit, onForgot: () -> Unit = onAccountLocked) {
    val r = repos()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val length = remember { r.pins.pinLength }
    var pin by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(0) }
    var until by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(until) { while (until > System.currentTimeMillis()) { now = System.currentTimeMillis(); delay(500) }; now = System.currentTimeMillis() }
    val activity = context as? FragmentActivity
    val canBio = biometric && activity != null &&
        BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    fun askBiometric() {
        if (!canBio || activity == null) return
        BiometricPrompt(activity, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()
        }).authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock ProMoney").setNegativeButtonText("Use PIN")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build())
    }
    LaunchedEffect(Unit) {
        (r.pins.check() as? PinLockoutPolicy.Decision.TemporarilyLocked)?.let { until = it.untilEpochMs }
        askBiometric()
    }
    fun submit() {
        if (checking) return
        checking = true
        val entered = pin
        scope.launch {
            // PIN hashing is deliberately slow: it runs off the main thread so the keypad never freezes.
            val d = withContext(Dispatchers.Default) { r.pins.verify(entered) }
            when (d) {
                PinLockoutPolicy.Decision.Allowed -> { checking = false; onUnlocked(); return@launch }
                PinLockoutPolicy.Decision.AccountLocked -> { checking = false; onAccountLocked(); return@launch }
                is PinLockoutPolicy.Decision.TemporarilyLocked -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    wrong = true
                    val rec = r.pins.record()
                    if (d.untilEpochMs > System.currentTimeMillis()) { until = d.untilEpochMs; message = "Too many attempts." }
                    else message = "Wrong PIN. ${PinLockoutPolicy.HARD_LOCK_AT - rec.failedAttempts} tries left."
                    shake.shake()
                    pin = ""; wrong = false
                }
            }
            checking = false
        }
    }
    val waiting = until > now
    val max = length ?: 6
    // Older PIN of unknown length: check it once typing pauses with 4 or 5 digits entered.
    LaunchedEffect(typed) {
        if (length == null && pin.length in 4 until max && !checking) { delay(1200); submit() }
    }
    LockContent(
        length = length, entered = pin.length,
        status = when {
            waiting -> "Too many attempts. Try again in ${(until - now) / 1000 + 1} s"
            message != null -> message!!
            length != null -> "Enter your $length-digit PIN"
            else -> "Enter your PIN"
        },
        statusIsError = message != null || waiting, wrong = wrong, shakeX = shake.value,
        enabled = !waiting && !checking, canBio = canBio,
        checking = checking,
        onDigit = { d ->
            if (pin.length < max) {
                message = null
                pin += d
                typed++
                if (pin.length == max) scope.launch { delay(120); submit() }
            }
        },
        onDelete = { pin = pin.dropLast(1); typed++ }, onBio = { askBiometric() }, onForgot = { forgot = true },
    )
    if (forgot) androidx.compose.material3.AlertDialog(
        onDismissRequest = { forgot = false },
        title = { Text("Forgot your PIN?") },
        text = { Text("Sign in again with your email and password. This phone is signed out and the PIN is removed; changes not yet synced on this phone are lost. Your data on the server is safe.") },
        confirmButton = { TextButton(onClick = { forgot = false; onForgot() }) { Text("Sign in with password") } },
        dismissButton = { TextButton(onClick = { forgot = false }) { Text("Cancel") } },
    )
}

/** What the lock screen shows; all state lives in [LockScreen]. */
@Composable
fun LockContent(
    length: Int?, entered: Int, status: String, statusIsError: Boolean, wrong: Boolean, shakeX: Float,
    enabled: Boolean, canBio: Boolean, checking: Boolean,
    onDigit: (Char) -> Unit, onDelete: () -> Unit, onBio: () -> Unit, onForgot: () -> Unit,
) {
    val c = LocalFinanceColors.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.7f))
            LogoMark(64.dp, float = true)
            Spacer(Modifier.height(18.dp))
            Text("Welcome back", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(status, color = if (statusIsError) c.expense else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(28.dp))
            // Known length: one dot per digit. Unknown (older PIN): the dots grow as digits are typed.
            PinDots(length ?: maxOf(4, entered), entered, wrong, shakeX)
            Spacer(Modifier.weight(1f))
            PinPad(
                enabled = enabled, onDigit = onDigit, onDelete = onDelete,
                left = if (canBio) { {
                    Box(Modifier.size(74.dp).clip(CircleShape).pressable(enabled = enabled, label = "Unlock with fingerprint", onClick = onBio),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = "Unlock with fingerprint", tint = c.brand, modifier = Modifier.size(34.dp))
                    }
                } } else null,
            )
            Spacer(Modifier.height(16.dp))
            Box(Modifier.height(52.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (checking) androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else TextButton(onClick = onForgot) { Text("Forgot PIN?") }
            }
            Spacer(Modifier.height(8.dp))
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

/** Shown instead of the app while maintenance mode is on in the admin panel. */
@Composable
fun MaintenanceScreen(message: String, supportEmail: String, onRetry: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            com.promoney.app.ui.components.LogoMark(96.dp, float = true)
            Spacer(Modifier.height(24.dp))
            Text("We'll be right back", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Text(message.ifBlank { "ProMoney is being updated. Your data is safe. Please try again in a little while." },
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (supportEmail.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text("Help: $supportEmail", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(24.dp))
            PrimaryButton("Try again", false, onRetry)
        }
    }
}
