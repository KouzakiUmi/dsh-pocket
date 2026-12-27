package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewChartSeries
import kotlin.math.abs

private val signedCsvNumber = Regex("""[+-](?:(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?%?""")

/** Only the rendered, bounded rows are exported. A spreadsheet must treat formula-like
 * labels and cells as text, but keep a signed number numeric. */
internal fun visualCsv(part: ReplyPart, s: L10n): String? {
    fun text(value: String) = if (value.isNotEmpty() && value[0] in "=+-@\t\r" && !signedCsvNumber.matches(value))
        "'$value" else value
    fun number(value: Double?) = when {
        value == null -> ""
        abs(value) < 1e15 && value == value.toLong().toDouble() -> value.toLong().toString()
        else -> value.toString()
    }
    fun field(value: String) = if (value.none { it in "\",\r\n" }) value
        else "\"" + value.replace("\"", "\"\"") + "\""
    val rows = when (part) {
        is ReplyPart.Table -> listOf(part.columns.map(::text)) + part.rows.map { row -> row.map(::text) }
        is ReplyPart.Chart -> listOf(listOf("") + part.series.mapIndexed { i, item ->
            text(item.name ?: s.viewChartSeries(i + 1L))
        }) + part.categories.mapIndexed { i, label -> listOf(text(label)) + part.series.map { number(it.at(i)) } }
        is ReplyGraph -> {
            val heat = part.chart as? DetailChart.Heat ?: return null
            listOf(listOf("") + heat.columns.map(::text)) + heat.rows.mapIndexed { i, label ->
                listOf(text(label)) + heat.columns.indices.map { j -> number(heat.values[i * heat.columns.size + j]) }
            }
        }
        else -> return null
    }
    return rows.joinToString("\n") { it.joinToString(",", transform = ::field) }
}
