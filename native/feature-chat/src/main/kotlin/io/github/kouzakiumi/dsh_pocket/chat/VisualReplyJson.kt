package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewLabeledValue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiBytesLimit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiEmptyCode
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiExpectedObject
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiInvalid
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiResendMessage
import kotlinx.serialization.json.*

/** The saved dsh_ui_model.dart accepts JSON comments and trailing commas in model output.
 * Account for the original UTF-8 bytes and bound actual nesting before decoding any tree.
 * Mask comments in place, leaving all strings and their escapes untouched. */
internal fun replyJson(text: String, model: Boolean): JsonElement {
    require(text.length <= CARD_BYTES && text.encodeToByteArray().size <= CARD_BYTES)
    return decodeReplyJson(text, model)
}

private fun decodeReplyJson(text: String, model: Boolean): JsonElement {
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

// The third-party genui dialect shares the fence name. It does not accept dsh-ui corrections.
private val genuiTypes = setOf(
    "col", "grid", "card", "carousel", "divider", "spacer", "arrow", "hero", "stat", "badge", "progress",
    "list", "table", "keyvalue", "avatar", "image", "image-group", "audio", "video", "timeline", "file-tree",
    "breadcrumb", "diff", "json", "code", "icon", "blocks", "plot", "echart", "button", "input", "select",
    "checkbox", "radio", "switch", "slider", "textarea", "tabs", "accordion", "copy", "link", "submit", "svg",
    "mermaid", "diagram", "scene3d", "quiz", "map",
)

private fun isGenui(raw: JsonElement?): Boolean {
    fun type(node: JsonElement) = ((node as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull
    if (raw is JsonArray) return raw.any { type(it)?.let(genuiTypes::contains) == true }
    if (raw !is JsonObject || raw["v"] == JsonPrimitive(2)) return false
    val name = type(raw) ?: return raw["items"] is JsonArray
    return name in genuiTypes || when (name) {
        "text", "callout" -> (raw["content"] as? JsonPrimitive)?.isString == true && raw["text"] == null
        "row" -> raw["items"] is JsonArray && raw["children"] == null
        "steps" -> raw["steps"] is JsonArray && raw["items"] == null
        "chart" -> raw["data"] is JsonArray && raw["categories"] == null
        else -> false
    }
}

/** Only called for a closed, rejected model card. Keep parser errors and all model data off the wire. */
internal fun visualRepairPrompt(source: String, s: L10n): String? {
    val bytes = source.encodeToByteArray().size
    // The wider panel limit only applies to dialect recognition, never to rendering a model card.
    val raw = if (bytes > 32_768) null else try {
        decodeReplyJson(source, model = true)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
    if (isGenui(raw)) return null
    val issue = when {
        bytes > CARD_BYTES -> s.viewUiBytesLimit(bytes.toLong(), CARD_BYTES.toLong())
        source.isBlank() -> s.viewUiEmptyCode
        raw is JsonPrimitive -> s.viewUiExpectedObject
        else -> s.viewUiInvalid
    }
    return s.viewUiResendMessage(s.viewLabeledValue("view", issue))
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
