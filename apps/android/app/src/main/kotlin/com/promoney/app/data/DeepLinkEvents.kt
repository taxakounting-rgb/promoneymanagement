package com.promoney.app.data

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Bridges auth deep links (handled in MainActivity) to the navigation graph. */
@Singleton
class DeepLinkEvents @Inject constructor() {
    enum class Event { SignedIn, EmailLinkSignIn, PasswordRecovery }

    private val flow = MutableSharedFlow<Event>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<Event> = flow

    fun emit(e: Event) { flow.tryEmit(e) }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun consume() = flow.resetReplayCache()
}
