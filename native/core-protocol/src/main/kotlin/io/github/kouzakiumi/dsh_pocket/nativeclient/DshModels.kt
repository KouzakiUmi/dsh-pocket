package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject

// Wire models for DSH session/follow (format version 4). This is the Kotlin
// counterpart of the subset of packages/dsh_client/lib/src/models.dart used by
// the follow protocol and chat transcript projection. Every parser is
// tolerant: unknown fields are ignored and malformed members degrade to
// defaults instead of throwing.

// -----------------------------------------------------------------------------
// Content parts and messages
// -----------------------------------------------------------------------------

sealed interface Part {
    companion object {
        fun fromJson(json: Any?): Part {
            val map = jsonObject(json) ?: return UnknownPart("", JSONObject())
            val type = jStr(map, "type") ?: ""
            return when (type) {
                "text" -> TextPart(jStr(map, "text") ?: "")
                "reasoning" -> ReasoningPart(jStr(map, "text") ?: "")
                "image" -> ImagePart(
                    ImageAttachment.fromJson(map.opt("attachment")),
                    offloaded = jBool(map, "offloaded") == true,
                )
                "file" -> FilePart(FileAttachment.fromJson(map.opt("attachment")))
                "tool-call" -> ToolCallPart(
                    id = jStr(map, "id") ?: "",
                    name = jStr(map, "name") ?: "",
                    arguments = jStr(map, "arguments") ?: "",
                )
                else -> UnknownPart(type, map)
            }
        }

        fun listFromJson(json: Any?): List<Part> =
            arrayItems(jsonArray(json)).map { fromJson(it) }
    }
}

data class TextPart(val text: String) : Part
data class ReasoningPart(val text: String) : Part

data class ImageDimensions(val width: Number, val height: Number) {
    companion object {
        internal fun parse(value: JSONObject?): ImageDimensions? {
            fun number(key: String): Number? = (value?.opt(key) as? Number)
                ?.takeIf { it.toDouble().isFinite() }
            return ImageDimensions(number("width") ?: return null, number("height") ?: return null)
        }
    }
}

data class ImageAttachment(
    val attachmentId: String,
    val mediaType: String,
    val bytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val name: String? = null,
    val raw: JSONObject = JSONObject(),
    val originalDimensions: ImageDimensions? = null,
    val coordinateSpace: ImageDimensions? = null,
) {
    companion object {
        fun fromJson(json: Any?): ImageAttachment {
            val map = jsonObject(json) ?: JSONObject()
            return ImageAttachment(
                attachmentId = jStr(map, "attachmentId") ?: "",
                mediaType = jStr(map, "mediaType") ?: "application/octet-stream",
                bytes = jLong(map, "bytes"),
                width = jInt(map, "width"),
                height = jInt(map, "height"),
                name = jStr(map, "name"),
                raw = map,
                originalDimensions = ImageDimensions.parse(map.optJSONObject("originalDimensions")),
                coordinateSpace = ImageDimensions.parse(map.optJSONObject("coordinateSpace")),
            )
        }
    }
}

data class FileAttachment(
    val attachmentId: String? = null,
    val name: String? = null,
    val bytes: Long? = null,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(json: Any?): FileAttachment {
            val map = jsonObject(json) ?: JSONObject()
            return FileAttachment(
                attachmentId = jStr(map, "attachmentId"),
                name = jStr(map, "name"),
                bytes = jLong(map, "bytes"),
                raw = map,
            )
        }
    }
}

data class ImagePart(val attachment: ImageAttachment, val offloaded: Boolean = false) : Part
data class FilePart(val attachment: FileAttachment) : Part

data class ToolCallPart(
    val id: String,
    val name: String,
    val arguments: String,
) : Part {
    val decodedArguments: JSONObject? get() = decodeJsonObject(arguments)
}

data class UnknownPart(val type: String, val raw: JSONObject) : Part

enum class MessageRole {
    SYSTEM, DEVELOPER, USER, ASSISTANT, TOOL, UNKNOWN;

    companion object {
        fun parse(value: Any?): MessageRole = when (value) {
            "system" -> SYSTEM
            "developer" -> DEVELOPER
            "user" -> USER
            "assistant" -> ASSISTANT
            "tool" -> TOOL
            else -> UNKNOWN
        }
    }
}

