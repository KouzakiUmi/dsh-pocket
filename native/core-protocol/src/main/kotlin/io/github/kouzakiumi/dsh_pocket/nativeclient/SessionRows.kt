package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections

/**
 * Bounded, presentation-neutral copy of [ChatTranscript.items] for one session.
 *
 * Keeps the newest contiguous whole-row suffix (500 rows / 240,000 UTF-16 code
 * units). The budget counts field names and string values. Each display text
 * field is capped at 60,000 code units including a visible truncation marker,
 * so one huge tool result cannot evict the rest of the conversation. Each
 * candidate is measured before serialization, newest first.
 * User attachments share a 60,000-unit, 64-entry limit per row. When either
 * limit is exceeded, omit both lists and set `attachmentsTruncated` so that
 * callers can distinguish incomplete metadata from a text-only message.
 *
 * `durableLength` is the pre-window durable prefix length, `totalLength` is the
 * pre-window row count, and `windowStart` is the absolute index of the first
 * returned row. Thus the returned durable/draft boundary is
 * `max(0, durableLength - windowStart)`. `ready` distinguishes an established
 * empty snapshot from a session whose first snapshot has not arrived.
 *
 * Only display fields and correlation IDs cross this boundary. Exclude raw
 * tool metadata, provider payloads and actionable approval requests.
 */
internal object SessionRows {
    const val MAX_ROWS = 500
    const val MAX_UTF16 = 240_000
    const val MAX_FIELD_UTF16 = 60_000
    const val MAX_ATTACHMENTS_PER_ROW = 64
    const val TRUNCATION_MARKER = "\n…[truncated]"

    // Drafts occupy the newest positions. Never skip a rejected draft to
    // include an older durable row, even when the row count is below the cap.
    private class Window(drafts: List<ChatItem>) {
        private val rows = ArrayList<Map<String, Any?>>()
        private var remaining = MAX_UTF16.toLong()
        val durableLimit: Int

        init {
            for (index in drafts.lastIndex downTo maxOf(0, drafts.size - MAX_ROWS)) {
                if (!addOlder(drafts[index])) break
            }
            durableLimit = if (rows.size == drafts.size) MAX_ROWS - rows.size else 0
        }

        fun addOlder(item: ChatItem): Boolean {
            val size = measure(item)
            if (size > remaining) return false
            remaining -= size
            rows.add(serialize(item))
            return true
        }

        fun finish(): List<Map<String, Any?>> {
            rows.reverse()
            return Collections.unmodifiableList(rows)
        }
    }

    fun snapshot(
        generation: Int,
        session: String,
        transcript: ChatTranscript,
        revision: Int,
        ready: Boolean,
    ): Map<String, Any>? = try {
        val drafts = transcript.draftItems
        val window = Window(drafts)
        val durableLength = transcript.visitDurableTail(window.durableLimit, window::addOlder)
        val totalLength = durableLength + drafts.size
        val bounded = window.finish()
        val first = totalLength - bounded.size
        Collections.unmodifiableMap(
            linkedMapOf(
                "generation" to generation,
                "session" to session,
                "cursor" to transcript.cursor,
                "revision" to revision,
                "ready" to ready,
                "durableLength" to durableLength,
                "totalLength" to totalLength,
                "windowStart" to first,
                "truncated" to (first > 0),
                "items" to bounded,
            ),
        )
    } catch (_: Throwable) {
        // A projection failure must still resolve the asynchronous channel call.
        null
    }

    /** The live draft tail only. Durable history never consumes the draft
     * budget, so historical windowing cannot make a healthy draft look empty.
     * `truncated` means draft rows were omitted; oversized text fields stay on
     * their row and are reported by the existing `*Truncated` flags. */
    fun draft(transcript: ChatTranscript): Map<String, Any>? = try {
        val items = transcript.draftItems
        val bounded = Window(items).finish()
        Collections.unmodifiableMap(
            linkedMapOf(
                "durableCursor" to transcript.cursor,
                "items" to bounded,
                "truncated" to (bounded.size < items.size),
            ),
        )
    } catch (_: Throwable) {
        null
    }

