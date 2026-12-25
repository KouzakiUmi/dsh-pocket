package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject

// DSH session/follow and host event hierarchy. Mirrors the follow path of
// packages/dsh_client/lib/src/models.dart without depending on Flutter.
// Unknown frames/events are retained, never thrown.

sealed interface DshEvent

class UnknownFrameEvent(val raw: Any?) : DshEvent

// -----------------------------------------------------------------------------
// Session follow snapshot / live assistant stream
// -----------------------------------------------------------------------------

class SessionSnapshotEvent(
    val sessionId: String,
    val header: SessionHeader,
    val cursor: Int,
    val events: List<SessionLogEvent>,
    val hasMore: Boolean,
    val projections: SessionProjections,
    val assistantRevision: Int?,
    val activeAttempt: ActiveAttempt? = null,
    val isResync: Boolean = false,
) : DshEvent {
    fun withEvents(events: List<SessionLogEvent>): SessionSnapshotEvent = SessionSnapshotEvent(
        sessionId = sessionId,
        header = header,
        cursor = cursor,
        events = events,
        hasMore = hasMore,
        projections = projections,
        assistantRevision = assistantRevision,
        activeAttempt = activeAttempt,
        isResync = isResync,
    )

    companion object {
        fun fromJson(sessionId: String, frame: JSONObject, isResync: Boolean = false): SessionSnapshotEvent {
            val stream = jObj(frame, "assistantStream")
            val attempt = jObj(stream, "activeAttempt")
            val events = arrayItems(jArr(frame, "records")).map { record ->
                SessionLogEvent.fromJson(jsonObject(record)?.opt("event"))
            }
            return SessionSnapshotEvent(
                sessionId = sessionId,
                header = SessionHeader.fromJson(frame.opt("header")),
                cursor = jInt(frame, "cursor") ?: -1,
                events = events,
                hasMore = jBool(frame, "hasMore") == true,
                projections = SessionProjections.fromJson(frame.opt("projections")),
                assistantRevision = jInt(stream, "revision"),
                activeAttempt = attempt?.let { ActiveAttempt.fromJson(it) },
                isResync = isResync,
            )
        }
    }
}

sealed interface AssistantStreamEvent : DshEvent {
    val attemptId: String
    val revision: Int
}

class AssistantStreamStarted(
    override val attemptId: String,
    override val revision: Int,
    val turn: Int,
    val step: Int,
    val startedAfterSeq: Int,
) : AssistantStreamEvent

class AssistantChunkEvent(
    override val attemptId: String,
    override val revision: Int,
    val index: Int,
    val time: Long,
    val chunk: StreamChunk,
) : AssistantStreamEvent

class AssistantStreamEnded(
    override val attemptId: String,
    override val revision: Int,
    val index: Int,
    val committed: Boolean,
    val committedEventType: String?,
    val committedSeq: Int?,
) : AssistantStreamEvent

fun parseAssistantStreamFrame(json: Any?): DshEvent {
    val frame = jsonObject(json) ?: return UnknownFrameEvent(json)
    val attemptId = jStr(frame, "attemptId") ?: ""
    val revision = jInt(frame, "revision") ?: -1
    return when (jStr(frame, "type")) {
        "start" -> AssistantStreamStarted(
            attemptId = attemptId,
            revision = revision,
            turn = jInt(frame, "turn") ?: 0,
            step = jInt(frame, "step") ?: 0,
            startedAfterSeq = jInt(frame, "startedAfterSeq") ?: -1,
        )
        "chunk" -> AssistantChunkEvent(
            attemptId = attemptId,
            revision = revision,
            index = jInt(frame, "index") ?: 0,
            time = jLong(frame, "time") ?: System.currentTimeMillis(),
            chunk = StreamChunk.fromJson(frame.opt("chunk")),
        )
        "end" -> {
            val outcome = jObj(frame, "outcome") ?: JSONObject()
            AssistantStreamEnded(
                attemptId = attemptId,
                revision = revision,
                index = jInt(frame, "index") ?: 0,
                committed = jStr(outcome, "kind") == "committed",
                committedEventType = jStr(outcome, "eventType"),
                committedSeq = jInt(outcome, "seq"),
            )
        }
        else -> UnknownFrameEvent(frame)
    }
}

