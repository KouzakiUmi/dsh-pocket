package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent.Kind.*
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.roundToLong

/** Same accounting as TraceUsage. Reasoning is part of output and is never added twice. */
data class SessionTurnUsage(
    val uncachedInput: Long = 0, val cacheRead: Long = 0, val cacheWrite: Long = 0,
    val output: Long = 0, val reasoning: Long = 0, val requests: Int = 0,
) {
    val input get() = uncachedInput + cacheRead + cacheWrite
    val total get() = input + output
    val isEmpty get() = requests == 0
    val cacheHitRate get() = if (input <= 0) null else cacheRead.toDouble() / input
    operator fun plus(other: SessionTurnUsage) = SessionTurnUsage(
        uncachedInput + other.uncachedInput, cacheRead + other.cacheRead, cacheWrite + other.cacheWrite,
        output + other.output, reasoning + other.reasoning, requests + other.requests,
    )
}

internal fun TokenUsage.asSessionUsage() = SessionTurnUsage(
    inputTokens.toLong(), cacheReadTokens?.toLong() ?: 0, cacheWriteTokens?.toLong() ?: 0,
    outputTokens.toLong(), reasoningTokens?.toLong() ?: 0, 1,
)

internal enum class SpanKind { Model, Tool, Approval, Question }

internal data class SessionSpan(
    val kind: SpanKind, val seq: Int, val step: Int, val start: Long, val end: Long?,
    val name: String? = null, val callId: String? = null, val callSeq: Int? = null,
    val outcome: ApprovalOutcome? = null, val failed: Boolean = false, val cutShort: Boolean = false,
    val firstToken: Long? = null, val usage: TokenUsage? = null, val retries: Int = 0,
    val hasText: Boolean = false, val toolCalls: Int = 0,
    val retryFailures: List<String> = emptyList(),
) {
    val waiting get() = kind == SpanKind.Approval || kind == SpanKind.Question
    val decodingMs get() = if (end != null && firstToken != null && end >= firstToken) end - firstToken else null
}

class SessionTurn internal constructor(
    val turn: Int, val startSeq: Int, val endSeq: Int?, val start: Long, val end: Long?, val reason: String?,
    internal val spans: List<SessionSpan>,
) {
    val durationMs get() = end?.minus(start)
    val steps = spans.count { it.kind == SpanKind.Model && it.seq >= 0 }
    val usage = spans.fold(SessionTurnUsage()) { sum, span -> span.usage?.let { sum + it.asSessionUsage() } ?: sum }
    val waitMs = spans.sumOf { if (it.waiting && it.end != null) (it.end - it.start).coerceAtLeast(0) else 0L }
    val speed get() = sessionSpeed(listOf(this))
}

fun sessionSpeed(turns: List<SessionTurn>): Double? {
    var tokens = 0L
    var ms = 0L
    for (turn in turns) for (span in turn.spans) {
        val elapsed = span.decodingMs ?: continue
        val count = span.usage?.outputTokens ?: continue
        if (count > 0) {
            tokens += count
            ms += elapsed
        }
    }
    return if (ms >= 200 && tokens > 0) tokens * 1000.0 / ms else null
}

/** The already-loaded portion only. Never infer a start from the first item of a partial page. */
fun sessionTurns(log: SessionArtifactLog?): List<SessionTurn> = sessionTurnsOf(log?.trajectory().orEmpty())

internal fun sessionTurnsOf(events: List<SessionTraceEvent>): List<SessionTurn> = buildList {
    var open: TurnBuilder? = null
    for (event in events) when (event.kind) {
        Start -> {
            open?.let { add(it.finish(it.lastSeen, null, "interrupted")) }
            open = TurnBuilder(event)
        }
        End -> {
            open?.let { add(it.finish(event.time, event.seq, event.reason)) }
            open = null
        }
        else -> open?.append(event)
    }
    open?.let { add(it.finish(null, null, null)) }
}

private class TurnBuilder(private val start: SessionTraceEvent) {
    var lastSeen = start.time
        private set
    private var boundary = start.time
    private var step = 0
    private val spans = mutableListOf<SessionSpan>()
    private val starts = linkedMapOf<Int, Long>()
    private val attempts = mutableMapOf<Int, Long>()
    private val retries = mutableMapOf<Int, MutableList<String?>>()
    private val calls = linkedMapOf<Int, SessionSpan>()
    private val approvals = linkedMapOf<String, SessionSpan>()

    private fun resolve(id: String?, seq: Int?) = if (seq != null) calls[seq]?.takeIf { it.callId == id }
        else calls.values.singleOrNull { id != null && it.callId == id }

