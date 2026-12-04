package com.promoney.app.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.theme.Palettes

private fun c(s: String) = Color(android.graphics.Color.parseColor(s))

/** Grid of palette swatches (gradient circles) with the current one ticked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PalettePicker(selected: String, dark: Boolean, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Palettes.all.forEach { p ->
            val s = if (dark) p.dark else p.light
            val isSel = p.id == selected
            val ring by animateDpAsState(if (isSel) 3.dp else 1.dp, label = "ring")
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(64.dp).clickable(role = Role.RadioButton) { onSelect(p.id) }
                    .semantics { contentDescription = "${p.name} theme"; this.selected = isSel }) {
                Box(Modifier.size(48.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(c(s.brand), c(s.brandSecondary), c(s.accent))))
                    .border(ring, if (isSel) MaterialTheme.colorScheme.onBackground else c(s.border), CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (isSel) Icon(Icons.Filled.Check, null, tint = Color.White)
                }
                Text(p.name, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Small live preview of the current theme: a card with income, expense and a button. */
@Composable
fun ThemePreview() {
    val fc = LocalFinanceColors.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(Brush.verticalGradient(listOf(fc.canvas, fc.gradientEnd))).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
            Text("Net worth", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("PKR 1,250,000", style = com.promoney.app.ui.theme.AmountStyle.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("+ 85,000", color = fc.income, style = com.promoney.app.ui.theme.AmountStyle)
                Text("− 42,300", color = fc.expense, style = com.promoney.app.ui.theme.AmountStyle)
            }
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(fc.surface2)) {
                Box(Modifier.fillMaxWidth(0.62f).height(8.dp).clip(RoundedCornerShape(4.dp))
                    .background(Brush.horizontalGradient(listOf(fc.brand, fc.accent))))
            }
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary).padding(10.dp), contentAlignment = Alignment.Center) {
            Text("Button", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
        }
    }
}