class MessageSource(val kind: String, val raw: JSONObject) {
    val isHuman: Boolean get() = kind == "user"
    val requestId: String? get() = jStr(raw, "rpcId")
    val provider: String? get() = jStr(raw, "provider")
    val model: String? get() = jStr(raw, "model")

    companion object {
        fun fromJson(json: Any?): MessageSource {
            val map = jsonObject(json) ?: JSONObject()
            return MessageSource(jStr(map, "kind") ?: "unknown", map)
        }
    }
}

// Match Dart's String.trim() whitespace code units so BOM (U+FEFF), NEL (U+0085),
// and ASCII separators (U+001C..U+001F) classify replies identically and keep
// m<turn>.<step> row keys aligned.
private fun Char.isDartWhitespace(): Boolean = when (this) {
    '\t', '\n', '\u000B', '\u000C', '\r', ' ',
    '\u0085', '\u00A0', '\u1680',
    in '\u2000'..'\u200A',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000',
    '\uFEFF' -> true
    else -> false
}

internal fun String.hasDartNonWhitespace(): Boolean = any { !it.isDartWhitespace() }

class Message(
    val id: String,
    val role: MessageRole,
    val parts: List<Part>,
    val source: MessageSource,
    val toolCallId: String? = null,
    val isError: Boolean = false,
    val raw: JSONObject = JSONObject(),
) {
    val text: String get() = parts.filterIsInstance<TextPart>().joinToString("") { it.text }
    val reasoning: String get() = parts.filterIsInstance<ReasoningPart>().joinToString("") { it.text }
    val toolCalls: List<ToolCallPart> get() = parts.filterIsInstance<ToolCallPart>()

    /// Explicit final-answer text in the known pi-ai v2 replay format.
    val isFinalAnswer: Boolean
        get() {
            if (role != MessageRole.ASSISTANT || source.kind != "model") return false
            val replay = jObj(source.raw, "replayState") ?: return false
            val response = jObj(replay, "response") ?: return false
            val blocks = jArr(replay, "blocks") ?: return false
            if (jStr(response, "kind") != "pi-ai" || jInt(response, "version") != 2 || blocks.length() != parts.size) {
                return false
            }
            for (i in parts.indices) {
                val part = parts[i]
                if (part !is TextPart || !part.text.hasDartNonWhitespace()) continue
                val block = jsonObject(blocks.opt(i)) ?: continue
                if (jStr(block, "type") != "text") continue
                val signature = jStr(block, "textSignature") ?: continue
                val metadata = decodeJsonObject(signature) ?: continue
                if (jInt(metadata, "v") == 1 &&
                    jStr(metadata, "phase") == "final_answer" &&
                    (jStr(metadata, "id")?.isNotEmpty() == true)
                ) {
                    return true
                }
            }
            return false
        }

    companion object {
        fun fromJson(json: Any?): Message {
            val map = jsonObject(json) ?: JSONObject()
            return Message(
                id = jStr(map, "id") ?: "",
                role = MessageRole.parse(map.opt("role")),
                parts = Part.listFromJson(map.opt("content")),
                source = MessageSource.fromJson(map.opt("source")),
                toolCallId = jStr(map, "toolCallId"),
                isError = jBool(map, "isError") == true,
                raw = map,
            )
        }
    }
}

// -----------------------------------------------------------------------------
// Usage, failures, model selection
// -----------------------------------------------------------------------------

data class TokenUsage(
    val inputTokens: Int,
    val outputTokens: Int,
    val totalTokens: Int? = null,
    val cacheReadTokens: Int? = null,
    val cacheWriteTokens: Int? = null,
    val reasoningTokens: Int? = null,
) {
    companion object {
        fun fromJson(json: Any?): TokenUsage? {
            val map = jsonObject(json) ?: return null
            return TokenUsage(
                inputTokens = jInt(map, "inputTokens") ?: 0,
                outputTokens = jInt(map, "outputTokens") ?: 0,
                totalTokens = jInt(map, "totalTokens"),
                cacheReadTokens = jInt(map, "cacheReadTokens"),
                cacheWriteTokens = jInt(map, "cacheWriteTokens"),
                reasoningTokens = jInt(map, "reasoningTokens"),
            )
        }
    }
}

