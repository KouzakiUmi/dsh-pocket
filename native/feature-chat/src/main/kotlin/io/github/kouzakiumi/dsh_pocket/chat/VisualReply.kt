package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.serialization.json.*
import kotlin.math.roundToInt

/** Only recognised declarative nodes can act. Unrecognised data remains readable as Markdown. */
internal data class VisualReply(val title: String?, val body: ReplyPart, val live: LiveReply? = null)

internal sealed interface ReplyPart {
    data class Group(val row: Boolean, val items: List<ReplyPart>) : ReplyPart
    data class Note(val text: String, val tone: String?, val callout: Boolean = false) : ReplyPart
    data class Metric(val label: String, val value: String, val tone: String?, val caption: String?) : ReplyPart
    data class Rows(val title: String?, val badge: String?, val items: List<Entry>) : ReplyPart
    data class Entry(val label: String, val detail: String? = null, val value: String? = null, val status: String? = null)
    data class Chart(val kind: String, val categories: List<String>, val series: List<Series>,
        val unit: String, val caption: String?, val stacked: Boolean = false, val rightUnit: String = "",
        val minimum: Double? = null, val maximum: Double? = null,
        val trimmedPoints: Boolean = false, val trimmedSeries: Boolean = false) : ReplyPart {
        fun unitFor(line: Series) = if (line.right) rightUnit else unit
        fun label(line: Series, index: Int) = line.at(index)?.let { it.toString().removeSuffix(".0") + unitFor(line) } ?: "—"
    }
    data class Series(val name: String?, val values: List<Double>, val gaps: Set<Int> = emptySet(),
        val line: Boolean = false, val right: Boolean = false) {
        fun at(index: Int): Double? = values[index].takeUnless { index in gaps }
    }
    data class Options(val choices: List<Entry>, val multi: Boolean, val question: String? = null,
        val answer: Set<Int>? = null, val explain: String? = null, val freeText: String? = null) : ReplyPart
    data class Confirm(val yes: String?, val no: String?) : ReplyPart
    data class Checklist(val label: String?, val items: List<Entry>, val checked: Set<Int>) : ReplyPart
    data class Timer(val label: String?, val seconds: Int = 0, val until: Long? = null) : ReplyPart
    data class Table(
        val columns: List<String>, val rows: List<List<String>>, val right: Set<Int>,
        val trimmedColumns: Boolean, val trimmedRows: Boolean,
    ) : ReplyPart
}

internal const val CARD_BYTES = 16_384
internal const val REPLY = "[dsh-ui reply]"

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

internal fun JsonObject.only(vararg names: String) = require(keys.all { it in names })
private fun JsonElement.label(limit: Int = 200): String = checkNotNull(jsonPrimitive.contentOrNull).trim().also {
    require(it.length in 1..limit && it.none { c ->
        c.category == CharCategory.FORMAT || c.isISOControl() && c !in "\r\n\t"
    })
}
private fun JsonObject.value(key: String, limit: Int = 200) = getValue(key).label(limit)
private fun JsonObject.itemsOf(key: String, max: Int) = getValue(key).jsonArray.also { require(it.size in 1..max) }
private fun JsonObject.tone() = get("tone")?.label()?.also { require(it in setOf("good", "warn", "bad", "info")) }

