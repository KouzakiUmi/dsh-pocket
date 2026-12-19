package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections

/**
 * Bounded, presentation-neutral copy of [ChatTranscript.items] for one session.
 *
 * Keeps the newest whole-row suffix (500 rows / 240,000 UTF-16 code units),
 * dropping oldest rows until both limits fit. The UTF-16 budget counts every
 * serialized string, including keys, names and status; individual rows are
 * never split. `durableLength` is captured before this windowing.
 */
internal object SessionRows {
    const val MAX_ROWS = 500
    const val MAX_UTF16 = 240_000

    fun snapshot(
        generation: Int,
        session: String,
        transcript: ChatTranscript,
        revision: Int,
    ): Map<String, Any> {
        val items = transcript.items
        val durableLength = (items as? LiveChatItems)?.durableLength ?: items.size
        // Copy only the newest window on the transport queue. Never retain a
        // LiveChatItems or any mutable transcript object across threads.
        val copied = items.takeLast(MAX_ROWS).map(::serialize)
        val sizes = IntArray(copied.size) { copied[it].utf16 }
        var total = sizes.fold(0L) { sum, size -> sum + size }
        var first = 0
        while (first < copied.size && total > MAX_UTF16) {
            total -= sizes[first]
            first++
        }
        val bounded = copied.subList(first, copied.size).map { Collections.unmodifiableMap(it.values) }
        return Collections.unmodifiableMap(
            linkedMapOf(
                "generation" to generation,
                "session" to session,
                "cursor" to transcript.cursor,
                "revision" to revision,
                "durableLength" to durableLength,
                "truncated" to (first > 0 || items.size > copied.size),
                "items" to Collections.unmodifiableList(bounded),
            ),
        )
    }

    private data class SerializedRow(val values: Map<String, Any?>, val utf16: Int)

    private fun serialize(item: ChatItem): SerializedRow = when (item) {
        is UserChatItem -> serialized(
            linkedMapOf(
                "type" to "user",
                "key" to item.key,
                "seq" to item.seq,
                "time" to item.time,
                "text" to item.text,
                "sourceKind" to item.sourceKind,
            ),
        )
        is AssistantChatItem -> serialized(
            linkedMapOf(
                "type" to "assistant",
                "key" to item.key,
                "id" to item.id,
                "seq" to item.seq,
                "text" to item.text,
                "reasoning" to item.reasoning,
                "streaming" to item.streaming,
                "interrupted" to item.interrupted,
                "isFinalAnswer" to item.isFinalAnswer,
                "model" to item.model,
            ),
        )
        is ToolChatItem -> {
            val parts = item.resultParts.filterIsInstance<TextPart>()
            val resultLength = parts.fold(0L) { sum, part -> sum + part.text.length }
            // Do not allocate a huge joined result just to discard its row.
            val tooLarge = resultLength > MAX_UTF16
            serialized(
                linkedMapOf(
                    "type" to "tool",
                    "key" to item.key,
                    "callId" to item.callId,
                    "name" to item.name,
                    "arguments" to item.arguments,
                    "status" to item.status.name,
                    "resultText" to if (tooLarge) "" else parts.joinToString("") { it.text },
                    "seq" to item.seq,
                ),
                forceTooLarge = tooLarge,
            )
        }
        is NoticeChatItem -> serialized(
            linkedMapOf(
                "type" to "notice",
                "key" to item.key,
                "seq" to item.seq,
                "kind" to item.kind,
                "text" to item.text,
            ),
        )
    }

    private fun serialized(values: Map<String, Any?>, forceTooLarge: Boolean = false): SerializedRow =
        SerializedRow(values, if (forceTooLarge) MAX_UTF16 + 1 else utf16(values))

    /** Count every serialized string, including keys/names/status/type. */
    private fun utf16(row: Map<String, Any?>): Int = row.values.fold(0) { sum, value ->
        sum + ((value as? String)?.length ?: 0)
    }
}
