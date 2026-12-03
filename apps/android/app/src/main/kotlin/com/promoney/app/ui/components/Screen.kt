package com.promoney.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.promoney.app.data.Load
import com.promoney.app.data.Prefs
import com.promoney.app.data.attempt
import com.promoney.app.data.load
import com.promoney.app.data.repo.AccountRepository
import com.promoney.app.data.repo.AutomationRepository
import com.promoney.app.data.repo.LedgerRepository
import com.promoney.app.data.repo.PlanningRepository
import com.promoney.app.data.sync.SyncEngine
import com.promoney.app.security.PinStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Gives a screen its repositories and a scope that survives navigation, so a
 * save started on a form completes even after the form closes.
 */
@HiltViewModel
class Repos @Inject constructor(
    val ledger: LedgerRepository,
    val planning: PlanningRepository,
    val automation: AutomationRepository,
    val account: AccountRepository,
    val prefs: Prefs,
    val sync: SyncEngine,
    val pins: PinStore,
    val auth: com.promoney.app.data.AuthRepository,
    val insights: com.promoney.app.data.repo.InsightsRepository,
    val reports: com.promoney.app.data.repo.ReportsRepository,
    val notifications: com.promoney.app.data.local.NotificationDao,
    val outbox: com.promoney.app.data.local.OutboxDao,
) : ViewModel() {
    /** Runs a write; reports an error code (or null) to [done] on the main thread. */
    fun write(done: (String?) -> Unit = {}, block: suspend () -> Unit) {
        viewModelScope.launch { done(attempt(block)) }
    }
}

@Composable
fun repos(): Repos = hiltViewModel()

class Loader<T>(val state: Load<T>, val refreshing: Boolean, val refresh: () -> Unit)

/** Loads [fetch] when [keys] change; refresh() reloads while keeping the current content (pull-to-refresh). */
@Composable
fun <T> rememberLoad(vararg keys: Any?, fetch: suspend () -> T): Loader<T> {
    var state: Load<T> by remember(*keys) { mutableStateOf(Load.Loading) }
    var tick by remember(*keys) { mutableIntStateOf(0) }
    var refreshing by remember(*keys) { mutableStateOf(false) }
    LaunchedEffect(tick, *keys) {
        if (state !is Load.Ready) state = Load.Loading else refreshing = true
        state = load { fetch() }
        refreshing = false
    }
    return Loader(state, refreshing) { tick++ }
}

/** Form field state helper. */
@Composable
fun <T> field(initial: T): MutableState<T> = remember { mutableStateOf(initial) }