data class LlmFailure(
    val message: String,
    val code: String,
    val status: Int? = null,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(json: Any?): LlmFailure? {
            val map = jsonObject(json) ?: return null
            return LlmFailure(
                message = jStr(map, "message") ?: "",
                code = jStr(map, "code") ?: "UNKNOWN",
                status = jInt(map, "status"),
                raw = map,
            )
        }
    }

    override fun toString(): String = "$code: $message"
}

data class ToolFailure(
    val name: String,
    val code: String,
    val reason: String?,
)

data class ModelSelection(
    val provider: String,
    val model: String,
    val reasoningEffort: String? = null,
) {
    companion object {
        fun fromJson(json: Any?): ModelSelection? {
            val map = jsonObject(json) ?: return null
            val provider = jStr(map, "provider") ?: return null
            val model = jStr(map, "model") ?: return null
            return ModelSelection(provider, model, jStr(map, "reasoningEffort"))
        }
    }
}

// -----------------------------------------------------------------------------
// Streaming chunks
// -----------------------------------------------------------------------------

sealed interface StreamChunk {
    companion object {
        fun fromJson(json: Any?): StreamChunk {
            val map = jsonObject(json) ?: JSONObject()
            val index = jInt(map, "index") ?: 0
            return when (jStr(map, "type")) {
                "block-start" -> BlockStartChunk(index, jStr(map, "blockType") ?: "")
                "text-delta" -> TextDeltaChunk(index, jStr(map, "text") ?: "")
                "reasoning-delta" -> ReasoningDeltaChunk(index, jStr(map, "text") ?: "")
                "tool-call-delta" -> ToolCallDeltaChunk(
                    blockIndex = index,
                    id = jStr(map, "id") ?: "",
                    name = jStr(map, "name"),
                    argumentsDelta = jStr(map, "argumentsDelta") ?: "",
                )
                "block-end" -> BlockEndChunk(index, Part.fromJson(map.opt("block")))
                "usage" -> UsageChunk(
                    TokenUsage.fromJson(map.opt("usage")) ?: TokenUsage(inputTokens = 0, outputTokens = 0),
                )
                "finish" -> {
                    val reason = jObj(map, "reason") ?: JSONObject()
                    FinishChunk(jStr(reason, "kind") ?: "unknown", LlmFailure.fromJson(reason.opt("failure")))
                }
                else -> UnknownChunk(map)
            }
        }
    }
}

data class BlockStartChunk(val blockIndex: Int, val blockType: String) : StreamChunk
data class TextDeltaChunk(val blockIndex: Int, val text: String) : StreamChunk
data class ReasoningDeltaChunk(val blockIndex: Int, val text: String) : StreamChunk
data class ToolCallDeltaChunk(
    val blockIndex: Int,
    val id: String,
    val name: String? = null,
    val argumentsDelta: String,
) : StreamChunk
data class BlockEndChunk(val blockIndex: Int, val block: Part) : StreamChunk
data class UsageChunk(val usage: TokenUsage) : StreamChunk
data class FinishChunk(val reason: String, val failure: LlmFailure? = null) : StreamChunk
data class UnknownChunk(val raw: JSONObject) : StreamChunk

data class TimedChunk(val time: Long, val chunk: StreamChunk)

/// Expands the compact `AssistantStreamRecord[]` stored in
/// `assistant/message.stream`, `assistant/attempt.stream` and a follow
/// snapshot's active attempt into the exact chunk sequence.
fun expandCompactStream(records: Any?): List<TimedChunk> {
    val out = ArrayList<TimedChunk>()
    for (record in arrayItems(jsonArray(records))) {
        val map = jsonObject(record) ?: continue
        val type = jStr(map, "type")
        if (type == "chunk") {
            out.add(TimedChunk(jLong(map, "time") ?: 0L, StreamChunk.fromJson(map.opt("chunk"))))
            continue
        }
        if (type != "text-chunks" && type != "reasoning-chunks" && type != "tool-call-chunks") continue
        val members = stringList(jArr(map, if (type == "tool-call-chunks") "args" else "texts"))
        val dt = arrayItems(jArr(map, "dt")).map { asLong(it) ?: 0L }
        val index = jInt(map, "index") ?: 0
        var time = jLong(map, "time0") ?: 0L
        for (i in members.indices) {
            if (i > 0 && i - 1 < dt.size) time += dt[i - 1]
            val chunk: StreamChunk = when (type) {
                "text-chunks" -> TextDeltaChunk(index, members[i])
                "reasoning-chunks" -> ReasoningDeltaChunk(index, members[i])
                else -> ToolCallDeltaChunk(
                    blockIndex = index,
                    id = jStr(map, "id") ?: "",
                    name = jStr(map, "name"),
                    argumentsDelta = members[i],
                )
            }
            out.add(TimedChunk(time, chunk))
        }
    }
    return out
}

