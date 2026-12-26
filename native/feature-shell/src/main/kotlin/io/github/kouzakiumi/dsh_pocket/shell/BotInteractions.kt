package io.github.kouzakiumi.dsh_pocket.shell

import kotlinx.serialization.json.*

internal class BotProcessChanged : Exception()

/** A new DS Bot process can reuse a bot, part and even the pending card id. */
internal fun JsonObject.sameBotBoot(other: JsonObject): Boolean =
    this["api"] == JsonPrimitive(1) && other["api"] == JsonPrimitive(1) &&
        textValue("boot").orEmpty() == other.textValue("boot").orEmpty()

internal fun JsonObject.memoryEnabled() = get("memory") != JsonPrimitive(false)

internal fun JsonObject.canEditBotMemory() = "memory-edit" in ids("capabilities")

internal suspend fun BotClient.checkedBotState(
    expected: JsonObject, address: BotAddress?, locale: String, currentTarget: () -> Boolean,
): Pair<JsonObject, JsonObject> {
    val hello = hello()
    if (!expected.sameBotBoot(hello)) throw BotProcessChanged()
    check(currentTarget() && hello.textValue("readOnly") == null && expected.textValue("readOnly") == null)
    val state = state(locale)
    check(currentTarget() && state.textValue("readOnly") == null &&
        (address == null || state.addressFor(address.id, address.room) == address))
    return hello to state
}

internal data class BotMemoryView(val summary: String?, val entries: List<JsonObject>)

internal suspend fun BotClient.readBotMemory(address: BotAddress): BotMemoryView {
    val view = call("memory-view", buildJsonObject { put(address.key, address.id) }) as JsonObject
    check(view["entries"] is JsonArray)
    return BotMemoryView((view["summary"] as? JsonObject)?.textValue("text")?.trim()?.takeIf { it.isNotEmpty() },
        view.rows("entries").filter { !it.textValue("text").isNullOrBlank() })
}

internal data class BotMemoryChange(val entry: JsonObject?, val next: String?) {
    val endpoint = when {
        entry == null -> "memory-add"
        next == null -> "memory-forget"
        else -> "memory-edit"
    }

    fun payload(address: BotAddress, live: BotMemoryView, canEdit: Boolean): JsonObject {
        require(entry != null || next != null)
        require(next == null || canEdit && next.isNotBlank() && next.codePointCount(0, next.length) <= 300)
        return buildJsonObject {
            put(address.key, address.id)
            if (entry != null) {
                val scope = entry.textValue("scope") ?: "own"
                val topic = entry.textValue("topic")
                val text = checkNotNull(entry.textValue("text"))
                require(text.isNotBlank() && text != next && scope in setOf("own", "team", "group"))
                // The wire address is (scope, topic, text), never the row's display index.
                check(live.entries.singleOrNull {
                    (it.textValue("scope") ?: "own") == scope && it.textValue("topic") == topic &&
                        it.textValue("text") == text
                } == entry)
                put("scope", scope)
                put("topic", topic)
                put("text", text)
            }
            if (next != null) put(if (entry == null) "text" else "next", next)
        }
    }
}

internal suspend fun BotClient.changeBotMemory(
    address: BotAddress, expected: JsonObject, before: BotMemoryView, change: BotMemoryChange,
    locale: String, currentTarget: () -> Boolean,
) {
    val fresh = readBotMemory(address)
    check(currentTarget() && fresh == before)
    val (hello, state) = checkedBotState(expected, address, locale, currentTarget)
    check(hello.memoryEnabled() && state.memoryEnabled() && currentTarget())
    call(change.endpoint, change.payload(address, fresh, expected.canEditBotMemory() && hello.canEditBotMemory()))
}

internal data class BotPending(val question: Boolean, val raw: JsonObject) {
    fun request(address: BotAddress, answer: JsonObject?): Pair<String, JsonObject> {
        require(!address.room)
        val endpoint = when {
            question && answer == null -> "dismiss-question"
            question -> "answer-question"
            answer == null -> "dismiss-view"
            else -> "view-reply"
        }
        return endpoint to buildJsonObject {
            put("sessionId", checkNotNull(address.part))
            if (answer != null) {
                put(if (question) "questionId" else "viewId", checkNotNull(raw.textValue("id")))
                if (question) put("answer", answer) else {
                    val control = checkNotNull(parseBotView(raw)?.control)
                    put("action", checkNotNull(control.textValue("id")))
                    put("values", answer)
                }
            }
        }
    }
}

