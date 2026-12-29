package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.chat.VisualControl
import io.github.kouzakiumi.dsh_pocket.chat.visualInputDate
import io.github.kouzakiumi.dsh_pocket.chat.visualInputTypes
import io.github.kouzakiumi.dsh_pocket.chat.visualPatternNames
import io.github.kouzakiumi.dsh_pocket.chat.visualValueAt
import io.github.kouzakiumi.dsh_pocket.chat.visualWritablePath
import kotlin.math.abs
import kotlin.math.round
import kotlinx.serialization.json.*

internal val pluginInputTypes = visualInputTypes
private val controlContainers = setOf("form", "tabs", "collapsible", "accordion", "carousel", "timeline", "grid")
internal val pluginComponents = (listOf(
    "stack", "row", "text", "metric", "keyValue", "divider", "progress", "badge", "tag", "spacer", "actions",
    "list", "table", "codeBlock", "emptyState", "chart", "compare", "steps", "callout", "options", "confirm",
    "image", "avatar", "gallery",
) + pluginInputTypes + controlContainers).joinToString(",")
private val reservedRoles = setOf("system", "approval", "authorization", "permission", "dialog")

internal fun writablePath(bind: String) = visualWritablePath(bind)
internal fun JsonElement.lookupPluginValue(path: String) = visualValueAt(path)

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

internal typealias ControlNode = VisualControl
internal fun inputDate(raw: String?) = visualInputDate(raw)

internal fun pluginTree(view: JsonObject, s: L10n, toolCard: Boolean = false): ControlNode =
    buildPluginNode(view, "view", 1, v2 = view["v"].presetNumber() == 2L, form = false, section = false, s = s,
        toolCard = toolCard, bindings = mutableSetOf(), state = PluginTreeState(if (toolCard) 40 else 120))

private class PluginTreeState(var budget: Int, var inputs: Int = 0)

/** Resolve a collection or the individual entries of a literal array exactly once. A live
 * data.body may contain list actions, but cannot expand itself through another data.body. */
internal fun PluginDrafts.pluginEntries(field: JsonElement?, limit: Int): List<JsonObject> {
    val array = resolve(field) as? JsonArray ?: return emptyList()
    var remaining = 4096
    fun literal(value: JsonElement, depth: Int): Boolean {
        if (depth > 16 || --remaining < 0) return false
        return when (value) {
            is JsonObject -> !(value.size == 1 && "$" in value) && value.values.all { literal(it, depth + 1) }
            is JsonArray -> value.all { literal(it, depth + 1) }
            else -> true
        }
    }
    return array.take(limit).mapNotNull { entry ->
        val child = if (field is JsonArray) resolve(entry) else entry
        (child as? JsonObject)?.takeIf { field is JsonArray && child === entry || literal(it, 0) }
    }
}

internal fun pluginDynamicChildren(parent: ControlNode, drafts: PluginDrafts): List<ControlNode> {
    val raw = parent.raw
    val sections = parent.type in setOf("tabs", "timeline", "accordion", "carousel")
    val key = if (sections) "items" else "children"
    val field = raw[key] ?: return parent.children
    val bound = field is JsonObject || (field is JsonArray && field.any { it is JsonObject && it.size == 1 && "$" in it })
    if (!bound) return parent.children
    val limit = if (sections) (if (parent.type == "timeline") 24 else 8) else 32
    val depth = parent.path.count { it == '.' } + 1
    if (depth >= 8) return emptyList()
    val state = PluginTreeState(budget = 64)
    val bindings = mutableSetOf<String>()
    return drafts.pluginEntries(field, limit).mapIndexedNotNull { index, child ->
        if (child["type"] is JsonObject) return@mapIndexedNotNull null
        runCatching {
            buildPluginNode(
                child,
                "${parent.path}.$index",
                if (sections) depth else depth + 1,
                v2 = raw["v"].presetNumber() == 2L || child["v"].presetNumber() == 2L,
                form = parent.type == "form",
                section = sections,
                s = drafts.strings,
                toolCard = false,
                bindings = bindings,
                state = state,
            )
        }.getOrNull()
    }
}

private fun buildPluginNode(
    raw: JsonObject,
    path: String,
    depth: Int,
    v2: Boolean,
    form: Boolean,
    section: Boolean,
    s: L10n,
    toolCard: Boolean,
    bindings: MutableSet<String>,
    state: PluginTreeState,
): ControlNode {
    val maxDepth = if (toolCard) 6 else 8
    check(depth <= maxDepth && --state.budget >= 0)
    val type = if (section) "#section" else raw.field("type").orEmpty()
    val item = ControlNode(path, type, raw)
    fun invalid(why: String) = item.copy(error = why)
    if (!section && type == "#section" || v2 && raw.field("role") in reservedRoles) return invalid(s.plugViewStyleReserved)
    if (!v2 && (type in pluginInputTypes || type in controlContainers || type == "avatar" || type == "gallery"))
        return invalid(s.plugInputUnavailable)
    if (type in pluginInputTypes) {
        if (++state.inputs > 32 || raw.field("label") == null && raw["label"] !is JsonObject) return invalid(s.plugInputInvalidValue)
        if (raw.flag("obscureText") || raw.flag("password") || raw.field("inputType") == "password" ||
            raw.field("keyboardType") == "password") return invalid(s.plugInputNoPassword)
        val bind = item.bind
        if ("bind" in raw && (bind == null || !writablePath(bind))) return invalid(s.plugInputBadBinding)
        if (bind != null && bindings.any { it == bind || it.startsWith("$bind.") || bind.startsWith("$it.") })
            return invalid(s.plugInputDuplicateBinding)
        if ("pattern" in raw && raw.field("pattern") !in visualPatternNames) return invalid(s.plugInputNamedPattern)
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
    if (toolCard) check(children.size <= 16)
    return item.copy(children = children.mapIndexed { index, child ->
        buildPluginNode(child, "$path.$index", if (sections) depth else depth + 1, v2, form || type == "form", sections,
            s, toolCard, bindings, state)
    })
}