// -----------------------------------------------------------------------------
// Durable session log events
// -----------------------------------------------------------------------------

sealed class SessionLogEvent(
    val seq: Int,
    val time: Long,
    val type: String,
    val data: JSONObject,
    val rawData: Any? = null,
) : DshEvent {
    /** Original validated wire object, retained for lossless sync forwarding. */
    internal var wire: JSONObject? = null
        private set

    companion object {
        /// Parses one SessionWireEvent; never throws.
        fun fromJson(json: Any?): SessionLogEvent {
            val map = jsonObject(json) ?: JSONObject()
            val seq = jInt(map, "seq") ?: -1
            val time = jLong(map, "time") ?: 0L
            val type = jStr(map, "type") ?: ""
            val rawData = map.opt("data")
            val data = jsonObject(rawData) ?: JSONObject()
            fun turn(): Int = jInt(data, "turn") ?: 0
            fun step(): Int = jInt(data, "step") ?: 0
            val event = when (type) {
                "turn/start" -> TurnStartedEvent(seq, time, data, turn())
                "turn/end" -> TurnEndedEvent(seq, time, data, turn(), TurnEndReason.fromJson(data.opt("reason")))
                "step/start" -> StepStartedEvent(seq, time, data, turn(), step())
                "step/end" -> StepEndedEvent(seq, time, data, turn(), step())
                "user/message" -> UserMessageEvent(seq, time, data, Message.fromJson(data))
                "assistant/message" -> AssistantMessageEvent(
                    seq = seq,
                    time = time,
                    data = data,
                    turn = turn(),
                    step = step(),
                    message = Message.fromJson(data.opt("message")),
                    usage = TokenUsage.fromJson(data.opt("usage")),
                    interrupted = jBool(data, "interrupted") == true,
                )
                "assistant/attempt" -> AssistantAttemptEvent(seq, time, data, turn(), step())
                "tool/call" -> ToolCallEvent(
                    seq = seq,
                    time = time,
                    data = data,
                    turn = turn(),
                    step = step(),
                    callId = jStr(data, "callId") ?: "",
                    name = jStr(data, "name") ?: "",
                    arguments = jStr(data, "arguments") ?: "",
                )
                "tool/result" -> {
                    val failure = jObj(data, "error")?.let { error ->
                        ToolFailure(
                            name = jStr(error, "name") ?: "Error",
                            code = jStr(error, "code") ?: "UNKNOWN",
                            reason = jStr(error, "reason"),
                        )
                    }
                    val sourceSeqs = jArr(map, "sourceEventSeqs")
                    val callSeq = if (sourceSeqs != null && sourceSeqs.length() == 1) {
                        asInt(sourceSeqs.opt(0))?.takeIf { it >= 0 }
                    } else null
                    ToolResultEvent(
                        seq = seq,
                        time = time,
                        data = data,
                        turn = turn(),
                        step = step(),
                        message = Message.fromJson(data.opt("message")),
                        callSeq = callSeq,
                        failure = failure,
                        isSurfaceReplacement = jStr(jObj(map, "surfaceOp"), "op") == "replace",
                    )
                }
                "session/title" -> TitleChangedEvent(
                    seq = seq,
                    time = time,
                    data = data,
                    title = jStr(data, "title") ?: "",
                    sourceKind = jStr(jObj(data, "source"), "kind") ?: "unknown",
                )
                "model/selection" -> ModelSelectedEvent(seq, time, data, ModelSelection.fromJson(data))
                "approval/asked" -> ApprovalAskedEvent(
                    seq = seq,
                    time = time,
                    data = data,
                    approvalId = jStr(data, "id") ?: "",
                    toolName = jStr(data, "toolName") ?: "",
                    callId = jStr(data, "callId"),
                    reason = jStr(data, "reason"),
                )
                "approval/decided" -> ApprovalDecidedEvent(
                    seq = seq,
                    time = time,
                    data = data,
                    approvalId = jStr(data, "id") ?: "",
                    outcome = ApprovalOutcome.parse(data.opt("outcome")),
                )
                "approval/policy" -> ApprovalPolicyChangedEvent(seq, time, data, jStr(data, "policy") ?: "")
                "permission/preset" -> PermissionPresetChangedEvent(seq, time, data, jStr(data, "preset") ?: "")
                "sandbox/mode" -> SandboxModeChangedEvent(seq, time, data, jStr(data, "mode") ?: "")
                "agent/inbox/spliced" -> InboxSplicedEvent(
                    seq = seq,
                    time = time,
                    data = data,
                    target = jStr(data, "target") ?: "",
                    start = jInt(data, "start") ?: 0,
                    removedCount = jInt(data, "removedCount") ?: 0,
                    inserted = objectList(jArr(data, "inserted")).map { Message.fromJson(it) },
                    canceled = jStr(data, "outcome") == "canceled",
                )
                "llm/retry" -> LlmRetryEvent(
                    seq = seq,
                    time = time,
                    data = data,
                    turn = turn(),
                    step = step(),
                    retry = jInt(data, "retry") ?: 0,
                    maxRetries = jInt(data, "maxRetries"),
                    delayMs = jInt(data, "delayMs") ?: 0,
                    failure = LlmFailure.fromJson(data.opt("failure")),
                )
                else -> UnknownEvent(seq, time, type, data, rawData)
            }
            event.wire = map
            return event
        }
    }
}

