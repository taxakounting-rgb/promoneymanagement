package com.promoney.app.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.promoney.app.R
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.FormScaffold
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.theme.AmountStyle
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.onboarding.OnboardingAccountType
import com.promoney.core.onboarding.OnboardingEvent
import com.promoney.core.onboarding.OnboardingStep

/** 4-step wizard: currency → first account → monthly budget (skippable) → done. */
@Composable
fun OnboardingScreen(onFinished: () -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s = ui.wizard
    FormScaffold {
        Text(stringResource(R.string.ob_step_of, s.step.number, s.totalSteps), color = LocalFinanceColors.current.muted)
        StepIndicator(s.step.number, s.totalSteps)
        when (s.step) {
            OnboardingStep.CURRENCY -> CurrencyStep(ui, vm::on)
            OnboardingStep.ACCOUNT -> AccountStep(ui, vm::on)
            OnboardingStep.BUDGET -> BudgetStep(ui, vm::on)
            OnboardingStep.DONE -> DoneStep(ui, onFinished)
        }
    }
}

@Composable
private fun StepIndicator(current: Int, total: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(total) { i ->
            Box(
                Modifier.weight(1f).height(6.dp).background(
                    if (i < current) LocalFinanceColors.current.brand else LocalFinanceColors.current.surface2,
                    RoundedCornerShape(3.dp),
                ),
            )
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })

@Composable
private fun Body(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrencyStep(ui: OnboardingUi, on: (OnboardingEvent) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Title(ui.firstName?.let { stringResource(R.string.ob_welcome, it) } ?: stringResource(R.string.ob_title))
    Text(stringResource(R.string.ob_currency_title), style = MaterialTheme.typography.titleMedium)
    Body(stringResource(R.string.ob_currency_body))
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = ui.wizard.currency.code, onValueChange = {}, readOnly = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ui.currencies.forEach { c ->
                DropdownMenuItem(text = { Text(c.code) }, onClick = { on(OnboardingEvent.SelectCurrency(c)); expanded = false })
            }
        }
    }
    PrimaryButton(stringResource(R.string.ob_next), loading = ui.currencies.isEmpty(), onClick = { on(OnboardingEvent.Next) })
}

@Composable
private fun AccountStep(ui: OnboardingUi, on: (OnboardingEvent) -> Unit) {
    val s = ui.wizard
    Title(stringResource(R.string.ob_account_title))
    Body(stringResource(R.string.ob_account_body))
    Text(stringResource(R.string.ob_account_type), style = MaterialTheme.typography.labelLarge)
    Column(Modifier.selectableGroup()) {
        OnboardingAccountType.entries.forEach { type ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected = s.accountType == type, role = Role.RadioButton) { on(OnboardingEvent.SelectAccountType(type)) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = s.accountType == type, onClick = null)
                Text(stringResource(type.label()), modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
    OutlinedTextField(
        s.accountName, { on(OnboardingEvent.EditAccountName(it)) }, label = { Text(stringResource(R.string.ob_account_name)) },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        s.balanceText, { on(OnboardingEvent.EditBalance(it)) }, label = { Text(stringResource(R.string.ob_balance, s.currency.code)) },
        placeholder = { Text("0", style = AmountStyle) }, textStyle = AmountStyle, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
    )
    ErrorMessage(s.errorCode)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { on(OnboardingEvent.Back) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.ob_back)) }
        PrimaryButton(stringResource(R.string.ob_next), false, onClick = { on(OnboardingEvent.Next) }, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun BudgetStep(ui: OnboardingUi, on: (OnboardingEvent) -> Unit) {
    val s = ui.wizard
    Title(stringResource(R.string.ob_budget_title))
    Body(stringResource(R.string.ob_budget_body))
    OutlinedTextField(
        s.budgetText, { on(OnboardingEvent.EditBudget(it)) }, label = { Text(stringResource(R.string.ob_budget_amount, s.currency.code)) },
        placeholder = { Text("0", style = AmountStyle) }, textStyle = AmountStyle, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
    )
    ErrorMessage(s.errorCode)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { on(OnboardingEvent.Back) }, enabled = !s.submitting, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.ob_back))
        }
        OutlinedButton(onClick = { on(OnboardingEvent.SkipBudget) }, enabled = !s.submitting, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.ob_skip))
        }
        PrimaryButton(stringResource(R.string.ob_finish), s.submitting, onClick = { on(OnboardingEvent.Finish) }, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DoneStep(ui: OnboardingUi, onFinished: () -> Unit) {
    val sub = ui.wizard.submitted
    Title(stringResource(R.string.ob_done_title))
    Body(stringResource(R.string.ob_done_body))
    if (sub != null) {
        Text(stringResource(R.string.ob_summary, sub.accountName, sub.openingBalance.toPlainString(), sub.currencyCode), style = AmountStyle)
        Text(
            sub.monthlyBudget?.let { stringResource(R.string.ob_budget_summary, it.toPlainString(), sub.currencyCode) }
                ?: stringResource(R.string.ob_no_budget),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    PrimaryButton(stringResource(R.string.ob_go_dashboard), false, onClick = onFinished)
}

private fun OnboardingAccountType.label(): Int = when (this) {
    OnboardingAccountType.CASH -> R.string.ob_type_cash
    OnboardingAccountType.BANK_CURRENT -> R.string.ob_type_bank_current
    OnboardingAccountType.BANK_SAVINGS -> R.string.ob_type_bank_savings
    OnboardingAccountType.DIGITAL_WALLET -> R.string.ob_type_wallet
}
