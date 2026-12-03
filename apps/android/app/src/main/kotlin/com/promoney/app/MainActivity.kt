package com.promoney.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.promoney.app.data.DeepLinkEvents
import com.promoney.app.navigation.NavIntents
import com.promoney.app.navigation.ProMoneyRoot
import dagger.hilt.android.AndroidEntryPoint
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.handleDeeplinks
import javax.inject.Inject

@AndroidEntryPoint
/** FragmentActivity so BiometricPrompt can attach (app unlock). */
class MainActivity : FragmentActivity() {
    @Inject lateinit var supabase: SupabaseClient
    @Inject lateinit var deepLinks: DeepLinkEvents

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Financial screens: no screenshots, hidden in Recents.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        handleAuthLink(intent)
        setContent { ProMoneyRoot() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAuthLink(intent)
        NavIntents.flow.tryEmit(intent)   // notification / in-app deep links while running
    }

    /** promoney://auth-callback?…  (password reset or the optional email-verification link). */
    private fun handleAuthLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "promoney" || uri.host != "auth-callback") return
        supabase.handleDeeplinks(intent) {
            deepLinks.emit(
                when {
                    uri.getQueryParameter("next") == "reset" -> DeepLinkEvents.Event.PasswordRecovery
                    uri.getQueryParameter("verify") == "1" -> DeepLinkEvents.Event.EmailLinkSignIn
                    else -> DeepLinkEvents.Event.SignedIn
                },
            )
        }
    }
}