// -----------------------------------------------------------------------------
// Approvals and questions
// -----------------------------------------------------------------------------

enum class ApprovalOutcome {
    ALLOWED_ONCE, REJECTED, CANCELLED, UNAVAILABLE, UNKNOWN;

    companion object {
        fun parse(value: Any?): ApprovalOutcome = when (value) {
            "allowed-once" -> ALLOWED_ONCE
            "rejected" -> REJECTED
            "cancelled" -> CANCELLED
            "unavailable" -> UNAVAILABLE
            else -> UNKNOWN
        }
    }
}

class ApprovalRequest(
    val eventId: String,
    val sessionId: String,
    val toolName: String,
    val callId: String? = null,
    val reason: String? = null,
    val displayReason: Map<String, String> = emptyMap(),
    val raw: JSONObject = JSONObject(),
) {
    fun describe(locale: String = "en"): String =
        displayReason[locale] ?: displayReason["en"] ?: reason ?: "Allow $toolName?"

    companion object {
        fun fromWaterfall(eventId: String, agentId: String, request: Any?): ApprovalRequest {
            val map = jsonObject(request) ?: JSONObject()
            val display = jObj(map, "displayReason") ?: JSONObject()
            val localized = LinkedHashMap<String, String>()
            for (key in display.keys()) {
                val value = display.opt(key)
                if (value is String) localized[key] = value
            }
            return ApprovalRequest(
                eventId = eventId,
                sessionId = agentId,
                toolName = jStr(map, "toolName") ?: "tool",
                callId = jStr(map, "callId"),
                reason = jStr(map, "reason"),
                displayReason = localized,
                raw = map,
            )
        }
    }
}

data class QuestionOption(val label: String, val description: String? = null)

class UserQuestion(
    val id: String,
    val question: String,
    val detail: String? = null,
    val header: String? = null,
    val options: List<QuestionOption> = emptyList(),
    val multiSelect: Boolean = false,
    val intent: JSONObject? = null,
) {
    companion object {
        fun fromJson(json: Any?): UserQuestion {
            val map = jsonObject(json) ?: JSONObject()
            val options = objectList(jArr(map, "options")).map {
                QuestionOption(jStr(it, "label") ?: "", jStr(it, "description"))
            }
            return UserQuestion(
                id = jStr(map, "id") ?: "",
                question = jStr(map, "question") ?: "",
                detail = jStr(map, "detail"),
                header = jStr(map, "header"),
                options = options,
                multiSelect = jBool(map, "multiSelect") == true,
                intent = jObj(map, "intent"),
            )
        }
    }
}

class UserQuestionRequest(
    val eventId: String,
    val sessionId: String,
    val questions: List<UserQuestion>,
    val waitCallId: String? = null,
    val timed: Boolean = false,
    val raw: JSONObject = JSONObject(),
) {
    /** A foreground wait needs both a timed flag and a usable tool-call identifier. */
    val timedWaitCallId: String?
        get() = waitCallId?.takeIf { timed && it.isNotBlank() }

    /** Host-owned blocking deadline id; a tool `wait` never uses watchTimeout or local rejection. */
    val timeoutId: String?
        get() {
            if (timed || !raw.isNull("wait")) return null
            val id = jStr(jObj(raw, "timeout"), "id")
            return id?.takeIf { it.isNotBlank() }
        }

    companion object {
        fun fromWaterfall(eventId: String, agentId: String, request: Any?): UserQuestionRequest {
            val map = jsonObject(request) ?: JSONObject()
            val wait = jObj(map, "wait")
            return UserQuestionRequest(
                eventId = eventId,
                sessionId = agentId,
                questions = objectList(jArr(map, "questions")).map { UserQuestion.fromJson(it) },
                waitCallId = jStr(wait, "callId"),
                timed = jBool(wait, "timed") == true,
                raw = map,
            )
        }
    }
}

// -----------------------------------------------------------------------------
// Session metadata / projections
// -----------------------------------------------------------------------------

