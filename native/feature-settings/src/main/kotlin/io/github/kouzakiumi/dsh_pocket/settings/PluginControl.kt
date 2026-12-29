package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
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

private fun isHiddenPluginNode(node: ControlNode, drafts: PluginDrafts): Boolean {
    if (node.error != null) return false
    return when (node.type) {
        "actions" -> drafts.readOnly || (drafts.resolve(node.raw["items"]) as? JsonArray).orEmpty().isEmpty()
        "confirm" -> drafts.readOnly
        "stack", "row", "#section" -> {
            val kids = pluginDynamicChildren(node, drafts)
            kids.isEmpty() || kids.all { isHiddenPluginNode(it, drafts) }
        }
        "keyValue" -> when (val items = drafts.resolve(node.raw["items"])) {
            is JsonArray -> items.isEmpty()
            is JsonObject -> items.isEmpty()
            else -> true
        }
        "list" -> (drafts.resolve(node.raw["items"]) as? JsonArray).orEmpty().isEmpty()
        "text" -> drafts.resolve(node.raw["text"]).panelText(2000) == ""
        else -> false
    }
}

private val metricNumberUnit = Regex("""^(\s*[^\d\s]{0,2}\s*[-+−]?\d[\d,]*(?:\.\d+)?)(.+)$""")

@Composable
private fun Children(children: List<ControlNode>, drafts: PluginDrafts, gap: Int = 12) {
    val visible = children.filterNot { isHiddenPluginNode(it, drafts) }
    if (visible.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        visible.forEach { child -> key(child.path) { PluginControl(child, drafts) } }
    }
}

