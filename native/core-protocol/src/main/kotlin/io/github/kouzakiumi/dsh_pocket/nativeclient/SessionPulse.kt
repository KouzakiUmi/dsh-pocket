package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections

/** Bounded live-only token-rate samples. Never stores or emits model text. */
internal class SessionPulse {
    private val entries = ArrayDeque<Map<String, Any?>>()

    fun clear() {
        entries.clear()
    }

    fun add(event: AssistantChunkEvent) {
        val chunk = event.chunk
        when (chunk) {
            is UsageChunk -> add(
                entry(
                    "attemptId" to event.attemptId,
                    "index" to event.index,
                    "outputTokens" to chunk.usage.outputTokens,
                ),
            )
            else -> addUnits(event, units(chunk))
        }
    }

    fun add(event: AssistantStreamEnded) {
        add(entry("attemptId" to event.attemptId, "index" to event.index, "ended" to true))
    }

    fun take(): List<Map<String, Any?>> {
        if (entries.isEmpty()) return emptyList()
        val result = Collections.unmodifiableList(ArrayList(entries))
        entries.clear()
        return result
    }

    private fun addUnits(event: AssistantChunkEvent, units: Int) {
        if (units <= 0) return
        add(
            entry(
                "attemptId" to event.attemptId,
                "index" to event.index,
                "time" to event.time,
                "units" to units,
            ),
        )
    }

    private fun add(entry: Map<String, Any?>) {
        if (entries.size >= MAX_ENTRIES) entries.removeFirst()
        entries.addLast(entry)
    }

    private fun entry(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
        Collections.unmodifiableMap(linkedMapOf(*pairs))

    companion object {
        const val MAX_ENTRIES = 256

        fun units(chunk: StreamChunk): Int = when (chunk) {
            is TextDeltaChunk -> units(chunk.text)
            is ReasoningDeltaChunk -> units(chunk.text)
            is ToolCallDeltaChunk -> units(chunk.argumentsDelta)
            else -> 0
        }

        /** 0.1-token units: CJK runes 6, other non-whitespace runes 3. */
        fun units(text: String): Int {
            var units = 0
            var offset = 0
            while (offset < text.length) {
                val rune = text.codePointAt(offset)
                offset += Character.charCount(rune)
                if (rune <= 0x20 || rune == 0x3000) continue
                units += if (
                    rune in 0x3400..0x9FFF ||
                    rune in 0xF900..0xFAFF ||
                    rune in 0x3040..0x30FF ||
                    rune in 0xAC00..0xD7A3 ||
                    rune in 0x20000..0x3FFFF
                ) 6 else 3
            }
            return units
        }
    }
}
