package com.promoney.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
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
        viewModelScope.launch {
            val error = attempt(block)
            if (error == null) com.promoney.app.data.DataBus.changed()   // every open screen reloads itself
            done(error)
        }
    }
}

@Composable
fun repos(): Repos = hiltViewModel()

class Loader<T>(val state: Load<T>, val refreshing: Boolean, val refresh: () -> Unit)

/** Last good result per loader (and keys), so a screen you come back to shows its data at once instead of a spinner. */
private object LoadCache {
    private val map = object : LinkedHashMap<String, Any?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any?>?) = size > 120
    }
    @Synchronized fun get(k: String): Load.Ready<Any?>? = if (map.containsKey(k)) Load.Ready(map[k]) else null
    @Synchronized fun put(k: String, v: Any?) { map[k] = v }
}

/**
 * Loads [fetch] when [keys] change. The last result is shown immediately when you come back to
 * a screen, and it reloads quietly (keeping the content) whenever data changes anywhere in the
 * app ([com.promoney.app.data.DataBus]): after a save, a sync or returning to the app.
 * refresh() reloads on demand (pull-to-refresh).
 */
@Composable
fun <T> rememberLoad(vararg keys: Any?, fetch: suspend () -> T): Loader<T> {
    val id = androidx.compose.runtime.saveable.rememberSaveable { java.util.UUID.randomUUID().toString() }
    return loadWithCache(id, keys, fetch)
}

/**
 * Like [rememberLoad], but the last result is kept under a fixed [cacheId] for the whole app run,
 * so a screen that is rebuilt from scratch (not just restored) still shows its figures at once.
 * Use for single-instance screens such as Home.
 */
@Composable
fun <T> rememberStableLoad(cacheId: String, vararg keys: Any?, fetch: suspend () -> T): Loader<T> = loadWithCache(cacheId, keys, fetch)

@Suppress("UNCHECKED_CAST")
@Composable
private fun <T> loadWithCache(id: String, keys: Array<out Any?>, fetch: suspend () -> T): Loader<T> {
    val cacheKey = id + "|" + keys.joinToString("|")
    var state: Load<T> by remember(*keys) { mutableStateOf((LoadCache.get(cacheKey) as Load<T>?) ?: Load.Loading) }
    var tick by remember(*keys) { mutableIntStateOf(0) }
    var handledTick by remember(*keys) { mutableIntStateOf(0) }
    var refreshing by remember(*keys) { mutableStateOf(false) }
    val version by com.promoney.app.data.DataBus.version.collectAsState()
    LaunchedEffect(tick, version, *keys) {
        // Only a pull-to-refresh shows the spinner; updates after a save or sync swap the data in silently.
        val manual = tick != handledTick
        handledTick = tick
        if (state !is Load.Ready) state = Load.Loading else if (manual) refreshing = true
        val next = load { fetch() }
        // A failed background reload (e.g. offline) keeps what is on screen.
        if (next is Load.Ready || state !is Load.Ready) state = next
        if (next is Load.Ready) LoadCache.put(cacheKey, next.value)
        refreshing = false
    }
    return Loader(state, refreshing) { tick++ }
}

/** Form field state helper. */
@Composable
fun <T> field(initial: T): MutableState<T> = remember { mutableStateOf(initial) }
