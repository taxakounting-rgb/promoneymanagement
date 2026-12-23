package com.promoney.app.navigation

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import com.promoney.app.data.AuthRepository
import com.promoney.app.data.DeepLinkEvents
import com.promoney.app.data.OnboardingRepository
import com.promoney.app.data.Prefs
import com.promoney.app.data.repo.AccountRepository
import com.promoney.app.data.sync.SyncWorker
import com.promoney.app.security.PinStore
import com.promoney.app.ui.accounts.AccountDetailScreen
import com.promoney.app.ui.accounts.AccountFormScreen
import com.promoney.app.ui.accounts.AccountsScreen
import com.promoney.app.ui.auth.ForgotPasswordScreen
import com.promoney.app.ui.auth.LoginScreen
import com.promoney.app.ui.auth.ResetPasswordScreen
import com.promoney.app.ui.auth.SignupScreen
import com.promoney.app.ui.cards.CardDetailScreen
import com.promoney.app.ui.cards.CardsScreen
import com.promoney.app.ui.cards.EmiDetailScreen
import com.promoney.app.ui.cards.EmiFormScreen
import com.promoney.app.ui.cards.EmiListScreen
import com.promoney.app.ui.components.LocalToaster
import com.promoney.app.ui.components.ListRow
import com.promoney.app.ui.components.rememberToaster
import com.promoney.app.ui.home.DashboardScreen
import com.promoney.app.ui.lock.LockScreen
import com.promoney.app.ui.lock.WelcomeSlides
import com.promoney.app.ui.more.AboutScreen
import com.promoney.app.ui.more.CategoriesScreen
import com.promoney.app.ui.more.FamilyScreen
import com.promoney.app.ui.more.InsightsScreen
import com.promoney.app.ui.more.NotificationsScreen
import com.promoney.app.ui.more.PrivacyScreen
import com.promoney.app.ui.more.ProfileScreen
import com.promoney.app.ui.more.SecurityScreen
import com.promoney.app.ui.more.SettingsScreen
import com.promoney.app.ui.more.SyncScreen
import com.promoney.app.ui.ocr.ScanScreen
import com.promoney.app.ui.onboarding.OnboardingScreen
import com.promoney.app.ui.plan.BillDetailScreen
import com.promoney.app.ui.plan.BillFormScreen
import com.promoney.app.ui.plan.BillsScreen
import com.promoney.app.ui.plan.BudgetDetailScreen
import com.promoney.app.ui.plan.BudgetFormScreen
import com.promoney.app.ui.plan.BudgetsScreen
import com.promoney.app.ui.plan.CalendarScreen
import com.promoney.app.ui.plan.DebtDetailScreen
import com.promoney.app.ui.plan.DebtFormScreen
import com.promoney.app.ui.plan.DebtScheduleScreen
import com.promoney.app.ui.plan.DebtsScreen
import com.promoney.app.ui.plan.EmergencyFundScreen
import com.promoney.app.ui.plan.PayoffScreen
import com.promoney.app.ui.plan.RecurringFormScreen
import com.promoney.app.ui.plan.RecurringScreen
import com.promoney.app.ui.plan.SavingsDetailScreen
import com.promoney.app.ui.plan.SavingsFormScreen
import com.promoney.app.ui.plan.SavingsScreen
import com.promoney.app.ui.plan.SubscriptionDetailScreen
import com.promoney.app.ui.plan.SubscriptionFormScreen
import com.promoney.app.ui.plan.SubscriptionEditScreen
import com.promoney.app.ui.plan.SubscriptionsScreen
import com.promoney.app.ui.reports.ExportScreen
import com.promoney.app.ui.reports.ReportsScreen
import com.promoney.app.ui.shell.MoreHub
import com.promoney.app.ui.shell.PlanHub
import com.promoney.app.ui.shell.R
import com.promoney.app.ui.theme.ProMoneyTheme
import com.promoney.app.ui.txn.TransactionsScreen
import com.promoney.app.ui.txn.TransferScreen
import com.promoney.app.ui.txn.TxnDetailScreen
import com.promoney.app.ui.txn.TxnFormScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import javax.inject.Inject

