package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections
import org.json.JSONArray
import org.json.JSONObject

/** Transport-queue-confined durable event buffer and sync wire projection.
 * Snapshot publication retires the old buffer; overflow or a requested cursor
 * gap turns the next read into a full baseline resync. */
internal class SessionSync {
    private data class Entry(val seq: Int, val wire: JSONObject, val bytes: Int, val layout: MessageLayoutRow?)
    private data class MessageLayoutRow(val seq: Int, val parts: String?)

    private val entries = ArrayDeque<Entry>()
    private val pulse = SessionPulse()
    private var bytes = 0L
    private var template: SnapshotTemplate? = null
    val awaitingSnapshot: Boolean get() = template == null
    private var baselineReason: String? = null

    fun addPulse(event: AssistantChunkEvent) = pulse.add(event)

    fun addPulse(event: AssistantStreamEnded) = pulse.add(event)

    fun add(event: SessionLogEvent, raw: Any?) {
        val wire = raw as? JSONObject ?: wire(event)
        val encoded = JSONObject(wire.toString())
        val size = encoded.toString().toByteArray(Charsets.UTF_8).size
        if (entries.size >= MAX_EVENTS || bytes + size > MAX_BYTES) {
            overflow()
            return
        }
        entries.addLast(Entry(event.seq, encoded, size, messageLayoutRow(event)))
        bytes += size
    }

    // Keep only static, codec-safe metadata. The transcript already owns
    // records, including any repaired history, and SessionRows owns the draft.
    private class SnapshotTemplate(frame: JSONObject) {
        val stream = (JSONObject.wrap(frame.opt("assistantStream")) as? JSONObject)?.let { source ->
            buildMap<String, Any?> {
                for (key in source.keys()) {
                    if (key != "activeAttempt" && key != "revision") put(key, javaValue(source.opt(key)))
                }
            }
        }
        val fields = buildMap<String, Any?> {
            for (key in frame.keys()) {
                when (key) {
                    "records", "cursor", "hasMore", "isResync", "type" -> continue
                    "assistantStream" -> if (stream != null) continue
                }
                put(key, javaValue(frame.opt(key)))
            }
        }
    }

    fun snapshot(frame: JSONObject) {
        entries.clear()
        pulse.clear()
        bytes = 0
        template = SnapshotTemplate(frame)
        baselineReason = "snapshot"
    }

    fun retire() {
        entries.clear()
        pulse.clear()
        bytes = 0
        template = null
        baselineReason = "retired"
    }

    fun read(
        sinceSeq: Int,
        transcript: ChatTranscript,
        revision: Int?,
        ready: Boolean,
        requestBaseline: Boolean = false,
    ): Map<String, Any?>? {
        if (!ready || template == null) return null
        var baseline = requestBaseline || baselineReason != null || sinceSeq > transcript.cursor
        if (!baseline) {
            while (entries.isNotEmpty() && entries.first().seq <= sinceSeq) {
                val removed = entries.removeFirst()
                bytes -= removed.bytes
            }
            // A repeated older request cannot be answered incrementally once
            // its events have been consumed, even if the buffer is now empty.
            baseline = if (entries.isEmpty()) sinceSeq < transcript.cursor else missingGap(sinceSeq)
        }
        val draft = SessionRows.draft(transcript) ?: return null
        val pulseEntries = pulse.take()
        if (baseline) {
            entries.clear()
            bytes = 0
            baselineReason = null
            val events = transcript.events
            val result = linkedMapOf<String, Any?>(
                "baseline" to true,
                "cursor" to transcript.cursor,
                "events" to emptyList<Map<String, Any?>>(),
                "snapshot" to currentSnapshot(transcript, revision, events),
                "draft" to draft,
            )
            addAssistantDisplay(result, transcript, -1)
            addMessageLayout(result, events.takeLast(MAX_LAYOUT_EVENTS).map { messageLayoutRow(it) })
            if (pulseEntries.isNotEmpty()) result["pulse"] = pulseEntries
            return result
        }
        val selectedEntries = entries.filter { it.seq > sinceSeq }
        val selected = selectedEntries.map { javaValue(it.wire) as Map<String, Any?> }
        entries.clear()
        bytes = 0
        val cursor = selected.lastOrNull()?.get("seq") as? Int ?: sinceSeq
        val result = linkedMapOf<String, Any?>(
            "baseline" to false,
            "cursor" to cursor,
            "events" to Collections.unmodifiableList(selected),
            "snapshot" to null,
            "draft" to draft,
        )
        if (selected.any { it["type"] == "assistant/message" }) {
            addAssistantDisplay(result, transcript, sinceSeq)
        }
        addMessageLayout(result, selectedEntries.takeLast(MAX_LAYOUT_EVENTS).map { it.layout })
        if (pulseEntries.isNotEmpty()) result["pulse"] = pulseEntries
        return result
    }