class SessionHeader(
    val id: String,
    val version: Int,
    val createdAt: Long,
    val isSeeded: Boolean,
    val cwd: String? = null,
    val parentSession: String? = null,
    val origin: String? = null,
    val agentPreset: String? = null,
) {
    companion object {
        fun fromJson(json: Any?): SessionHeader {
            val map = jsonObject(json) ?: JSONObject()
            return SessionHeader(
                id = jStr(map, "id") ?: "",
                version = jInt(map, "version") ?: 0,
                createdAt = jLong(map, "createdAt") ?: 0L,
                isSeeded = jBool(map, "isSeeded") == true,
                cwd = jStr(map, "cwd"),
                parentSession = jStr(map, "parentSession"),
                origin = jStr(map, "origin"),
                agentPreset = jStr(map, "agentPreset"),
            )
        }
    }
}

class SessionProjections(
    val asOfSeq: Int,
    val values: JSONObject,
    val kind: String? = null,
) {
    fun has(key: String): Boolean = values.has(key)

    val title: String? get() = jStr(values, "title")
    val agentPreset: String? get() = jStr(values, "agentPreset")
    val permissionPreset: String? get() = jStr(jObj(values, "permissions"), "currentValue")
    val conversationContinuation: Int?
        get() = jInt(values, "conversationContinuation")?.takeIf { it >= 0 }

    fun inboxMessages(): Map<String, List<Message>> {
        val inbox = jObj(values, "inbox")
        fun target(name: String): List<Message> =
            objectList(jArr(inbox, name)).map { Message.fromJson(it) }
        return mapOf("next-turn" to target("next-turn"), "next-step" to target("next-step"))
    }

    /// Merge one `session/control` projection frame (later seq wins).
    fun withValue(key: String, value: Any?, seq: Int): SessionProjections {
        if (seq < asOfSeq) return this
        val next = JSONObject()
        for (k in values.keys()) next.put(k, values.opt(k))
        next.put(key, value ?: JSONObject.NULL)
        return SessionProjections(seq, next, kind)
    }

    companion object {
        val empty = SessionProjections(-1, JSONObject())

        fun fromJson(json: Any?): SessionProjections {
            val map = jsonObject(json) ?: JSONObject()
            val values = jObj(map, "values") ?: JSONObject()
            return SessionProjections(jInt(map, "asOfSeq") ?: -1, values, jStr(map, "kind"))
        }
    }
}

class ActiveAttempt(
    val attemptId: String,
    val startedAfterSeq: Int,
    val turn: Int,
    val step: Int,
    val nextIndex: Int,
    val chunks: List<TimedChunk>,
) {
    companion object {
        fun fromJson(json: Any?): ActiveAttempt? {
            val map = jsonObject(json) ?: return null
            return ActiveAttempt(
                attemptId = jStr(map, "attemptId") ?: "",
                startedAfterSeq = jInt(map, "startedAfterSeq") ?: -1,
                turn = jInt(map, "turn") ?: 0,
                step = jInt(map, "step") ?: 0,
                nextIndex = jInt(map, "nextIndex") ?: 0,
                chunks = expandCompactStream(map.opt("stream")),
            )
        }
    }
}

data class HistoryPage(val events: List<SessionLogEvent>, val hasMore: Boolean)

data class QueuedPrompt(val message: Message, val steering: Boolean) {
    val id: String get() = message.id
    val requestId: String? get() = message.source.requestId
    val text: String get() = message.text

    // Queue edits replace the entire content. Preserve attachments and app-only notes.
    val canEditText: Boolean get() = message.parts.isNotEmpty() &&
        message.parts.all { it is TextPart } && "<dsh-note>" !in text
}

data class TurnEndReason(
    val kind: String,
    val cancelCause: String? = null,
    val error: LlmFailure? = null,
    val raw: JSONObject = JSONObject(),
) {
    val isCompleted: Boolean get() = kind == "completed"
    val isAborted: Boolean get() = kind == "aborted"
    val isError: Boolean get() = kind == "error"

    companion object {
        fun fromJson(json: Any?): TurnEndReason {
            val map = jsonObject(json) ?: JSONObject()
            return TurnEndReason(
                kind = jStr(map, "kind") ?: "unknown",
                cancelCause = jStr(jObj(map, "reason"), "kind"),
                error = LlmFailure.fromJson(map.opt("error")),
                raw = map,
            )
        }
    }
}
