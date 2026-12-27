package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*

/** Only these static leaves are shared. Plugin answers never enter the conversation's draft handler. */
internal fun pluginVisual(raw: JsonObject): ReplyPart? {
    val type = (raw["type"] as? JsonPrimitive)?.content
    if (type !in setOf("chart", "compare", "steps", "callout")) return null
    val body = JsonObject(raw - "role" - "style")
    return parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", body.toString()), model = false)?.body
}

@Composable
fun PluginVisualPart(raw: JsonObject, strings: L10n) {
    val part = remember(raw) { pluginVisual(raw) }
    if (part != null) VisualPart(part, strings, null)
    else Text(when ((raw["type"] as? JsonPrimitive)?.content) {
        "chart" -> strings.viewUiUnavailableChart
        "compare" -> strings.viewUiUnavailableCompare
        "steps" -> strings.viewUiUnavailableSteps
        "callout" -> strings.viewUiUnavailableCallout
        else -> strings.viewUiUnavailablePart
    })
}

/** A bound plugin table is already clipped and resolved by the owner. Never reparse cells as a view. */
@Composable
fun PluginVisualTable(columns: List<String>, alignment: List<String?>, rows: List<List<String>>, strings: L10n) {
    if (columns.isEmpty() || rows.isEmpty()) return
    val part = remember(columns, alignment, rows) { visualTable(columns, alignment, rows) }
    VisualFigure(part, null, strings)
}