class TurnStartedEvent(seq: Int, time: Long, data: JSONObject, val turn: Int) :
    SessionLogEvent(seq, time, "turn/start", data)

class TurnEndedEvent(seq: Int, time: Long, data: JSONObject, val turn: Int, val reason: TurnEndReason) :
    SessionLogEvent(seq, time, "turn/end", data)

class StepStartedEvent(seq: Int, time: Long, data: JSONObject, val turn: Int, val step: Int) :
    SessionLogEvent(seq, time, "step/start", data)

class StepEndedEvent(seq: Int, time: Long, data: JSONObject, val turn: Int, val step: Int) :
    SessionLogEvent(seq, time, "step/end", data)

class UserMessageEvent(seq: Int, time: Long, data: JSONObject, val message: Message) :
    SessionLogEvent(seq, time, "user/message", data) {
    val isHumanPrompt: Boolean get() = message.source.isHuman
    val requestId: String? get() = message.source.requestId
}

class AssistantMessageEvent(
    seq: Int,
    time: Long,
    data: JSONObject,
    val turn: Int,
    val step: Int,
    val message: Message,
    val usage: TokenUsage?,
    val interrupted: Boolean,
) : SessionLogEvent(seq, time, "assistant/message", data) {
    val chunks: List<TimedChunk> get() = expandCompactStream(data.opt("stream"))
}

class AssistantAttemptEvent(seq: Int, time: Long, data: JSONObject, val turn: Int, val step: Int) :
    SessionLogEvent(seq, time, "assistant/attempt", data) {
    val chunks: List<TimedChunk> get() = expandCompactStream(data.opt("stream"))
    val failure: LlmFailure?
        get() = chunks.asReversed().firstNotNullOfOrNull { timed ->
            (timed.chunk as? FinishChunk)?.failure
        }
}

class ToolCallEvent(
    seq: Int,
    time: Long,
    data: JSONObject,
    val turn: Int,
    val step: Int,
    val callId: String,
    val name: String,
    val arguments: String,
) : SessionLogEvent(seq, time, "tool/call", data) {
    val phoneRunId: String?
        get() {
            if (name != "mcp__phone__task") return null
            val id = jStr(data, "phoneRunId")
            return if (id != null && id.trim().isNotEmpty()) id else null
        }

    val decodedArguments: JSONObject? get() = decodeJsonObject(arguments)
}

