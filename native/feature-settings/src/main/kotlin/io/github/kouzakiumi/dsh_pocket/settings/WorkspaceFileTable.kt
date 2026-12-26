package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

private const val TABLE_COLUMNS = 32
private const val TABLE_CELL = 4096

internal data class WorkspaceFileTable(
    val rows: List<List<String>>,
    val columns: Int,
    val clipped: Boolean,
    val repeatAtLine: Int? = null,
)

/** CSV/TSV records with doubled quotes, CRLF, embedded newlines and a BOM.
 * Malformed input or an oversized single record remains available as source. */
internal fun workspaceFileTable(text: String, separator: Char, more: Boolean): WorkspaceFileTable? {
    if (text.isEmpty()) return WorkspaceFileTable(emptyList(), 0, false)
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val value = StringBuilder()
    var quoted = false
    var closed = false
    var clipped = false
    var line = 0
    var recordLine = 0
    var columns = 0
    var at = if (text[0] == '\uFEFF') 1 else 0

    fun field() {
        if (row.size < TABLE_COLUMNS) row.add(value.toString()) else clipped = true
        value.clear()
        closed = false
    }

    fun finish() {
        field()
        columns = maxOf(columns, row.size)
        rows.add(row)
        row = mutableListOf()
        recordLine = line
    }

    while (at < text.length) {
        var ch = text[at++]
        if (ch == '\r' && text.getOrNull(at) == '\n') {
            at++
            ch = '\n'
        }
        if (ch == '\n') line++
        if (line > 500 || value.length > TABLE_CELL) return null
        if (quoted) {
            if (ch != '"') value.append(ch)
            else if (text.getOrNull(at) == '"') {
                value.append('"')
                at++
            } else {
                quoted = false
                closed = true
            }
        } else when {
            ch == separator -> field()
            ch == '\n' -> finish()
            closed -> return null
            ch == '"' && value.isEmpty() -> quoted = true
            ch == '"' -> return null
            else -> value.append(ch)
        }
    }
    if (quoted) {
        if (!more || recordLine == 0) return null
        return WorkspaceFileTable(rows, columns, clipped, recordLine)
    }
    if (value.length > TABLE_CELL) return null
    if (row.isNotEmpty() || value.isNotEmpty() || closed || text.endsWith('\n')) finish()
    return WorkspaceFileTable(rows, columns, clipped)
}

internal fun LazyListScope.workspaceFileTableRows(
    table: WorkspaceFileTable,
    first: Boolean,
    strings: L10n,
    scroll: androidx.compose.foundation.ScrollState,
) {
    if (table.rows.isEmpty()) item { Text(strings.viewArtifactEmptyTable, Modifier.padding(16.dp)) }
    if (table.clipped) item { Text(strings.plugViewFirstColumns(TABLE_COLUMNS.toLong()), Modifier.padding(16.dp)) }
    itemsIndexed(table.rows, key = { index, _ -> "table-$index" }, contentType = { _, _ -> "table-row" }) { index, row ->
        val header = first && index == 0
        var selected by remember { mutableIntStateOf(-1) }
        Column(Modifier.fillMaxWidth().testTag("workspace-table-$index")) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(scroll)
                    .background(if (header) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface),
            ) {
                repeat(table.columns) { column ->
                    val value = row.getOrNull(column).orEmpty()
                    Text(
                        value,
                        modifier = Modifier.width(144.dp).clickable {
                            selected = if (selected == column) -1 else column
                        }.padding(12.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = if (header || selected == column) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
            if (selected >= 0) {
                SelectionContainer { Text(row.getOrNull(selected).orEmpty(), Modifier.padding(12.dp)) }
            }
            HorizontalDivider()
        }
    }
}
