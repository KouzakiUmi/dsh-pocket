package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A startup read and a directory lookup inside it share one dropped-socket recovery. */
internal class InterruptedReadBudget(private val current: () -> Boolean) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<InterruptedReadBudget>
    private val used = AtomicBoolean()
    fun claim() = current() && used.compareAndSet(false, true)
}

/** Only for idempotent lookups. A carrier can be connected while its local services are still starting. */
suspend fun <T> readWhenReady(current: () -> Boolean, read: suspend () -> T): T {
    val pauses = longArrayOf(250L, 750L)
    var retries = 0
    val budget = currentCoroutineContext()[InterruptedReadBudget] ?: InterruptedReadBudget(current)
    while (true) {
        currentCoroutineContext().ensureActive()
        if (!current()) throw DshClosedException()
        try {
            val value = withContext(budget) { read() }
            currentCoroutineContext().ensureActive()
            if (!current()) throw DshClosedException()
            return value
        } catch (error: Exception) {
            // HttpUnary wraps an EOF before the headers. A truncated response body can
            // surface the underlying IOException. Both share one recovery in this budget.
            val dropped = error.isInterruptedRead()
            val transient = when {
                dropped -> budget.claim()
                error is DshTransportException -> true
                error is DshHttpException -> error.statusCode in setOf(502, 503, 504)
                error is DshRemoteException -> error.code in setOf("gateway/invocation-unavailable",
                    "gateway/service-unavailable", "gateway/not-ready", "unavailable", "not-ready",
                    "agent-backends/unavailable", "agent-backends/not-ready")
                else -> false
            }
            if (!transient || retries == pauses.size) throw error
            delay(pauses[retries++])
        }
    }
}