    private fun measure(item: ChatItem): Long = when (item) {
        is UserChatItem -> {
            val truncated = item.text.length > MAX_FIELD_UTF16
            names("type", "key", "seq", "time", "text", "sourceKind") +
                (if (truncated) names("textTruncated") else 0L) +
                values("user", item.key, item.sourceKind) + fieldLength(item.text) +
                optional("requestId", item.requestId) +
                (measureAttachments(item) ?: names("attachmentsTruncated"))
        }
        is AssistantChatItem -> {
            val textTruncated = item.text.length > MAX_FIELD_UTF16
            val reasoningTruncated = item.reasoning.length > MAX_FIELD_UTF16
            names(
                "type", "key", "id", "seq", "text", "reasoning",
                "streaming", "interrupted", "isFinalAnswer", "screenLine", "model",
            ) +
                (if (item.time != null) names("time") else 0L) +
                (if (item.turn != null) names("turn") else 0L) +
                (if (item.step != null) names("step") else 0L) +
                (if (item.usage != null) measureUsage(item.usage) else 0L) +
                (if (textTruncated) names("textTruncated") else 0L) +
                (if (reasoningTruncated) names("reasoningTruncated") else 0L) +
                values("assistant", item.key, item.id, item.model) +
                fieldLength(item.text) + fieldLength(item.reasoning)
        }
        is ToolChatItem -> {
            val argumentsTruncated = item.arguments.length > MAX_FIELD_UTF16
            val resultLength = item.resultParts.fold(0L) { sum, part ->
                sum + if (part is TextPart) part.text.length else 0
            }
            val resultTruncated = resultLength > MAX_FIELD_UTF16
            names("type", "key", "callId", "name", "arguments", "status", "resultText", "seq") +
                (if (argumentsTruncated) names("argumentsTruncated") else 0L) +
                (if (resultTruncated) names("resultTruncated") else 0L) +
                values("tool", item.key, item.callId, item.name, item.status.name) +
                fieldLength(item.arguments) + resultFieldLength(item.resultParts, resultLength) +
                (if (item.callSeq != null) names("callSeq") else 0L) +
                optional("phoneRunId", item.phoneRunId) + optional("approvalOutcome", item.approvalOutcome?.name) +
                (item.failure?.let {
                    names("failure", "name", "code") + values(it.name, it.code) +
                        displaySize("reason", it.reason)
                } ?: 0L)
        }
        is NoticeChatItem -> {
            val truncated = item.text.length > MAX_FIELD_UTF16
            names("type", "key", "seq", "kind", "text") +
                (if (truncated) names("textTruncated") else 0L) +
                values("notice", item.key, item.kind) + fieldLength(item.text) +
                optional("senderSessionId", item.senderSessionId) + displaySize("details", item.details) +
                (item.failure?.let {
                    names("failure", "code") + values(it.code) + displaySize("message", it.message) +
                        (if (it.status != null) names("status") else 0L)
                } ?: 0L)
        }
    }

    private fun serialize(item: ChatItem): Map<String, Any?> = when (item) {
        is UserChatItem -> row("type", "key", "seq", "time", "text", "sourceKind") {
            put("type", "user")
            put("key", item.key)
            put("seq", item.seq)
            put("time", item.time)
            put("text", boundedText(item.text))
            put("sourceKind", item.sourceKind)
            item.requestId?.let { put("requestId", it) }
            putAttachments(item)
            if (item.text.length > MAX_FIELD_UTF16) put("textTruncated", true)
        }
        is AssistantChatItem -> row(
            "type", "key", "id", "seq", "text", "reasoning",
            "streaming", "interrupted", "isFinalAnswer", "screenLine", "model",
        ) {
            put("type", "assistant")
            put("key", item.key)
            put("id", item.id)
            put("seq", item.seq)
            if (item.time != null) put("time", item.time)
            if (item.turn != null) put("turn", item.turn)
            if (item.step != null) put("step", item.step)
            put("text", boundedText(item.text))
            put("reasoning", boundedText(item.reasoning))
            put("streaming", item.streaming)
            put("interrupted", item.interrupted)
            put("isFinalAnswer", item.isFinalAnswer)
            put("screenLine", item.screenLine)
            put("model", item.model)
            if (item.usage != null) put("usage", usageMap(item.usage))
            if (item.text.length > MAX_FIELD_UTF16) put("textTruncated", true)
            if (item.reasoning.length > MAX_FIELD_UTF16) put("reasoningTruncated", true)
        }
        is ToolChatItem -> row("type", "key", "callId", "name", "arguments", "status", "resultText", "seq") {
            put("type", "tool")
            put("key", item.key)
            put("callId", item.callId)
            put("name", item.name)
            put("arguments", boundedText(item.arguments))
            put("status", item.status.name)
            item.callSeq?.let { put("callSeq", it) }
            item.phoneRunId?.let { put("phoneRunId", it) }
            item.approvalOutcome?.let { put("approvalOutcome", it.name) }
            item.failure?.let { failure ->
                put("failure", row("name", "code", "reason") {
                    put("name", failure.name)
                    put("code", failure.code)
                    putDisplay("reason", failure.reason)
                })
            }
            put("resultText", boundedResult(item.resultParts))
            put("seq", item.seq)
            if (item.arguments.length > MAX_FIELD_UTF16) put("argumentsTruncated", true)
            if (resultLength(item.resultParts) > MAX_FIELD_UTF16) put("resultTruncated", true)
        }
        is NoticeChatItem -> row("type", "key", "seq", "kind", "text") {
            put("type", "notice")
            put("key", item.key)
            put("seq", item.seq)
            put("kind", item.kind)
            item.senderSessionId?.let { put("senderSessionId", it) }
            putDisplay("details", item.details)
            item.failure?.let { failure ->
                put("failure", row("code", "message", "status") {
                    put("code", failure.code)
                    putDisplay("message", failure.message)
                    failure.status?.let { put("status", it) }
                })
            }
            put("text", boundedText(item.text))
            if (item.text.length > MAX_FIELD_UTF16) put("textTruncated", true)
        }
    }

