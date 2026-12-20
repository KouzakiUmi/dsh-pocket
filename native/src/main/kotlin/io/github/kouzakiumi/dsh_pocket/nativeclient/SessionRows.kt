package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections

/**
 * Bounded, presentation-neutral copy of [ChatTranscript.items] for one session.
 *
 * Keeps the newest contiguous whole-row suffix (500 rows / 240,000 UTF-16 code
 * units). The budget counts field names and string values. Each display text
 * field is capped at 60,000 code units including a visible truncation marker,
 * so one huge tool result cannot evict the rest of the conversation. The
 * pre-scan measures lengths only; just the selected window is serialized.
 *
 * `durableLength` is the pre-window durable prefix length, `totalLength` is the
 * pre-window row count, and `windowStart` is the absolute index of the first
 * returned row. Thus the returned durable/draft boundary is
 * `max(0, durableLength - windowStart)`. `ready` distinguishes an established
 * empty snapshot from a session whose first snapshot has not arrived.
 *
 * Tool failure/approval metadata, and notice failure/details/sender are
 * intentionally outside this display-only contract.
 */
internal object SessionRows {
    const val MAX_ROWS = 500
    const val MAX_UTF16 = 240_000
    const val MAX_FIELD_UTF16 = 60_000
    const val TRUNCATION_MARKER = "\n…[truncated]"

    fun snapshot(
        generation: Int,
        session: String,
        transcript: ChatTranscript,
        revision: Int,
        ready: Boolean,
    ): Map<String, Any>? = try {
        val items = transcript.items
        val durableLength = (items as? LiveChatItems)?.durableLength ?: items.size
        val earliest = maxOf(0, items.size - MAX_ROWS)
        var first = items.size
        var total = 0L
        // Newest first, lengths only. Stop at the first row that does not fit:
        // skipping it would expose a non-contiguous conversation suffix.
        for (index in items.lastIndex downTo earliest) {
            val size = measure(items[index])
            if (total + size > MAX_UTF16) break
            total += size
            first = index
        }
        val bounded = (first until items.size).map { serialize(items[it]) }
        Collections.unmodifiableMap(
            linkedMapOf(
                "generation" to generation,
                "session" to session,
                "cursor" to transcript.cursor,
                "revision" to revision,
                "ready" to ready,
                "durableLength" to durableLength,
                "totalLength" to items.size,
                "windowStart" to first,
                "truncated" to (first > 0),
                "items" to Collections.unmodifiableList(bounded),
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
        val items = transcript.items
        val durableLength = (items as? LiveChatItems)?.durableLength ?: items.size
        var first = items.size
        var total = 0L
        for (index in items.lastIndex downTo maxOf(durableLength, items.size - MAX_ROWS)) {
            val size = measure(items[index])
            if (total + size > MAX_UTF16) break
            total += size
            first = index
        }
        val bounded = (first until items.size).map { serialize(items[it]) }
        Collections.unmodifiableMap(
            linkedMapOf(
                "durableCursor" to transcript.cursor,
                "items" to Collections.unmodifiableList(bounded),
                "truncated" to (first > durableLength),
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
                values("user", item.key, item.sourceKind) + fieldLength(item.text.length)
        }
        is AssistantChatItem -> {
            val textTruncated = item.text.length > MAX_FIELD_UTF16
            val reasoningTruncated = item.reasoning.length > MAX_FIELD_UTF16
            names(
                "type", "key", "id", "seq", "text", "reasoning",
                "streaming", "interrupted", "isFinalAnswer", "screenLine", "model",
            ) +
                (if (item.time != null) names("time") else 0L) +
                (if (item.usage != null) measureUsage(item.usage) else 0L) +
                (if (textTruncated) names("textTruncated") else 0L) +
                (if (reasoningTruncated) names("reasoningTruncated") else 0L) +
                values("assistant", item.key, item.id, item.model) +
                fieldLength(item.text.length) + fieldLength(item.reasoning.length)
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
                fieldLength(item.arguments.length) + fieldLength(resultLength)
        }
        is NoticeChatItem -> {
            val truncated = item.text.length > MAX_FIELD_UTF16
            names("type", "key", "seq", "kind", "text") +
                (if (truncated) names("textTruncated") else 0L) +
                values("notice", item.key, item.kind) + fieldLength(item.text.length)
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
            put("text", boundedText(item.text))
            if (item.text.length > MAX_FIELD_UTF16) put("textTruncated", true)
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
        val prefixLength = MAX_FIELD_UTF16 - TRUNCATION_MARKER.length
        val out = StringBuilder(MAX_FIELD_UTF16)
        for (part in parts) {
            if (part !is TextPart) continue
            val remaining = prefixLength - out.length
            if (remaining <= 0) break
            if (part.text.length <= remaining) out.append(part.text) else out.append(part.text, 0, remaining)
        }
        return out.append(TRUNCATION_MARKER).toString()
    }

    private fun resultLength(parts: List<Part>): Long = parts.fold(0L) { sum, part ->
        sum + if (part is TextPart) part.text.length else 0
    }

    private fun boundedText(text: String): String =
        if (text.length <= MAX_FIELD_UTF16) text else text.take(MAX_FIELD_UTF16 - TRUNCATION_MARKER.length) + TRUNCATION_MARKER

    private fun fieldLength(length: Int): Long = if (length > MAX_FIELD_UTF16) MAX_FIELD_UTF16.toLong() else length.toLong()
    private fun fieldLength(length: Long): Long = if (length > MAX_FIELD_UTF16) MAX_FIELD_UTF16.toLong() else length

    private fun names(vararg values: String): Long = values.fold(0L) { sum, value -> sum + value.length }
    private fun values(vararg values: String?): Long = values.fold(0L) { sum, value -> sum + (value?.length ?: 0) }
}
