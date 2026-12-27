package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.round
import kotlinx.serialization.json.*

internal val pluginInputTypes = setOf(
    "textField", "number", "stepper", "toggle", "slider", "select", "segmented", "chips", "date", "time", "rating",
)
private val controlContainers = setOf("form", "tabs", "collapsible", "accordion", "carousel", "timeline", "grid")
internal val pluginComponents = (listOf(
    "stack", "row", "text", "metric", "keyValue", "divider", "progress", "badge", "tag", "spacer", "actions",
    "list", "table", "codeBlock", "emptyState", "chart", "compare", "steps", "callout", "options", "confirm",
    "image", "avatar", "gallery",
) + pluginInputTypes + controlContainers).joinToString(",")
private val reservedRoles = setOf("system", "approval", "authorization", "permission", "dialog")
private val fieldSegment = Regex("[A-Za-z_][A-Za-z0-9_-]{0,63}")
private val readSegment = Regex("""\.([^.\[\]]+)|\[(\d+)]""")

internal fun writablePath(bind: String): Boolean {
    if (bind.length > 256 || !bind.startsWith("data.")) return false
    val parts = bind.drop(5).split('.')
    return parts.size <= 16 && parts.all {
        fieldSegment.matches(it) && it != "__proto__" && it != "prototype" && it != "constructor"
    }
}

internal fun JsonElement.lookupPluginValue(path: String): JsonElement? {
    if (!path.startsWith("data") || path.length > 2048) return null
    var at = 4
    var value = this
    var depth = 0
    while (at < path.length && ++depth <= 16) {
        val part = readSegment.matchAt(path, at) ?: return null
        val key = part.groupValues[1].ifEmpty { part.groupValues[2] }
        value = when (value) {
            is JsonObject -> value[key]
            is JsonArray -> value.getOrNull(key.toIntOrNull() ?: return null)
            else -> null
        } ?: return null
        at = part.range.last + 1
    }
    return value.takeIf { at == path.length && it != JsonNull }
}

internal fun JsonElement?.panelText(limit: Int = 2000): String? =
    (this as? JsonPrimitive)?.contentOrNull?.pluginCut(limit)

internal fun JsonElement?.panelNumber(default: Double = 0.0): Double =
    (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && abs(it) <= 1e12 } ?: default

internal fun Double.panelNumberText() = if (this == toLong().toDouble()) toLong().toString() else toString()

internal data class PluginControlAction(val id: String, val args: JsonObject)

/** Resolve only read-only leaves. Never treat a value supplied by live data as another template. */
internal fun ControlNode.displayValues(data: JsonElement): JsonObject {
    var remaining = 32768
    fun render(element: JsonElement, depth: Int): JsonElement {
        check(depth <= 16 && --remaining >= 0)
        val path = (element as? JsonObject)?.takeIf { it.size == 1 }?.field("$")
        if (path != null) {
            val result = data.lookupPluginValue(path) ?: JsonNull
            remaining -= result.toString().length
            check(remaining >= 0)
            return result
        }
        return when (element) {
            is JsonObject -> JsonObject(element.mapValues { render(it.value, depth + 1) })
            is JsonArray -> JsonArray(element.map { render(it, depth + 1) })
            else -> element
        }
    }
    val resolved = runCatching { render(raw, 0).jsonObject }.getOrNull()
    return JsonObject(resolved.orEmpty() + ("type" to JsonPrimitive(type)))
}

internal fun JsonElement?.controlAction(data: JsonElement): PluginControlAction? {
    val raw = this as? JsonObject
    val id = (raw?.field("id") ?: presetString())?.takeIf(pluginActionName::matches) ?: return null
    // Only argument values may be bound. A remote snapshot is never reinterpreted as a view or an action id.
    var budget = 1024
    fun resolve(input: JsonElement, depth: Int): JsonElement {
        require(depth <= 16 && --budget >= 0)
        val bind = (input as? JsonObject)?.takeIf { it.size == 1 }?.field("$")
        if (bind != null) {
            val value = data.lookupPluginValue(bind) ?: JsonNull
            budget -= value.toString().toByteArray().size
            require(budget >= 0)
            return value
        }
        return when (input) {
            is JsonObject -> JsonObject(input.mapValues { resolve(it.value, depth + 1) })
            is JsonArray -> JsonArray(input.map { resolve(it, depth + 1) })
            else -> input
        }
    }
    val args = raw?.get("args") ?: JsonObject(emptyMap())
    val evaluated = runCatching { resolve(args, 0) as? JsonObject }.getOrNull() ?: return null
    if (evaluated.toString().toByteArray().size > 1024) return null
    return PluginControlAction(id, evaluated)
}