    // Correlation IDs are never shortened. A partial ID could target a
    // different call, so the whole row must fit in the suffix budget.
    private fun optional(key: String, value: String?): Long =
        if (value == null) 0L else key.length.toLong() + value.length

    private fun displaySize(key: String, value: String?): Long {
        if (value == null) return 0
        return key.length + fieldLength(value) +
            (if (value.length > MAX_FIELD_UTF16) names("${key}Truncated") else 0L)
    }

    private fun MutableMap<String, Any?>.putDisplay(key: String, value: String?) {
        if (value == null) return
        put(key, boundedText(value))
        if (value.length > MAX_FIELD_UTF16) put("${key}Truncated", true)
    }

    // Keep each row's metadata together. Even a file with no known fields
    // creates a map, so the UTF-16 budget alone cannot bound list allocation.
    private fun measureAttachments(item: UserChatItem): Long? {
        if (item.images.isEmpty() && item.files.isEmpty()) return 0L
        if (item.images.size > MAX_ATTACHMENTS_PER_ROW - item.files.size) return null
        var size = 0L
        if (item.images.isNotEmpty()) size += names("images")
        for (image in item.images) {
            size += names("attachmentId", "mediaType") + values(image.attachmentId, image.mediaType) +
                optional("name", image.name) +
                (if (image.bytes != null) names("bytes") else 0L) +
                (if (image.width != null) names("width") else 0L) +
                (if (image.height != null) names("height") else 0L) +
                (if (image.originalDimensions != null) names("originalDimensions", "width", "height") else 0L) +
                (if (image.coordinateSpace != null) names("coordinateSpace", "width", "height") else 0L)
        }
        if (item.files.isNotEmpty()) size += names("files")
        for (file in item.files) {
            size += optional("attachmentId", file.attachmentId) + optional("name", file.name) +
                (if (file.bytes != null) names("bytes") else 0L)
        }
        return size.takeIf { it <= MAX_FIELD_UTF16 }
    }

    private fun MutableMap<String, Any?>.putAttachments(item: UserChatItem) {
        if (measureAttachments(item) == null) {
            put("attachmentsTruncated", true)
            return
        }
        if (item.images.isNotEmpty()) {
            put("images", Collections.unmodifiableList(item.images.map { image ->
                row("attachmentId", "mediaType", "bytes", "width", "height", "name", "originalDimensions", "coordinateSpace") {
                    put("attachmentId", image.attachmentId)
                    put("mediaType", image.mediaType)
                    image.bytes?.let { put("bytes", it) }
                    image.width?.let { put("width", it) }
                    image.height?.let { put("height", it) }
                    image.originalDimensions?.let { size ->
                        put("originalDimensions", row("width", "height") {
                            put("width", size.width); put("height", size.height)
                        })
                    }
                    image.coordinateSpace?.let { size ->
                        put("coordinateSpace", row("width", "height") {
                            put("width", size.width); put("height", size.height)
                        })
                    }
                    image.name?.let { put("name", it) }
                }
            }))
        }
        if (item.files.isNotEmpty()) {
            put("files", Collections.unmodifiableList(item.files.map { file ->
                row("attachmentId", "name", "bytes") {
                    file.attachmentId?.let { put("attachmentId", it) }
                    file.name?.let { put("name", it) }
                    file.bytes?.let { put("bytes", it) }
                }
            }))
        }
    }

