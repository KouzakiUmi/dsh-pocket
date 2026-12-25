package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Transport-queue only. Keep references to validated events, not an encoded
 * page or an eagerly allocated list of chunks. A continuation is single-use. */
internal class HistoryTransfer(
    val page: HistoryPage,
    private val registration: Int,
    private val before: Int,
    private val through: Int,
) {
    private val id = UUID.randomUUID().toString()
    private var offset = 0
    private val tokens = sequence {
        yield("[")
        for ((i, event) in page.events.withIndex()) {
            if (i > 0) yield(",")
            json(requireNotNull(event.wire), 0)
        }
        yield("]")
    }.iterator()

    fun matches(registration: Int, before: Int, through: Int, transfer: String, offset: Int) =
        this.registration == registration && this.before == before && this.through == through &&
            id == transfer && this.offset == offset && offset > 0

    fun next(): Map<String, Any?> {
        // A quoted 8K slice expands by at most 6x. Even at three UTF-8
        // bytes per unit the envelope and bounded display hints still fit.
        val block = StringBuilder()
        while (block.length < 128 * 1024 && tokens.hasNext()) block.append(tokens.next())
        require(block.isNotEmpty() && block.length <= MAX_UNITS - offset)
        val done = !tokens.hasNext()
        return linkedMapOf<String, Any?>(
            "transfer" to id, "offset" to offset, "chunk" to block.toString(), "done" to done,
        ).apply {
            offset += block.length
            if (done) putAll(SessionSync.historyMetadata(page))
        }
    }

    companion object {
        // Fail the whole lookup rather than return a truncated event.
        const val MAX_UNITS = 64 * 1024 * 1024

        private suspend fun SequenceScope<String>.quoted(text: String) {
            yield("\"")
            var start = 0
            while (start < text.length) {
                var end = minOf(start + 8192, text.length)
                if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
                val quoted = JSONObject.quote(text.substring(start, end))
                yield(quoted.substring(1, quoted.lastIndex))
                start = end
            }
            yield("\"")
        }

        private suspend fun SequenceScope<String>.json(value: Any?, depth: Int) {
            require(depth <= 64)
            when (value) {
                null, JSONObject.NULL -> yield("null")
                is Boolean -> yield(value.toString())
                is Number -> yield(JSONObject.numberToString(value))
                is String -> quoted(value)
                is JSONObject -> {
                    yield("{")
                    var first = true
                    for (key in value.keys()) {
                        if (!first) yield(",")
                        first = false
                        quoted(key)
                        yield(":")
                        json(value.get(key), depth + 1)
                    }
                    yield("}")
                }
                is JSONArray -> {
                    yield("[")
                    for (i in 0 until value.length()) {
                        if (i > 0) yield(",")
                        json(value.get(i), depth + 1)
                    }
                    yield("]")
                }
                else -> throw IllegalArgumentException("Unsupported history value")
            }
        }
    }
}
