package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.serialization.json.*
import kotlin.math.abs

/** Static subset of the cards taught by GuestSetup. Unsupported input stays in the Markdown fence. */
internal data class VisualReply(val title: String?, val body: ReplyPart)

internal sealed interface ReplyPart {
    data class Group(val row: Boolean, val items: List<ReplyPart>) : ReplyPart
    data class Note(val text: String, val tone: String?) : ReplyPart
    data class Metric(val label: String, val value: String, val tone: String?, val caption: String?) : ReplyPart
    data class Rows(val title: String?, val badge: String?, val items: List<Entry>) : ReplyPart
    data class Entry(val label: String, val detail: String? = null, val value: String? = null, val status: String? = null)
    data class Chart(val kind: String, val categories: List<String>, val series: List<Series>,
        val unit: String, val caption: String?) : ReplyPart
    data class Series(val name: String?, val values: List<Double>)
    data class Options(val choices: List<Entry>, val multi: Boolean, val question: String? = null,
        val answer: Set<Int>? = null, val explain: String? = null) : ReplyPart
    data class Confirm(val yes: String?, val no: String?) : ReplyPart
}

private const val CARD_BYTES = 16_384
private const val REPLY = "[dsh-ui reply]"

// Bound nesting before building the JSON tree, including discarded or unknown keys.
private fun boundedJson(text: String): Boolean {
    if (text.length > CARD_BYTES || text.encodeToByteArray().size > CARD_BYTES) return false
    var depth = 0
    var string = false
    var escape = false
    for (c in text) when {
        escape -> escape = false
        c == '\\' && string -> escape = true
        c == '"' -> string = !string
        !string && (c == '[' || c == '{') -> if (++depth > 18) return false
        !string && (c == ']' || c == '}') -> if (--depth < 0) return false
    }
    return !string && depth == 0
}

private fun JsonObject.only(vararg names: String) = require(keys.all { it in names })
private fun JsonElement.label(limit: Int = 200): String = checkNotNull(jsonPrimitive.contentOrNull).trim().also {
    require(it.length in 1..limit && it.none { c ->
        c.category == CharCategory.FORMAT || c.isISOControl() && c !in "\r\n\t"
    })
}
private fun JsonObject.value(key: String, limit: Int = 200) = getValue(key).label(limit)
private fun JsonObject.itemsOf(key: String, max: Int) = getValue(key).jsonArray.also { require(it.size in 1..max) }
private fun JsonObject.tone() = get("tone")?.label()?.also { require(it in setOf("good", "warn", "bad", "info")) }

internal fun parseVisualReply(block: MarkdownBlock.CodeBlock): VisualReply? {
    if (!block.closed || block.language != "dsh-ui" || !boundedJson(block.code)) return null
    return try {
        val json = Json.parseToJsonElement(block.code)
        val root = if (json is JsonArray) buildJsonObject { put("type", "stack"); put("children", json) }
            else json.jsonObject
        if ("v" in root) require(root.getValue("v").jsonPrimitive.int in 1..2)
        val title = root["title"]?.label(80)
        var nodes = 0
        fun part(raw: JsonObject, depth: Int): ReplyPart {
            require(++nodes <= 40 && depth <= 6)
            val type = raw.value("type")
            val obj = JsonObject(raw - "type")
            return when (type) {
                "stack", "row" -> {
                    obj.only("children")
                    ReplyPart.Group(type == "row", obj.itemsOf("children", 16).map { part(it.jsonObject, depth + 1) })
                }
                "text", "callout" -> {
                    obj.only("text", "tone", "muted")
                    ReplyPart.Note(obj.value("text", 2000), obj.tone() ?: when {
                        type == "callout" -> "info"
                        obj["muted"]?.jsonPrimitive?.boolean == true -> "muted"
                        else -> null
                    })
                }
                "metric" -> {
                    obj.only("label", "value", "tone", "caption")
                    ReplyPart.Metric(obj.value("label"), obj.value("value"), obj.tone(), obj["caption"]?.label())
                }
                "list", "steps" -> {
                    obj.only("items")
                    val steps = type == "steps"
                    ReplyPart.Rows(null, null, obj.itemsOf("items", if (steps) 12 else 16).map {
                        if (it is JsonPrimitive) ReplyPart.Entry(it.label(), status = if (steps) "todo" else null)
                        else with(it.jsonObject) {
                            if (steps) {
                                only("label", "status", "detail")
                                val status = get("status")?.label() ?: "todo"
                                require(status in setOf("done", "current", "todo", "failed"))
                                ReplyPart.Entry(value("label"), get("detail")?.label(), status = status)
                            } else {
                                only("title", "subtitle", "trailing")
                                ReplyPart.Entry(value("title"), get("subtitle")?.label(), get("trailing")?.label())
                            }
                        }
                    })
                }
                "compare" -> {
                    obj.only("items")
                    ReplyPart.Group(false, obj.itemsOf("items", 4).also { require(it.size >= 2) }.map {
                        with(it.jsonObject) {
                            only("title", "badge", "rows")
                            ReplyPart.Rows(value("title", 80), get("badge")?.label(), itemsOf("rows", 8).map { row ->
                                val cells = row.jsonArray
                                require(cells.size == 2)
                                ReplyPart.Entry(cells[0].label(40), value = cells[1].label(80))
                            })
                        }
                    })
                }
                "chart" -> chart(obj)
                "options", "quiz" -> choices(obj, type == "quiz")
                "confirm" -> {
                    obj.only("id", "confirmLabel", "cancelLabel")
                    obj["id"]?.label()
                    ReplyPart.Confirm(obj["confirmLabel"]?.label(12), obj["cancelLabel"]?.label(12))
                }
                else -> error("Unsupported component")
            }
        }
        VisualReply(title, part(JsonObject(root - "title" - "v"), 1))
    } catch (_: Exception) { null }
}