internal fun BotAddress.pending(state: JsonObject): BotPending? {
    if (room || part.isNullOrBlank() || state.addressFor(id, false) != this) return null
    for (kind in listOf("questions", "views")) {
        val entries = state[kind] as? JsonObject ?: continue
        val row = (entries[part] ?: entries[id]) as? JsonObject ?: continue
        if (row.textValue("id").isNullOrBlank()) return null
        return BotPending(kind == "questions", row)
    }
    return null
}

internal data class BotView(
    val lines: List<JsonObject>, val choices: List<JsonObject>, val control: JsonObject?,
)

internal fun JsonObject.botChoiceValue(): JsonPrimitive? =
    ((get("value")?.takeUnless { it == JsonNull } ?: get("label")) as? JsonPrimitive)?.takeIf {
        it.isString || it.booleanOrNull != null || it.doubleOrNull?.isFinite() == true
    }

internal fun JsonObject.choiceDefault() = botChoiceValue()?.takeIf { get("value") != null && get("value") != JsonNull }
    ?: rows("options").firstOrNull()?.botChoiceValue()

/** Only accept the same complete, static subset as Flutter's BotViewCard. Never submit
 * the visible fragment of an unsupported formula or a partially rendered form. */
internal fun parseBotView(raw: JsonObject): BotView? {
    val view = raw["view"] as? JsonObject ?: return null
    val lines = mutableListOf<JsonObject>()
    val choices = mutableListOf<JsonObject>()
    var control: JsonObject? = null
    var budget = 512
    fun safe(value: JsonElement, depth: Int): Boolean {
        if (--budget < 0 || depth > 20) return false
        return when (value) {
            is JsonArray -> value.all { safe(it, depth + 1) }
            is JsonObject -> "=" !in value && (value["let"] == null || value["let"] == JsonNull ||
                value["let"] == JsonObject(emptyMap())) && value.values.all { safe(it, depth + 1) }
            else -> true
        }
    }
    fun JsonObject.missing(key: String) = get(key) == null || get(key) == JsonNull
    fun JsonObject.optional(key: String) = missing(key) || textValue(key) != null
    fun JsonObject.list(key: String): List<JsonObject>? {
        val rawList = get(key) as? JsonArray ?: return null
        return rows(key).takeIf { it.size == rawList.size }
    }
    fun visit(node: JsonObject, depth: Int): Boolean {
        if (depth > 6) return false
        val type = node.textValue("type")
        val id = node.textValue("id")
        when (type) {
            "stack", "row" -> return node.list("children")?.all { visit(it, depth + 1) } == true
            "text" -> if (node.textValue("text") == null) return false
            "metric" -> if (node.textValue("label") == null || node.missing("value") ||
                node.botChoiceValue() == null || !node.missing("caption")) return false
            "progress" -> {
                val percent = node["percent"] as? JsonPrimitive ?: return false
                if (percent.isString || percent.doubleOrNull?.isFinite() != true || !node.optional("label") ||
                    !node.missing("value") || !node.missing("max") || !node.missing("valueLabel")) return false
            }
            "choice" -> {
                val options = node.list("options") ?: return false
                val labels = options.map { it.textValue("label") }
                val values = options.map { it.botChoiceValue() }
                val default = node["value"]?.takeUnless { it == JsonNull }
                if (id.isNullOrBlank() || choices.any { it.textValue("id") == id } || node.textValue("label") == null ||
                    options.isEmpty() || labels.any { it.isNullOrBlank() } || labels.distinct().size != labels.size ||
                    null in values || values.distinct().size != values.size ||
                    (default != null && values.none { it == default })) return false
                choices.add(node)
                return true
            }
            "submit", "options", "confirm", "form" -> {
                if (id.isNullOrBlank()) return false
                when (type) {
                    "submit" -> if (!node.optional("label")) return false
                    "confirm" -> if (!node.optional("confirmLabel") || !node.optional("cancelLabel")) return false
                    "options" -> {
                        val items = node.list("options") ?: return false
                        if (items.isEmpty() || items.any { it.textValue("label") == null || !it.optional("description") }) return false
                    }
                    "form" -> {
                        val fields = node.list("fields") ?: return false
                        if (!node.optional("submitLabel") || fields.any { it.textValue("id").isNullOrBlank() ||
                            it.textValue("label") == null || !it.optional("placeholder") } ||
                            fields.distinctBy { it.textValue("id") }.size != fields.size) return false
                    }
                }
                if (control == null) control = node
                return true
            }
            else -> return false
        }
        lines.add(node)
        return true
    }
    return if (safe(view, 0) && visit(view, 0)) BotView(lines, choices, control) else null
}
