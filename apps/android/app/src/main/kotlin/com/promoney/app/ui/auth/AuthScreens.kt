package com.promoney.app.ui.auth

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.promoney.app.R
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.FormScaffold
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.theme.LocalFinanceColors

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, newPassword: Boolean, onDone: () -> Unit) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        supportingText = if (newPassword) ({ Text(stringResource(R.string.auth_password_hint)) }) else null,
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(if (visible) R.string.auth_hide_password else R.string.auth_show_password),
                )
            }
        },
        modifier = Modifier.fillMaxWidth().semantics { contentType = if (newPassword) ContentType.NewPassword else ContentType.Password },
    )
}

/** v3 signup: full name, email, password. One form, then straight into onboarding. */
@Composable
fun SignupScreen(onSignedIn: () -> Unit, onGoToLogin: () -> Unit, onLegal: (String) -> Unit = {}, vm: AuthViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    LaunchedEffect(state.signedIn) { if (state.signedIn) onSignedIn() }

    FormScaffold {
        Heading(stringResource(R.string.auth_sign_up))
        Text(stringResource(R.string.auth_signup_note), color = LocalFinanceColors.current.muted)
        OutlinedTextField(
            name, { name = it; vm.clearError() }, label = { Text(stringResource(R.string.auth_full_name)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.PersonFullName },
        )
        OutlinedTextField(
            email, { email = it; vm.clearError() }, label = { Text(stringResource(R.string.auth_email)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress },
        )
        PasswordField(password, { password = it; vm.clearError() }, stringResource(R.string.auth_password), newPassword = true) {
            focus.clearFocus(); vm.signUp(name, email, password)
        }
        ErrorMessage(state.errorCode)
        if (state.confirmationRequired) Text(stringResource(R.string.auth_confirm_required), color = LocalFinanceColors.current.warning)
        PrimaryButton(stringResource(R.string.auth_sign_up), state.loading, onClick = { focus.clearFocus(); vm.signUp(name, email, password) })
        Text("By creating an account you agree to the Terms & Conditions and the Privacy Policy.",
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = LocalFinanceColors.current.muted)
        androidx.compose.foundation.layout.Row {
            TextButton(onClick = { onLegal(com.promoney.app.ui.shell.R.TERMS) }) { Text("Terms & Conditions") }
            TextButton(onClick = { onLegal(com.promoney.app.ui.shell.R.PRIVACY_POLICY) }) { Text("Privacy Policy") }
        }
        TextButton(onClick = onGoToLogin) { Text(stringResource(R.string.auth_have_account)) }
    }
}

@Composable
fun LoginScreen(onSignedIn: () -> Unit, onGoToSignup: () -> Unit, onForgot: () -> Unit, vm: AuthViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.signedIn) { if (state.signedIn) onSignedIn() }

    FormScaffold {
        Heading(stringResource(R.string.auth_sign_in))
        OutlinedTextField(
            email, { email = it; vm.clearError() }, label = { Text(stringResource(R.string.auth_email)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
        )
        PasswordField(password, { password = it; vm.clearError() }, stringResource(R.string.auth_password), newPassword = false) {
            vm.signIn(email, password)
        }
        ErrorMessage(state.errorCode)
        PrimaryButton(stringResource(R.string.auth_sign_in), state.loading, onClick = { vm.signIn(email, password) })
        TextButton(onClick = onForgot) { Text(stringResource(R.string.auth_forgot)) }
        TextButton(onClick = onGoToSignup) { Text(stringResource(R.string.auth_no_account)) }
    }
}

/** Password reset is an emailed LINK — no SMS, no code entry. */
@Composable
fun ForgotPasswordScreen(onBack: () -> Unit, vm: AuthViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    FormScaffold {
        Heading(stringResource(R.string.auth_forgot))
        OutlinedTextField(
            email, { email = it; vm.clearError() }, label = { Text(stringResource(R.string.auth_email)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        ErrorMessage(state.errorCode)
        if (state.resetSent) Text(stringResource(R.string.auth_reset_sent), color = LocalFinanceColors.current.income)
        PrimaryButton(stringResource(R.string.auth_send_reset), state.loading, onClick = { vm.sendReset(email) })
        TextButton(onClick = onBack) { Text(stringResource(R.string.auth_sign_in)) }
    }
}

/** Opened from the reset link (promoney://auth-callback?next=reset). */
@Composable
fun ResetPasswordScreen(onDone: () -> Unit, vm: AuthViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var password by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.passwordUpdated) { if (state.passwordUpdated) onDone() }
    FormScaffold {
        Heading(stringResource(R.string.auth_set_password))
        PasswordField(password, { password = it; vm.clearError() }, stringResource(R.string.auth_new_password), newPassword = true) {
            vm.updatePassword(password)
        }
        ErrorMessage(state.errorCode)
        PrimaryButton(stringResource(R.string.auth_set_password), state.loading, onClick = { vm.updatePassword(password) })
    }
}