object Routes {
    const val WELCOME = "welcome"
    const val SIGNUP = "signup"
    const val LOGIN = "login"
    const val FORGOT = "forgot"
    const val RESET = "reset"
    const val ONBOARDING = "onboarding"
    const val HOME = R.HOME
}

/** In-app deep links (notifications, calendar) delivered while the app is running. */
object NavIntents { val flow = MutableSharedFlow<Intent>(extraBufferCapacity = 4) }

/** Decides the first screen: welcome (first launch) → signup → onboarding (incomplete) → home. */
@HiltViewModel
class StartViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val profiles: OnboardingRepository,
    private val account: AccountRepository,
    val prefs: Prefs,
    val pins: PinStore,
    val deepLinks: DeepLinkEvents,
    private val sync: com.promoney.app.data.sync.SyncEngine,
    val entitlements: com.promoney.app.data.Entitlements,
) : ViewModel() {
    val session get() = auth.sessionStatus
    val destination = MutableStateFlow<String?>(null)
    /** Set when this version is below app_config.min_supported_version (blocking update screen). */
    val requiredUpdate = MutableStateFlow<com.promoney.app.data.remote.AppConfigDto?>(null)

    init {
        // Maintenance mode and sign-ups (set in the admin panel) are known before anyone signs in.
        viewModelScope.launch { runCatching { entitlements.refreshPublic() } }
        viewModelScope.launch {
            runCatching { account.appConfig() }.getOrNull()?.let { c ->
                if (com.promoney.core.ui.AppVersion.check(com.promoney.app.BuildConfig.VERSION_NAME, c.minSupportedVersion, c.latestVersion) ==
                    com.promoney.core.ui.AppVersion.Update.REQUIRED) requiredUpdate.value = c
            }
        }
        viewModelScope.launch {
            val status = auth.sessionStatus.first { it !is SessionStatus.Initializing }
            destination.value = when {
                status is SessionStatus.Authenticated -> postAuthRoute()
                !prefs.welcomeSeenFlow.first() -> Routes.WELCOME
                else -> Routes.SIGNUP
            }
        }
    }

    /** Another account's data, settings and PIN are cleared before anything of it can show. */
    private suspend fun claimPhone(newAccount: Boolean) {
        when (runCatching { sync.ensureOwner(newAccount) }.getOrNull()) {
            com.promoney.app.data.sync.SyncEngine.OwnerCheck.OTHER_ACCOUNT_WIPED,
            com.promoney.app.data.sync.SyncEngine.OwnerCheck.UNKNOWN_WIPED -> {
                runCatching { prefs.clear() }; runCatching { pins.clearPin() }
                viewModelScope.launch { runCatching { sync.syncOnce() } }
            }
            else -> Unit
        }
    }

    /** Just signed up: nothing on this phone can belong to the new account. */
    suspend fun afterSignup() = claimPhone(newAccount = true)

    suspend fun postAuthRoute(): String {
        claimPhone(newAccount = false)
        // Plan, feature switches and announcements for this account (never holds up the first screen).
        if (!entitlements.cachedFor(account.userId)) entitlements.clear()
        viewModelScope.launch { runCatching { entitlements.refresh() } }
        // Device registration never holds up the first screen.
        viewModelScope.launch {
            runCatching {
                account.registerDevice(prefs.installId(), Build.MANUFACTURER + " " + Build.MODEL, Build.MODEL, Build.VERSION.RELEASE, com.promoney.app.BuildConfig.VERSION_NAME)
            }
        }
        // Only the onboarding check is awaited, and only briefly (it finishes while the splash plays);
        // on a slow network Home opens and the check is not repeated.
        val (profile, erased) = kotlinx.coroutines.coroutineScope {
            val p = async { kotlinx.coroutines.withTimeoutOrNull(1_200) { runCatching { profiles.profile() }.getOrNull() } }
            // "Delete account" (30 days) whose date has passed: the server erases it now and this phone is cleared.
            val e = async { kotlinx.coroutines.withTimeoutOrNull(1_200) { runCatching { account.processDueDeletion() }.getOrNull() } == true }
            p.await() to e.await()
        }
        if (erased) {
            runCatching { auth.signOut() }; runCatching { prefs.clear() }; runCatching { pins.clearPin() }
            return Routes.LOGIN
        }
        return if (profile != null && profile.onboardingCompletedAt == null) Routes.ONBOARDING else Routes.HOME
    }

    fun markEmailVerified() = viewModelScope.launch { runCatching { auth.markEmailVerified() }.onSuccess { com.promoney.app.data.DataBus.changed() } }
    fun lockAccount() = viewModelScope.launch { auth.lockAccountOnDevice(); prefs.clear(); pins.clearPin(); entitlements.clear() }

    /** Re-reads plan, features and announcements (on app start and every minute while open). */
    fun refreshEntitlements() = viewModelScope.launch { runCatching { entitlements.refresh() } }
    fun forgetEntitlements() = entitlements.clear()

    /** The session ended without this phone signing out (expired, revoked, or the account was deleted elsewhere). */
    fun clearAfterSessionLost() = viewModelScope.launch {
        runCatching { auth.signOut() }; runCatching { prefs.clear() }; runCatching { pins.clearPin() }; entitlements.clear()
    }
}