class ToolResultEvent(
    seq: Int,
    time: Long,
    data: JSONObject,
    val turn: Int,
    val step: Int,
    val message: Message,
    val callSeq: Int?,
    val failure: ToolFailure?,
    val isSurfaceReplacement: Boolean,
) : SessionLogEvent(seq, time, "tool/result", data) {
    val callId: String get() = message.toolCallId ?: ""
    val isError: Boolean get() = message.isError
    val meta: Any? get() = data.opt("meta")
}

class TitleChangedEvent(seq: Int, time: Long, data: JSONObject, val title: String, val sourceKind: String) :
    SessionLogEvent(seq, time, "session/title", data)

class ModelSelectedEvent(seq: Int, time: Long, data: JSONObject, val selection: ModelSelection?) :
    SessionLogEvent(seq, time, "model/selection", data)

class ApprovalAskedEvent(
    seq: Int,
    time: Long,
    data: JSONObject,
    val approvalId: String,
    val toolName: String,
    val callId: String?,
    val reason: String?,
) : SessionLogEvent(seq, time, "approval/asked", data)

class ApprovalDecidedEvent(seq: Int, time: Long, data: JSONObject, val approvalId: String, val outcome: ApprovalOutcome) :
    SessionLogEvent(seq, time, "approval/decided", data)

class ApprovalPolicyChangedEvent(seq: Int, time: Long, data: JSONObject, val policy: String) :
    SessionLogEvent(seq, time, "approval/policy", data)

class PermissionPresetChangedEvent(seq: Int, time: Long, data: JSONObject, val preset: String) :
    SessionLogEvent(seq, time, "permission/preset", data)

class SandboxModeChangedEvent(seq: Int, time: Long, data: JSONObject, val mode: String) :
    SessionLogEvent(seq, time, "sandbox/mode", data)

class InboxSplicedEvent(
    seq: Int,
    time: Long,
    data: JSONObject,
    val target: String,
    val start: Int,
    val removedCount: Int,
    val inserted: List<Message>,
    val canceled: Boolean,
) : SessionLogEvent(seq, time, "agent/inbox/spliced", data)

class LlmRetryEvent(
    seq: Int,
    time: Long,
    data: JSONObject,
    val turn: Int,
    val step: Int,
    val retry: Int,
    val maxRetries: Int?,
    val delayMs: Int,
    val failure: LlmFailure?,
) : SessionLogEvent(seq, time, "llm/retry", data)

class UnknownEvent(
    seq: Int,
    time: Long,
    type: String,
    data: JSONObject,
    rawData: Any? = null,
) : SessionLogEvent(seq, time, type, data, rawData) {
    val isKnownType: Boolean get() = type in knownSessionEventTypes
}

/// Union of `KNOWN_SESSION_EVENT_TYPES` in dsh-session 0.2.0-rc.2 / 0.2.1-rc.2.
val knownSessionEventTypes: Set<String> = setOf(
    "agent-preset/selected",
    "agent/inbox/spliced",
    "approval/asked",
    "approval/decided",
    "approval/policy",
    "assistant/attempt",
    "assistant/message",
    "command/done",
    "command/run",
    "compaction/end",
    "compaction/prune",
    "compaction/start",
    "compaction/summary",
    "deliverables/presented",
    "developer/message",
    "feedback/message-delete",
    "feedback/message-put",
    "feedback/record",
    "goal/change",
    "hook/invoked",
    "hook/result",
    "image/offload",
    "job/registered",
    "job/settled",
    "llm/retry",
    "llm/retry-started",
    "model/selection",
    "permission/preset",
    "plan/mode",
    "request/context",
    "request/header",
    "sandbox/mode",
    "schedule/change",
    "session-log-deepseek/delivery-accepted",
    "session/end-seed",
    "session/title",
    "session/title-llm-request",
    "step/end",
    "step/start",
    "subagent/catalog",
    "subagent/descriptor",
    "subagent/model-selection-policy",
    "system/message",
    "team/member",
    "team/message/delivered",
    "team/message/queued",
    "team/task",
    "todo/write",
    "tool-workflow/agent-end",
    "tool-workflow/agent-start",
    "tool-workflow/run-end",
    "tool-workflow/run-start",
    "tool/call",
    "tool/ptc-dispatch",
    "tool/ptc-dispatch-start",
    "tool/result",
    "turn/end",
    "turn/start",
    "user/message",
    "web/deepseek-search-llm-request",
    "workspace/changes",
)

