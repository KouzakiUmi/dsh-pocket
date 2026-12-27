package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.chat.PluginVisualPart
import kotlinx.serialization.json.*

@Composable
private fun Children(children: List<ControlNode>, drafts: PluginDrafts, gap: Int = 12) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        children.forEach { child -> key(child.path) { PluginControl(child, drafts) } }
    }
}

@Composable
private fun PluginError(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginControl(node: ControlNode, drafts: PluginDrafts) {
    if (node.error != null) {
        PluginError(node.error)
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
            Button(onClick = { drafts.submit(node) }, enabled = !busy,
                modifier = Modifier.padding(top = 20.dp).fillMaxWidth().testTag("submit:" + node.path)) {
                Text(if (busy) s.plugslotsWorking else text("submitLabel", 80) ?: s.plugInputSubmit)
            }
        }
        "row", "grid" -> {
            val grid = node.type == "grid"
            val count = if (grid) raw["columns"].panelNumber(2.0).toInt().coerceIn(1, 4) else children.size.coerceIn(1, 4)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in children.chunked(count)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (child in row) {
                        if (grid) OutlinedCard(Modifier.weight(1f)) {
                            Box(Modifier.padding(10.dp)) { PluginControl(child, drafts) }
                        } else Box(Modifier.weight(1f)) { PluginControl(child, drafts) }
                    }
                    repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        "tabs", "carousel" -> if (children.isNotEmpty()) {
            var selected by remember { mutableIntStateOf(0) }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (node.type == "tabs") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        children.forEachIndexed { index, item ->
                            FilterChip(selected = selected == index, onClick = { selected = index }, label = { Text(label(item)) })
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selected-- }, enabled = selected > 0) { Text(s.plugInputPrevious) }
                        Text(label(children[selected]), Modifier.weight(1f))
                        TextButton(onClick = { selected++ }, enabled = selected < children.lastIndex) { Text(s.plugInputNext) }
                    }
                }
                key(selected) { PluginControl(children[selected], drafts) }
            }
        }
        "collapsible", "accordion", "timeline" -> {
            val sections = if (node.type == "collapsible") listOf(node) else children
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((index, item) in sections.withIndex()) {
                    val timeline = node.type == "timeline"
                    var open by remember { mutableStateOf(timeline || index == 0 && raw.flag("expanded")) }
                    val toggle = if (timeline) Modifier else Modifier.clickable { open = !open }
                    Row(Modifier.fillMaxWidth().then(toggle).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (timeline) Text("●  ", color = MaterialTheme.colorScheme.primary)
                        Text(label(item), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        if (!timeline) Text(if (open) "⌃" else "⌄")
                    }
                    if (open) Children(item.children, drafts)
                }
            }
        }
        "text" -> Text(text("text", 2000) ?: "—", color = if (raw.field("tone") in setOf("muted", "secondary"))
            muted else LocalContentColor.current)
        "metric" -> Column {
            Text(text("label").orEmpty(), color = muted, style = MaterialTheme.typography.labelMedium)
            val value = drafts.resolve(raw["value"])
            val display = when (value.presetFlag()) { true -> s.viewUiYes; false -> s.viewUiNo; null -> value.panelText(200) ?: "—" }
            Text(display, style = MaterialTheme.typography.titleLarge)
            text("caption")?.let { Text(it, color = muted, style = MaterialTheme.typography.bodySmall) }
        }
        "keyValue" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (entry in array("items").take(24)) {
                val pair = entry as? JsonArray
                val obj = entry as? JsonObject
                val title = drafts.resolve(pair?.getOrNull(0) ?: obj?.get("label") ?: obj?.get("name")).panelText(200) ?: continue
                val value = drafts.resolve(pair?.getOrNull(1) ?: obj?.get("value")).panelText(200)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, Modifier.weight(1f), color = muted)
                    Text(value ?: "—")
                }
            }
        }
        "progress" -> {
            val max = drafts.resolve(raw["max"]).panelNumber(100.0).takeIf { it > 0 } ?: 100.0
            val value = drafts.resolve(raw["value"])
            val fraction = (value.panelNumber() / max).toFloat().coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row {
                    Text(text("label").orEmpty(), Modifier.weight(1f))
                    Text(text("caption") ?: if (value == null) "—" else (fraction * 100).toInt().toString() + "%")
                }
                if (raw.field("shape") == "ring") CircularProgressIndicator(progress = { fraction })
                else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            }
        }
        "tag", "badge" -> Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
            Text(text("text") ?: text("label") ?: "—", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium)
        }
        "divider" -> HorizontalDivider()
        "spacer" -> Spacer(Modifier.height(raw["size"].panelNumber(8.0).toInt().coerceIn(0, 48).dp))
        "codeBlock" -> SelectionContainer {
            Text(text("code", 8000).orEmpty(), Modifier.horizontalScroll(rememberScrollState()),
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
        "table" -> {
            val columns = array("columns").take(8)
            val rows = array("rows").filterIsInstance<JsonArray>().take(50)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                columns.forEachIndexed { index, header ->
                    val name = drafts.resolve((header as? JsonObject)?.get("label") ?: header).panelText(40)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(name.orEmpty(), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        for (row in rows) Text(drafts.resolve(row.getOrNull(index)).panelText(80).orEmpty(), maxLines = 1)
                    }
                }
            }
        }
        "list" -> Column(Modifier.fillMaxWidth()) {
            val bound = raw["items"] is JsonObject
            array("items").filterIsInstance<JsonObject>().take(50).forEachIndexed { index, entry ->
                val path = node.path + "." + index
                val title = drafts.resolve(entry["title"]).panelText(200)
                val tappable = !bound && entry["action"] != null
                val click = if (tappable) Modifier.clickable(enabled = drafts.busy[path] != true) {
                    drafts.tap(path, entry["action"])
                } else Modifier
                if (title != null) Row(Modifier.fillMaxWidth().then(click).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title)
                        drafts.resolve(entry["subtitle"]).panelText(200)?.let { Text(it, color = muted) }
                        drafts.errors[path]?.let { PluginError(it) }
                    }
                    drafts.resolve(entry["trailing"]).panelText(40)?.let { Text(it, color = muted) }
                }
            }
        }
        "actions", "emptyState" -> Column {
            val items = if (node.type == "emptyState") {
                Text(text("title", 40).orEmpty(), style = MaterialTheme.typography.titleMedium)
                text("message", 120)?.let { Text(it, color = muted) }
                listOfNotNull(raw["action"] as? JsonObject)
            } else raw.rows("items").take(4)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEachIndexed { index, item ->
                    val path = node.path + "." + index
                    val title = drafts.resolve(item["label"]).panelText(80).orEmpty()
                    val click = { drafts.tap(path, item["action"]) }
                    val enabled = drafts.busy[path] != true && item["action"] != null && title.isNotBlank()
                    if (item.field("style") == "primary") Button(onClick = click, enabled = enabled) { Text(title) }
                    else OutlinedButton(onClick = click, enabled = enabled) { Text(title) }
                    drafts.errors[path]?.let { PluginError(it) }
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
    }.distinctBy { it.value }.take(8).toList()

@Composable
private fun PluginChoices(node: ControlNode, drafts: PluginDrafts) {
    val s = drafts.strings
    // A bound id would let the data stream invent an action, even on an otherwise read-only control.
    val action = node.raw.field("id")?.takeIf(pluginActionName::matches)
    val enabled = action != null && drafts.busy[node.path] != true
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
