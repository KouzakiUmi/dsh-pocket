package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.chat.PluginVisualPart
import io.github.kouzakiumi.dsh_pocket.chat.PluginVisualTable
import io.github.kouzakiumi.dsh_pocket.chat.VisualContainer
import io.github.kouzakiumi.dsh_pocket.chat.VisualControlDisplay
import kotlinx.serialization.json.*

@Composable
private fun pluginToneColor(raw: String?): androidx.compose.ui.graphics.Color? {
    val colors = DshThemeTokens.colors
    return when (raw) {
        "good", "success", "positive" -> colors.success
        "warn", "warning", "caution" -> colors.warning
        "bad", "danger", "error", "negative" -> colors.danger
        "info", "note" -> colors.info
        "muted", "secondary" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> null
    }
}

@Composable
private fun Children(children: List<ControlNode>, drafts: PluginDrafts, gap: Int = 12) {
    val visible = children.filterNot { child ->
        child.error == null && child.type == "actions" &&
            (drafts.readOnly || (drafts.resolve(child.raw["items"]) as? JsonArray).orEmpty().isEmpty())
    }
    if (visible.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        visible.forEach { child -> key(child.path) { PluginControl(child, drafts) } }
    }
}

@Composable
private fun PluginError(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginControl(node: ControlNode, drafts: PluginDrafts) {
    val problem = node.error
    if (problem != null) {
        PluginError(problem)
        return
    }
    val raw = node.raw
    val s = drafts.strings
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val children = node.children
    fun text(key: String, max: Int = 200) = drafts.resolve(raw[key]).panelText(max)
    fun label(section: ControlNode) = drafts.resolve(section.raw["label"]).panelText(200).orEmpty()
    fun array(key: String) = (drafts.resolve(raw[key]) as? JsonArray).orEmpty()
    when (node.type) {
        in pluginInputTypes -> PluginInput(node, drafts)
        "options", "confirm" -> PluginChoices(node, drafts)
        "image", "avatar", "gallery" -> PluginImages(node, drafts)
        "chart", "compare", "steps", "callout" -> {
            val data = drafts.data
            PluginVisualPart(remember(node, data) { node.displayValues(data) }, s)
        }
        "stack", "#section" -> Children(children, drafts)
        "form" -> Column(Modifier.fillMaxWidth()) {
            text("label")?.let { Text(it, Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.titleMedium) }
            Children(children, drafts, 16)
            drafts.errors[node.path]?.let { PluginError(it) }
            val busy = drafts.busy[node.path] == true
            Button(onClick = { drafts.submit(node) }, enabled = drafts.enabled && !busy,
                modifier = Modifier.padding(top = 20.dp).fillMaxWidth().testTag("submit:" + node.path)) {
                Text(if (busy) s.plugslotsWorking else text("submitLabel", 80) ?: s.plugInputSubmit)
            }
        }
        "row" -> {
            val count = children.size.coerceIn(1, 4)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in children.chunked(count)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (child in row) Box(Modifier.weight(1f)) { PluginControl(child, drafts) }
                    repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        "grid", "tabs", "carousel", "collapsible", "accordion", "timeline" -> {
            val sections = if (node.type == "collapsible") listOf(node) else children
            VisualContainer(node.type, sections.map(::label), s, raw.flag("expanded"),
                raw["columns"].panelNumber(2.0).toInt()) { index ->
                if (node.type == "collapsible") Children(children, drafts)
                else PluginControl(sections[index], drafts)
            }
        }
        "text" -> Text(text("text", 2000) ?: "—", color = if (raw.field("tone") in setOf("muted", "secondary"))
            muted else LocalContentColor.current)
        "metric" -> Column {
            Text(text("label").orEmpty(), color = muted, style = MaterialTheme.typography.labelMedium)
            val value = drafts.resolve(raw["value"])
            val display = when (value.presetFlag()) { true -> s.viewUiYes; false -> s.viewUiNo; null -> value.panelText(200) ?: "—" }
            val accent = pluginToneColor(drafts.resolve(raw["tone"]).panelText(24))
            Text(display, style = MaterialTheme.typography.titleLarge, color = accent ?: LocalContentColor.current)
            text("caption")?.let { Text(it, color = muted, style = MaterialTheme.typography.bodySmall) }
        }
        "keyValue", "progress", "tag", "badge", "divider", "spacer", "codeBlock" -> {
            val data = drafts.data
            VisualControlDisplay(node.type, remember(node, data) { node.displayValues(data) }, s)
        }
        "table" -> {
            // One extra row and column let the shared renderer disclose truncation.
            val columns = array("columns").take(9)
            val rows = array("rows").asSequence().filterIsInstance<JsonArray>().take(51).map { row ->
                row.take(8).map { drafts.resolve(it).panelText(80).orEmpty() }
            }.toList()
            PluginVisualTable(
                columns.map { drafts.resolve((it as? JsonObject)?.get("label") ?: it).panelText(40).orEmpty() },
                columns.map { (it as? JsonObject)?.get("align").panelText(8) },
                rows, s,
            )
        }
        "list" -> Column(Modifier.fillMaxWidth()) {
            array("items").filterIsInstance<JsonObject>().take(50).forEachIndexed { index, entry ->
                val path = node.path + "." + index
                val title = drafts.resolve(entry["title"]).panelText(200)
                val tappable = !drafts.readOnly && entry["action"] != null
                val click = if (tappable) Modifier.clickable(enabled = drafts.enabled && drafts.busy[path] != true) {
                    drafts.tap(path, entry["action"])
                } else Modifier
                val tone = pluginToneColor(drafts.resolve(entry["tone"]).panelText(24))
                if (title != null) Row(Modifier.fillMaxWidth().then(click).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(title)
                        drafts.resolve(entry["subtitle"]).panelText(200)?.let {
                            Text(it, color = muted, style = MaterialTheme.typography.bodySmall)
                        }
                        drafts.errors[path]?.let { PluginError(it) }
                    }
                    drafts.resolve(entry["trailing"]).panelText(40)?.let {
                        Text(it, color = tone ?: muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (tappable) Icon(DshIcons.ChevronRight, contentDescription = null,
                        modifier = Modifier.size(16.dp), tint = muted)
                }
            }
        }
        "actions", "emptyState" -> {
            val items = if (node.type == "emptyState") {
                listOfNotNull(drafts.resolve(raw["action"]) as? JsonObject)
            } else array("items").filterIsInstance<JsonObject>().take(4)
            if (node.type == "actions" && (drafts.readOnly || items.isEmpty())) return
            Column {
                if (node.type == "emptyState") {
                    Text(text("title", 40).orEmpty(), style = MaterialTheme.typography.titleMedium)
                    text("message", 120)?.let { Text(it, color = muted) }
                }
                if (!drafts.readOnly && items.isNotEmpty()) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items.forEachIndexed { index, item ->
                        val path = node.path + "." + index
                        val title = drafts.resolve(item["label"]).panelText(80).orEmpty()
                        val action = item["action"]
                        val click = { drafts.tap(path, action) }
                        val enabled = drafts.enabled && drafts.busy[path] != true && action != null && title.isNotBlank()
                        val primary = drafts.resolve(item["style"]).panelText(20) == "primary"
                        if (primary) Button(onClick = click, enabled = enabled) { Text(title) }
                        else OutlinedButton(onClick = click, enabled = enabled) { Text(title) }
                        drafts.errors[path]?.let { PluginError(it) }
                    }
                }
            }
        }
        else -> Text(s.plugInputUnavailable, color = muted)
    }
}

internal data class PluginOption(val label: String, val value: String, val detail: String?)

internal fun JsonObject.pluginOptions(): List<PluginOption> =
    (get("options") as? JsonArray).orEmpty().asSequence().mapNotNull { raw ->
        val item = raw as? JsonObject
        val text = (item?.get("label") ?: raw).panelText(80)?.trim()?.ifEmpty { null } ?: return@mapNotNull null
        PluginOption(text, item?.field("value")?.pluginCut(200) ?: text, item?.get("description").panelText(200))
    }.distinctBy { it.value }.take(24).toList()

@Composable
private fun PluginChoices(node: ControlNode, drafts: PluginDrafts) {
    val s = drafts.strings
    // A bound id would let the data stream invent an action, even on an otherwise read-only control.
    val action = node.raw.field("id")?.takeIf(pluginActionName::matches)
    val enabled = drafts.enabled && action != null && drafts.busy[node.path] != true
    val data = drafts.data
    val body = remember(node, data) { node.displayValues(data) }
    fun send(args: JsonObject) {
        if (action != null) drafts.tap(node.path, buildJsonObject { put("id", action); put("args", args) })
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (node.type == "confirm") {
            if (action != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = enabled, modifier = Modifier.weight(1f),
                    onClick = { send(buildJsonObject { put("confirmed", false) }) }) {
                    Text(body.field("cancelLabel")?.pluginCut(12) ?: s.commonCancel)
                }
                Button(enabled = enabled, modifier = Modifier.weight(1f),
                    onClick = { send(buildJsonObject { put("confirmed", true) }) }) {
                    Text(body.field("confirmLabel")?.pluginCut(12) ?: s.commonConfirm)
                }
            }
        } else {
            val options = remember(body) { body.pluginOptions() }
            val multi = body.flag("multi") || body.field("multi") == "true"
            val initial = when (val value = body["selected"]) {
                is JsonArray -> value.take(32).mapNotNull { it.presetString() }.toSet()
                else -> setOfNotNull(value.presetString())
            }
            var local by remember(body) { mutableStateOf(initial) }
            var before by remember(body) { mutableStateOf(initial) }
            val selected = if (drafts.errors[node.path] == null) local else before
            for ((index, option) in options.withIndex()) {
                val active = option.value in selected
                val modifier = Modifier.fillMaxWidth().testTag("plugin-option:" + node.path + ":" + index)
                    .toggleable(active, enabled, role = if (multi) Role.Checkbox else Role.RadioButton) {
                        before = selected
                        local = if (!multi) setOf(option.value) else if (active) selected - option.value else selected + option.value
                        send(buildJsonObject {
                            if (multi) putJsonArray("values") {
                                for (row in options) if (row.value in local) add(row.value)
                            } else put("value", option.value)
                        })
                    }
                Row(modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (multi) Checkbox(active, onCheckedChange = null)
                    else RadioButton(active, onClick = null)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(option.label)
                        option.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
        drafts.errors[node.path]?.let { PluginError(it) }
    }
}
