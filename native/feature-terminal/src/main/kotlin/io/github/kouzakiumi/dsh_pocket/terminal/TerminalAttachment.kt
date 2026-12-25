package io.github.kouzakiumi.dsh_pocket.terminal

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The attachment cannot go on; the process is untouched and a new attachment recovers it. */
class TerminalStreamException(val issue: String) : Exception("terminal stream: $issue")

private const val CHUNK_BYTES = 8192

private class Command(val sequence: Long, val value: JsonObject, val bytes: Int)

/**
 * The rules of one `terminal/attach` stream: frame order, and input numbered and paced within
 * the Host's budgets. Input belongs to this attachment only; whatever is unsent or
 * unacknowledged when it ends is dropped, never replayed. Not thread safe.
 */
class TerminalAttachment(
    private val environment: TerminalEnvironment,
    private val send: (JsonObject) -> Unit,
) {
    private val queued = ArrayDeque<Command>()
    private val pending = LinkedHashMap<Long, Command>()
    private var sequence = 0L
    private var acknowledged = 0L
    private var bufferedBytes = 0L
    private var inFlightBytes = 0L
    private var outputSequence: Long? = null
    private var window: TerminalInputWindow? = null
    private var info: TerminalInfo? = null
    private var requestedSize: Pair<Int, Int>? = null
    private var granted = false
    private var closed = false

    /** This attachment holds input, the program runs and nothing was refused since. */
    val writable: Boolean get() = granted && !closed

    /** Null for unknown frames; throws [TerminalStreamException] when the stream is broken. */
    fun accept(item: JsonElement?): TerminalFrame? {
        if (closed) return null
        val frame = TerminalFrame.fromJson(item) ?: return null
        val expected = outputSequence
        if (expected == null) {
            val snapshot = frame as? TerminalFrame.Snapshot ?: fail("invalidOutput")
            outputSequence = snapshot.sequence
            window = snapshot.window
            info = snapshot.info
            granted = snapshot.writable && snapshot.info.running
        } else {
            when (frame) {
                is TerminalFrame.Snapshot -> fail("invalidOutput")
                is TerminalFrame.Output -> {
                    if (frame.sequence != expected + 1) fail("invalidOutput")
                    outputSequence = frame.sequence
                }
                is TerminalFrame.Status -> {
                    info = frame.info
                    requestedSize = null
                    granted = frame.writable && frame.info.running
                }
                is TerminalFrame.Ack -> {
                    val command = pending.remove(frame.sequence)
                    if (frame.sequence != acknowledged + 1 || command == null) fail("invalidOutput")
                    acknowledged = frame.sequence
                    bufferedBytes -= command.bytes
                    inFlightBytes -= command.bytes
                    if (frame.refusal != null) granted = false
                }
            }
        }
        flush()
        return frame
    }

    /** False when this attachment cannot write. Large pastes go out as several commands. */
    fun write(data: String): Boolean {
        if (!writable || data.isEmpty()) return false
        for (chunk in chunks(data, minOf(environment.maxInputBytes, CHUNK_BYTES).coerceAtLeast(4))) {
            enqueue {
                put("type", "write")
                put("sequence", sequence + 1)
                put("data", chunk)
            }
        }
        flush()
        return true
    }

    fun resize(cols: Int, rows: Int): Boolean {
        if (!writable) return false
        val size = cols.coerceIn(2, environment.maxCols) to rows.coerceIn(1, environment.maxRows)
        if (size == (requestedSize ?: info?.let { it.cols to it.rows })) return false
        enqueue {
            put("type", "resize")
            put("sequence", sequence + 1)
            put("cols", size.first)
            put("rows", size.second)
        }
        requestedSize = size
        flush()
        return true
    }

    fun close() {
        closed = true
        queued.clear()
        pending.clear()
    }

    private fun fail(issue: String): Nothing {
        close()
        throw TerminalStreamException(issue)
    }

    private fun enqueue(build: JsonObjectBuilder.() -> Unit) {
        val value = buildJsonObject(build)
        val bytes = value.toString().toByteArray().size + (window?.frameOverheadBytes ?: 0)
        val max = window?.maxBytes
        if (bufferedBytes + bytes > environment.maxBufferedBytes || (max != null && bytes > max)) fail("inputFull")
        sequence++
        bufferedBytes += bytes
        queued.addLast(Command(sequence, value, bytes))
    }

    private fun flush() {
        while (writable && queued.isNotEmpty()) {
            val next = queued.first()
            val max = window?.maxBytes
            if (max != null && inFlightBytes + next.bytes > max) return
            queued.removeFirst()
            pending[next.sequence] = next
            inFlightBytes += next.bytes
            send(next.value)
        }
    }

    /** Splits into pieces of at most [limit] UTF-8 bytes, never inside a code point. */
    private fun chunks(data: String, limit: Int): List<String> {
        val out = ArrayList<String>()
        var start = 0
        var index = 0
        var bytes = 0
        while (index < data.length) {
            val point = data.codePointAt(index)
            val size = when {
                point < 0x80 -> 1
                point < 0x800 -> 2
                point < 0x10000 -> 3
                else -> 4
            }
            if (bytes + size > limit && bytes > 0) {
                out.add(data.substring(start, index))
                start = index
                bytes = 0
            }
            bytes += size
            index += Character.charCount(point)
        }
        if (start < data.length) out.add(data.substring(start))
        return out
    }
}