@Composable
fun ProMoneyRoot() {
    val start: StartViewModel = hiltViewModel()
    val theme by start.prefs.themeFlow.collectAsState(initial = "dark")
    val palette by start.prefs.paletteFlow.collectAsState(initial = com.promoney.core.theme.Palettes.DEFAULT)
    val animationsOn by start.prefs.animationsFlow.collectAsState(initial = true)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Respect the phone's "Remove animations" accessibility setting as well as the in-app toggle.
    val systemMotion = remember {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
    val dark = when (theme) { "light" -> false; "system" -> isSystemInDarkTheme(); else -> true }
    // Status/navigation bar icons follow the app theme, not the system theme.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        (view.context as? android.app.Activity)?.window?.let { w ->
            androidx.core.view.WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val forced by start.requiredUpdate.collectAsState()
    val ent by start.entitlements.state.collectAsState()
    // The animated launch splash plays once per app start, over the app while it loads underneath.
    var splashDone by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // First launch: ask for notifications (Android 13+) and camera (receipt scan) right after the splash, once per install.
    val permissionPrompt = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { scope.launch { start.prefs.setPermissionsAsked() } }
    LaunchedEffect(splashDone) {
        if (!splashDone || start.prefs.permissionsAsked()) return@LaunchedEffect
        val wanted = buildList {
            if (android.os.Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.POST_NOTIFICATIONS)
            add(android.Manifest.permission.CAMERA)
        }.filter { androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (wanted.isEmpty()) start.prefs.setPermissionsAsked() else permissionPrompt.launch(wanted.toTypedArray())
    }
    // Any display size works, and text follows the phone's font size up to 130 %: beyond that,
    // amounts and labels in fixed-width rows would wrap or clip, so larger settings are capped there.
    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
    val density = remember(baseDensity) { androidx.compose.ui.unit.Density(baseDensity.density, baseDensity.fontScale.coerceAtMost(1.3f)) }
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) {
    ProMoneyTheme(darkTheme = dark, paletteId = palette, motion = animationsOn && systemMotion) {
        Box(Modifier.fillMaxSize()) {
            val f = forced
            when {
                f != null -> com.promoney.app.ui.lock.UpdateRequiredScreen(f)
                ent.maintenance -> com.promoney.app.ui.lock.MaintenanceScreen(ent.maintenanceMessage, ent.supportEmail) {
                    scope.launch { runCatching { start.entitlements.refresh() } }
                }
                else -> ProMoneyNavHost(start = start)
            }
            androidx.compose.animation.AnimatedVisibility(!splashDone, enter = androidx.compose.animation.EnterTransition.None,
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(320))) {
                com.promoney.app.ui.lock.BrandSplash(dark, animationsOn && systemMotion) { splashDone = true }
            }
        }
    }
    }
}