internal fun parseVisualReply(
    block: MarkdownBlock.CodeBlock, model: Boolean = true, changes: JsonObject = JsonObject(emptyMap()),
): VisualReply? {
    if (!block.closed || block.language != "dsh-ui" || !boundedJson(block.code)) return null
    return try {
        val json = Json.parseToJsonElement(block.code)
        val original = if (json is JsonArray) buildJsonObject { put("type", "stack"); put("children", json) }
            else json.jsonObject
        // A chart's top-level data array is shorthand for points/tasks, not a live data object.
        val arrayChart = original["type"] == JsonPrimitive("chart") && original["data"] is JsonArray
        val bound = if (model && !arrayChart) prepareLiveReply(original, changes) else null
        val source = bound ?: original
        val data = if (model && !arrayChart) visualData(source) else null
        val root = if (data == null) source else resolveVisualValues(JsonObject(source - "data" - "calc"), data)
        if ("v" in root) require(root.getValue("v").jsonPrimitive.int in 1..2)
        val title = root["title"]?.label(80)
        var nodes = 0
        fun part(raw: JsonObject, depth: Int): ReplyPart {
            require(++nodes <= 40 && depth <= 6)
            val type = raw.value("type")
            val obj = JsonObject(raw - "type")
            return when (type) {
                in visualInputTypes -> replyInput(type, obj, requireNotNull(data))
                "form" -> {
                    require(model && bound != null)
                    obj.only("children", "submitLabel")
                    val children = obj.itemsOf("children", 16).map { part(it.jsonObject, depth + 1) }
                    ReplyForm(children, obj["submitLabel"]?.label(40)).also { require(it.fields.isNotEmpty()) }
                }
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
                    }, callout = type == "callout")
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
                "chart" -> if (model && (obj["kind"] as? JsonPrimitive)?.content in setOf("scatter", "bubble", "points")) {
                    visualScatter(obj)
                } else if (model) chartDetail(obj) ?: categoryChart(obj, model = true) else categoryChart(obj, model = false)
                "plot" -> visualPlot(obj, requireNotNull(data))
                "table" -> {
                    obj.only("columns", "rows")
                    fun cell(value: JsonElement?, limit: Int) = value?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }?.let { JsonPrimitive(it).label(CARD_BYTES).take(limit) }.orEmpty()
                    val columns = obj.getValue("columns").jsonArray
                    val headers = columns.map {
                        if (it is JsonObject) {
                            it.only("label", "align")
                            cell(it["label"], 40)
                        } else cell(it, 40)
                    }
                    val alignment = columns.map { (it as? JsonObject)?.get("align")?.label() }
                    val rows = obj.getValue("rows").jsonArray.map { row ->
                        row.jsonArray.take(8).map { cell(it, 80) }
                    }
                    visualTable(headers, alignment, rows)
                }
                "checklist" -> {
                    obj.only("label", "title", "items", "options")
                    val checked = mutableSetOf<Int>()
                    val rows = obj.itemsOf(if ("items" in obj) "items" else "options", 30).mapIndexed { i, row ->
                        if (row is JsonPrimitive) ReplyPart.Entry(row.label())
                        else with(row.jsonObject) {
                            only("label", "text", "detail", "done", "checked")
                            if (get("done")?.jsonPrimitive?.boolean == true ||
                                get("checked")?.jsonPrimitive?.boolean == true) checked += i
                            ReplyPart.Entry((get("label") ?: getValue("text")).label(), get("detail")?.label())
                        }
                    }
                    ReplyPart.Checklist((obj["label"] ?: obj["title"])?.label(), rows, checked)
                }
                "timer", "countdown" -> {
                    obj.only("label", "title", "seconds", "duration", "minutes", "until", "to", "date")
                    val label = (obj["label"] ?: obj["title"])?.label()
                    val until = obj["until"] ?: obj["to"] ?: obj["date"]
                    val duration = obj["seconds"] ?: obj["duration"]
                    val amount = duration ?: obj["minutes"]
                    when {
                        type == "countdown" || until != null ->
                            ReplyPart.Timer(label, until = visualTimerDate(requireNotNull(until).label()))
                        amount == null -> ReplyPart.Timer(label)
                        else -> {
                            require(!amount.jsonPrimitive.isString)
                            val value = amount.jsonPrimitive.double.also { require(it.isFinite()) }
                            val seconds = (value.coerceIn(-1.0, 86401.0) * if (duration == null) 60 else 1).roundToInt()
                            require(seconds > 0)
                            ReplyPart.Timer(label, seconds.coerceAtMost(86400))
                        }
                    }
                }
                "options" -> choices(obj)
                "quiz" -> quiz(obj, title.takeIf { depth == 1 })
                "confirm" -> {
                    obj.only("id", "confirmLabel", "cancelLabel")
                    obj["id"]?.label()
                    ReplyPart.Confirm(obj["confirmLabel"]?.label(12), obj["cancelLabel"]?.label(12))
                }
                else -> error("Unsupported component")
            }
        }
        VisualReply(title, part(JsonObject(root - "title" - "v"), 1),
            if (bound != null && data != null) LiveReply(block, data) else null)
    } catch (_: Exception) { null }
}

