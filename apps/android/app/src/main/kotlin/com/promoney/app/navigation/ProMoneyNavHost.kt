package com.promoney.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.promoney.app.data.AuthRepository
import com.promoney.app.data.DeepLinkEvents
import com.promoney.app.data.OnboardingRepository
import com.promoney.app.ui.auth.ForgotPasswordScreen
import com.promoney.app.ui.auth.LoginScreen
import com.promoney.app.ui.auth.ResetPasswordScreen
import com.promoney.app.ui.auth.SignupScreen
import com.promoney.app.ui.home.HomeScreen
import com.promoney.app.ui.onboarding.OnboardingScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

object Routes {
    const val SIGNUP = "signup"
    const val LOGIN = "login"
    const val FORGOT = "forgot"
    const val RESET = "reset"
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
}

/** Decides the first screen: signup (new install) → onboarding (incomplete) → home. */
@HiltViewModel
class StartViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val profiles: OnboardingRepository,
    val deepLinks: DeepLinkEvents,
) : ViewModel() {
    val destination = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            val status = auth.sessionStatus.first { it !is SessionStatus.Initializing }
            destination.value = if (status is SessionStatus.Authenticated) postAuthRoute() else Routes.SIGNUP
        }
    }

    suspend fun postAuthRoute(): String {
        val profile = runCatching { profiles.profile() }.getOrNull()
        return if (profile?.onboardingCompletedAt == null) Routes.ONBOARDING else Routes.HOME
    }

    fun markEmailVerified() = viewModelScope.launch { runCatching { auth.markEmailVerified() } }
}

@Composable
fun ProMoneyNavHost(nav: NavHostController = rememberNavController(), start: StartViewModel = hiltViewModel()) {
    val destination by start.destination.collectAsStateWithLifecycle()

    // Email links handled by MainActivity → route here.
    LaunchedEffect(Unit) {
        start.deepLinks.events.collect { e ->
            when (e) {
                DeepLinkEvents.Event.PasswordRecovery -> nav.navigate(Routes.RESET)
                DeepLinkEvents.Event.EmailLinkSignIn -> start.markEmailVerified()
                DeepLinkEvents.Event.SignedIn -> Unit
            }
            start.deepLinks.consume()
        }
    }

    val scope = rememberCoroutineScope()
    val first = destination ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    fun goAfterAuth() {
        scope.launch { nav.navigate(start.postAuthRoute()) { popUpTo(0) { inclusive = true } } }
    }

    NavHost(navController = nav, startDestination = first) {
        composable(Routes.SIGNUP) {
            SignupScreen(
                // Direct signup: straight into the 4-step wizard.
                onSignedIn = { nav.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } } },
                onGoToLogin = { nav.navigate(Routes.LOGIN) },
            )
        }
        composable(Routes.LOGIN) {
            LoginScreen(onSignedIn = { goAfterAuth() }, onGoToSignup = { nav.navigate(Routes.SIGNUP) }, onForgot = { nav.navigate(Routes.FORGOT) })
        }
        composable(Routes.FORGOT) { ForgotPasswordScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.RESET) { ResetPasswordScreen(onDone = { goAfterAuth() }) }
        composable(Routes.ONBOARDING) {
            OnboardingScreen(onFinished = { nav.navigate(Routes.HOME) { popUpTo(0) { inclusive = true } } })
        }
        composable(Routes.HOME) {
            HomeScreen(onSignedOut = { nav.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } } })
        }
    }
}
