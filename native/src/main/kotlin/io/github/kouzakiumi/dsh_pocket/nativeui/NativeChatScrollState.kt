package io.github.kouzakiumi.dsh_pocket.nativeui

/**
 * Tracks the single deferred bottom-scroll callback a reader window may have queued.
 *
 * Any newer programmatic action, search, jump, user drag or close invalidates the
 * previous token, so a delayed callback can never override the latest position.
 */
internal class NativeChatScrollState {
    private var generation = 0L
    private var pendingToken: Long? = null
    private var pendingExplicit = false

    /** Invalidate any queued bottom callback, e.g. after search, jump, drag or close. */
    fun invalidate() {
        generation += 1
        pendingToken = null
        pendingExplicit = false
    }

    /** Arm a new deferred bottom scroll, superseding any earlier one. */
    fun armBottom(explicit: Boolean): Long {
        invalidate()
        pendingToken = generation
        pendingExplicit = explicit
        return generation
    }

    /**
     * Consume a deferred bottom callback if it is still current and still wanted.
     * A stale token, closed window, empty projection, active drag, already-at-bottom
     * list or a lost follow state all cancel the callback. A stale token leaves a
     * newer pending callback untouched.
     */
    fun consumeBottom(
        token: Long,
        closed: Boolean,
        empty: Boolean,
        userScrolling: Boolean,
        follow: Boolean,
        atBottom: Boolean,
    ): Boolean {
        if (token != pendingToken || token != generation) return false
        val explicit = pendingExplicit
        pendingToken = null
        pendingExplicit = false
        if (closed || empty || userScrolling || atBottom) return false
        return explicit || follow
    }
}
