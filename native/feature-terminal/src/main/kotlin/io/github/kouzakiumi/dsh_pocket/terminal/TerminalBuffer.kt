package io.github.kouzakiumi.dsh_pocket.terminal

/** One monospace ASCII run, or a single grapheme with its actual cell advance. */
data class TermRun(val text: String, val style: TermStyle, val columns: Int = text.length)

data class TermLine(
    val runs: List<TermRun>,
    val wraps: Boolean = false,
    val id: Long = 0L,
) {
    val text: String get() = runs.joinToString("") { it.text }
}

/** A soft wrap is part of the same command. Do not copy the viewport's empty padding. */
internal fun terminalText(lines: List<TermLine>): String = buildString {
    val last = lines.indexOfLast { it.runs.isNotEmpty() }
    for (index in 0..last) {
        val line = lines[index]
        for (run in line.runs) append(run.text)
        if (!line.wraps && index < last) append('\n')
    }
}

/** Empty text is the trailing cell of a wide glyph. */
internal data class Cell(val text: String, val style: TermStyle)

internal val Blank = Cell(" ", TermStyle())

/** A mutable parser row, with a retained immutable rendering until the next edit. */
internal class ScreenRow(val id: Long, val cells: Array<Cell>) {
    private var cached: TermLine? = null

    // The last column can be padding when a wide glyph had to start on the next line.
    var wrapAt: Int = 0
        set(value) {
            field = value
            dirty()
        }

    fun dirty() {
        cached = null
    }

    fun end(): Int {
        var end = cells.size
        while (end > wrapAt && cells[end - 1] === Blank) end--
        return end
    }

    fun line(): TermLine = cached ?: build().also { cached = it }

    private fun build(): TermLine {
        val runs = ArrayList<TermRun>()
        val end = end()
        var index = 0
        while (index < end) {
            val cell = cells[index]
            val style = cell.style
            val wide = index + 1 < end && cells[index + 1].text.isEmpty()
            if (wide || cell.text.length != 1 || cell.text[0] !in ' '..'~') {
                val advance = if (wide) 2 else 1
                if (cell.text.isNotEmpty()) {
                    runs.add(TermRun(if (style.hidden) " ".repeat(advance) else cell.text, style, advance))
                }
                index += advance
                continue
            }
            val text = StringBuilder()
            while (index < end) {
                val next = cells[index]
                if (next.style != style || next.text.length != 1 || next.text[0] !in ' '..'~') break
                if (index + 1 < end && cells[index + 1].text.isEmpty()) break
                text.append(if (style.hidden) " " else next.text)
                index++
            }
            runs.add(TermRun(text.toString(), style))
        }
        return TermLine(runs, wrapAt > 0, id)
    }
}

internal data class ScreenCursor(val row: Int, val column: Int, val pending: Boolean = false)

/**
 * Repack only logical lines joined by automatic wrapping. Never cut a wide glyph, and
 * preserve the insertion point (including a write pending at the right margin).
 * The deque stays bounded even when a long transcript is reflowed onto a tiny display.
 */
internal fun reflow(
    source: List<ScreenRow>,
    cursor: ScreenCursor,
    width: Int,
    height: Int,
    historyLimit: Int,
    newRow: () -> ScreenRow,
): Pair<ArrayDeque<ScreenRow>, ScreenCursor> {
    val result = ArrayDeque<ScreenRow>()
    var row = newRow()
    var x = 0
    var mapped: ScreenCursor? = null

    fun emit(wraps: Boolean) {
        if (wraps) row.wrapAt = x
        result.addLast(row)
        if (result.size > historyLimit + height) {
            result.removeFirst()
            mapped = mapped?.let { it.copy(row = it.row - 1) }
        }
        row = newRow()
        x = 0
    }

    fun fullBelowCursor() = mapped?.let { result.size - it.row >= height } == true
    val last = maxOf(cursor.row, source.indexOfLast { it.end() > 0 })
    for (index in 0..last) {
        val old = source[index]
        val anchor = when {
            index != cursor.row -> -1
            cursor.pending -> old.cells.size
            else -> cursor.column
        }
        val end = maxOf(old.end(), anchor)
        var col = 0
        while (col < end) {
            val advance = if (col + 1 < end && old.cells[col + 1].text.isEmpty()) 2 else 1
            if (x + advance > width) {
                emit(true)
                if (fullBelowCursor()) return result to checkNotNull(mapped)
            }
            if (anchor in col until col + advance) mapped = ScreenCursor(result.size, x + anchor - col)
            row.cells[x] = old.cells[col]
            if (advance == 2) row.cells[x + 1] = old.cells[col + 1]
            x += advance
            col += advance
        }
        if (anchor == end) mapped = ScreenCursor(result.size, x.coerceAtMost(width - 1), x == width)
        if (old.wrapAt == 0 || index == last) {
            emit(false)
            if (fullBelowCursor()) break
        }
    }
    return result to checkNotNull(mapped)
}

internal data class GridPoint(val row: Int, val column: Int)

/** Freeze the selected snapshot so incoming output cannot change the text under a finger. */
internal class TerminalSelection(
    val lines: List<TermLine>,
    val anchor: GridPoint,
    target: GridPoint = anchor,
    wholeLine: Boolean = anchor == target,
) {
    private val forward = anchor.row < target.row || anchor.row == target.row && anchor.column <= target.column
    val start = if (wholeLine) anchor.copy(column = 0) else if (forward) anchor else target
    val end = if (wholeLine) anchor.copy(column = lastColumn(anchor.row)) else if (forward) target else anchor

    private fun lastColumn(row: Int) = (lines[row].runs.sumOf { it.columns } - 1).coerceAtLeast(0)

    /** Keep handles ordered. A collapsed drag selects one cell, unlike an initial long press. */
    fun adjust(first: Boolean, point: GridPoint): TerminalSelection {
        val row = if (first) point.row.coerceIn(0, end.row) else point.row.coerceIn(start.row, lines.lastIndex)
        val column = point.column.coerceIn(0, lastColumn(row))
        return if (first) {
            val from = GridPoint(row, if (row == end.row) minOf(column, end.column) else column)
            TerminalSelection(lines, from, end, wholeLine = false)
        } else {
            val to = GridPoint(row, if (row == start.row) maxOf(column, start.column) else column)
            TerminalSelection(lines, start, to, wholeLine = false)
        }
    }

    fun range(row: Int): IntRange? {
        if (row !in start.row..end.row) return null
        val first = if (row == start.row) start.column else 0
        val last = if (row == end.row) end.column else Int.MAX_VALUE
        return first..last
    }

    fun text(): String = buildString {
        for (row in start.row..end.row) {
            val line = lines[row]
            val range = checkNotNull(range(row))
            var column = 0
            for (run in line.runs) {
                val last = column + run.columns - 1
                if (last >= range.first && column <= range.last) {
                    // ASCII is batched. Other runs represent a single grapheme.
                    if (run.text.length == run.columns && run.text.all { it in ' '..'~' }) {
                        append(run.text, maxOf(0, range.first - column), minOf(last, range.last) - column + 1)
                    } else append(run.text)
                }
                column = last + 1
            }
            if (!line.wraps && row < end.row) append('\n')
        }
    }
}

/** When the PTY cannot be resized, keep the prompt above any blank rows below it. */
internal fun followRow(total: Int, hostRows: Int, visible: Int, cursorLine: Int?): Int {
    if (cursorLine == null || visible < 1 || cursorLine >= total - visible) return total - 1
    return maxOf(0, total - hostRows, cursorLine - visible + 1).coerceAtMost(total - 1)
}
