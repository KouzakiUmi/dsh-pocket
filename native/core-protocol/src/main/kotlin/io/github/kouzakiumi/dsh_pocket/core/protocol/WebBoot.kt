package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Mirrors client_inventory_api.dart. Treat the authenticated index as text, never execute JS. */
internal object WebBoot {
    const val MAX_BYTES = 4 * 1024 * 1024
    private val assignment = Regex("""(?:globalThis|window|self)\s*(?:\.\s*__DSH_BOOT__|\[\s*(["'])__DSH_BOOT__\1\s*])\s*=\s*""")

    fun release(html: String): JsonPrimitive? {
        if (html.length > MAX_BYTES) return null
        for (match in assignment.findAll(html)) {
            val start = match.range.last + 1
            val end = objectEnd(html, start) ?: continue
            val graph = try {
                Json.parseToJsonElement(html.substring(start, end)) as? JsonObject
            } catch (_: IllegalArgumentException) {
                null
            } ?: continue
            if (graph["entries"] !is JsonArray) continue
            val version = (graph["release"] as? JsonObject)?.get("version") as? JsonPrimitive
            return version?.takeIf { it.isString && it.content.isNotEmpty() }
        }
        return null
    }

    private fun objectEnd(text: String, start: Int): Int? {
        if (text.getOrNull(start) != '{') return null
        var depth = 0
        var quoted = false
        var i = start
        while (i < text.length) {
            val ch = text[i++]
            if (quoted) {
                when (ch) {
                    '\\' -> i++
                    '"' -> quoted = false
                    '\n', '\r' -> return null
                }
            } else when (ch) {
                '"' -> quoted = true
                '{', '[' -> if (++depth > 128) return null
                '}', ']' -> if (--depth == 0) return i
                '<' -> return null
            }
        }
        return null
    }
}