    fun append(event: SessionTraceEvent) {
        lastSeen = maxOf(lastSeen, event.time)
        when (event.kind) {
            Step -> {
                starts[event.step] = event.time
                step = maxOf(step, event.step)
            }
            Boundary -> boundary = maxOf(boundary, event.time)
            Attempt -> event.firstToken?.let { attempts[event.step] = minOf(it, attempts[event.step] ?: it) }
            Retry -> retries.getOrPut(event.step) { mutableListOf() }.add(event.retryFailure)
            Reply -> {
                step = maxOf(step, event.step)
                val failures = retries.remove(event.step).orEmpty()
                spans += SessionSpan(SpanKind.Model, event.seq, event.step, starts.remove(event.step) ?: boundary,
                    event.time, name = event.model, usage = event.usage, failed = event.failed,
                    firstToken = listOfNotNull(attempts.remove(event.step), event.firstToken).minOrNull(),
                    retries = failures.size, retryFailures = failures.filterNotNull(),
                    hasText = event.hasText, toolCalls = event.toolCalls)
                boundary = event.time
            }
            Call -> calls[event.seq] = SessionSpan(
                if (event.name == "ask_user_question") SpanKind.Question else SpanKind.Tool,
                event.seq, event.step, event.time, null, event.name, event.callId, event.seq)
            Ask -> {
                val call = resolve(event.callId, null)
                approvals[event.approvalId ?: return] = SessionSpan(SpanKind.Approval, event.seq, call?.step ?: step,
                    event.time, null, event.name, event.callId, call?.seq)
            }
            Answer -> {
                val asked = approvals.remove(event.approvalId ?: return) ?: return
                spans += asked.copy(end = event.time, outcome = event.outcome)
                val call = calls[asked.callSeq ?: return] ?: return
                calls[call.seq] = call.copy(start = event.time, outcome = event.outcome)
            }
            SessionTraceEvent.Kind.Result -> {
                val call = resolve(event.callId, event.callSeq) ?: return
                calls.remove(call.seq)
                approvals.values.removeAll {
                    if (it.callSeq != call.seq) false else {
                        spans += it.copy(end = event.time, cutShort = true)
                        true
                    }
                }
                spans += call.copy(end = event.time, failed = event.failed)
                boundary = event.time
            }
            Start, End -> Unit
        }
    }

    fun finish(end: Long?, endSeq: Int?, reason: String?): SessionTurn {
        val pending = approvals.values.mapNotNull { it.callSeq }.toSet()
        val open = approvals.values + calls.values.filterNot { it.seq in pending }
        for (span in open) spans += span.copy(end = end, cutShort = end != null)
        if (end == null && open.isEmpty() && starts.isEmpty()) starts[step + 1] = boundary
        for ((number, time) in starts) {
            val failures = retries[number].orEmpty()
            spans += SessionSpan(SpanKind.Model, -1, number, time, end, cutShort = end != null,
                firstToken = attempts[number], retries = failures.size, retryFailures = failures.filterNotNull())
        }
        spans.sortWith(compareBy({ it.start }, { if (it.seq < 0) Int.MAX_VALUE else it.seq }))
        return SessionTurn(start.turn, start.seq, endSeq, start.time, end, reason, spans)
    }
}

fun sessionSpeedLabel(speed: Double?) = speed?.let {
    if (it < 9.95) String.format(Locale.ROOT, "%.1f", it) else it.roundToLong().toString()
}

fun sessionTokenLabel(tokens: Long): String {
    val value = tokens.absoluteValue
    if (value < 1000) return tokens.toString()
    if (value < 1_000_000) {
        val k = if (value < 100_000) String.format(Locale.ROOT, "%.1f", tokens / 1000.0).removeSuffix(".0")
            else String.format(Locale.ROOT, "%.0f", tokens / 1000.0)
        if (k.removePrefix("-") != "1000") return k + "K"
    }
    return String.format(Locale.ROOT, "%.2f", tokens / 1_000_000.0).trimEnd('0').trimEnd('.') + "M"
}

private fun Long.padded() = toString().padStart(2, '0')
internal fun sessionClock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    val start = if (hours > 0) "$hours:" + minutes.padded() else minutes.toString()
    return start + ":" + (seconds % 60).padded()
}

fun sessionSpanLabel(ms: Long, strings: L10n): String = with(strings) {
    val elapsed = (ms / 1000.0).roundToLong()
    when {
        ms < 0 -> activitySpanZero
        ms < 100 -> activitySpanTiny
        ms < 10_000 -> activitySpanSecondsText(String.format(Locale.ROOT, "%.1f", ms / 1000.0).removeSuffix(".0"))
        elapsed < 60 -> activitySpanSeconds(elapsed)
        elapsed < 3600 -> activitySpanMinutesSeconds(elapsed / 60, (elapsed % 60).padded())
        else -> activitySpanHoursMinutes(elapsed / 3600, (elapsed / 60 % 60).padded())
    }
}