private val numericCell = Regex("""\s*[¥\x24€£+\-−]?\s*\d[\d,]*(\.\d+)?\s*(%|‰|[A-Za-z]{1,3}|[一-鿿]{1,2})?\s*""")

internal fun visualTable(headers: List<String>, align: List<String?>, input: List<List<String>>): ReplyPart.Table {
    require(headers.isNotEmpty() && input.isNotEmpty())
    val columns = headers.take(8)
    val rows = input.take(50).map { line -> List(columns.size) { line.getOrNull(it).orEmpty() } }
    val right = columns.indices.filterTo(mutableSetOf()) { i ->
        when (align.getOrNull(i)) {
            "end", "right" -> true
            "start", "left" -> false
            else -> rows.any { it[i].isNotEmpty() } && rows.all { it[i].isEmpty() || numericCell.matches(it[i]) }
        }
    }
    return ReplyPart.Table(columns, rows, right, headers.size > 8, input.size > 50)
}

internal fun ReplyPart.expands() = when (this) {
    is ReplyPlot -> true
    is ReplyGraph -> chart !is DetailChart.Gauge
    is ReplyPart.Table -> columns.size > 3 || rows.size > 6
    is ReplyPart.Chart -> kind != "donut" && kind != "gauge"
    else -> false
}

private fun choices(obj: JsonObject): ReplyPart.Options {
    obj.only("options", "id", "multi", "freetext")
    obj["id"]?.label()
    val choices = obj.itemsOf("options", 8).map {
        if (it is JsonPrimitive) ReplyPart.Entry(it.label(80))
        else with(it.jsonObject) {
            only("label", "description")
            ReplyPart.Entry(value("label", 80), get("description")?.label())
        }
    }
    require(choices.distinctBy { flat(it.label) }.size == choices.size)
    val freeText = obj["freetext"]?.jsonPrimitive?.let {
        when {
            it.isString && it.content.isNotBlank() -> it.label()
            !it.isString && it.boolean -> ""
            else -> null
        }
    }
    return ReplyPart.Options(choices, obj["multi"]?.jsonPrimitive?.boolean ?: false, freeText = freeText)
}

/** Source indices refer to the unfiltered array, and text answers to the full label.
 * A correct answer outside the eight visible slots cannot be graded. */
private fun quiz(obj: JsonObject, title: String?): ReplyPart.Options {
    obj.only("question", "text", "title", "options", "answer", "answers", "correct", "explain", "explanation")
    val question = obj.firstValue("question", "text", "title")?.label(CARD_BYTES)?.controlCut(2000) ?: requireNotNull(title)
    val labels = obj.getValue("options").jsonArray.map {
        val label = if (it is JsonObject) {
            it.only("label", "description")
            it["label"]
        } else it
        if (label?.jsonPrimitive?.contentOrNull.isNullOrBlank()) null else label?.label(CARD_BYTES)
    }
    val visible = labels.indices.take(8).filter { labels[it] != null }
    require(visible.size >= 2)
    val answers = requireNotNull(obj.firstValue("answer", "answers", "correct"))
    val correct = (answers as? JsonArray ?: listOf(answers)).mapNotNull { raw ->
        val value = raw.jsonPrimitive
        val index = if (value.isString) labels.indexOf(value.content.trim()) else value.intOrNull ?: -1
        require(index < 8 || labels.getOrNull(index) == null)
        visible.indexOf(index).takeIf { it >= 0 }
    }.toSet()
    require(correct.isNotEmpty())
    val options = visible.map { ReplyPart.Entry(requireNotNull(labels[it]).controlCut(200)) }
    return ReplyPart.Options(options, correct.size > 1, question, correct,
        obj.firstValue("explain", "explanation")?.label(CARD_BYTES)?.controlCut(2000))
}

private fun flat(text: String) = text.replace(Regex("[\\r\\n\\t\\u2028\\u2029]+"), " ").trim()

/** The protocol carries visible labels only. No model-supplied IDs, action values or commands. */
internal fun VisualReply.answer(text: String, other: String? = null): String =
    (listOf(REPLY + (title?.let { " " + flat(it) } ?: "")) +
        listOfNotNull(text, other).map(::flat).filter(String::isNotBlank)).joinToString("\n")

val AssistantChatItem.settledReply: Boolean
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
