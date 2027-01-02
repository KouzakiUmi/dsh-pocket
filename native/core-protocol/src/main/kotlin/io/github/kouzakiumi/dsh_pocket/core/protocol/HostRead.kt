package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
    private val waits = AtomicInteger()
    fun claim() = current() && used.compareAndSet(false, true)

    // A nested lookup must not restart the entire backoff when its caller catches the same failure.
    fun nextPause(limit: Int): Long? {
        while (current()) {
            val index = waits.get()
            if (index >= limit) return null
            if (waits.compareAndSet(index, index + 1)) return pauses[index]
        }
        return null
    }
}

/** Coroutine-local clock override for deterministic startup tests across feature modules. */
class HostReadDelay(val pause: suspend (Long) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<HostReadDelay>
}

// Allow five seconds of backoff, keeping the early checks for fast starts.
private val pauses = longArrayOf(250L, 750L, 1_500L, 2_500L)

private fun Exception.retryLimit(optionalRoute: Boolean): Int {
    // Keep the short window for generic transport failures. Only startup signals
    // and connection establishment failures warrant waiting for registration.
    var failure: Throwable = this
    while (failure is DshTransportException) failure = failure.cause ?: return 2
    return when (failure) {
        is DshHttpException -> if (failure.statusCode in 502..504) pauses.size else 0
        is DshRemoteException -> when (failure.code) {
            "gateway/invocation-unavailable" ->
                if (optionalRoute && failure.details?.containsKey("endpoint") == true) 0 else pauses.size
            "gateway/service-unavailable", "gateway/unavailable", "gateway/not-ready", "unavailable", "not-ready",
            "agent-backends/unavailable", "agent-backends/not-ready" -> pauses.size
            else -> 0
        }
        is DshCarrierLostException -> 2
        is java.net.ConnectException, is java.net.NoRouteToHostException -> pauses.size
        is javax.net.ssl.SSLException, is java.io.InterruptedIOException -> 0
        else -> if (this is DshTransportException && failure is java.io.IOException) 2 else 0
    }
}

/** Only for idempotent lookups. A carrier can be connected while its local services are still starting. */
suspend fun <T> readWhenReady(current: () -> Boolean, read: suspend () -> T): T =
    readWhenReady(current, optionalRoute = false, read = read)

/** Optional routes interpret a named invocation failure as absence or a mismatched reply. */
suspend fun <T> readWhenReady(current: () -> Boolean, optionalRoute: Boolean, read: suspend () -> T): T {
    val clock = currentCoroutineContext()[HostReadDelay]
    val budget = currentCoroutineContext()[InterruptedReadBudget] ?: InterruptedReadBudget(current)
    while (true) {
        currentCoroutineContext().ensureActive()
        if (!current()) throw DshClosedException()
        try {
            val value = withContext(budget) { read() }
            currentCoroutineContext().ensureActive()
            if (!current()) throw DshClosedException()
            return value
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // HttpUnary wraps an EOF before the headers. A truncated response body can
            // surface the underlying IOException. Both share one recovery in this budget.
            currentCoroutineContext().ensureActive()
            if (!current()) throw DshClosedException()
            val limit = if (error.isInterruptedRead()) {
                if (!budget.claim()) throw error
                pauses.size
            } else error.retryLimit(optionalRoute)
            if (limit == 0) throw error
            val pause = budget.nextPause(limit) ?: throw error
            if (clock == null) delay(pause) else clock.pause(pause)
        }
    }
}