// -----------------------------------------------------------------------------
// Host events (`$events` stream) relevant to chat/approvals
// -----------------------------------------------------------------------------

sealed interface HostEvent : DshEvent

data class HostReadyEvent(val clientId: String, val home: String) : HostEvent

data class SessionStatusEvent(val sessionId: String, val running: Boolean) : HostEvent

data class ApprovalRequestedEvent(val request: ApprovalRequest) : HostEvent

data class UserQuestionRequestedEvent(val request: UserQuestionRequest) : HostEvent

data class HostRequestCancelledEvent(val eventId: String) : HostEvent

data class UnknownHostEvent(
    val event: String,
    val raw: Any?,
    val eventId: String? = null,
    val agentId: String? = null,
) : HostEvent

fun parseHostEvent(value: Any?): DshEvent {
    val frame = jsonObject(value) ?: return UnknownHostEvent("", value)
    return when (jStr(frame, "type")) {
        "ready" -> HostReadyEvent(
            clientId = jStr(frame, "clientId") ?: "",
            home = jStr(jObj(frame, "host"), "home") ?: "",
        )
        "emit" -> {
            val event = jStr(frame, "event") ?: ""
            val args = jArr(frame, "args")
            fun arg(i: Int): Any? = args?.takeIf { i < it.length() }?.opt(i)
            when (event) {
                "api-session/status" -> SessionStatusEvent(asString(arg(0)) ?: "", arg(1) == true)
                else -> UnknownHostEvent(event, frame)
            }
        }
        "waterfall" -> {
            val event = jStr(frame, "event") ?: ""
            val eventId = jStr(frame, "eventId") ?: ""
            val agentId = jStr(frame, "agentId") ?: ""
            when (event) {
                "approval/request" -> ApprovalRequestedEvent(
                    ApprovalRequest.fromWaterfall(eventId, agentId, frame.opt("request")),
                )
                "user-questions/request" -> UserQuestionRequestedEvent(
                    UserQuestionRequest.fromWaterfall(eventId, agentId, frame.opt("request")),
                )
                else -> UnknownHostEvent(event, frame, eventId, agentId)
            }
        }
        "cancel" -> HostRequestCancelledEvent(jStr(frame, "eventId") ?: "")
        else -> UnknownHostEvent(jStr(frame, "type") ?: "", frame)
    }
}

// -----------------------------------------------------------------------------
// Follow frame entry point
// -----------------------------------------------------------------------------

fun parseFollowFrame(sessionId: String, frame: JSONObject, isResync: Boolean = false): DshEvent {
    return when (jStr(frame, "type")) {
        "snapshot" -> SessionSnapshotEvent.fromJson(sessionId, frame, isResync)
        "event" -> SessionLogEvent.fromJson(frame.opt("event"))
        "assistant-stream" -> parseAssistantStreamFrame(frame.opt("frame"))
        else -> UnknownFrameEvent(frame)
    }
}

fun parseFollowFrame(sessionId: String, frameJson: String, isResync: Boolean = false): DshEvent {
    val frame = try {
        JSONObject(frameJson)
    } catch (_: Throwable) {
        return UnknownFrameEvent(frameJson)
    }
    return parseFollowFrame(sessionId, frame, isResync)
}
