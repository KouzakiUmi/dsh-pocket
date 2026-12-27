package io.github.kouzakiumi.dsh_pocket.chat

import kotlinx.serialization.json.*

/** The saved dsh_ui_model.dart accepts JSON comments and trailing commas in model output.
 * Account for the original UTF-8 bytes and bound actual nesting before decoding any tree.
 * Mask comments in place, leaving all strings and their escapes untouched. */
internal fun replyJson(text: String, model: Boolean): JsonElement {
    require(text.length <= CARD_BYTES && text.encodeToByteArray().size <= CARD_BYTES)
    var cleaned: StringBuilder? = null
    fun erase(start: Int, end: Int) {
        val buffer = cleaned ?: StringBuilder(text).also { cleaned = it }
        for (i in start until end) buffer[i] = ' '
    }
    var depth = 0
    var comma = -1
    var i = 0
    while (i < text.length) {
        when (val c = text[i]) {
            ' ', '\r', '\n', '\t' -> Unit
            '"' -> {
                comma = -1
                i++
                while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
                require(i < text.length)
            }
            '/' -> {
                require(model)
                val start = i
                i = when (text.getOrNull(i + 1)) {
                    '/' -> text.indexOfAny(charArrayOf('\r', '\n'), i + 2).takeIf { it >= 0 } ?: text.length
                    '*' -> text.indexOf("*/", i + 2).also { require(it >= 0) } + 2
                    else -> error("Unexpected slash")
                }
                erase(start, i)
                continue
            }
            ',' -> comma = i
            else -> {
                if (c == '[' || c == '{') require(++depth <= 18)
                if (c == ']' || c == '}') {
                    require(--depth >= 0)
                    if (model && comma >= 0) erase(comma, comma + 1)
                }
                comma = -1
            }
        }
        i++
    }
    require(depth == 0)
    val raw = Json.parseToJsonElement(cleaned?.toString() ?: text)
    return if (model) unwrapItems(raw) else raw
}

// Some providers return XML-style lists, including nested {"item":{"item":[...]}}.
// Literal card data, formulas and bound input values must retain their own keys.
private fun unwrapItems(raw: JsonElement): JsonElement {
    if (raw is JsonArray) return JsonArray(raw.map(::unwrapItems))
    if (raw !is JsonObject) return raw
    if (raw.size == 1 && "item" in raw) {
        val item = unwrapItems(raw.getValue("item"))
        return if (item is JsonArray) item else raw
    }
    val metric = raw["type"] == JsonPrimitive("metric")
    return JsonObject(raw.mapValues { (key, value) ->
        when {
            // Only coerce a literal before binding. A formula may have chosen fixed digits.
            metric && key == "value" && value is JsonPrimitive && value.isString ->
                value.content.trim().toDoubleOrNull()?.takeIf(Double::isFinite)?.let { JsonPrimitive(it) } ?: value
            key == "data" || key == "calc" || key == "value" -> value
            else -> unwrapItems(value)
        }
    })
}
