package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

internal val sectionKinds = setOf("tabs", "carousel", "accordion", "timeline")
internal data class ReplyLayout(
    val kind: String, val items: List<ReplyPart>, val labels: List<String>,
    val expanded: Boolean = false, val columns: Int = 2, val hidden: Int = 0,
) : ReplyPart

/** The chat and plugin catalogs share layout and navigation only. The caller owns the
 * section bodies, input values, permissions and any action callbacks. */
@Composable
fun VisualContainer(
    kind: String, labels: List<String>, s: L10n, expanded: Boolean = false, columns: Int = 2,
    content: @Composable (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val cardColors = CardDefaults.outlinedCardColors(
        containerColor = surfaces.card.effectiveFill(surfaces.blurEnabled),
    )
    val cardBorder = BorderStroke(style.borderWidth, surfaces.card.hairline)
    val type = MaterialTheme.typography
    val memory = rememberSaveableStateHolder()
    @Composable fun page(index: Int) {
        memory.SaveableStateProvider(index) { content(index) }
    }
    when (kind) {
        "grid" -> BoxWithConstraints(Modifier.fillMaxWidth()) {
            val count = minOf(columns.coerceIn(1, 4), ((maxWidth.value + 8) / 128).toInt().coerceAtLeast(1))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in labels.indices.chunked(count)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in row) OutlinedCard(
                            Modifier.weight(1f), shape = style.cardShape(),
                            colors = cardColors, border = cardBorder,
                        ) { Box(Modifier.padding(10.dp)) { page(i) } }
                        repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        "tabs", "carousel" -> {
            var selected by rememberSaveable(kind) { mutableIntStateOf(0) }
            val index = selected.coerceIn(labels.indices)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (kind == "tabs") {
                    Row(Modifier.preferHorizontalChild().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        labels.forEachIndexed { i, title ->
                            FilterChip(selected = index == i, onClick = { selected = i }, label = { Text(title) })
                        }
                    }
                } else {
                    Text(labels[index], Modifier.semantics {
                        contentDescription = labels[index] + " · " + (index + 1) + "/" + labels.size
                    }, style = type.titleMedium)
                }
                page(index)
                if (kind == "carousel") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selected = index - 1 }, enabled = index > 0) { Text(s.plugInputPrevious) }
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                            labels.indices.forEach { i ->
                                Spacer(Modifier.size(6.dp).background(if (i == index) colors.primary else colors.outlineVariant, CircleShape))
                            }
                        }
                        TextButton(onClick = { selected = index + 1 }, enabled = index < labels.lastIndex) { Text(s.plugInputNext) }
                    }
                }
            }
        }
        "collapsible", "accordion" -> OutlinedCard(
            Modifier.fillMaxWidth(), shape = style.cardShape(),
            colors = cardColors, border = cardBorder,
        ) {
            labels.forEachIndexed { i, label ->
                if (i > 0) HorizontalDivider()
                var open by rememberSaveable(kind, i) { mutableStateOf(i == 0 && expanded) }
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(label.ifEmpty { s.commonDetails }, Modifier.weight(1f), style = type.titleSmall)
                    Text(if (open) "⌃" else "⌄")
                }
                if (open) Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) { page(i) }
            }
        }
        "timeline" -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            labels.forEachIndexed { i, title ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(24.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                        Text((i + 1).toString(), style = type.labelMedium, color = colors.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, style = type.titleMedium)
                        page(i)
                    }
                }
            }
        }
    }
}

internal data class ReplyDisplay(val kind: String, val raw: JsonObject) : ReplyPart

/** Render literal display values only. In particular, code never goes back to a Markdown
 * parser and a bound label cannot turn into another control, image, app or action. */
@Composable
fun VisualControlDisplay(kind: String, raw: JsonObject, s: L10n) {
    val palette = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val muted = palette.onSurfaceVariant
    val accent = raw["tone"].panelText()?.let { tone(it) } ?: palette.primary
    when (kind) {
        "keyValue" -> {
            val rows = when (val items = raw["items"]) {
                is JsonObject -> items.entries.map { (name, value) -> JsonArray(listOf(JsonPrimitive(name), value)) }
                is JsonArray -> items.toList()
                else -> emptyList()
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (entry in rows.take(24)) {
                    val pair = entry as? JsonArray
                    val obj = entry as? JsonObject
                    val title = (pair?.getOrNull(0) ?: obj?.firstValue("label", "name")).panelText(80) ?: continue
                    val value = (pair?.getOrNull(1) ?: obj?.get("value")).panelText(200)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(title, Modifier.weight(1f), style = type.bodyMedium, color = muted)
                        Text(
                            value ?: "—",
                            Modifier.weight(1f),
                            textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            style = type.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = tone(obj?.get("tone").panelText()),
                        )
                    }
                }
                if (rows.size > 24) Text(s.viewUiHiddenItems((rows.size - 24).toLong()), style = type.labelSmall)
            }
        }
        "progress" -> {
            val max = raw["max"].chartNumber()?.takeIf { it > 0 } ?: 100.0
            val value = raw["value"].chartNumber()
            val fraction = ((value ?: 0.0) / max).coerceIn(0.0, 1.0).toFloat()
            Column(Modifier.fillMaxWidth().testTag("visual-progress"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text(raw["label"].panelText(200).orEmpty(), Modifier.weight(1f))
                    Text(raw["caption"].panelText(40) ?: if (value == null) "—" else (fraction * 100).roundToInt().toString() + "%")
                }
                if (raw["shape"].panelText() == "ring") CircularProgressIndicator(progress = { fraction }, color = accent)
                else LinearProgressIndicator(progress = { fraction }, color = accent, modifier = Modifier.fillMaxWidth())
            }
        }
        "tag", "badge" -> Surface(shape = MaterialTheme.shapes.small, color = accent.copy(alpha = .12f)) {
            Text(raw.firstValue("text", "label").panelText(200) ?: "—", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = type.labelMedium, color = accent)
        }
        "divider" -> HorizontalDivider(Modifier.padding(vertical = 8.dp))
        "spacer" -> Spacer(Modifier.height(when (raw["size"].panelText()) {
            "S" -> 8.dp
            "L" -> 24.dp
            else -> raw["size"].panelNumber(16.0).toInt().coerceIn(0, 48).dp
        }))
        "codeBlock" -> {
            val text = raw["code"].panelText(8001).orEmpty()
            val language = raw["language"].panelText(32).orEmpty()
            MarkdownCodeBlock(MarkdownBlock.CodeBlock(language, text.controlCut(8000)),
                ChatMarkdownLabels.fromL10n(s).copy(strings = null))
            if (text.codePointCount(0, text.length) > 8000) Text(s.viewUiTextTruncated, style = type.labelSmall)
        }
    }
}