internal data class ControlNode(
    val path: String, val type: String, val raw: JsonObject, val children: List<ControlNode> = emptyList(),
    val error: String? = null,
) {
    val bind = raw.field("bind")
    val readOnly = raw.flag("readOnly") || bind == null
    val number = type in setOf("stepper", "number", "slider", "rating")
    val range = type == "slider" && raw.flag("range")
    val multi = type == "chips" && raw.flag("multi")
    val min = if (type == "rating") 0.0 else raw["min"].panelNumber(if (type in listOf("stepper", "number")) -1e9 else 0.0)
    val max = if (type == "rating") raw["max"].panelNumber(5.0).toInt().coerceIn(1, 10).toDouble()
        else raw["max"].panelNumber(if (type in listOf("stepper", "number")) 1e9 else 100.0)
    val step = raw["step"].panelNumber(1.0)
    val maxLength = raw["maxLength"].panelNumber(256.0).toInt().coerceIn(1, 2000)
    val minLength = raw["minLength"].panelNumber().toInt().coerceIn(0, maxLength)
    val lines = raw["maxLines"].panelNumber(if (raw.flag("multiline")) 4.0 else 1.0).toInt().coerceIn(1, 8)
    val fields: List<ControlNode> get() =
        if (type in pluginInputTypes && !readOnly && error == null) listOf(this) else children.flatMap { it.fields }

    fun defaultValue(): JsonElement = when {
        type == "toggle" -> JsonPrimitive(false)
        multi -> JsonArray(emptyList())
        range -> JsonArray(listOf(JsonPrimitive(min), JsonPrimitive(max)))
        number && type != "number" && max > min -> JsonPrimitive(0.0.coerceIn(min, max))
        else -> JsonPrimitive("")
    }

    fun options(data: JsonElement): List<Pair<String, String>> {
        val list = raw["options"]
        val path = (list as? JsonObject)?.takeIf { it.size == 1 }?.field("$")
        val array = (if (path == null) list else data.lookupPluginValue(path)) as? JsonArray ?: return emptyList()
        return array.take(24).mapNotNull {
            val label = (it.presetString() ?: (it as? JsonObject)?.field("label"))?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val value = (it as? JsonObject)?.field("value") ?: label
            if (value.length > 200) null else label.pluginCut(80) to value
        }.distinctBy { it.second }
    }

    fun validate(value: JsonElement, data: JsonElement, s: L10n): String? {
        val text = value.presetString()
        if (value == JsonNull || text?.isBlank() == true || value is JsonArray && value.isEmpty()) {
            return if (raw.flag("required")) s.plugInputRequired else null
        }
        if (number) {
            val numbers = if (range) {
                if (value !is JsonArray || value.size != 2) return s.plugInputInvalidValue
                value.toList()
            } else listOf(value)
            val parsed = numbers.map {
                val n = (it as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) ?: return s.plugInputNumber
                if (n !in min..max) return s.plugInputBounds(min.panelNumberText(), max.panelNumberText())
                if (type == "rating" && n != round(n)) return s.plugInputInvalidValue
                n
            }
            if (range && parsed.first() > parsed.last()) return s.plugInputInvalidValue
        }
        if (text != null) {
            if (text.codePointCount(0, text.length) !in minLength..maxLength) {
                return s.plugInputLength(minLength.toLong(), maxLength.toLong())
            }
            val pattern = raw.field("pattern")
            if (pattern != null && controlPatterns[pattern]?.matches(text) != true) return s.plugInputPattern
        }
        when (type) {
            "textField" -> if (text == null) return s.plugInputInvalidValue
            "toggle" -> if (value.presetFlag() == null) return s.plugInputInvalidValue
            "date" -> {
                val date = inputDate(text) ?: return s.plugInputDate
                if (date < (inputDate(raw.field("minDate")) ?: date) || date > (inputDate(raw.field("maxDate")) ?: date))
                    return s.plugInputDate
            }
            "time" -> if (text == null || text.length != 5 || runCatching { LocalTime.parse(text) }.isFailure) return s.plugInputTime
            "select", "segmented", "chips" -> {
                val selected = if (multi) value as? JsonArray ?: return s.plugInputInvalidValue else listOf(value)
                val keys = options(data).map { it.second }.toSet()
                if (selected.any { it.presetString() !in keys }) return s.plugInputInvalidValue
            }
        }
        return null
    }

    fun submitted(value: JsonElement) = if (number && value.presetString() != null)
        value.presetString()?.toDoubleOrNull()?.takeIf(Double::isFinite)?.let { JsonPrimitive(it) } ?: JsonNull else value
}

