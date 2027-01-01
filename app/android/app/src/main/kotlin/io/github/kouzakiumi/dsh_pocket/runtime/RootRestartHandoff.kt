package io.github.kouzakiumi.dsh_pocket.runtime

/** An explicit, process-local restart of ONE known Root run. Never persisted or inferred from a lock.
 * All calls are serialized by RuntimeController's monitor. The clock is elapsed realtime, including sleep. */
internal class RootRestartHandoff<T : Any>(private val now: () -> Long) {
    companion object { const val MAX_WAIT_MS = 90_000L }
    data class Request(val mode: String?, val phoneStorage: Boolean, val visualReplies: Boolean)
    class Ticket<T : Any>(val owner: String, val source: T, val request: Request, val deadline: Long)
    enum class Result { STALE, LAUNCH, EXPIRED, BLOCKED }
    var pending: Ticket<T>? = null
        private set

    fun arm(owner: String, source: T, request: Request): Ticket<T>? {
        val current = pending
        if (current != null) return current.takeIf { it.source === source && it.owner == owner && it.request == request && now() < it.deadline }
        return Ticket(owner, source, request, now() + MAX_WAIT_MS).also { pending = it }
    }
    fun cancel() { pending = null }
    fun expire(ticket: Ticket<T>): Boolean {
        if (pending !== ticket || now() < ticket.deadline) return false
        cancel(); return true
    }
    fun settle(owner: String, source: T, expected: Boolean, code: Int, clean: Boolean, failed: Boolean): Result {
        val ticket = pending ?: return Result.STALE
        if (ticket.source !== source || ticket.owner != owner) return Result.STALE
        cancel()
        return when {
            now() >= ticket.deadline -> Result.EXPIRED
            !expected || code != 0 || !clean || failed -> Result.BLOCKED
            else -> Result.LAUNCH
        }
    }
}

/** Only the cold-start/upgrade worker uses this grace period. A delay alone never proves release. */
internal fun checkPreviousRootSession(
    probe: () -> PersonalRootSession.Companion.MarkerState,
    delayRetry: (Long) -> Unit,
): PersonalRootSession.Companion.MarkerState {
    var state = probe()
    repeat(4) {
        if (state != PersonalRootSession.Companion.MarkerState.PRESENT) return state
        delayRetry(5_000L)
        state = probe()
    }
    return state
}

/** A manual, read-only check after a refusal. Only an observed reservation that later
 * disappeared may return the UI to idle. Missing both times is not an exit acknowledgment. */
internal class RootMarkerReview {
    private var seen = false
    fun begin(state: PersonalRootSession.Companion.MarkerState) { seen = state == PersonalRootSession.Companion.MarkerState.PRESENT }
    fun recheck(state: PersonalRootSession.Companion.MarkerState): Boolean {
        if (state == PersonalRootSession.Companion.MarkerState.PRESENT) seen = true
        return seen && state == PersonalRootSession.Companion.MarkerState.ABSENT
    }
}

/** A non-Root stopper runs a UID sweep and must finish before ownership is released.
 * A Root stopper only sends to FDs of its old Process. Once that process really exited,
 * a stuck su stdin writer cannot override the supervisor's exit status and marker. */
internal inline fun beforeReportingExit(rootManaged: Boolean, joinStopper: () -> Unit) {
    if (!rootManaged) joinStopper()
}

/** Interrupting the observation thread is not the same as the child exiting. */
internal fun waitForRealExit(process: Process): Int {
    while (true) {
        try { return process.waitFor() } catch (_: InterruptedException) { /* retain the same owner */ }
    }
}
