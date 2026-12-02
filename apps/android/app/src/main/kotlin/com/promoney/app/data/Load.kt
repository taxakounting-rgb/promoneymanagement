package com.promoney.app.data

/** Every screen has these states: loading skeleton, error with retry, content (which may be empty). */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Error(val code: String) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

suspend fun <T> load(block: suspend () -> T): Load<T> = try {
    Load.Ready(block())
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
