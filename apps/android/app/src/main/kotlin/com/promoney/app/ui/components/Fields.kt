package com.promoney.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.core.money.AmountParser
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun TextInput(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth(), singleLine: Boolean = true,
              keyboard: KeyboardType = KeyboardType.Text, supporting: String? = null, isError: Boolean = false, maxLength: Int = 200) {
    OutlinedTextField(value, { onChange(it.take(maxLength)) }, label = { Text(label) }, singleLine = singleLine, modifier = modifier, isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = if (keyboard == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None),
        supportingText = supporting?.let { { Text(it) } })
}

/** Exact amount input: digits, one decimal point, at most the currency's decimals. */
@Composable
fun AmountField(value: String, onChange: (String) -> Unit, currency: String, label: String = "Amount", modifier: Modifier = Modifier.fillMaxWidth(),
                minorUnits: Int = 2, allowZero: Boolean = false, isError: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = { raw -> if (raw.all { it.isDigit() || it == '.' || it == ',' } && raw.count { it == '.' } <= 1) onChange(raw.take(22)) },
        label = { Text("$label ($currency)") }, singleLine = true, textStyle = AmountStyle, modifier = modifier, isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        placeholder = { Text("0", style = AmountStyle) },
    )
}

fun parseAmount(text: String, minorUnits: Int, allowZero: Boolean = false): Pair<BigDecimal?, String?> =
    when (val r = if (allowZero) AmountParser.parseOrZero(text, minorUnits) else AmountParser.parse(text, minorUnits)) {
        is AmountParser.Result.Ok -> r.value to null
        is AmountParser.Result.Error -> null to r.code.code
    }

/** Optional amount: blank → null. */
fun parseOptionalAmount(text: String, minorUnits: Int): Pair<BigDecimal?, String?> =
    if (text.isBlank()) null to null else parseAmount(text, minorUnits)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(date: LocalDate?, onChange: (LocalDate) -> Unit, label: String = "Date", modifier: Modifier = Modifier.fillMaxWidth()) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(date?.toString() ?: "", {}, readOnly = true, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            trailingIcon = { Icon(Icons.Filled.CalendarMonth, "Pick date") })
        Box(Modifier.matchParentSize().clickable { open = true })
    }
    if (open) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (date ?: LocalDate.now()).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(onDismissRequest = { open = false }, confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                open = false
            }) { Text("OK") }
        }, dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } }) { DatePicker(state) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Picker(label: String, options: List<T>, selected: T?, labelOf: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier.fillMaxWidth(),
               noneLabel: String? = null, onNone: (() -> Unit)? = null) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(selected?.let(labelOf) ?: (noneLabel ?: ""), {}, readOnly = true, label = { Text(label) }, singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable))
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (noneLabel != null && onNone != null) DropdownMenuItem(text = { Text(noneLabel) }, onClick = { onNone(); expanded = false })
            options.forEach { o -> DropdownMenuItem(text = { Text(labelOf(o)) }, onClick = { onSelect(o); expanded = false }) }
        }
    }
}

/** Single-choice chips for short enums (kind, period, direction…). */
@Composable
fun <T> Chips(options: List<T>, selected: T, labelOf: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(labelOf(o)) }) }
    }
}

/** Human labels for API enum values ("bank_current" → "Bank current"). */
fun pretty(v: String): String = v.replace('_', ' ').replaceFirstChar { it.uppercase() }

/**
 * An amount ready for an input field: the server stores 4 decimal places ("1500.0000"),
 * people expect the currency's own (1500.00). Blank or unparseable input stays as it is.
 */
fun editAmount(v: java.math.BigDecimal?, minorUnits: Int = 2): String =
    v?.setScale(minorUnits, java.math.RoundingMode.HALF_EVEN)?.toPlainString() ?: ""

fun editAmount(v: String?, minorUnits: Int = 2): String =
    v?.trim()?.replace(",", "")?.toBigDecimalOrNull()?.let { editAmount(it, minorUnits) } ?: v.orEmpty()