    /** Reuse the already folded display decisions. Do not copy text or
     * reasoning again, or assume the reader has the same paged-in prefix. */
    private fun addAssistantDisplay(result: MutableMap<String, Any?>, transcript: ChatTranscript, after: Int) {
        val rows = ArrayList<Map<String, Any>>()
        transcript.forEachRecentAssistant(SessionRows.MAX_ROWS) { item ->
            val seq = item.seq
            val time = item.time
            if (seq != null && seq > after && time != null) {
                rows.add(assistantDisplayRow(seq, time, item.screenLine, item.isFinalAnswer))
            }
        }
        if (rows.isNotEmpty()) result["assistantDisplay"] = Collections.unmodifiableList(rows)
    }

    private fun addMessageLayout(result: MutableMap<String, Any?>, rows: List<MessageLayoutRow?>) {
        val layout = messageLayout(rows)
        if (layout.isNotEmpty()) result["messageLayout"] = layout
    }

    private fun overflow() {
        entries.clear()
        bytes = 0
        baselineReason = "overflow"
    }

    private fun missingGap(sinceSeq: Int): Boolean =
        entries.isNotEmpty() && entries.first().seq > sinceSeq + 1L

    private fun currentSnapshot(transcript: ChatTranscript, revision: Int?, events: List<SessionLogEvent>): Map<String, Any?> {
        val metadata = checkNotNull(template)
        val snapshot = LinkedHashMap(metadata.fields)
        snapshot["type"] = "snapshot"
        snapshot["cursor"] = transcript.cursor
        snapshot["hasMore"] = transcript.hasMoreHistory
        snapshot["isResync"] = true
        snapshot["records"] = Collections.unmodifiableList(events.map { event ->
            Collections.unmodifiableMap(mapOf("type" to "event", "event" to javaValue(wire(event))))
        })
        metadata.stream?.let { fields ->
            val stream = LinkedHashMap(fields)
            if (revision != null) stream["revision"] = revision
            snapshot["assistantStream"] = Collections.unmodifiableMap(stream)
        }
        return Collections.unmodifiableMap(snapshot)
    }

    private fun wire(event: SessionLogEvent): JSONObject = event.wire ?: JSONObject()
        .put("seq", event.seq)
        .put("time", event.time)
        .put("type", event.type)
        .put("data", event.rawData ?: event.data)

