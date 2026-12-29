package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantMessageEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.InboxSplicedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.LlmRetryEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionLogEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.StepStartedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.TextPart
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolCallEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolResultEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.TurnEndedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.TurnStartedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.hasDartNonWhitespace
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.math.BigInteger
import java.util.Base64
import java.util.UUID

/** The result can race a durable command/run. Only this ID can link the two. */
data class SessionCommandResult(val commandId: String?, val success: Boolean, val text: String?)

/** `queue` waits for the next turn; `steer` injects into the running turn's next step. */
enum class PromptMode(val wire: String) {
    QUEUE("queue"),
    STEER("steer"),
}

/** Inline image attachment for `session/prompt`. */
data class PromptImage(
    val mediaType: String,
    val base64Data: String,
    val name: String? = null,
) {
    init {
        val normalized = mediaType.trim().lowercase()
        require(normalized in ALLOWED_MEDIA_TYPES) { "Unsupported image mediaType: $mediaType" }
        require(base64Data.isNotBlank()) { "Image base64Data must not be blank" }
        require(name == null || name.isNotBlank()) { "Image name must not be blank" }
    }

    internal fun toJson(): JsonObject = buildJsonObject {
        put("type", "image")
        put("mediaType", mediaType.trim().lowercase())
        put("data", base64Data)
        if (name != null) put("name", name)
    }

    companion object {
        val ALLOWED_MEDIA_TYPES: Set<String> = setOf("image/png", "image/jpeg", "image/webp", "image/gif")

        fun fromBytes(bytes: ByteArray, mediaType: String, name: String? = null): PromptImage {
            require(bytes.isNotEmpty()) { "Image bytes must not be empty" }
            return PromptImage(
                mediaType = mediaType,
                base64Data = Base64.getEncoder().encodeToString(bytes),
                name = name,
            )
        }
    }
}

/** Result of [SessionCommands.forkAt], [SessionCommands.forkBeforePrompt], or [SessionCommands.forkAfterReply]. */
data class ForkOutcome(
    val sessionId: String,
    val title: String? = null,
    val leftQueued: Int = 0,
    val queueStateUnknown: Boolean = false,
)

/**
 * Write commands bound strictly to a single main DSH session (`sessionId`).
 *
 * Matches Dart's `session_api.dart`, `messages_api.dart`, and `chat_state.dart`:
 * - Every RPC targets the bound main session endpoints (`session/prompt`, `session/cancel`,
 *   `session/fork`, `session/updateQueue`, `session/projections`, `session/rename`).
 * - Never routes to subagent endpoints or silently switches sessions. If the Host rejects this
 *   [sessionId] as a subagent child (`session/agent-busy`), the failure propagates unchanged.
 * - Never retries, never silently re-issues a `requestId`, and never changes [PromptMode]
 *   after a failure. Callers own retry policy and pass the same `requestId` for idempotency.
 */