private fun chart(obj: JsonObject): ReplyPart.Chart {
    obj.only("kind", "categories", "series", "unit", "caption")
    val kind = obj.value("kind")
    require(kind in setOf("bar", "hbar", "line", "area", "donut"))
    val labels = obj.itemsOf("categories", 60).map { it.label(80) }
    val data = obj.itemsOf("series", if (kind == "donut") 1 else 6).map {
        with(it.jsonObject) {
            only("name", "values")
            val points = itemsOf("values", 60).map { point ->
                point.jsonPrimitive.double.also { n -> require(n.isFinite() && abs(n) <= 1e15) }
            }
            require(points.size == labels.size)
            if (kind == "donut") require(points.all { it >= 0 } && points.sum() > 0)
            ReplyPart.Series(get("name")?.label(80), points)
        }
    }
    return ReplyPart.Chart(kind, labels, data, obj["unit"]?.label(40).orEmpty(), obj["caption"]?.label())
}

private fun choices(obj: JsonObject, quiz: Boolean): ReplyPart.Options {
    if (quiz) obj.only("question", "options", "answer", "explain")
    else {
        obj.only("options", "id", "multi")
        obj["id"]?.label()
    }
    val choices = obj.itemsOf("options", 8).map {
        if (it is JsonPrimitive) ReplyPart.Entry(it.label(80))
        else with(it.jsonObject) {
            only("label", "description")
            ReplyPart.Entry(value("label", 80), get("description")?.label())
        }
    }
    require(choices.distinctBy { flat(it.label) }.size == choices.size)
    if (!quiz) return ReplyPart.Options(choices, obj["multi"]?.jsonPrimitive?.boolean ?: false)
    val answer = obj.getValue("answer")
    val correct = (answer as? JsonArray ?: listOf(answer)).map { value ->
        if (value.jsonPrimitive.isString) choices.indexOfFirst { it.label == value.label() } else value.jsonPrimitive.int
    }.toSet()
    require(correct.isNotEmpty() && correct.all { it in choices.indices })
    return ReplyPart.Options(choices, correct.size > 1, obj.value("question", 2000), correct, obj["explain"]?.label(2000))
}

private fun flat(text: String) = text.replace(Regex("[\\r\\n\\t\\u2028\\u2029]+"), " ").trim()

/** The protocol carries visible labels only. No model-supplied IDs, action values or commands. */
internal fun VisualReply.answer(text: String): String =
    REPLY + (title?.let { " " + flat(it) } ?: "") + "\n" + flat(text)

internal val AssistantChatItem.settledReply: Boolean
    get() = seq != null && !streaming && !interrupted && !screenLine

internal fun ChatScreenState.answerableReply(): AssistantChatItem? {
    if (connection != ChatConnectionState.Connected || !sessionReady || busy || running || stopping ||
        pendingRequests.isNotEmpty() || continuedQuestions.isNotEmpty()) return null
    return (items.lastOrNull { it is AssistantChatItem || it is UserChatItem } as? AssistantChatItem)
        ?.takeIf { it.settledReply }
}

internal fun appendVisualAnswer(draft: String, answer: String): String? {
    if (!answer.startsWith(REPLY) || draft.trimStart().startsWith('/') || draft.endsWith(answer)) return null
    return if (draft.isBlank()) answer else "$draft\n\n$answer"
}
