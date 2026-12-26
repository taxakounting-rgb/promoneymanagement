package com.promoney.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.InsertChart
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.ui.components.pressable
import com.promoney.app.ui.theme.ActionGradient
import com.promoney.app.ui.theme.LocalFinanceColors

/**
 * Home | Stats | (+) | Plan | More. The "+" (New transaction) is raised a little above the bar,
 * centred exactly over the middle slot (five equal slots), with a ring in the bar colour so it
 * reads as cut into the bar on every screen width.
 */
@Composable
fun ProMoneyBottomBar(route: String?, onTab: (String) -> Unit, onAdd: () -> Unit) {
    val fc = LocalFinanceColors.current
    val bar = MaterialTheme.colorScheme.surface
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().shadow(16.dp, ambientColor = Color(0x220A5BFF), spotColor = Color(0x220A5BFF))
            .background(bar).navigationBarsPadding()) {
            HorizontalDivider(color = fc.border)
            Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                Tab("Home", Icons.Filled.Home, route == R.HOME) { onTab(R.HOME) }
                Tab("Stats", Icons.Filled.InsertChart, route == R.STATS) { onTab(R.STATS) }
                Box(Modifier.weight(1f))   // the raised + sits over this slot
                Tab("Plan", Icons.Filled.PieChart, route == R.PLAN) { onTab(R.PLAN) }
                Tab("More", Icons.Filled.GridView, route == R.MORE) { onTab(R.MORE) }
            }
        }
        Box(Modifier.align(Alignment.TopCenter).offset(y = (-18).dp).size(62.dp).clip(CircleShape).background(bar), contentAlignment = Alignment.Center) {
            Box(Modifier.size(54.dp)
                .shadow(10.dp, CircleShape, ambientColor = Color(0x660A5BFF), spotColor = Color(0x990A5BFF))
                .clip(CircleShape).background(Brush.linearGradient(ActionGradient))
                .pressable(label = "New transaction", onClick = onAdd), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, "New transaction", tint = Color.White, modifier = Modifier.size(28.dp))
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Tab(label: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    val color = if (active) MaterialTheme.colorScheme.primary else LocalFinanceColors.current.muted
    Column(Modifier.weight(1f).fillMaxHeight().semantics { selected = active }.pressable(role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size(24.dp))
        Text(label, color = color, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}
