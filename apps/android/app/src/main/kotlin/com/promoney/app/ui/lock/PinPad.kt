package com.promoney.app.ui.lock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.promoney.app.ui.components.LogoMark
import com.promoney.app.ui.components.SegmentedControl
import com.promoney.app.ui.components.pressable
import com.promoney.app.ui.theme.LocalFinanceColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shakes sideways (wrong PIN / PINs that do not match). */
suspend fun Animatable<Float, *>.shake() {
    for (x in listOf(-14f, 14f, -10f, 10f, -5f, 5f, 0f)) animateTo(x, tween(45))
}

/** One dot per PIN digit; filled dots grow slightly and take the brand colour (red after a mistake). */
@Composable
fun PinDots(length: Int, filled: Int, error: Boolean, offsetX: Float = 0f) {
    val c = LocalFinanceColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.offset(x = offsetX.dp).semantics { contentDescription = "$filled of $length digits entered" },
    ) {
        repeat(length) { i ->
            val on = i < filled
            val s by animateFloatAsState(if (on) 1.15f else 1f, tween(120), label = "dot")
            val color = when { error -> c.expense; on -> c.brand; else -> androidx.compose.ui.graphics.Color.Transparent }
            Box(
                Modifier.size(16.dp).scale(s).clip(CircleShape).background(color)
                    .border(2.dp, if (error) c.expense else if (on) c.brand else c.muted, CircleShape),
            )
        }
    }
}

/**
 * Number pad laid out like a phone dialler: 1–9, then [left key] 0 [delete].
 * The left key is the fingerprint button on the lock screen and empty elsewhere.
 */
@Composable
fun PinPad(
    enabled: Boolean,
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit = {},
    left: (@Composable () -> Unit)? = null,
    key: Dp = 74.dp,
) {
    val haptic = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        listOf("123", "456", "789").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                row.forEach { d -> DigitKey(d, enabled, key) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit(d) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(key), contentAlignment = Alignment.Center) { left?.invoke() }
            DigitKey('0', enabled, key) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit('0') }
            Box(
                Modifier.size(key).clip(CircleShape)
                    .pressable(enabled = enabled, label = "Delete") { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDelete() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Delete", tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun DigitKey(d: Char, enabled: Boolean, size: Dp, onClick: () -> Unit) {
    val c = LocalFinanceColors.current
    Box(
        Modifier.size(size).clip(CircleShape).background(c.surface2)
            .border(1.dp, c.border, CircleShape)
            .pressable(enabled = enabled, label = d.toString(), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(d.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Full-screen PIN setup: pick 4 or 6 digits, type the PIN, type it again. Each step moves on by
 * itself when the last digit is typed, so there is no OK button.
 */
@Composable
fun PinSetupScreen(changing: Boolean, dismiss: () -> Unit, save: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var length by remember { mutableIntStateOf(4) }
    var step by remember { mutableIntStateOf(0) }          // 0 = new PIN, 1 = repeat it
    var first by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }

    fun typed(d: Char) {
        if (busy || pin.length >= length) return
        error = null
        pin += d
        if (pin.length < length) return
        busy = true
        scope.launch {
            delay(150)   // let the last dot show
            if (step == 0) { first = pin; pin = ""; step = 1 }
            else if (pin == first) save(pin)
            else {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                error = "The PINs did not match. Choose your PIN again."
                shake.shake()
                pin = ""; first = ""; step = 0
            }
            busy = false
        }
    }

    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PinSetupContent(
            changing, length, step, pin.length, error, shake.value, !busy,
            onClose = { if (step == 1) { step = 0; pin = ""; first = ""; error = null } else dismiss() },
            onLength = { length = it; pin = ""; error = null },
            onDigit = ::typed, onDelete = { pin = pin.dropLast(1) },
        )
    }
}

/** What the PIN setup shows; all state lives in [PinSetupScreen]. */
@Composable
fun PinSetupContent(
    changing: Boolean, length: Int, step: Int, entered: Int, error: String?, shakeX: Float, enabled: Boolean,
    onClose: () -> Unit, onLength: (Int) -> Unit, onDigit: (Char) -> Unit, onDelete: () -> Unit,
) {
    val c = LocalFinanceColors.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth()) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = if (step == 1) "Back" else "Cancel") }
            }
            Spacer(Modifier.weight(0.6f))
            LogoMark(56.dp)
            Spacer(Modifier.height(16.dp))
            Text(if (changing) "Change PIN" else "Set app PIN", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                error ?: if (step == 0) "Choose a $length-digit PIN" else "Enter the same PIN again",
                color = if (error != null) c.expense else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            // The length can be chosen until the first PIN is typed.
            Box(Modifier.height(52.dp), contentAlignment = Alignment.Center) {
                if (step == 0) SegmentedControl(listOf("4 digits", "6 digits"), if (length == 4) 0 else 1, Modifier.fillMaxWidth(0.75f)) { i ->
                    onLength(if (i == 0) 4 else 6)
                }
            }
            Spacer(Modifier.height(24.dp))
            PinDots(length, entered, error != null, shakeX)
            Spacer(Modifier.weight(1f))
            PinPad(enabled = enabled, onDigit = onDigit, onDelete = onDelete)
            Spacer(Modifier.height(24.dp))
        }
    }
}