internal fun inputDate(raw: String?) = raw?.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    ?.takeIf { it.year in 1900..2100 }

private val controlPatterns = mapOf(
    "email" to Regex("""[^\s@]+@[^\s@.]+(?:\.[^\s@.]+)+"""),
    "integer" to Regex("""[+-]?[0-9]+"""),
    "decimal" to Regex("""[+-]?(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)"""),
    "alphanumeric" to Regex("[A-Za-z0-9]+"),
    "slug" to Regex("[a-z0-9]+(?:-[a-z0-9]+)*"),
)

internal fun pluginTree(view: JsonObject, s: L10n): ControlNode {
    val v2 = view["v"].presetNumber() == 2L
    val bindings = mutableSetOf<String>()
    var budget = 120
    var inputs = 0
    fun node(raw: JsonObject, path: String, depth: Int, form: Boolean, section: Boolean = false): ControlNode {
        check(depth <= 8 && --budget >= 0)
        val type = if (section) "#section" else raw.field("type").orEmpty()
        val item = ControlNode(path, type, raw)
        fun invalid(why: String) = item.copy(error = why)
        if (!section && type == "#section" || v2 && raw.field("role") in reservedRoles) return invalid(s.plugViewStyleReserved)
        if (!v2 && (type in pluginInputTypes || type in controlContainers || type == "avatar" || type == "gallery"))
            return invalid(s.plugInputUnavailable)
        if (type in pluginInputTypes) {
            if (++inputs > 32 || raw.field("label") == null && raw["label"] !is JsonObject) return invalid(s.plugInputInvalidValue)
            if (raw.flag("obscureText") || raw.flag("password") || raw.field("inputType") == "password" ||
                raw.field("keyboardType") == "password") return invalid(s.plugInputNoPassword)
            val bind = item.bind
            if ("bind" in raw && (bind == null || !writablePath(bind))) return invalid(s.plugInputBadBinding)
            if (bind != null && bindings.any { it == bind || it.startsWith("$bind.") || bind.startsWith("$it.") })
                return invalid(s.plugInputDuplicateBinding)
            if ("pattern" in raw && raw.field("pattern") !in controlPatterns.keys) return invalid(s.plugInputNamedPattern)
            val first = inputDate(raw.field("minDate"))
            val last = inputDate(raw.field("maxDate"))
            if ("minDate" in raw && first == null || "maxDate" in raw && last == null ||
                first != null && last != null && first > last) return invalid(s.plugInputDate)
            if (item.number && (item.max <= item.min || item.step < 1e-9)) return invalid(s.plugInputInvalidValue)
            if (type == "slider") {
                val count = (item.max - item.min) / item.step
                if (count !in 1.0..1000.0 || abs(count - round(count)) > 1e-7) return invalid(s.plugInputInvalidValue)
            }
            if (bind != null) bindings.add(bind)
        }
        if (type == "form") {
            if (form) return invalid(s.plugInputNestedForm)
            if (raw["submit"] == null) return invalid(s.plugInputSubmitMissing)
        }
        val sections = type in setOf("tabs", "timeline", "accordion", "carousel")
        val children = when {
            sections -> raw.rows("items").take(if (type == "timeline") 24 else 8)
            type in controlContainers || type in setOf("stack", "row", "#section") -> raw.rows("children").take(32)
            else -> emptyList()
        }
        return item.copy(children = children.mapIndexed { index, child ->
            node(child, "$path.$index", if (sections) depth else depth + 1, form || type == "form", sections)
        })
    }
    return node(view, "view", 1, false)
}