class SessionCommands internal constructor(
    private val sessionId: String,
    private val rpc: SessionRpc,
) {
    init {
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
    }

    /** The compatibility retry is limited to old hosts rejecting a full attachment reference. */
    suspend fun image(reference: ImageAttachment): ByteArray {
        val limit = 20 * 1024 * 1024
        require(reference.attachmentId.isNotBlank() && (reference.bytes ?: 0L) in 0L..limit.toLong())
        suspend fun read(full: Boolean) = rpc.call("session/attachment", buildJsonObject {
            putJsonObject("request") {
                put("sessionId", sessionId)
                if (full) putJsonObject("attachment") {
                    put("attachmentId", reference.attachmentId)
                    put("mediaType", reference.mediaType)
                    reference.bytes?.let { put("bytes", it) }
                    reference.width?.let { put("width", it) }
                    reference.height?.let { put("height", it) }
                    reference.originalDimensions?.let { size ->
                        putJsonObject("originalDimensions") { put("width", size.width); put("height", size.height) }
                    }
                    reference.coordinateSpace?.let { size ->
                        putJsonObject("coordinateSpace") { put("width", size.width); put("height", size.height) }
                    }
                    reference.name?.let { put("name", it) }
                } else put("attachmentId", reference.attachmentId)
            }
        }) as? JsonObject
        val result = try {
            read(true)
        } catch (e: DshRemoteException) {
            if (e.code != "gateway/arguments-invalid" && e.code != "gateway/input-invalid") throw e
            read(false)
        } ?: throw DshProtocolException("Missing session attachment")
        val returnedId = (result["attachment"] as? JsonObject)?.stringValue("attachmentId")
        val data = result.stringValue("data")
        if (returnedId != null && returnedId != reference.attachmentId ||
            data.isNullOrEmpty() || data.length > (limit + 2) / 3 * 4
        ) throw DshProtocolException("Invalid session attachment")
        val bytes = try {
            Base64.getDecoder().decode(data)
        } catch (_: IllegalArgumentException) {
            throw DshProtocolException("Invalid attachment data")
        }
        if (bytes.size !in 1..limit) throw DshProtocolException("Invalid attachment size")
        return bytes
    }

    /** Stage once for a later prompt. Never retry an uncertain upload on a second endpoint. */
    suspend fun stageFile(name: String, bytes: ByteArray): String {
        require(name.isNotBlank() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }) { "Expected a plain file name" }
        require(bytes.isNotEmpty()) { "Empty attachment" }
        val value = rpc.stageBinary(name, bytes) ?: run {
            require(bytes.size <= 30 * 1024 * 1024) { "Attachment too large for inline upload" }
            rpc.call("fileUploads/upload", buildJsonObject {
                put("agentId", sessionId)
                putJsonObject("request") {
                    put("name", name)
                    put("data", Base64.getEncoder().encodeToString(bytes))
                }
            }) as? JsonObject
        }
        return value?.stringValue("receiptId")?.takeIf { it.isNotBlank() }
            ?: throw DshProtocolException("Missing file receipt")
    }

    suspend fun commandNames(): List<String> {
        val value = rpc.call("commands/list", buildJsonObject { put("agentId", sessionId) })
        return (value as? JsonArray ?: throw DshProtocolException("Invalid command catalog"))
            .mapNotNull { (it as? JsonObject)?.stringValue("name") }
            .filter { name -> name.isNotEmpty() && name != "export" &&
                name.none { it.isWhitespace() || it.isISOControl() || it == '/' } }
            .distinct()
    }

    suspend fun executeCommandResult(line: String): SessionCommandResult {
        require(line.startsWith("/") && line.length > 1)
        val response = rpc.call("commands/execute", buildJsonObject {
            put("agentId", sessionId)
            put("line", line)
            putJsonArray("submittedAttachments") {}
        }) as? JsonObject ?: throw DshProtocolException("Missing command response")
        val result = response["result"] as? JsonObject ?: throw DshProtocolException("Missing command result")
        val kind = result.stringValue("kind") ?: throw DshProtocolException("Invalid command result")
        return SessionCommandResult(response.stringValue("commandId")?.takeIf { it.isNotBlank() },
            kind == "success", result.stringValue("text"))
    }

    /** Keep settings mutations fail-closed when the command was rejected. */
    suspend fun executeCommand(line: String): String? {
        val result = executeCommandResult(line)
        if (!result.success) throw DshProtocolException("Command was not confirmed")
        return result.text
    }

    /**
     * Sends `session/prompt` once and returns the `requestId` sent to the Host.
     * Content must include non-whitespace [text], at least one image, or at least one file receipt.
     */
    suspend fun prompt(
        text: String,
        images: List<PromptImage> = emptyList(),
        fileReceiptIds: List<String> = emptyList(),
        requestId: String? = null,
        mode: PromptMode = PromptMode.QUEUE,
        timeZone: String? = null,
    ): String {
        require(text.hasDartNonWhitespace() || images.isNotEmpty() || fileReceiptIds.isNotEmpty()) {
            "Prompt must contain non-whitespace text or an attachment"
        }
        require(requestId == null || requestId.isNotBlank()) { "requestId must not be blank" }
        require(timeZone == null || timeZone.isNotBlank()) { "timeZone must not be blank" }
        for (receiptId in fileReceiptIds) {
            require(receiptId.isNotBlank()) { "fileReceiptId must not be blank" }
        }

        val id = requestId ?: UUID.randomUUID().toString()
        val content = buildJsonArray {
            if (text.isNotEmpty()) {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    },
                )
            }
            for (image in images) {
                add(image.toJson())
            }
            for (receiptId in fileReceiptIds) {
                add(
                    buildJsonObject {
                        put("type", "file")
                        put("receiptId", receiptId)
                    },
                )
            }
        }
        val args = buildJsonObject {
            putJsonObject("request") {
                put("requestId", id)
                put("sessionId", sessionId)
                put("mode", mode.wire)
                put("content", content)
                if (timeZone != null) put("clientTimeZone", timeZone)
            }
        }
        rpc.call(ENDPOINT_PROMPT, args)
        return id
    }

    /** Only after the Host names the failed ending as its conversationContinuation. */
    suspend fun continueConversation(requestId: String = UUID.randomUUID().toString()) {
        require(requestId.isNotBlank()) { "requestId must not be blank" }
        rpc.call(ENDPOINT_PROMPT, buildJsonObject {
            putJsonObject("request") {
                put("requestId", requestId)
                put("sessionId", sessionId)
                put("mode", PromptMode.QUEUE.wire)
                put("content", buildJsonArray {})
            }
        })
    }

    /** Wake the Host-owned inbox once. It retains ordering, attachments and original request IDs. */
    suspend fun resumeQueue() {
        rpc.call("session/resumeQueue", buildJsonObject {
            putJsonObject("request") { put("sessionId", sessionId) }
        })
    }

    /** Interrupts the running turn via `session/cancel`. Never retries. */
    suspend fun cancel() {
        val args = buildJsonObject {
            putJsonObject("request") {
                put("sessionId", sessionId)
            }
        }
        rpc.call(ENDPOINT_CANCEL, args)
    }

    /**
     * Forks the bound session via `session/fork`. Omit [atSeq] to fork at the latest completed turn.
     * Validates that the Host returned a non-blank child session ID distinct from [sessionId].
     */
    suspend fun fork(atSeq: Int? = null): String {
        require(atSeq == null || atSeq >= 0) { "atSeq must be non-negative" }
        val args = buildJsonObject {
            putJsonObject("request") {
                put("sessionId", sessionId)
                if (atSeq != null) put("atSeq", atSeq)
            }
        }
        val result = rpc.call(ENDPOINT_FORK, args)
        val childId = (result as? JsonObject)?.stringValue("sessionId")
        if (childId.isNullOrBlank() || childId == sessionId) {
            throw DshProtocolException("$ENDPOINT_FORK returned invalid child sessionId")
        }
        return childId
    }

    /** Edits the text of a still-queued prompt via `session/updateQueue`. */
    suspend fun editQueueItem(itemId: String, text: String) {
        require(itemId.isNotBlank()) { "itemId must not be blank" }
        require(text.hasDartNonWhitespace()) { "edit text must not be blank" }
        val action = buildJsonObject {
            put("kind", "edit")
            putJsonArray("content") {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    },
                )
            }
        }
        updateQueueOn(sessionId, itemId, action)
    }

    /** Removes a still-queued prompt from the inbox via `session/updateQueue`. */
    suspend fun removeQueueItem(itemId: String) {
        require(itemId.isNotBlank()) { "itemId must not be blank" }
        updateQueueOn(sessionId, itemId, buildJsonObject { put("kind", "remove") })
    }

    /** Moves a still-queued prompt into the running turn via `session/updateQueue` (`steer`). */
    suspend fun steerQueueItem(itemId: String) {
        require(itemId.isNotBlank()) { "itemId must not be blank" }
        updateQueueOn(sessionId, itemId, buildJsonObject { put("kind", "steer") })
    }

    /**
     * Forks through event [atSeq] (inclusive), drops inherited queued prompts from the child
     * session's `next-step` and `next-turn` inboxes, and updates the child title.
     *
     * Failures in `session/fork` propagate immediately. Once the child session exists, cleanup
     * failures (other than coroutine cancellation) are reported via [ForkOutcome] instead of thrown.
     */
    suspend fun forkAt(
        atSeq: Int,
        sourceTitle: String? = null,
        bumpTitle: Boolean = true,
    ): ForkOutcome {
        require(atSeq >= 0) { "atSeq must be non-negative" }
        val childId = fork(atSeq)

        val projectionsObj = try {
            val result = rpc.call(
                ENDPOINT_PROJECTIONS,
                buildJsonObject {
                    putJsonObject("request") {
                        put("sessionId", childId)
                    }
                },
            )
            result as? JsonObject
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        val values = projectionsObj?.get("values") as? JsonObject
            ?: return ForkOutcome(sessionId = childId, queueStateUnknown = true)
        val inbox = values["inbox"] as? JsonObject
        if (inbox == null && values["inbox"] != null && values["inbox"] !is JsonNull) {
            return ForkOutcome(sessionId = childId, queueStateUnknown = true)
        }
        var leftQueued = 0
        for (target in INBOX_TARGETS) {
            val items = inbox?.get(target) as? JsonArray ?: continue
            for (item in items) {
                val itemId = (item as? JsonObject)?.stringValue("id")
                if (itemId.isNullOrBlank()) {
                    leftQueued++
                    continue
                }
                try {
                    updateQueueOn(childId, itemId, buildJsonObject { put("kind", "remove") })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DshRemoteException) {
                    if (e.code != ERROR_QUEUE_ITEM_NOT_FOUND) leftQueued++
                } catch (_: Exception) {
                    leftQueued++
                }
            }
        }

        val inheritedTitle = values.stringValue("title")
        val normalizedSource = sourceTitle?.takeIf { it.isNotBlank() }
        var resolvedTitle = if (bumpTitle) null else inheritedTitle
        val desiredTitle = if (bumpTitle) {
            if (inheritedTitle.isNullOrBlank()) null else bumpedForkTitle(normalizedSource ?: inheritedTitle)
        } else {
            normalizedSource
        }
        if (desiredTitle != null && (bumpTitle || desiredTitle != inheritedTitle)) {
            try {
                val renameResult = rpc.call(
                    ENDPOINT_RENAME,
                    buildJsonObject {
                        putJsonObject("request") {
                            put("sessionId", childId)
                            put("title", desiredTitle)
                        }
                    },
                )
                resolvedTitle = (renameResult as? JsonObject)
                    ?.stringValue("title")
                    ?.takeIf { it.isNotBlank() }
                    ?: desiredTitle
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The fork already exists; report only the known title.
            }
        }

        return ForkOutcome(
            sessionId = childId,
            title = resolvedTitle,
            leftQueued = leftQueued,
            queueStateUnknown = false,
        )
    }

    /**
     * Forks right before the `user/message` at [promptSeq] for edit-and-resend (`bumpTitle = false`)
     * and clears inherited queued prompts on the child session.
     *
     * Returns `null` without issuing any RPC when the events immediately preceding [promptSeq]
     * are missing from [events] (caller should load earlier history first).
     */
    suspend fun forkBeforePrompt(
        events: Iterable<SessionLogEvent>,
        promptSeq: Int,
        sourceTitle: String? = null,
    ): ForkOutcome? {
        val cut = forkPointBeforePrompt(events, promptSeq) ?: return null
        return forkAt(cut, sourceTitle = sourceTitle, bumpTitle = false)
    }

    /**
     * Forks at the `turn/end` closing the reply at [replySeq] (`bumpTitle = true`) and clears
     * inherited queued prompts on the child session.
     *
     * Returns `null` without issuing any RPC when [replySeq] is not a branchable closing reply.
     */
    suspend fun forkAfterReply(
        events: Iterable<SessionLogEvent>,
        replySeq: Int,
        sourceTitle: String? = null,
    ): ForkOutcome? {
        val cut = forkPointAfterReply(events, replySeq) ?: return null
        return forkAt(cut, sourceTitle = sourceTitle, bumpTitle = true)
    }

    private suspend fun updateQueueOn(targetSessionId: String, itemId: String, action: JsonObject) {
        val args = buildJsonObject {
            putJsonObject("request") {
                put("sessionId", targetSessionId)
                put("itemId", itemId)
                put("action", action)
            }
        }
        rpc.call(ENDPOINT_UPDATE_QUEUE, args)
    }

    companion object {
        const val ENDPOINT_PROMPT = "session/prompt"
        const val ENDPOINT_CANCEL = "session/cancel"
        const val ENDPOINT_FORK = "session/fork"
        const val ENDPOINT_UPDATE_QUEUE = "session/updateQueue"
        const val ENDPOINT_PROJECTIONS = "session/projections"
        const val ENDPOINT_RENAME = "session/rename"
        const val ERROR_QUEUE_ITEM_NOT_FOUND = "session/queue-item-not-found"

        private val INBOX_TARGETS = listOf("next-step", "next-turn")
        private val ASCII_COUNTER = Regex("^(.*?)\\((\\d+)\\)$")
        private val FULL_WIDTH_COUNTER = Regex("^(.*?)（(\\d+)）$")

        /** `T` -> `T (1)`, `T (1)` -> `T (2)`, `T（9）` -> `T（10）`. */
        fun bumpedForkTitle(title: String): String {
            ASCII_COUNTER.matchEntire(title)?.let { match ->
                val next = BigInteger(match.groupValues[2]).add(BigInteger.ONE)
                return "${match.groupValues[1]}($next)"
            }
            FULL_WIDTH_COUNTER.matchEntire(title)?.let { match ->
                val next = BigInteger(match.groupValues[2]).add(BigInteger.ONE)
                return "${match.groupValues[1]}（$next）"
            }
            return "$title (1)"
        }

        /**
         * RC2's turn footer branches through `turn/end` after the last text reply. This is a
         * client rule. Older hosts still decide whether to accept that exact `session/fork`
         * cut, and a rejection must never be retried with a different boundary.
         */
        fun forkPointAfterReply(events: Iterable<SessionLogEvent>, replySeq: Int): Int? =
            replyCut(events, replySeq)?.seq

        internal class ReplyCut(val seq: Int, val regenerable: Boolean)

        internal fun replyCut(events: Iterable<SessionLogEvent>, replySeq: Int): ReplyCut? {
            val iterator = events.iterator()
            while (iterator.hasNext()) {
                val event = iterator.next()
                if (event.seq < replySeq) continue
                if (event.seq != replySeq || event !is AssistantMessageEvent || !hasReplyText(event)) {
                    return null
                }
                var expected = event.seq
                // Regeneration replays the prompt. Keep its stricter guard even when
                // the completed history (including tool outcomes) can be copied.
                var regenerable = !event.interrupted
                while (iterator.hasNext()) {
                    val next = iterator.next()
                    if (next.seq != ++expected) return null
                    val tailTurn = when (next) {
                        is TurnEndedEvent -> {
                            if (next.turn != event.turn || next.reason.kind == "interrupted") return null
                            return ReplyCut(next.seq, regenerable && !next.reason.isError)
                        }
                        is TurnStartedEvent -> return null
                        is AssistantMessageEvent -> {
                            if (hasReplyText(next)) return null
                            next.turn
                        }
                        is ToolCallEvent -> next.turn
                        is ToolResultEvent -> next.turn
                        is LlmRetryEvent -> next.turn
                        else -> continue
                    }
                    if (tailTurn != event.turn) return null
                    regenerable = false
                }
                return null
            }
            return null
        }

        /**
         * Returns the last event seq before the prompt at [promptSeq] that is not part of its
         * delivery bookkeeping (`agent/inbox/spliced`, `turn/start`, `step/start`, `system/message`).
         * Returns `null` when a contiguous predecessor is missing. [events] must be ordered by seq.
         */
        fun forkPointBeforePrompt(events: Iterable<SessionLogEvent>, promptSeq: Int): Int? {
            val before = events.filter { it.seq < promptSeq }
            var index = before.lastIndex
            return previousCut(promptSeq) { before.getOrNull(index--) }
        }

        internal fun previousCut(promptSeq: Int, eventAt: (Int) -> SessionLogEvent?): Int? {
            if (promptSeq <= 0) return null
            for (expected in promptSeq - 1 downTo 0) {
                val event = eventAt(expected) ?: return null
                if (event.seq != expected) return null
                if (!deliversPrompt(event)) return event.seq
            }
            return null
        }

        internal fun hasReplyText(event: AssistantMessageEvent): Boolean =
            event.message.parts.any { part -> part is TextPart && part.text.hasDartNonWhitespace() }

        private fun deliversPrompt(event: SessionLogEvent): Boolean =
            event is InboxSplicedEvent ||
                event is TurnStartedEvent ||
                event is StepStartedEvent ||
                event.type == "system/message"
    }
}

private fun JsonObject.stringValue(key: String): String? {
    val el: JsonElement = this[key] ?: return null
    if (el is JsonNull) return null
    return (el as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}
