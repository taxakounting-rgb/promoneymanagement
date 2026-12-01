package com.promoney.app.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.promoney.app.data.AuthRepository
import com.promoney.app.data.ErrorCodes
import com.promoney.core.auth.SignupValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AuthUiState(
    val loading: Boolean = false,
    val errorCode: String? = null,
    /** Signup/login finished with a session → navigate. */
    val signedIn: Boolean = false,
    /** Server still requires email confirmation (misconfigured project). */
    val confirmationRequired: Boolean = false,
    val resetSent: Boolean = false,
    val passwordUpdated: Boolean = false,
)

@HiltViewModel
class AuthViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    /** Name + email + password → signed in. Nothing else is asked. */
    fun signUp(name: String, email: String, password: String) {
        when (val v = SignupValidator.validate(name, email, password)) {
            is SignupValidator.Result.Invalid -> _state.update { it.copy(errorCode = v.error.code) }
            is SignupValidator.Result.Ok -> launchAction {
                val hasSession = auth.signUp(v.value.name, v.value.email, v.value.password)
                _state.update { it.copy(signedIn = hasSession, confirmationRequired = !hasSession) }
            }
        }
    }

    fun signIn(email: String, password: String) {
        if (email.isBlank() || password.isEmpty()) return _state.update { it.copy(errorCode = "required") }
        launchAction {
            auth.signIn(email.trim().lowercase(), password)
            _state.update { it.copy(signedIn = true) }
        }
    }

    fun sendReset(email: String) {
        if (!SignupValidator.isEmail(email.trim().lowercase())) return _state.update { it.copy(errorCode = "invalid_email") }
        // Same answer whether or not the account exists (no account enumeration).
        launchAction(swallowErrors = true) {
            auth.sendPasswordReset(email.trim().lowercase())
            _state.update { it.copy(resetSent = true) }
        }
    }

    fun updatePassword(password: String) {
        if (password.codePointCount(0, password.length) < SignupValidator.PASSWORD_MIN) {
            return _state.update { it.copy(errorCode = "weak_password") }
        }
        launchAction {
            auth.updatePassword(password)
            _state.update { it.copy(passwordUpdated = true) }
        }
    }

    fun clearError() = _state.update { it.copy(errorCode = null) }

    private fun launchAction(swallowErrors: Boolean = false, block: suspend () -> Unit) {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, errorCode = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                val code = ErrorCodes.from(t)
                if (swallowErrors && code != "rate_limited" && code != "network") _state.update { it.copy(resetSent = true) }
                else _state.update { it.copy(errorCode = code) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }
}