private val TOP_LEVEL = setOf(R.HOME, R.STATS, R.PLAN, R.MORE)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProMoneyNavHost(nav: NavHostController = rememberNavController(), start: StartViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val destination by start.destination.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val toaster = rememberToaster(snack)
    val lockOn by start.prefs.appLockEnabled.collectAsState(initial = false)
    val bio by start.prefs.biometricEnabled.collectAsState(initial = false)
    var locked by remember { mutableStateOf(true) }
    var backgroundedAt by remember { mutableLongStateOf(0L) }

    // Re-lock after 60 s in the background.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) backgroundedAt = System.currentTimeMillis()
            if (e == Lifecycle.Event.ON_START && backgroundedAt > 0 && System.currentTimeMillis() - backgroundedAt > 60_000) locked = true
            if (e == Lifecycle.Event.ON_START) {
                // Off the main thread and a moment after the first screen: WorkManager's first call can block while
                // its database opens, and the sync's network and database work would compete with the first frames.
                scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching { SyncWorker.requestNow(context, delaySeconds = 2) }   // screens update only if the sync brings changes
                    runCatching { com.promoney.app.notifications.ReminderWorker.runNow(context) }   // due bills become expenses, today's reminders
                }
                start.refreshEntitlements()
            }
        }
        lifecycle.addObserver(obs); onDispose { lifecycle.removeObserver(obs) }
    }
    // While the app is open, pick up changes made elsewhere (web, another phone) every minute, no manual refresh.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                kotlinx.coroutines.delay(60_000)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { SyncWorker.requestNow(context) } }
                start.refreshEntitlements()   // plan, feature switches and announcements changed in the admin panel
            }
        }
    }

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
    LaunchedEffect(Unit) { NavIntents.flow.collect { runCatching { nav.handleDeepLink(it) } } }

    val first = destination ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    fun go(route: String) {
        val ent = start.entitlements.state.value
        if (!ent.canOpen(route)) {
            toaster(com.promoney.app.data.FeatureGate.featureFor(route)?.let { com.promoney.app.data.FeatureGate.lockedMessage(it) }
                ?: "Export is not available on your plan.")
            return
        }
        if (route.startsWith("promoney://")) { nav.handleDeepLink(Intent(Intent.ACTION_VIEW, Uri.parse(route))); return }
        nav.navigate(route) { launchSingleTop = true }
    }
    fun back() { nav.popBackStack() }
    fun goAfterAuth() { scope.launch { nav.navigate(start.postAuthRoute()) { popUpTo(0) { inclusive = true } } } }
    fun signedOut() { start.forgetEntitlements(); nav.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } } }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val showBar = route in TOP_LEVEL

    CompositionLocalProvider(LocalToaster provides toaster) {
        Scaffold(
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = {
                if (showBar) com.promoney.app.ui.shell.ProMoneyBottomBar(route,
                    onTab = { r -> nav.navigate(r) { popUpTo(R.HOME) { saveState = true }; launchSingleTop = true; restoreState = true } },
                    onAdd = { go(R.txnNew("expense")) })
            },
        ) { pad ->
            // The bar already covers the phone's navigation-bar area, so mark that space as used:
            // screens inside (with their own Scaffold) must not add it a second time, which left a
            // gap above the bar whose size changed from phone to phone (gesture vs 3-button nav).
            val barPad = androidx.compose.foundation.layout.PaddingValues(bottom = if (showBar) pad.calculateBottomPadding() else androidx.compose.ui.unit.Dp(0f))
            Box(Modifier.padding(barPad).consumeWindowInsets(barPad)
                .let { if (showBar) it.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.navigationBars) else it }) {
                val motion = com.promoney.app.ui.theme.LocalMotion.current
                NavHost(
                    navController = nav, startDestination = first,
                    // Every screen fades in while sliding up a little (0.22 s, ease). Leaving screens just fade.
                    enterTransition = {
                        if (!motion) androidx.compose.animation.EnterTransition.None
                        else androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(170, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
                            androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(170, easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it / 24 }
                    },
                    exitTransition = { if (!motion) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(110)) },
                    popEnterTransition = {
                        if (!motion) androidx.compose.animation.EnterTransition.None
                        else androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(170)) +
                            androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(170)) { it / 24 }
                    },
                    popExitTransition = { if (!motion) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(110)) },
                ) {
                    composable(Routes.WELCOME) { WelcomeSlides { scope.launch { start.prefs.setWelcomeSeen() }; nav.navigate(Routes.SIGNUP) { popUpTo(0) { inclusive = true } } } }
                    composable(Routes.SIGNUP) {
                        SignupScreen(onSignedIn = { scope.launch { start.afterSignup(); nav.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } } } }, onGoToLogin = { nav.navigate(Routes.LOGIN) }, onLegal = { go(it) })
                    }
                    composable(Routes.LOGIN) { LoginScreen(onSignedIn = { goAfterAuth() }, onGoToSignup = { nav.navigate(Routes.SIGNUP) }, onForgot = { nav.navigate(Routes.FORGOT) }) }
                    composable(Routes.FORGOT) { ForgotPasswordScreen(onBack = { back() }) }
                    composable(Routes.RESET) { ResetPasswordScreen(onDone = { goAfterAuth() }) }
                    composable(Routes.ONBOARDING) { OnboardingScreen(onFinished = { nav.navigate(R.HOME) { popUpTo(0) { inclusive = true } } }) }

                    composable(R.HOME) { DashboardScreen(::go) }
                    composable(R.TXNS) { TransactionsScreen(::go, ::back) }
                    composable(R.STATS) { com.promoney.app.ui.reports.StatsScreen(::go) }
                    composable(R.PLAN) { PlanHub(::go) }
                    composable(R.MORE) { MoreHub(::go) }

                    composable("txn/new?kind={kind}&ocr={ocr}&account={account}&refundOf={refundOf}", listOf(
                        navArgument("kind") { defaultValue = "expense" },
                        navArgument("ocr") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("account") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("refundOf") { type = NavType.StringType; nullable = true; defaultValue = null },
                    )) { e ->
                        val a = e.arguments!!
                        TxnFormScreen(::back, a.getString("kind") ?: "expense", null, a.getString("ocr"), a.getString("account"), a.getString("refundOf"), ::go)
                    }
                    composable("txn/edit/{id}") { e -> TxnFormScreen(::back, editId = e.arguments!!.getString("id")) }
                    composable("txn/{id}") { e -> TxnDetailScreen(e.arguments!!.getString("id")!!, ::back, ::go) }
                    composable("transfer?purpose={purpose}&to={to}", listOf(
                        navArgument("purpose") { defaultValue = "transfer" },
                        navArgument("to") { type = NavType.StringType; nullable = true; defaultValue = null },
                    )) { e -> TransferScreen(::back, e.arguments!!.getString("purpose") ?: "transfer", e.arguments!!.getString("to")) }
                    composable(R.SCAN) { ScanScreen(::back) { json -> nav.navigate(R.txnNew("expense", ocr = json)) { popUpTo(R.SCAN) { inclusive = true } } } }

                    composable(R.ACCOUNTS) { AccountsScreen(::back, ::go) }
                    composable(R.ACCOUNT_NEW) { AccountFormScreen(::back) }
                    composable("account/{id}") { e -> AccountDetailScreen(e.arguments!!.getString("id")!!, ::back, ::go) }

                    composable(R.BUDGETS) { BudgetsScreen(::back, ::go) }
                    composable(R.BUDGET_NEW) { BudgetFormScreen(::back) }
                    composable("budget/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://budgets/{id}" })) { e -> BudgetDetailScreen(e.arguments!!.getString("id")!!, ::back, ::go) }

                    composable(R.CARDS) { CardsScreen(::back, ::go) }
                    composable("card/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://cards/{id}" })) { e -> CardDetailScreen(e.arguments!!.getString("id")!!, ::back, ::go) }
                    composable(R.EMIS) { EmiListScreen(::back, ::go) }
                    composable("emi/new/{cardId}") { e -> EmiFormScreen(e.arguments!!.getString("cardId")!!, ::back, ::go) }
                    composable("emi/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://emi/{id}" })) { e -> EmiDetailScreen(e.arguments!!.getString("id")!!, ::back) }

                    composable(R.COMMITTEES) { com.promoney.app.ui.plan.CommitteesScreen(::back, ::go) }
                    composable(R.COMMITTEE_NEW) { com.promoney.app.ui.plan.CommitteeFormScreen(::back, ::go) }
                    composable("committee/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://committees/{id}" })) { e ->
                        com.promoney.app.ui.plan.CommitteeDetailScreen(e.arguments!!.getString("id")!!, ::back, ::go)
                    }
                    composable("committee/{id}/edit") { e -> com.promoney.app.ui.plan.CommitteeFormScreen(::back, ::go, e.arguments!!.getString("id")) }

                    composable(R.DEBTS) { DebtsScreen(::back, ::go) }
                    composable(R.DEBT_NEW) { DebtFormScreen(::back) }
                    composable("debt/{id}/edit") { e -> DebtFormScreen(::back, e.arguments!!.getString("id")) }
                    composable("debt/{id}/schedule") { e -> DebtScheduleScreen(e.arguments!!.getString("id")!!, ::back) }
                    composable("debt/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://debts/{id}" })) { e -> DebtDetailScreen(e.arguments!!.getString("id")!!, ::back, ::go) }
                    composable(R.PAYOFF) { PayoffScreen(::back) }

                    composable(R.SAVINGS) { SavingsScreen(::back, ::go) }
                    composable(R.SAVINGS_NEW) { SavingsFormScreen(::back) }
                    composable("savings/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://savings/{id}" })) { e -> SavingsDetailScreen(e.arguments!!.getString("id")!!, ::back) }
                    composable(R.EMERGENCY) { EmergencyFundScreen(::back) }

                    composable(R.BILLS) { BillsScreen(::back, ::go) }
                    composable(R.BILL_NEW) { BillFormScreen(::back) }
                    composable("bill/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://bills/{id}" })) { e -> val id = e.arguments!!.getString("id")!!; BillDetailScreen(id, ::back) { go(R.billEdit(id)) } }
                    composable("bill/{id}/edit") { e -> BillFormScreen(::back, e.arguments!!.getString("id")) }
                    composable(R.SUBS) { SubscriptionsScreen(::back, ::go) }
                    composable(R.SUB_NEW) { SubscriptionFormScreen(::back) }
                    composable("subscription/{id}", deepLinks = listOf(navDeepLink { uriPattern = "promoney://subscriptions/{id}" })) { e -> val id = e.arguments!!.getString("id")!!; SubscriptionDetailScreen(id, ::back) { go(R.subscriptionEdit(id)) } }
                    composable("subscription/{id}/edit") { e -> SubscriptionEditScreen(e.arguments!!.getString("id")!!, ::back) }
                    composable(R.RECURRING, deepLinks = listOf(navDeepLink { uriPattern = "promoney://recurring" })) { RecurringScreen(::back, ::go) }
                    composable(R.RECURRING_NEW) { RecurringFormScreen(::back) }
                    composable(R.CALENDAR, deepLinks = listOf(navDeepLink { uriPattern = "promoney://calendar" })) { CalendarScreen(::back, ::go) }

                    composable(R.REPORTS) { ReportsScreen(::back) }
                    composable(R.EXPORT) { ExportScreen(::back) }
                    composable(R.FAMILY) { FamilyScreen(::back) }
                    composable(R.INSIGHTS, deepLinks = listOf(navDeepLink { uriPattern = "promoney://insights" })) { InsightsScreen(::back) }
                    composable(R.NOTIFICATIONS, deepLinks = listOf(navDeepLink { uriPattern = "promoney://notifications" })) { NotificationsScreen(::back, ::go) }
                    composable(R.SETTINGS) { SettingsScreen(::back, ::go) }
                    composable(R.SECURITY, deepLinks = listOf(navDeepLink { uriPattern = "promoney://security" })) { SecurityScreen(::back, ::signedOut) }
                    composable(R.PROFILE) { ProfileScreen(::back, ::go, ::signedOut) }
                    composable(R.PRIVACY) { PrivacyScreen(::back, ::signedOut, cleared = { nav.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } } }) }
                    composable(R.ABOUT) { AboutScreen(::back, ::go) }
                    composable(R.PRIVACY_POLICY) { com.promoney.app.ui.more.PrivacyPolicyScreen(::back) }
                    composable(R.TERMS) { com.promoney.app.ui.more.TermsScreen(::back) }
                    composable(R.DASHBOARD_LAYOUT) { com.promoney.app.ui.home.DashboardLayoutScreen(::back) }
                    composable(R.TAGS) { com.promoney.app.ui.txn.TagsScreen(::back, ::go) }
                    composable(R.SYNC) { SyncScreen(::back) }
                    composable(R.CATEGORIES) { CategoriesScreen(::back) }
                }
            }
        }

        val authed = route != null && route !in setOf(Routes.WELCOME, Routes.SIGNUP, Routes.LOGIN, Routes.FORGOT, Routes.RESET)
        val ent by start.entitlements.state.collectAsState()
        // A screen switched off in the admin panel (also when reached by a notification or link) closes with a note.
        LaunchedEffect(route, ent) {
            val r = route ?: return@LaunchedEffect
            if (authed && !ent.canOpen(r)) {
                toaster(com.promoney.app.data.FeatureGate.featureFor(r)?.let { com.promoney.app.data.FeatureGate.lockedMessage(it) }
                    ?: "Export is not available on your plan.")
                if (!nav.popBackStack()) nav.navigate(R.HOME) { popUpTo(0) { inclusive = true } }
            }
        }
        // Blocked from the admin panel: this phone signs out.
        LaunchedEffect(ent.blocked, authed) {
            if (ent.blocked && authed) {
                toaster("This account is blocked. Contact support" + (ent.supportEmail.takeIf { it.isNotBlank() }?.let { " at $it" } ?: "") + ".")
                start.clearAfterSessionLost(); signedOut()
            }
        }
        // Signed out from anywhere (another phone deleted the account, the session was revoked or expired):
        // clear this phone and go to Login instead of showing the old figures.
        val session by start.session.collectAsState()
        LaunchedEffect(session is SessionStatus.NotAuthenticated, authed) {
            if (session is SessionStatus.NotAuthenticated && authed) { start.clearAfterSessionLost(); signedOut() }
        }
        if (lockOn && start.pins.hasPin && locked && authed) {
            LockScreen(bio, onUnlocked = { locked = false }, onAccountLocked = {
                start.lockAccount(); locked = false
                toaster("Too many wrong PINs. This device was signed out; sign in with your password.")
                signedOut()
            }, onForgot = {
                start.lockAccount(); locked = false
                toaster("Signed out. Sign in with your password, then set a new PIN.")
                signedOut()
            })
        }
    }
}
