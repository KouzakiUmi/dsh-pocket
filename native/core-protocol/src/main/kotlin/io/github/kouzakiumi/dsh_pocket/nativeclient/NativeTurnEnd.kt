package io.github.kouzakiumi.dsh_pocket.nativeclient

/** Durable turn identity and outcome, without messages, error details or the raw wire object. */
data class NativeTurnEnd(
    val seq: Int,
    val turn: Int,
    val kind: String,
    val cancelCause: String?,
    val agentPreset: String? = null,
)

/** Read on the transport queue after an interactive follow has accepted its snapshot. */
internal class NativeTurnTracker {
    private var through: Int? = null
    private var latest: NativeTurnEnd? = null

    fun advance(log: ChatTranscript): NativeTurnEnd? {
        val previous = through
        // The initial tail is history, even if the UI was already backgrounded when it arrived.
        if (previous == null) {
            through = log.cursor
            return null
        }
        // Host status, streaming drafts, scrollback and overlapping reconnects do not advance it.
        if (log.cursor <= previous) return latest
        // A repaired reconnect can publish several events at once. Only the latest turn matters.
        for (event in log.eventsFrom(previous + 1)) {
            if (event.seq > log.cursor) break
            when (event) {
                is TurnStartedEvent, is StepStartedEvent -> latest = null
                is TurnEndedEvent -> latest = NativeTurnEnd(
                    event.seq, event.turn, event.reason.kind, event.reason.cancelCause,
                    agentPreset = log.projections.agentPreset ?: log.header?.agentPreset,
                )
                else -> Unit
            }
        }
        through = log.cursor
        return latest
    }
}
