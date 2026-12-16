package com.promoney.app.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.promoney.app.data.ErrorCodes
import com.promoney.app.data.OnboardingRepository
import com.promoney.core.money.CurrencyInfo
import com.promoney.core.onboarding.OnboardingEvent
import com.promoney.core.onboarding.OnboardingState
import com.promoney.core.onboarding.OnboardingSubmission
import com.promoney.core.onboarding.OnboardingWizard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OnboardingUi(
    val wizard: OnboardingState = OnboardingState(),
    val currencies: List<CurrencyInfo> = emptyList(),
    val firstName: String? = null,
)

/** Thin shell around the pure :core state machine; performs the single submit side effect. */
@HiltViewModel
class OnboardingViewModel @Inject constructor(private val repo: OnboardingRepository) : ViewModel() {
    private val _ui = MutableStateFlow(OnboardingUi())
    val ui: StateFlow<OnboardingUi> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { repo.profile() }.getOrNull()?.let { p ->
                _ui.value = _ui.value.copy(firstName = p.displayName?.trim()?.substringBefore(' ')?.ifBlank { null })
            }
            val list = runCatching { repo.currencies() }.getOrDefault(emptyList())
                .ifEmpty { listOf(CurrencyInfo("PKR", 2), CurrencyInfo("USD", 2)) }
            _ui.value = _ui.value.copy(currencies = list, wizard = _ui.value.wizard.copy(currency = list.first()))
        }
    }

    fun on(event: OnboardingEvent) {
        val t = OnboardingWizard.reduce(_ui.value.wizard, event)
        _ui.value = _ui.value.copy(wizard = t.state)
        t.submit?.let(::submit)
    }

    private fun submit(s: OnboardingSubmission) = viewModelScope.launch {
        try {
            repo.complete(s)   // idempotent server-side: a retry after a lost response is safe
            on(OnboardingEvent.SubmitSucceeded)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            on(OnboardingEvent.SubmitFailed(ErrorCodes.from(t)))
        }
    }
}
