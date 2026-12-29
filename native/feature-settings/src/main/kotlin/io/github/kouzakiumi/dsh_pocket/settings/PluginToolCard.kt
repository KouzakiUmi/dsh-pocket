package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatPluginToolCard
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import kotlinx.serialization.json.*
import org.json.JSONArray
import org.json.JSONObject

private const val ToolViewBytes = 8192
private val toolComponents = pluginComponents.split(',').toSet()

/** The replay reader carries org.json, and streamed events may carry maps. Bound both
 * before serializing anything. In particular do not stringify arbitrary metadata objects. */
private fun toolView(raw: Any): JsonObject {
    var remaining = ToolViewBytes
    fun take(count: Int) {
        require(count <= remaining)
        remaining -= count
    }
    fun value(input: Any?, depth: Int): JsonElement {
        require(depth <= 24)
        take(1)
        return when (input) {
            null, JSONObject.NULL -> JsonNull
            is JSONObject -> buildJsonObject {
                for (key in input.keys()) {
                    take(key.length)
                    put(key, value(input.opt(key), depth + 1))
                }
            }
            is Map<*, *> -> buildJsonObject {
                for ((key, child) in input) {
                    require(key is String)
                    take(key.length)
                    put(key, value(child, depth + 1))
                }
            }
            is JSONArray -> buildJsonArray {
                for (index in 0 until input.length()) add(value(input.opt(index), depth + 1))
            }
            is List<*> -> buildJsonArray { for (child in input) add(value(child, depth + 1)) }
            is JsonPrimitive -> input.also { take(it.content.length.coerceAtLeast(1) - 1) }
            is String -> JsonPrimitive(input.also { take(it.length) })
            is Number -> JsonPrimitive(input.also { require(it.toDouble().isFinite()) })
            is Boolean -> JsonPrimitive(input)
            else -> error("Not a JSON view")
        }
    }
    val view = value(raw, 0).jsonObject
    require(view.toString().toByteArray().size <= ToolViewBytes)
    require("v" !in view || view["v"].presetNumber() in setOf(1L, 2L))
    return view
}

/** Never bind the action or asset host of an installed plugin to an untrusted tool
 * result. Strip interactive nodes and row actions while retaining selected options. */
private fun ControlNode.readOnlyTool(): ControlNode? {
    require(error == null && (type in toolComponents || type == "#section"))
    if (type in pluginInputTypes || type in setOf("form", "actions", "confirm")) return null
    val body = when (type) {
        "options" -> JsonObject(raw - "id")
        "emptyState" -> JsonObject(raw - "action")
        "list" -> JsonObject(raw + ("items" to JsonArray(raw.rows("items").map { JsonObject(it - "action") })))
        else -> raw
    }
    val nested = children.mapNotNull { it.readOnlyTool() }
    if (type in setOf("stack", "row", "grid", "collapsible", "tabs", "accordion", "carousel", "timeline", "#section") &&
        nested.isEmpty()) return null
    return copy(raw = body, children = nested)
}

fun pluginToolCard(raw: Any, strings: L10n): ChatPluginToolCard? {
    val tree = try {
        pluginTree(toolView(raw), strings, toolCard = true).readOnlyTool() ?: return null
    } catch (_: Exception) {
        return null
    }
    val title = tree.raw.field("title")?.trim()?.takeIf(String::isNotEmpty)?.pluginCut(80)
    val body = if (title == null || tree.type == "emptyState") tree else tree.copy(raw = JsonObject(tree.raw - "title"))
    return ChatPluginToolCard(title) {
        val jobs = rememberCoroutineScope()
        val drafts = remember(tree, strings, jobs) { PluginDrafts(JsonNull, strings, jobs, readOnly = true) { _, _ -> } }
        val surfaces = DshThemeTokens.surfaces
        val style = DshThemeTokens.style
        Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("chat-plugin-tool-card"),
            color = surfaces.card.effectiveFill(surfaces.blurEnabled), shape = style.cardShape(),
            border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
            // Preserve each Text's semantics so the reader can traverse the actual card, not just its title.
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (title != null && tree.type != "emptyState") Text(title, style = MaterialTheme.typography.titleMedium)
                PluginControl(body, drafts)
            }
        }
    }
}
