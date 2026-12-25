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
    private val transfers = mutableMapOf<HistoryMode, HistoryTransfer>()
    private var bytes = 0L
    private var template: SnapshotTemplate? = null
    val awaitingSnapshot: Boolean get() = template == null
    private var baselineReason: String? = null

    fun addPulse(event: AssistantChunkEvent) = pulse.add(event)

    fun addPulse(event: AssistantStreamEnded) = pulse.add(event)

    fun add(event: SessionLogEvent, raw: Any?) {
        // A pending baseline reads the transcript, never the incremental buffer.
        if (baselineReason != null) return
        if (entries.size >= MAX_EVENTS) return overflow()
        val encoded = (raw as? JSONObject ?: wire(event)).toString()
        val size = encoded.sizeWithin(MAX_BYTES - bytes)
        if (bytes + size > MAX_BYTES) return overflow()
        // Isolate the mutable frame only after the event fits.
        entries.addLast(Entry(event.seq, JSONObject(encoded), size, messageLayoutRow(event)))
        bytes += size
    }

    // UTF-16 length is a lower bound. Only allocate UTF-8 bytes if they might fit.
    private fun String.sizeWithin(remaining: Long): Int =
        if (length > remaining) length else toByteArray(Charsets.UTF_8).size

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
        transfers.clear()
        entries.clear()
        pulse.clear()
        bytes = 0
        template = SnapshotTemplate(frame)
        baselineReason = "snapshot"
    }

    fun retire() {
        transfers.clear()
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
            val events = transcript.newestEvents(MAX_BASELINE_EVENTS)
            val omitted = transcript.eventCount > events.size
            val result = linkedMapOf<String, Any?>(
                "baseline" to true,
                "cursor" to transcript.cursor,
                "events" to emptyList<Map<String, Any?>>(),
                "snapshot" to currentSnapshot(transcript, revision, events, omitted),
                "draft" to draft,
            )
            addAssistantDisplay(result, transcript, -1)
            result.addMessageLayout(events, ::messageLayoutRow)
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
        result.addMessageLayout(selectedEntries) { it.layout }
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

    private fun overflow() {
        entries.clear()
        bytes = 0
        baselineReason = "overflow"
    }

    private fun missingGap(sinceSeq: Int): Boolean =
        entries.isNotEmpty() && entries.first().seq > sinceSeq + 1L

    private fun currentSnapshot(
        transcript: ChatTranscript,
        revision: Int?,
        events: List<SessionLogEvent>,
        omittedByCount: Boolean,
    ): Map<String, Any?> {
        val metadata = checkNotNull(template)
        val snapshot = LinkedHashMap(metadata.fields)
        val records = ArrayList<Map<String, Any?>>()
        var remaining = MAX_BASELINE_BYTES.toLong()
        var truncated = omittedByCount
        for (index in events.indices.reversed()) {
            if (remaining <= 0 || records.size >= MAX_BASELINE_EVENTS) {
                truncated = true
                break
            }
            val wire = wire(events[index])
            val size = wire.toString().sizeWithin(remaining)
            // Keep the newest event even when it alone is oversized. The channel
            // budget then rejects the response so the UI can surface an error and retry.
            if (records.isNotEmpty() && size > remaining) {
                truncated = true
                break
            }
            records.add(Collections.unmodifiableMap(mapOf("type" to "event", "event" to javaValue(wire))))
            remaining -= size
        }
        records.reverse()
        snapshot["type"] = "snapshot"
        snapshot["cursor"] = transcript.cursor
        snapshot["hasMore"] = transcript.hasMoreHistory || truncated
        snapshot["isResync"] = true
        snapshot["records"] = Collections.unmodifiableList(records)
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

    /** One independent cursor per purpose. Never trim the prompt or receipt
     * boundary. Ordinary paging only needs the newest oversized record. */
    fun historyPart(
        received: HistoryPage?, mode: HistoryMode, registration: Int, before: Int, through: Int,
        transfer: String?, offset: Int,
    ): Pair<Map<String, Any?>, HistoryPage?>? {
        if (awaitingSnapshot) return null
        val cursor = if (transfer == null) {
            val full = received ?: return null
            val page = if (mode == HistoryMode.SCROLLBACK && full.events.size > 1) {
                HistoryPage(listOf(full.events.last()), hasMore = true)
            } else full
            HistoryTransfer(page, registration, before, through)
        } else {
            transfers[mode]?.takeIf { it.matches(registration, before, through, transfer, offset) } ?: return null
        }
        transfers.remove(mode)
        val part = try {
            cursor.next()
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: org.json.JSONException) {
            return null
        }
        if (part["done"] == true) return part to cursor.page
        transfers[mode] = cursor
        return part to null
    }

    fun clearHistory(mode: HistoryMode) { transfers.remove(mode) }

    companion object {
        const val MAX_EVENTS = 2048
        const val MAX_BYTES = 512 * 1024
        const val MAX_BASELINE_EVENTS = 256
        const val MAX_BASELINE_BYTES = 256 * 1024
        private const val MAX_LAYOUT_EVENTS = 500
        private const val MAX_LAYOUT_PARTS = 8192

        // Walk the returned batch from the end. Stop before encoding older
        // rows once a message no longer fits. Draft-only drains allocate nothing here.
        private inline fun <T> MutableMap<String, Any?>.addMessageLayout(
            events: List<T>,
            rowFor: (T) -> MessageLayoutRow?,
        ) {
            if (events.isEmpty()) return
            val rows = ArrayList<Map<String, Any>>()
            var remaining = MAX_LAYOUT_PARTS
            for (i in events.lastIndex downTo maxOf(0, events.size - MAX_LAYOUT_EVENTS)) {
                val row = rowFor(events[i]) ?: continue
                val parts = row.parts ?: break // Eligible but oversized.
                if (parts.length > remaining) break
                rows.add(Collections.unmodifiableMap(mapOf("seq" to row.seq, "parts" to parts)))
                remaining -= parts.length
                if (remaining == 0) break
            }
            if (rows.isNotEmpty()) {
                rows.reverse()
                put("messageLayout", Collections.unmodifiableList(rows))
            }
        }

        /** Budget before projecting or prepending. Scrollback can continue from the
         * first returned seq; a one-shot fork lookup must never lose its boundary. */
        fun historyWindow(page: HistoryPage, mode: HistoryMode, session: String): HistoryPage? {
            val budget = CodecPayloadBudget.historyMeter()
            if (!budget.take(session)) return null
            val events = page.events
            for (i in events.indices.reversed()) {
                if (budget.takeEvent(events[i].wire)) continue
                if (mode != HistoryMode.SCROLLBACK || i == events.lastIndex) return null
                return HistoryPage(events.subList(i + 1, events.size), hasMore = true)
            }
            return page
        }

        /** Reusable projection of one history page (`hasMore`, raw `events`,
         * and bounded optional display metadata) without folding loaded history. */
        fun history(page: HistoryPage): Map<String, Any?> = historyMetadata(page).apply {
            put("events", page.events.map { javaValue(it.wire) })
        }

        fun historyMetadata(page: HistoryPage) = linkedMapOf<String, Any?>("hasMore" to page.hasMore).apply {
            val display = assistantDisplay(page.events)
            if (display.isNotEmpty()) put("assistantDisplay", display)
            addMessageLayout(page.events, ::messageLayoutRow)
        }

        private fun messageLayoutRow(event: SessionLogEvent): MessageLayoutRow? {
            val parts = when (event) {
                is UserMessageEvent -> event.message.parts.takeIf { event.isHumanPrompt }
                is AssistantMessageEvent -> event.message.parts
                else -> null
            }
            if (parts.isNullOrEmpty()) return null
            return MessageLayoutRow(event.seq, if (parts.size > MAX_LAYOUT_PARTS) null else encodeLayoutParts(parts))
        }

        private fun encodeLayoutParts(parts: List<Part>): String = buildString(parts.size) {
            for (part in parts) {
                append(when (part) {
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