@Composable
private fun PluginError(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

/** The surrounding row reserves its icon and disclosure first. Measure each text block once at
 * the remaining width, keeping the Go side-by-side layout only when both fit without clipping. */
@Composable
private fun PluginListLabel(
    title: String, subtitle: String?, trailing: String?, tone: Color, error: String?, modifier: Modifier,
) {
    Layout(modifier = modifier, content = {
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) Text(
                subtitle, Modifier.padding(top = 2.dp), color = DshThemeTokens.colors.textTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            if (error != null) PluginError(error)
        }
        if (trailing != null) Text(
            trailing, color = tone, textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        )
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val label = children.first().measure(loose)
        val value = children.getOrNull(1)?.measure(loose)
        val combined = label.width + if (value == null) 0 else 12.dp.roundToPx() + value.width
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else maxOf(combined, constraints.minWidth)
        val below = combined > width
        val height = if (value != null && below) label.height + 4.dp.roundToPx() + value.height
            else maxOf(label.height, value?.height ?: 0)
        layout(width, height) {
            label.placeRelative(0, if (below) 0 else (height - label.height) / 2)
            if (value != null) value.placeRelative(width - value.width,
                if (below) height - value.height else (height - value.height) / 2)
        }
    }
}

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
    val children = pluginDynamicChildren(node, drafts)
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
        "text" -> {
            val body = text("text", 2000)
            val tone = pluginToneColor(drafts.resolve(raw["tone"]).panelText(24))
            if (body == null || body.isNotEmpty()) {
                Text(
                    body ?: "—",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tone ?: LocalContentColor.current,
                )
            }
        }
        "metric" -> Column {
            val accent = pluginToneColor(drafts.resolve(raw["tone"]).panelText(24))
            val labelText = text("label").orEmpty()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (accent != null) {
                    Box(Modifier.size(6.dp).background(accent, CircleShape))
                }
                Text(
                    labelText,
                    color = muted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            val value = drafts.resolve(raw["value"])
            val display = when (value.presetFlag()) {
                true -> s.viewUiYes
                false -> s.viewUiNo
                null -> value.panelText(200) ?: "—"
            }
            val valueColor = accent ?: LocalContentColor.current
            val headline = MaterialTheme.typography.headlineMedium.copy(
                color = valueColor,
                fontFeatureSettings = "tnum",
            )
            val unitStyle = MaterialTheme.typography.titleSmall.copy(
                color = accent ?: muted,
                fontWeight = FontWeight.Normal,
            )
            val split = metricNumberUnit.matchEntire(display)
            if (split != null) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(
                            fontSize = headline.fontSize,
                            fontWeight = headline.fontWeight,
                            color = valueColor,
                            fontFeatureSettings = "tnum",
                        )) { append(split.groupValues[1]) }
                        withStyle(SpanStyle(
                            fontSize = unitStyle.fontSize,
                            fontWeight = FontWeight.Normal,
                            color = unitStyle.color,
                        )) { append(split.groupValues[2]) }
                    },
                    style = headline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(display, style = headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            text("caption")?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it,
                    color = DshThemeTokens.colors.textTertiary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
        "list" -> {
            val entries = drafts.pluginEntries(raw["items"], 50)
            if (entries.isEmpty()) return
            val well = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
            val tertiary = DshThemeTokens.colors.textTertiary
            val withIcons = entries.any { drafts.resolve(it["icon"]).panelText(32) != null }
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = well) {
                Column(Modifier.fillMaxWidth()) {
                    entries.forEachIndexed { index, entry ->
                        val path = node.path + "." + index
                        val title = drafts.resolve(entry["title"]).panelText(200) ?: return@forEachIndexed
                        val subtitle = drafts.resolve(entry["subtitle"]).panelText(200)?.takeIf { it.isNotEmpty() }
                        val trailing = drafts.resolve(entry["trailing"]).panelText(40)?.takeIf { it.isNotEmpty() }
                        val iconName = drafts.resolve(entry["icon"]).panelText(32)
                        val action = drafts.resolve(entry["action"])?.takeUnless { it == JsonNull }
                        val tappable = !drafts.readOnly && action != null
                        val waiting = drafts.busy[path] == true
                        val click = if (tappable) Modifier.clickable(enabled = drafts.enabled && !waiting, role = Role.Button) {
                            drafts.tap(path, action)
                        } else Modifier
                        val tone = pluginToneColor(drafts.resolve(entry["tone"]).panelText(24))
                        Row(
                            Modifier.fillMaxWidth()
                                .then(click)
                                .heightIn(min = if (subtitle != null) 64.dp else 52.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (withIcons) {
                                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                                    val glyph = pluginGlyph(iconName)
                                    if (glyph != null) ChatGlyph(glyph, size = 18, color = tone ?: muted)
                                }
                            }
                            PluginListLabel(title, subtitle, trailing, tone ?: muted, drafts.errors[path], Modifier.weight(1f))
                            if (tappable) {
                                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                                    if (waiting) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                    else Icon(DshIcons.ChevronRight, contentDescription = null,
                                        modifier = Modifier.size(16.dp), tint = tertiary)
                                }
                            }
                        }
                    }
                }
            }
        }
        "actions", "emptyState" -> {
            val items = if (node.type == "emptyState") {
                listOfNotNull(drafts.resolve(raw["action"]) as? JsonObject)
            } else drafts.pluginEntries(raw["items"], 4)
            if (node.type == "actions" && (drafts.readOnly || items.isEmpty())) return
            Column(Modifier.fillMaxWidth()) {
                if (node.type == "emptyState") {
                    Text(text("title", 40).orEmpty(), style = MaterialTheme.typography.titleMedium)
                    text("message", 120)?.let {
                        Text(it, Modifier.padding(top = 4.dp), color = muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!drafts.readOnly && items.isNotEmpty()) Spacer(Modifier.height(12.dp))
                }
                if (!drafts.readOnly && items.isNotEmpty()) {
                    @Composable fun renderAction(index: Int, item: JsonObject, modifier: Modifier) {
                        val path = node.path + "." + index
                        val title = drafts.resolve(item["label"]).panelText(80).orEmpty()
                        val action = drafts.resolve(item["action"])?.takeUnless { it == JsonNull }
                        val busy = drafts.busy[path] == true
                        val enabled = drafts.enabled && !busy && action != null && title.isNotBlank()
                        val primary = drafts.resolve(item["style"]).panelText(20) == "primary"
                        val icon = pluginGlyph(drafts.resolve(item["icon"]).panelText(32))
                        val colors = MaterialTheme.colorScheme
                        val container = if (primary) colors.primary else colors.onSurface.copy(alpha = 0.08f)
                        val content = if (primary) colors.onPrimary else colors.onSurface
                        Column(modifier) {
                            Button(
                                onClick = { drafts.tap(path, action) },
                                enabled = enabled,
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = CircleShape,
                                elevation = null,
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = container,
                                    contentColor = content,
                                    disabledContainerColor = if (primary) colors.primary.copy(alpha = 0.4f) else container,
                                    disabledContentColor = DshThemeTokens.colors.textTertiary,
                                ),
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = content)
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (icon != null) ChatGlyph(icon, size = 18, color = LocalContentColor.current)
                                        Text(
                                            title,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            drafts.errors[path]?.let { PluginError(it) }
                        }
                    }
                    if (items.size <= 2) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items.forEachIndexed { index, item -> renderAction(index, item, Modifier.weight(1f)) }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items.forEachIndexed { index, item -> renderAction(index, item, Modifier.fillMaxWidth()) }
                        }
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
