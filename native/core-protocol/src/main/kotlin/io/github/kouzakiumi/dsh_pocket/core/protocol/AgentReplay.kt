package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One ordered watch handshake. The first frame owns all metadata, including current permissions. */
internal class AgentReplay {
    private var header: JsonObject? = null
    private val events = mutableListOf<JsonObject>()
    private var fragment: StringBuilder? = null
    private var remaining = MAX_HISTORY_UNITS

    fun accept(frame: JsonObject): JsonObject? {
        val first = header
        val more = frame.agentBoolean("replayMore") ?: invalid()
        val batch = frame["events"] as? JsonArray ?: invalid()
        if (first == null) {
            // Desktop replies with the attachment itself, Remote adds op=attached.
            if (("op" in frame && frame.agentString("op") != "attached") ||
                frame.agentString("instanceId").isNullOrBlank() || "replayFragment" in frame) invalid()
            header = JsonObject(frame - "events" - "replayMore")
        } else if (frame.agentString("op") != "events" || frame["key"] != first["key"] ||
            frame["instanceId"] != first["instanceId"]) invalid()

        if ("replayFragment" in frame) {
            if (batch.isNotEmpty()) invalid()
            appendFragment(frame["replayFragment"] as? JsonObject ?: invalid())
        } else {
            if (fragment != null || (first != null && batch.isEmpty() && more)) invalid()
            for (entry in batch) {
                val event = entry as? JsonObject ?: invalid()
                reserve(units(event))
                events.add(event)
            }
        }
        if (more) return null
        if (fragment != null) invalid()
        return JsonObject(checkNotNull(header) + ("events" to JsonArray(events)))
    }

    private fun appendFragment(part: JsonObject) {
        val text = part.agentString("text")?.takeIf { it.isNotEmpty() } ?: invalid()
        val done = part.agentBoolean("done") ?: invalid()
        val pending = fragment ?: StringBuilder().also { fragment = it }
        // Both ends measure offsets in UTF-16 code units. Never splice at a missing or repeated offset.
        if (part.agentInt("offset") != pending.length) invalid()
        reserve(text.length.toLong(), pending.length)
        pending.append(text)
        if (done) {
            val event = try {
                Json.parseToJsonElement(pending.toString()) as? JsonObject ?: invalid()
            } catch (_: IllegalArgumentException) {
                invalid()
            }
            fragment = null
            events.add(event)
        }
    }

    private fun reserve(size: Long, prefix: Int = 0) {
        if (size + prefix > MAX_EVENT_UNITS) throw DshProtocolException("Agent history event exceeds 16 MiB")
        if (events.size >= MAX_EVENTS || size > remaining) {
            throw DshProtocolException("Agent history exceeds 20,000 events or 64 MiB")
        }
        remaining -= size
    }

    // The host limits UTF-8 bytes. Bound decoded units too, without re-encoding the retained log.
    private fun units(value: JsonElement): Long = when (value) {
        is JsonPrimitive -> value.content.length.toLong() + if (value.isString) 2L else 0L
        is JsonObject -> 2L + (value.size - 1).coerceAtLeast(0) + value.entries.sumOf { (key, item) ->
            key.length + 3L + units(item)
        }
        is JsonArray -> 2L + (value.size - 1).coerceAtLeast(0) + value.sumOf { units(it) }
    }

    private fun invalid(): Nothing = throw DshProtocolException("Incomplete or mismatched Agent history")

    private companion object {
        const val MAX_EVENTS = 20_000
        const val MAX_EVENT_UNITS = 16 * 1024 * 1024
        const val MAX_HISTORY_UNITS = 64L * 1024 * 1024
    }
}
