package com.promoney.app.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

/** Every screen has these states: loading skeleton, error with retry, content (which may be empty). */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Error(val code: String) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

suspend fun <T> load(block: suspend () -> T): Load<T> = try {
    // Decoding server rows and computing views happens off the main thread so screens stay smooth.
    Load.Ready(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { block() })
} catch (c: kotlinx.coroutines.CancellationException) {
    throw c
} catch (t: Throwable) {
    Load.Error(ErrorCodes.from(t))
}

/** Runs a write and returns an error code, or null on success. */
suspend fun attempt(block: suspend () -> Unit): String? = try {
    block(); null
} catch (c: kotlinx.coroutines.CancellationException) {
    throw c
} catch (t: Throwable) {
    ErrorCodes.from(t)
}

/**
 * Last good result per screen loader (and keys), so a screen shows its data at once instead of a
 * spinner. Cleared on sign-out so another account never sees these figures.
 */
object LoadCache {
    private val map = object : LinkedHashMap<String, Any?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any?>?) = size > 160
    }
    @Synchronized fun get(k: String): Load.Ready<Any?>? = if (map.containsKey(k)) Load.Ready(map[k]) else null
    @Synchronized fun put(k: String, v: Any?) { map[k] = v }
    @Synchronized fun clear() = map.clear()
}

/** Runs [f] for every item at the same time (network reads), keeping the order. */
suspend fun <A, B> List<A>.parMap(f: suspend (A) -> B): List<B> = kotlinx.coroutines.coroutineScope {
    map { a -> async { f(a) } }.awaitAll()
}

/** Runs two independent reads at the same time. */
suspend fun <A, B> both(a: suspend () -> A, b: suspend () -> B): Pair<A, B> = kotlinx.coroutines.coroutineScope {
    val x = async { a() }; val y = async { b() }
    x.await() to y.await()
}
