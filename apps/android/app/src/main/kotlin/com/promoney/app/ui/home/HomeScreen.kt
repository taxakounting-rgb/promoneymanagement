package com.promoney.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.promoney.app.R
import com.promoney.app.data.AuthRepository
import com.promoney.app.data.OnboardingRepository
import com.promoney.app.ui.components.FormScaffold
import com.promoney.app.ui.theme.LocalFinanceColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUi(val showVerify: Boolean = false, val verifySent: Boolean = false, val signedOut: Boolean = false)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val profiles: OnboardingRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(HomeUi())
    val ui = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            val p = runCatching { profiles.profile() }.getOrNull()
            _ui.update { it.copy(showVerify = p != null && p.emailVerifiedAt == null) }
        }
    }

    fun sendVerification() = viewModelScope.launch {
        runCatching { auth.sendVerificationLink() }.onSuccess { _ui.update { it.copy(verifySent = true) } }
    }

    fun dismissVerify() = _ui.update { it.copy(showVerify = false) }

    fun signOut() = viewModelScope.launch {
        runCatching { auth.signOut() }
        _ui.update { it.copy(signedOut = true) }
    }
}

/** Phase 1 dashboard: empty state + optional verification banner. Widgets arrive in Phase 2. */
@Composable
fun HomeScreen(onSignedOut: () -> Unit, vm: HomeViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(ui.signedOut) { if (ui.signedOut) onSignedOut() }
    FormScaffold {
        if (ui.showVerify) {
            Surface(color = LocalFinanceColors.current.surface2, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(if (ui.verifySent) R.string.verify_sent else R.string.verify_banner), style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!ui.verifySent) TextButton(onClick = { vm.sendVerification() }) { Text(stringResource(R.string.verify_send)) }
                        TextButton(onClick = vm::dismissVerify) { Text(stringResource(R.string.verify_dismiss)) }
                    }
                }
            }
        }
        Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.home_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { vm.signOut() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_sign_out)) }
    }
}
