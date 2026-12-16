package com.promoney.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App-wide "data changed" signal. It is bumped after every successful save,
 * after each sync cycle and when the app returns to the foreground; every
 * screen's loader reloads quietly when it changes, so nobody has to refresh by hand.
 */
object DataBus {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()
    fun changed() { _version.value = _version.value + 1 }
}