    companion object {
        const val MAX_EVENTS = 2048
        const val MAX_BYTES = 4 * 1024 * 1024
        private const val MAX_LAYOUT_EVENTS = 500
        private const val MAX_LAYOUT_PARTS = 8192

        private fun messageLayout(rows: List<MessageLayoutRow?>): List<Map<String, Any>> {
            val recent = if (rows.size > MAX_LAYOUT_EVENTS) {
                rows.subList(rows.size - MAX_LAYOUT_EVENTS, rows.size)
            } else rows
            val selected = ArrayList<MessageLayoutRow>()
            var parts = 0
            for (index in recent.lastIndex downTo 0) {
                val row = recent[index] ?: continue
                val layout = row.parts ?: continue
                if (layout.length > MAX_LAYOUT_PARTS - parts) break
                parts += layout.length
                selected.add(row)
            }
            if (selected.isEmpty()) return emptyList()
            selected.reverse()
            return Collections.unmodifiableList(selected.map { row ->
                Collections.unmodifiableMap(mapOf("seq" to row.seq, "parts" to checkNotNull(row.parts)))
            })
        }

        /** Reusable projection of one history page (`hasMore`, raw `events`,
         * and bounded optional `assistantDisplay`) without folding loaded history. */
        fun history(page: HistoryPage): Map<String, Any?> = linkedMapOf<String, Any?>(
            "hasMore" to page.hasMore,
            "events" to page.events.map { javaValue(it.wire) },
        ).apply {
            val display = assistantDisplay(page.events)
            if (display.isNotEmpty()) put("assistantDisplay", display)
            val layout = messageLayout(page.events.takeLast(MAX_LAYOUT_EVENTS).map { messageLayoutRow(it) })
            if (layout.isNotEmpty()) put("messageLayout", layout)
        }

        private fun messageLayoutRow(event: SessionLogEvent): MessageLayoutRow {
            val parts = when (event) {
                is UserMessageEvent -> event.message.parts.takeIf { event.isHumanPrompt }
                is AssistantMessageEvent -> event.message.parts
                else -> null
            }
            return MessageLayoutRow(event.seq, parts?.takeIf { it.isNotEmpty() }?.let(::encodeLayoutParts))
        }

        private fun encodeLayoutParts(parts: List<Part>): String = buildString(minOf(parts.size, MAX_LAYOUT_PARTS + 1)) {
            for (index in 0 until minOf(parts.size, MAX_LAYOUT_PARTS + 1)) {
                append(when (val part = parts[index]) {
                    is TextPart -> 't'
                    is ReasoningPart -> 'r'
                    is ImagePart -> 'i'
                    is FilePart -> 'f'
                    is ToolCallPart -> 'c'
                    is UnknownPart -> 'x'
                })
            }
        }

        /** Same bounded metadata projection as sync, computed only from one
         * history page without folding the rest of the loaded transcript. */
        private fun assistantDisplay(events: List<SessionLogEvent>): List<Map<String, Any>> {
            val rows = ArrayList<Map<String, Any>>()
            for (i in events.lastIndex downTo 0) {
                val event = events[i] as? AssistantMessageEvent ?: continue
                if (!event.hasVisibleReply()) continue
                rows.add(assistantDisplayRow(event.seq, event.displayTime, event.screenLine, event.message.isFinalAnswer))
                if (rows.size == SessionRows.MAX_ROWS) break
            }
            if (rows.isEmpty()) return emptyList()
            rows.reverse()
            return Collections.unmodifiableList(rows)
        }

        private fun assistantDisplayRow(
            seq: Int,
            time: Long,
            screenLine: Boolean,
            isFinalAnswer: Boolean,
        ): Map<String, Any> = Collections.unmodifiableMap(mapOf(
            "seq" to seq,
            "time" to time,
            "screenLine" to screenLine,
            "isFinalAnswer" to isFinalAnswer,
        ))

        /** StandardMethodCodec accepts Java collections, not org.json nodes. */
        fun javaValue(value: Any?): Any? = when (value) {
            null, JSONObject.NULL -> null
            is JSONObject -> Collections.unmodifiableMap(linkedMapOf<String, Any?>().apply {
                for (key in value.keys()) put(key, javaValue(value.opt(key)))
            })
            is JSONArray -> Collections.unmodifiableList((0 until value.length()).map { javaValue(value.opt(it)) })
            is String, is Boolean, is Number -> value
            // In-process callers can put raw collections and arrays into a
            // JSONObject. Normalize those too before handing out a snapshot.
            is Map<*, *>, is Collection<*> -> javaValue(JSONObject.wrap(value))
            else -> if (value != null && value.javaClass.isArray) javaValue(JSONObject.wrap(value)) else value
        }
    }
}
