package com.kineticcap.mocap.data.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One cloud drain at a time for the whole process (UI saves, sign-in, the listener and the sync worker).
 *
 * Saving never waits on the network: it calls [request], which coalesces bursts into at most one
 * running drain plus one queued behind it, so an edit made during a drain is sent by the next one.
 */
object SyncRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val queued = AtomicBoolean(false)

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    /** Increments after every drain, so screens can refresh the sync label. */
    private val _drains = MutableStateFlow(0L)
    val drains: StateFlow<Long> = _drains.asStateFlow()

    fun request(drain: suspend () -> Unit) {
        if (!queued.compareAndSet(false, true)) return
        scope.launch {
            exclusive {
                queued.set(false)
                // A failed drain leaves its rows queued for the next one; it must never crash the app.
                runCatching { drain() }
            }
        }
    }

    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock {
        _syncing.value = true
        try {
            block()
        } finally {
            _syncing.value = false
            _drains.update { it + 1 }
        }
    }
}
