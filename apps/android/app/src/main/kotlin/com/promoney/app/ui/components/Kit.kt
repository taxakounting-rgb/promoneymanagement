package com.promoney.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.promoney.app.data.Load
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.money.MoneyFormat
import kotlinx.coroutines.launch
import java.math.BigDecimal

/** App-wide snackbar for success/confirmation toasts. */
val LocalToaster = compositionLocalOf<(String) -> Unit> { {} }

@Composable
fun rememberToaster(host: SnackbarHostState): (String) -> Unit {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(host) {
        { msg: String ->
            // "Failed: some_code" from a screen becomes the readable sentence for that code.
            val code = msg.removePrefix("Failed: ")
            val text = if (code != msg && code.matches(Regex("[a-z_0-9]+"))) context.getString(errorText(code)) else msg
            scope.launch { host.showSnackbar(text) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    onAdd: (() -> Unit)? = null,
    addLabel: String = "Add",
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = { if (onAdd != null) FloatingActionButton(onClick = onAdd) { Icon(Icons.Filled.Add, addLabel) } },
        containerColor = MaterialTheme.colorScheme.background,
        content = content,
    )
}

/** Loading skeleton · error with retry · content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> LoadContent(load: Load<T>, onRetry: () -> Unit, padding: PaddingValues = PaddingValues(), refreshing: Boolean = false, content: @Composable (T) -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding)) {
        when (load) {
            Load.Loading -> Skeleton()
            is Load.Error -> ErrorState(load.code, onRetry)
            is Load.Ready -> PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRetry, modifier = Modifier.fillMaxSize()) { content(load.value) }
        }
    }
}

@Composable
fun Skeleton(rows: Int = 6) {
    val t = rememberInfiniteTransition(label = "skeleton")
    val a by t.animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "alpha")
    Column(Modifier.fillMaxWidth().padding(16.dp).semantics { contentDescription = "Loading" }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(rows) { i ->
            Box(Modifier.fillMaxWidth(if (i % 2 == 0) 1f else 0.7f).height(if (i == 0) 72.dp else 44.dp).alpha(a)
                .background(LocalFinanceColors.current.surface2, RoundedCornerShape(12.dp)))
        }
    }
}

@Composable
fun ErrorState(code: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(if (code == "network") Icons.Filled.CloudOff else Icons.Filled.Refresh, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text(stringResourceSafe(code), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
    }
}

@Composable
fun EmptyState(title: String, body: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) = EnterAnimated {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (actionLabel != null && onAction != null) PrimaryButton(actionLabel, false, onAction)
    }
}

@Composable
fun stringResourceSafe(code: String): String = androidx.compose.ui.res.stringResource(errorText(code))

/** Money in monospace tabular digits; colour by meaning when asked (income green, expense rose). */
@Composable
fun MoneyText(amount: BigDecimal, currency: String, modifier: Modifier = Modifier, colorBySign: Boolean = false, minorUnits: Int = 2,
              style: androidx.compose.ui.text.TextStyle = AmountStyle, signed: Boolean = false) {
    val fc = LocalFinanceColors.current
    val color = when {
        !colorBySign -> MaterialTheme.colorScheme.onSurface
        amount.signum() > 0 -> fc.income
        amount.signum() < 0 -> fc.expense
        else -> MaterialTheme.colorScheme.onSurface
    }
    val text = if (signed) MoneyFormat.signed(amount, currency, minorUnits) else MoneyFormat.format(amount, currency, minorUnits)
    Text(text, style = style, color = color, modifier = modifier, maxLines = 1)
}

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = EnterAnimated {
    Column(modifier.fillMaxWidth().motionSize().cardSurface()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null || trailing != null) Row(verticalAlignment = Alignment.CenterVertically) {
                if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
fun ListRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, leading: ImageVector? = null,
            trailing: @Composable (() -> Unit)? = null, leadingTint: com.promoney.app.ui.theme.Tint? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .let { if (onClick != null) it.pressable(onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { IconTile(leading, leadingTint ?: com.promoney.app.ui.theme.tint { blue(it) }); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
        else if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun KeyValue(key: String, value: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(key, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = if (mono) AmountStyle.copy(fontWeight = FontWeight.Normal) else MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun KeyMoney(key: String, amount: BigDecimal, currency: String, colorBySign: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        MoneyText(amount, currency, colorBySign = colorBySign)
    }
}

@Composable
fun Progress(fraction: Float, color: Color = LocalFinanceColors.current.brand, label: String) {
    val target = fraction.coerceIn(0f, 1f)
    val animated = if (com.promoney.app.ui.theme.LocalMotion.current)
        androidx.compose.animation.core.animateFloatAsState(target, androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "progress").value
    else target
    LinearProgressIndicator(progress = { animated }, color = color, trackColor = LocalFinanceColors.current.surface2,
        modifier = Modifier.fillMaxWidth().height(8.dp).semantics { contentDescription = label })
}

@Composable
fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Switch) { onChange(!checked) }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** "Estimate" / "Insight" label for AI and projections — never shown as a real balance. */
@Composable
fun EstimateBadge(text: String = "Estimate") {
    Surface(color = LocalFinanceColors.current.surface2, shape = RoundedCornerShape(50)) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

/** LazyColumn with consistent padding for list screens (use inside LoadContent, which applies the scaffold padding). */
/** Tappable "Archived (n)" style header; the caller renders the rows when [expanded]. */
@Composable
fun CollapsibleHeader(title: String, count: Int, expanded: Boolean, onToggle: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
        Text("$title ($count)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        androidx.compose.material3.Icon(
            if (expanded) androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp else androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown,
            contentDescription = if (expanded) "Hide" else "Show")
    }
}

@Composable
fun ListBody(spacing: androidx.compose.ui.unit.Dp = 12.dp, content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(spacing), content = content)
}
