package com.promoney.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.app.ui.theme.LocalMotion
import com.promoney.app.ui.theme.Tint
import com.promoney.app.ui.theme.tint

/** Card look from the brief: 20 dp corners and a soft blue-tinted shadow (no shadow in dark mode). */
fun Modifier.cardSurface(radius: Dp = 20.dp, color: Color? = null): Modifier = composed {
    val fc = LocalFinanceColors.current
    val shape = RoundedCornerShape(radius)
    this.then(if (fc.isDark) Modifier else Modifier.shadow(10.dp, shape, ambientColor = Color(0x140A5BFF), spotColor = Color(0x1F0A5BFF)))
        .clip(shape)
        .background(color ?: MaterialTheme.colorScheme.surface)
}

/** Tap feedback from the brief: the element scales down slightly while pressed. */
fun Modifier.pressable(enabled: Boolean = true, role: Role = Role.Button, label: String? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val motion = LocalMotion.current
    val scale by animateFloatAsState(if (pressed && motion) 0.96f else 1f, tween(120), label = "press")
    this.graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(), enabled = enabled, role = role, onClickLabel = label, onClick = onClick)
}

/** 44×44 icon container, 14 dp corners, coloured background. */
@Composable
fun IconTile(icon: ImageVector, tint: Tint, size: Dp = 44.dp, iconSize: Dp = 22.dp, contentDescription: String? = null) {
    Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(tint.bg), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription, tint = tint.fg, modifier = Modifier.size(iconSize))
    }
}

/** Initials in a blue circle (e.g. "AA"). */
@Composable
fun Avatar(name: String?, size: Dp = 44.dp) {
    val t = tint { blue(it) }
    Box(Modifier.size(size).clip(CircleShape).background(t.bg), contentAlignment = Alignment.Center) {
        Text(initials(name), color = t.fg, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.36f).sp)
    }
}

fun initials(name: String?): String =
    name.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "P" }

/** Pill-style segmented toggle (Income/Expenses, Expense/Income/Transfer). The active pill slides. */
@Composable
fun SegmentedControl(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val fc = LocalFinanceColors.current
    val motion = LocalMotion.current
    BoxWithConstraints(modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(50)).background(fc.surface2).padding(4.dp)) {
        val w = maxWidth / options.size
        val x by animateDpAsState(w * selected, if (motion) tween(220) else tween(0), label = "segment")
        Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.width(w).fillMaxHeight().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary))
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { i, label ->
                val color by animateColorAsState(if (i == selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, tween(220), label = "segText")
                Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(50))
                    .semantics { this.selected = i == selected }
                    .pressable(role = Role.Tab) { onSelect(i) }, contentAlignment = Alignment.Center) {
                    Text(label, color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}

/** Section label above a white grouped card (Plan / More screens). */
@Composable
fun GroupCard(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = EnterAnimated {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp,
            color = LocalFinanceColors.current.muted, modifier = Modifier.padding(start = 4.dp).semantics { heading() })
        Column(Modifier.fillMaxWidth().cardSurface()) { content() }
    }
}

/** Row inside a [GroupCard]: icon tile, title/subtitle, chevron. */
@Composable
fun NavRow(title: String, subtitle: String? = null, icon: ImageVector, tint: Tint, divider: Boolean = true, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).pressable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, tint)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = LocalFinanceColors.current.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) trailing() else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = LocalFinanceColors.current.muted)
        }
        if (divider) HorizontalDivider(Modifier.padding(start = 72.dp), color = LocalFinanceColors.current.border)
    }
}

/** Header row for a home/stats section: title on the left, an optional "See all" link on the right. */
@Composable
fun SectionHeader(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null && onAction != null) Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).pressable(onClick = onAction).padding(horizontal = 8.dp, vertical = 6.dp))
    }
}

/** A white rounded card used by the redesigned screens. */
@Composable
fun PlainCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) = EnterAnimated {
    Column(modifier.fillMaxWidth().cardSurface().padding(padding), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}


/** Same as [pressable], for use inside `.then(...)` chains built in other files. */
fun pressableModifier(label: String? = null, enabled: Boolean = true, onClick: () -> Unit): Modifier = Modifier.pressable(enabled = enabled, label = label, onClick = onClick)
