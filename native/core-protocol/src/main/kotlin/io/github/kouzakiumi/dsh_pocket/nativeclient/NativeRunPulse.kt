package io.github.kouzakiumi.dsh_pocket.nativeclient

private const val Window = 2500L
private const val Stall = 1200L
private const val Minimum = 500L

/** Visible from Compose without retaining chunks, mutable transport state, or a timer. */
class NativeTokenRate internal constructor(
    private val local: WindowSnapshot,
    private val remote: WindowSnapshot,
    private val scale: Double,
) {
    fun tokensPerSecond(now: Long, sameClock: Boolean): Double =
        (if (sameClock) local else remote).rate(now) * scale
}

internal data class PulseSample(val at: Long, val units: Long)

internal class WindowSnapshot(private val burst: Long, private val samples: List<PulseSample>) {
    fun rate(now: Long): Double {
        if (now - samples.last().at > Stall) return 0.0
        val from = now - Window
        var total = 0L
        for (sample in samples.asReversed()) {
            if (sample.at < from) break
            total += sample.units
        }
        val elapsed = (now - maxOf(burst, from)).coerceAtLeast(Minimum)
        return total * 100.0 / elapsed // tenths of a token per millisecond
    }
}

private class OutputWindow {
    private val samples = ArrayDeque<PulseSample>()
    private var burst = 0L

    fun clear() = samples.clear()

    fun add(time: Long, units: Int) {
        val last = samples.lastOrNull()?.at
        val at = if (last == null) time else maxOf(last, time)
        if (last == null || at - last > Stall) {
            samples.clear()
            burst = at
        }
        while (samples.isNotEmpty() && samples.first().at < at - Window) samples.removeFirst()
        // One point per distinct millisecond bounds the queue at Window + 1.
        val previous = if (last == at) samples.removeLast().units else 0L
        samples.addLast(PulseSample(at, previous + units))
    }

    fun snapshot() = WindowSnapshot(burst, samples.toList())
}

/** Fold accepted live deltas only. Replay after a resync may start behind the old draft. */
internal class NativeRunPulse(private val now: () -> Long = System::currentTimeMillis) {
    private class Attempt(var next: Int = 0, var units: Long = 0)
    private val attempts = mutableMapOf<String, Attempt>()
    // The host identity belongs to the shell. Keep both clock interpretations until display.
    private val local = OutputWindow()
    private val remote = OutputWindow()
    private var skew: Long? = null
    private var scale = 1.0
    private var sampled = false
    private var rate: NativeTokenRate? = null

    fun project(base: NativeChatProgress): NativeChatProgress {
        if (sampled && rate == null) rate = NativeTokenRate(local.snapshot(), remote.snapshot(), scale)
        return if (skew == null && !sampled) base else base.copy(clockSkewMs = skew ?: 0, rate = rate)
    }

    fun reset(resync: Boolean) {
        if (!resync) attempts.clear()
        local.clear()
        remote.clear()
        rate = null
        sampled = false
    }

    fun logEvent(event: SessionLogEvent) {
        // Only a new log edge is a clock sample. A baseline or scrollback can be hours old.
        if (event.time > 0) {
            val offset = now() - event.time
            if (offset in -3600000L..3600000L) skew = minOf(skew ?: offset, offset)
        }
        if (event is TurnStartedEvent) reset(false)
    }

    fun chunk(event: AssistantChunkEvent) {
        if (event.index < 0 || event.attemptId.isEmpty()) return
        val attempt = attempts.getOrPut(event.attemptId) { Attempt() }
        if (event.index < attempt.next) return
        attempt.next = event.index + 1
        val chunk = event.chunk
        if (chunk is UsageChunk) {
            val actual = chunk.usage.outputTokens
            if (attempt.units >= 400 && actual > 0) {
                val ratio = (actual * 10.0 / attempt.units).coerceIn(0.4, 2.5)
                scale = (scale + ratio) / 2.0
                rate = null
            }
            return
        }
        val units = SessionPulse.units(chunk)
        if (units <= 0) return
        attempt.units += units
        val receipt = now()
        val hostTime = event.time.takeIf { it > 0 } ?: receipt
        local.add(minOf(receipt, hostTime), units)
        val delta = skew
        remote.add(if (delta == null || event.time <= 0) receipt
            else minOf(receipt, hostTime.coerceAtMost(receipt + 3600000L) + delta), units)
        sampled = true
        rate = null
    }

    fun end(id: String) {
        attempts.remove(id)
    }
}