    private fun measureUsage(usage: TokenUsage): Long =
        names("usage", "inputTokens", "outputTokens") +
            (if (usage.totalTokens != null) names("totalTokens") else 0L) +
            (if (usage.cacheReadTokens != null) names("cacheReadTokens") else 0L) +
            (if (usage.cacheWriteTokens != null) names("cacheWriteTokens") else 0L) +
            (if (usage.reasoningTokens != null) names("reasoningTokens") else 0L)

    private fun usageMap(usage: TokenUsage): Map<String, Int> = Collections.unmodifiableMap(
        linkedMapOf<String, Int>().apply {
            put("inputTokens", usage.inputTokens)
            put("outputTokens", usage.outputTokens)
            usage.totalTokens?.let { put("totalTokens", it) }
            usage.cacheReadTokens?.let { put("cacheReadTokens", it) }
            usage.cacheWriteTokens?.let { put("cacheWriteTokens", it) }
            usage.reasoningTokens?.let { put("reasoningTokens", it) }
        },
    )

    private fun row(vararg names: String, fill: LinkedHashMap<String, Any?>.() -> Unit): Map<String, Any?> =
        Collections.unmodifiableMap(linkedMapOf<String, Any?>().apply(fill))

    private fun boundedResult(parts: List<Part>): String {
        val length = resultLength(parts)
        if (length <= MAX_FIELD_UTF16) {
            val texts = parts.filterIsInstance<TextPart>()
            // The common single-part case reuses the original string.
            return if (texts.size == 1) texts.single().text else texts.joinToString("") { it.text }
        }
        val prefixLength = resultPrefixLength(parts)
        val out = StringBuilder(MAX_FIELD_UTF16)
        for (part in parts) {
            if (part !is TextPart) continue
            val remaining = prefixLength - out.length
            if (remaining <= 0) break
            out.append(part.text, 0, minOf(remaining, part.text.length))
        }
        return out.append(TRUNCATION_MARKER).toString()
    }

    /** Locate the same code-point-safe prefix used by [boundedResult] without
     * allocating the serialized text, including when a pair crosses parts. */
    private fun resultPrefixLength(parts: List<Part>): Int {
        val limit = MAX_FIELD_UTF16 - TRUNCATION_MARKER.length
        var position = 0
        var highBeforeLimit = false
        for (part in parts) {
            if (part !is TextPart) continue
            val text = part.text
            val highIndex = limit - 1 - position
            if (highIndex >= 0 && highIndex < text.length) {
                highBeforeLimit = Character.isHighSurrogate(text[highIndex])
            }
            val lowIndex = limit - position
            if (lowIndex >= 0 && lowIndex < text.length) {
                return if (highBeforeLimit && Character.isLowSurrogate(text[lowIndex])) limit - 1 else limit
            }
            position += text.length
        }
        return limit
    }

    private fun resultLength(parts: List<Part>): Long = parts.fold(0L) { sum, part ->
        sum + if (part is TextPart) part.text.length else 0
    }

    private fun boundedText(text: String): String {
        if (text.length <= MAX_FIELD_UTF16) return text
        val end = truncateAt(text, MAX_FIELD_UTF16 - TRUNCATION_MARKER.length)
        return text.substring(0, end) + TRUNCATION_MARKER
    }

    private fun truncateAt(text: CharSequence, limit: Int): Int =
        if (limit > 0 && limit < text.length &&
            Character.isHighSurrogate(text[limit - 1]) &&
            Character.isLowSurrogate(text[limit])
        ) {
            limit - 1
        } else {
            limit
        }

    private fun fieldLength(text: CharSequence): Long {
        if (text.length <= MAX_FIELD_UTF16) return text.length.toLong()
        val end = truncateAt(text, MAX_FIELD_UTF16 - TRUNCATION_MARKER.length)
        return (end + TRUNCATION_MARKER.length).toLong()
    }

    private fun resultFieldLength(parts: List<Part>, length: Long): Long =
        if (length <= MAX_FIELD_UTF16) length else (resultPrefixLength(parts) + TRUNCATION_MARKER.length).toLong()

    private fun names(vararg values: String): Long = values.fold(0L) { sum, value -> sum + value.length }
    private fun values(vararg values: String?): Long = values.fold(0L) { sum, value -> sum + (value?.length ?: 0) }
}
