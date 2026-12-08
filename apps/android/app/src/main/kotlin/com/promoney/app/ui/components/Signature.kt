package com.promoney.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.promoney.app.R
import com.promoney.app.ui.theme.LocalFinanceColors

/**
 * "Developed by AuraXperts" maker's mark: a small one-colour wordmark, white in dark mode and black
 * in light mode. [dark] defaults to the current theme; the splash passes its own value.
 */
@Composable
fun AuraXpertsSignature(modifier: Modifier = Modifier, dark: Boolean = LocalFinanceColors.current.isDark, height: Dp = 16.dp, label: String = "Developed by") {
    val ink = if (dark) Color.White else Color.Black
    Column(
        modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) { contentDescription = "$label AuraXperts" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = ink.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp)
        Image(painterResource(R.drawable.auraxperts_signature), contentDescription = null,
            colorFilter = ColorFilter.tint(ink), modifier = Modifier.height(height))
    }
}
