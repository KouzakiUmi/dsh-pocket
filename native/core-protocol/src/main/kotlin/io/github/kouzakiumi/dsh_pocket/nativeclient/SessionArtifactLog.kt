package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCommands
import org.json.JSONObject

/** Only the typed fields used by the files page cross the transcript boundary. */
sealed interface SessionArtifactInput {
    val turn: Int
    data class Start(override val turn: Int) : SessionArtifactInput
    data class End(override val turn: Int, val seq: Int) : SessionArtifactInput
    class Call(
        override val turn: Int, val seq: Int, val id: String, val name: String, val arguments: String,
    ) : SessionArtifactInput
    class Result(
        override val turn: Int, val id: String, val callSeq: Int?, val operation: String?,
        val path: String?, val text: String,
    ) : SessionArtifactInput
    class Reply(override val turn: Int, val text: String) : SessionArtifactInput
    data class File(val path: String, val description: String?)
    class Presented(override val turn: Int, val files: List<File>) : SessionArtifactInput
}

internal fun UnknownEvent.declaredFiles(): SessionArtifactInput.Presented? {
    if (type != "deliverables/presented") return null
    val turn = jInt(data, "turn")?.takeIf { it > 0 } ?: return null
    if (jStr(data, "callId").isNullOrBlank()) return null
    val files = jArr(data, "files") ?: return null
    val rows = buildList {
        for (i in 0 until minOf(64, files.length())) {
            val file = files.optJSONObject(i) ?: continue
            val description = jStr(file, "description")
            if (!file.isNull("description") && description == null) continue
            val path = jStr(file, "path") ?: continue
            if (path.length <= 4096 && path.isNotBlank()) add(SessionArtifactInput.File(path, description))
        }
    }
    return SessionArtifactInput.Presented(turn, rows)
}

internal fun SessionLogEvent.inSessionDetails(): Boolean = when (this) {
    is TurnStartedEvent, is TurnEndedEvent, is StepStartedEvent, is StepEndedEvent,
    is UserMessageEvent, is AssistantMessageEvent, is AssistantAttemptEvent, is LlmRetryEvent,
    is ToolCallEvent, is ApprovalAskedEvent, is ApprovalDecidedEvent -> true
    is ToolResultEvent -> !isSurfaceReplacement
    else -> type == "deliverables/presented"
}

/** Timing data only. Never expose mutable wire objects, hidden prompts or credential-bearing arguments. */
class SessionTraceEvent(
    val kind: Kind, val seq: Int, val time: Long, val turn: Int = 0, val step: Int = 0,
    val reason: String? = null, val model: String? = null, val usage: TokenUsage? = null,
    val firstToken: Long? = null, val callId: String? = null, val callSeq: Int? = null,
    val name: String? = null, val approvalId: String? = null, val outcome: ApprovalOutcome? = null,
    val failed: Boolean = false, val hasText: Boolean = false, val toolCalls: Int = 0,
    val retryFailure: String? = null,
) {
    enum class Kind { Start, End, Step, Boundary, Attempt, Retry, Reply, Call, Result, Ask, Answer }
}

/** Read the compact stream's first timestamp without allocating text for each chunk. */
private fun SessionLogEvent.firstTokenTime(): Long? {
    val records = jArr(data, "stream") ?: return null
    var earliest: Long? = null
    for (index in 0 until records.length()) {
        val record = records.optJSONObject(index) ?: continue
        val value = when (jStr(record, "type")) {
            "text-chunks", "reasoning-chunks", "tool-call-chunks" -> jLong(record, "time0")
            "chunk" -> when (jStr(jObj(record, "chunk"), "type")) {
                "text-delta", "reasoning-delta", "tool-call-delta" -> jLong(record, "time")
                else -> null
            }
            else -> null
        } ?: continue
        if (earliest == null || value < earliest) earliest = value
    }
    return earliest
}

fun SessionLogEvent.traceInput(): SessionTraceEvent? = when (this) {
    is TurnStartedEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Start, seq, time, turn)
    is TurnEndedEvent -> SessionTraceEvent(SessionTraceEvent.Kind.End, seq, time, turn, reason = reason.kind)
    is StepStartedEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Step, seq, time, turn, step)
    is UserMessageEvent, is StepEndedEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Boundary, seq, time)
    is AssistantAttemptEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Attempt, seq, time, turn, step,
        firstToken = firstTokenTime())
    is LlmRetryEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Retry, seq, time, turn, step,
        retryFailure = failure?.message?.takeIf { it.isNotBlank() })
    is AssistantMessageEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Reply, seq, time, turn, step,
        model = message.source.model, usage = usage, firstToken = firstTokenTime(), failed = interrupted,
        hasText = message.parts.any { it is TextPart && it.text.isNotBlank() }, toolCalls = message.toolCalls.size)
    is ToolCallEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Call, seq, time, turn, step,
        callId = callId, name = name)
    is ToolResultEvent -> if (isSurfaceReplacement) null else SessionTraceEvent(
        SessionTraceEvent.Kind.Result, seq, time, turn, step, callId = callId, callSeq = callSeq, failed = isError)
    is ApprovalAskedEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Ask, seq, time, name = toolName,
        callId = callId, approvalId = approvalId)
    is ApprovalDecidedEvent -> SessionTraceEvent(SessionTraceEvent.Kind.Answer, seq, time,
        approvalId = approvalId, outcome = outcome)
    else -> null
}

