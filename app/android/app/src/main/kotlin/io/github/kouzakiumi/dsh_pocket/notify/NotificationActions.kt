package io.github.kouzakiumi.dsh_pocket.notify

import java.util.concurrent.atomic.AtomicReference

/**
 * Process-local recipient for buttons on the existing work notification. A later
 * attachment replaces the earlier one. Never buffer or replay a user decision.
 */
internal object NotificationActions {
    interface Listener {
        fun dispatch(action: Map<String, Any?>): Boolean
        fun stop(host: String, sessionId: String): Boolean
    }

    private val current = AtomicReference<Listener?>()
    fun attach(listener: Listener) = current.set(listener)
    fun detach(listener: Listener) { current.compareAndSet(listener, null) }
    fun active(listener: Listener) = current.get() === listener
    fun dispatchAction(action: Map<String, Any?>) = current.get()?.dispatch(action) ?: false
    fun emitLiveStop(host: String, sessionId: String) = current.get()?.stop(host, sessionId) ?: false
}