/** Durable sequence numbers only. The reader still checks the actual cut again on dispatch. */
class SessionReplyPoints internal constructor(
    val finished: Set<Int>,
    val branchable: Set<Int>,
    val regenerable: Set<Int>,
)

/**
 * Persistent tail of the already loaded event stream. Publishing a frame only copies one
 * reference. History replacement builds a new tail and never mutates a paused reader's view.
 * Resolve tool output and assistant text on demand, outside the transport queue.
 */
class SessionArtifactLog internal constructor(
    private val previous: SessionArtifactLog?,
    private val event: SessionLogEvent,
) {
    // The file view never needs to walk token streams. Cache each timestamp as details first need it.
    private val marker by lazy(LazyThreadSafetyMode.PUBLICATION) { event.traceInput() }

    /** A new start proves receipt of earlier turns, but not completion of the current one. */
    val receivedThrough: Int = maxOf(previous?.receivedThrough ?: 0, when (event) {
        is TurnEndedEvent -> event.turn
        is TurnStartedEvent -> event.turn - 1
        else -> 0
    })

    /** A reply may have a version selector even when the turn later failed. Omit unclosed turns.
     * Avoid constructing timing data or expanding streams to decide which actions to offer. */
    fun replyPoints(): SessionReplyPoints {
        val finished = hashSetOf<Int>()
        val branchable = hashSetOf<Int>()
        val regenerable = hashSetOf<Int>()
        val closing = mutableListOf<SessionLogEvent>()
        val replies = mutableListOf<Int>()
        var end: TurnEndedEvent? = null
        var node: SessionArtifactLog? = this
        while (node != null) {
            val event = node.event
            when (event) {
                is TurnEndedEvent -> {
                    end = event
                    replies.clear()
                    closing.clear()
                    closing += event
                }
                is TurnStartedEvent -> {
                    if (event.turn == end?.turn) finished.addAll(replies)
                    closing.clear()
                    end = null
                }
                is AssistantMessageEvent -> {
                    if (event.turn == end?.turn) replies += event.seq
                    if (closing.isNotEmpty()) {
                        closing += event
                        if (SessionCommands.hasReplyText(event)) {
                            SessionCommands.replyCut(closing.asReversed(), event.seq)?.let { cut ->
                                branchable += event.seq
                                if (cut.regenerable) regenerable += event.seq
                            }
                            closing.clear()
                        }
                    }
                }
                else -> if (closing.isNotEmpty()) closing += event
            }
            node = node.previous
        }
        return SessionReplyPoints(finished, branchable, regenerable)
    }

    fun trajectory(): List<SessionTraceEvent> {
        val collected = ArrayList<SessionTraceEvent>()
        var node: SessionArtifactLog? = this
        while (node != null) {
            node.marker?.let(collected::add)
            node = node.previous
        }
        collected.reverse()
        return collected
    }

    fun inputs(): List<SessionArtifactInput> {
        val collected = ArrayList<SessionArtifactInput>()
        var node: SessionArtifactLog? = this
        while (node != null) {
            val item = when (val e = node.event) {
                is TurnStartedEvent -> SessionArtifactInput.Start(e.turn)
                is TurnEndedEvent -> SessionArtifactInput.End(e.turn, e.seq)
                is AssistantMessageEvent -> SessionArtifactInput.Reply(e.turn, e.message.text)
                is ToolCallEvent -> SessionArtifactInput.Call(e.turn, e.seq, e.callId, e.name, e.arguments)
                is ToolResultEvent -> if (e.isError || e.isSurfaceReplacement) null else {
                    val meta = e.meta as? JSONObject
                    SessionArtifactInput.Result(e.turn, e.callId, e.callSeq, meta?.opt("operation") as? String,
                        meta?.opt("path") as? String, e.message.text)
                }
                is UnknownEvent -> e.declaredFiles()
                else -> null
            }
            if (item != null) collected.add(item)
            node = node.previous
        }
        collected.reverse()
        return collected
    }
}
