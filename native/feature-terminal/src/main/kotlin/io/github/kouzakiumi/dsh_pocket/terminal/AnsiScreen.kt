package io.github.kouzakiumi.dsh_pocket.terminal

/** Colours are -1 for the default, 0..255 for the palette, or [RGB] plus 24 bits. */
data class TermStyle(
    val foreground: Int = -1,
    val background: Int = -1,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
) {
    companion object {
        const val RGB = 0x1000000
    }
}

data class TermRun(val text: String, val style: TermStyle)

data class TermLine(val runs: List<TermRun>) {
    val text: String get() = runs.joinToString("") { it.text }
}

/** [text] is empty for the second column of a wide character. */
private data class Cell(val text: String, val style: TermStyle)

private val Blank = Cell(" ", TermStyle())

private class Row(var cells: Array<Cell>) {
    private var cached: TermLine? = null

    fun dirty() {
        cached = null
    }

    fun line(): TermLine = cached ?: build().also { cached = it }

    private fun build(): TermLine {
        var end = cells.size
        while (end > 0 && cells[end - 1] == Blank) end--
        val runs = ArrayList<TermRun>()
        val text = StringBuilder()
        var style = TermStyle()
        for (index in 0 until end) {
            val cell = cells[index]
            if (cell.text.isEmpty()) continue
            if (cell.style != style && text.isNotEmpty()) {
                runs.add(TermRun(text.toString(), style))
                text.setLength(0)
            }
            style = cell.style
            text.append(cell.text)
        }
        if (text.isNotEmpty()) runs.add(TermRun(text.toString(), style))
        return TermLine(runs)
    }
}

private enum class Parse { TEXT, ESCAPE, CHARSET, CSI, STRING, STRING_ESCAPE }

private const val MAX_PARAMS = 64
private const val MAX_VALUE = 9999

/**
 * A small VT emulator for showing shell output: cursor movement, erasing, scrolling regions,
 * the alternate screen and SGR colours. Escape sequences may be split between writes. It
 * answers only cursor and status queries, and only through [write]'s `reply`.
 */
class AnsiScreen(cols: Int, rows: Int, private val scrollbackLimit: Int = 1000) {
    var cols = cols.coerceIn(2, 1000)
        private set
    var rows = rows.coerceIn(1, 500)
        private set
    var cursorColumn = 0
        private set
    var cursorRow = 0
        private set

    /** Arrow keys are sent as `ESC O x` while set. */
    var applicationCursor = false
        private set

    /** Pastes are bracketed while set. */
    var bracketedPaste = false
        private set

    private val history = ArrayDeque<Row>()
    private var screen = MutableList(this.rows) { blankRow() }
    private var mainScreen: MutableList<Row>? = null
    private var style = TermStyle()
    private var top = 0
    private var bottom = this.rows - 1
    private var wrapPending = false
    private var saved = Triple(0, 0, TermStyle())
    private var mainSaved = Triple(0, 0, TermStyle())

    private var state = Parse.TEXT
    private val params = StringBuilder()
    private var highSurrogate: Char? = null

    /** Scrollback followed by the screen. */
    fun lines(): List<TermLine> = history.map { it.line() } + screen.map { it.line() }

    fun write(data: String, reply: ((String) -> Unit)? = null) {
        for (char in data) {
            when (state) {
                Parse.TEXT -> text(char)
                Parse.ESCAPE -> escape(char)
                Parse.CHARSET -> state = Parse.TEXT
                Parse.CSI -> when {
                    char in '@'..'~' -> {
                        state = Parse.TEXT
                        control(char, params.toString(), reply)
                    }
                    char == '\u001b' -> state = Parse.ESCAPE
                    char < ' ' -> text(char)
                    params.length < MAX_PARAMS -> params.append(char)
                }
                // Titles, links and device strings are not shown.
                Parse.STRING -> when (char) {
                    '\u0007' -> state = Parse.TEXT
                    '\u001b' -> state = Parse.STRING_ESCAPE
                }
                Parse.STRING_ESCAPE -> if (char == '\\') state = Parse.TEXT else escape(char)
            }
        }
    }

    fun resize(newCols: Int, newRows: Int) {
        val width = newCols.coerceIn(2, 1000)
        val height = newRows.coerceIn(1, 500)
        if (width == cols && height == rows) return
        fun fit(row: Row) {
            val old = row.cells
            row.cells = Array(width) { old.getOrElse(it) { Blank } }
            row.dirty()
        }
        cols = width
        screen.forEach(::fit)
        mainScreen?.forEach(::fit)
        // Keep the cursor's line; what no longer fits above it goes to the scrollback.
        while (screen.size > height) {
            if (cursorRow >= height) {
                val gone = screen.removeAt(0)
                if (mainScreen == null) remember(gone)
                cursorRow--
            } else {
                screen.removeAt(screen.lastIndex)
            }
        }
        while (screen.size < height) screen.add(blankRow())
        mainScreen?.let { main ->
            while (main.size > height) main.removeAt(0)
            while (main.size < height) main.add(blankRow())
        }
        rows = height
        top = 0
        bottom = height - 1
        cursorRow = cursorRow.coerceIn(0, rows - 1)
        cursorColumn = cursorColumn.coerceIn(0, cols - 1)
        wrapPending = false
    }

    private fun blankRow() = Row(Array(cols) { Blank })

    private fun erased() = Cell(" ", TermStyle(background = style.background))

    private fun remember(row: Row) {
        history.addLast(row)
        while (history.size > scrollbackLimit) history.removeFirst()
    }

    private fun text(char: Char) {
        when (char) {
            '\u001b' -> state = Parse.ESCAPE
            '\r' -> {
                cursorColumn = 0
                wrapPending = false
            }
            '\n', '\u000b', '\u000c' -> lineFeed()
            '\b' -> {
                if (cursorColumn > 0) cursorColumn--
                wrapPending = false
            }
            '\t' -> {
                cursorColumn = ((cursorColumn / 8 + 1) * 8).coerceAtMost(cols - 1)
                wrapPending = false
            }
            else -> if (char >= ' ' && char != '\u007f') glyph(char)
        }
    }

    private fun glyph(char: Char) {
        if (Character.isHighSurrogate(char)) {
            highSurrogate = char
            return
        }
        val high = highSurrogate
        highSurrogate = null
        val value = if (high != null && Character.isLowSurrogate(char)) "$high$char" else char.toString()
        val width = columnsOf(value.codePointAt(0))
        if (width == 0) {
            combine(value)
            return
        }
        if (wrapPending || cursorColumn + width > cols) {
            cursorColumn = 0
            wrapPending = false
            lineFeed()
        }
        val row = screen[cursorRow]
        clearWide(row, cursorColumn)
        if (width == 2) clearWide(row, cursorColumn + 1)
        row.cells[cursorColumn] = Cell(value, style)
        if (width == 2) row.cells[cursorColumn + 1] = Cell("", style)
        row.dirty()
        if (cursorColumn + width >= cols) {
            cursorColumn = cols - 1
            wrapPending = true
        } else {
            cursorColumn += width
        }
    }

    /** Overwriting half of a wide character blanks the other half. */
    private fun clearWide(row: Row, column: Int) {
        if (row.cells[column].text.isEmpty() && column > 0) row.cells[column - 1] = Blank
        if (column + 1 < cols && row.cells[column + 1].text.isEmpty()) row.cells[column + 1] = Blank
    }

    private fun combine(mark: String) {
        var column = if (wrapPending) cursorColumn else cursorColumn - 1
        val row = screen[cursorRow]
        if (column > 0 && row.cells[column].text.isEmpty()) column--
        if (column < 0) return
        val cell = row.cells[column]
        // A bound keeps a stream of marks from growing one cell without end.
        if (cell.text.length < 16) row.cells[column] = cell.copy(text = cell.text + mark)
        row.dirty()
    }

    private fun lineFeed() {
        wrapPending = false
        if (cursorRow == bottom) scrollUp(1) else if (cursorRow < rows - 1) cursorRow++
    }

    private fun scrollUp(count: Int, from: Int = top) {
        repeat(count.coerceAtMost(bottom - from + 1)) {
            val gone = screen.removeAt(from)
            if (from == 0 && mainScreen == null) remember(gone)
            screen.add(bottom, blankRow().also { row -> row.cells.fill(erased()) })
        }
    }

    private fun scrollDown(count: Int, from: Int = top) {
        repeat(count.coerceAtMost(bottom - from + 1)) {
            screen.removeAt(bottom)
            screen.add(from, blankRow().also { row -> row.cells.fill(erased()) })
        }
    }

    private fun escape(char: Char) {
        state = Parse.TEXT
        when (char) {
            '[' -> {
                params.setLength(0)
                state = Parse.CSI
            }
            ']', 'P', 'X', '^', '_' -> state = Parse.STRING
            '(', ')', '*', '+', '#' -> state = Parse.CHARSET
            '7' -> saved = Triple(cursorColumn, cursorRow, style)
            '8' -> restore()
            'D' -> lineFeed()
            'E' -> {
                cursorColumn = 0
                lineFeed()
            }
            'M' -> if (cursorRow == top) scrollDown(1) else if (cursorRow > 0) cursorRow--
            'c' -> reset()
        }
    }

    private fun restore() {
        cursorColumn = saved.first.coerceIn(0, cols - 1)
        cursorRow = saved.second.coerceIn(0, rows - 1)
        style = saved.third
        wrapPending = false
    }

    private fun reset() {
        useAlternate(false)
        history.clear()
        screen = MutableList(rows) { blankRow() }
        style = TermStyle()
        top = 0
        bottom = rows - 1
        cursorColumn = 0
        cursorRow = 0
        wrapPending = false
        applicationCursor = false
        bracketedPaste = false
    }

    private fun moveTo(row: Int, column: Int) {
        cursorRow = row.coerceIn(0, rows - 1)
        cursorColumn = column.coerceIn(0, cols - 1)
        wrapPending = false
    }

    private fun control(command: Char, raw: String, reply: ((String) -> Unit)?) {
        val private = raw.startsWith("?")
        // Other prefixes (`>`, `=`, `<`) are keyboard protocol extensions, not SGR.
        if (raw.isNotEmpty() && raw[0] in "<=>") return
        val numbers = raw.removePrefix("?").split(';', ':')
            .map { it.toIntOrNull()?.coerceIn(0, MAX_VALUE) ?: 0 }
        fun number(index: Int, fallback: Int = 1) = numbers.getOrNull(index)?.takeIf { it > 0 } ?: fallback
        if (private) {
            if (command == 'h' || command == 'l') numbers.forEach { mode(it, command == 'h') }
            return
        }
        when (command) {
            'A' -> moveTo(cursorRow - number(0), cursorColumn)
            'B', 'e' -> moveTo(cursorRow + number(0), cursorColumn)
            'C', 'a' -> moveTo(cursorRow, cursorColumn + number(0))
            'D' -> moveTo(cursorRow, cursorColumn - number(0))
            'E' -> moveTo(cursorRow + number(0), 0)
            'F' -> moveTo(cursorRow - number(0), 0)
            'G', '`' -> moveTo(cursorRow, number(0) - 1)
            'd' -> moveTo(number(0) - 1, cursorColumn)
            'H', 'f' -> moveTo(number(0) - 1, number(1) - 1)
            'J' -> eraseDisplay(numbers[0])
            'K' -> eraseLine(numbers[0])
            'L' -> if (cursorRow in top..bottom) scrollDown(number(0), cursorRow)
            'M' -> if (cursorRow in top..bottom) scrollUp(number(0), cursorRow)
            '@' -> shift(number(0))
            'P' -> shift(-number(0))
            'X' -> erase(cursorRow, cursorColumn, cursorColumn + number(0))
            'S' -> scrollUp(number(0))
            'T' -> scrollDown(number(0))
            'r' -> {
                val first = number(0) - 1
                val last = number(1, rows).coerceAtMost(rows) - 1
                if (first < last) {
                    top = first
                    bottom = last
                    moveTo(0, 0)
                }
            }
            's' -> saved = Triple(cursorColumn, cursorRow, style)
            'u' -> restore()
            'm' -> graphics(numbers)
            'n' -> when (numbers[0]) {
                5 -> reply?.invoke("\u001b[0n")
                6 -> reply?.invoke("\u001b[${cursorRow + 1};${cursorColumn + 1}R")
            }
        }
    }

    private fun mode(number: Int, on: Boolean) {
        when (number) {
            1 -> applicationCursor = on
            2004 -> bracketedPaste = on
            47, 1047 -> useAlternate(on)
            1049 -> {
                if (on) mainSaved = Triple(cursorColumn, cursorRow, style)
                useAlternate(on)
                if (!on) {
                    saved = mainSaved
                    restore()
                }
            }
        }
    }

    private fun useAlternate(on: Boolean) {
        val main = mainScreen
        if (on && main == null) {
            mainScreen = screen
            screen = MutableList(rows) { blankRow() }
        } else if (!on && main != null) {
            screen = main
            mainScreen = null
        }
        top = 0
        bottom = rows - 1
        wrapPending = false
    }

    private fun erase(row: Int, from: Int, until: Int) {
        val line = screen[row]
        for (column in from.coerceAtLeast(0) until until.coerceAtMost(cols)) line.cells[column] = erased()
        line.dirty()
    }

    private fun eraseLine(kind: Int) {
        wrapPending = false
        when (kind) {
            0 -> erase(cursorRow, cursorColumn, cols)
            1 -> erase(cursorRow, 0, cursorColumn + 1)
            2 -> erase(cursorRow, 0, cols)
        }
    }

    private fun eraseDisplay(kind: Int) {
        wrapPending = false
        when (kind) {
            0 -> {
                eraseLine(0)
                for (row in cursorRow + 1 until rows) erase(row, 0, cols)
            }
            1 -> {
                for (row in 0 until cursorRow) erase(row, 0, cols)
                eraseLine(1)
            }
            2 -> for (row in 0 until rows) erase(row, 0, cols)
            3 -> history.clear()
        }
    }

    /** Inserts blanks at the cursor, or deletes cells when [count] is negative. */
    private fun shift(count: Int) {
        val row = screen[cursorRow]
        val cells = row.cells.toMutableList()
        repeat(kotlin.math.abs(count).coerceAtMost(cols - cursorColumn)) {
            if (count > 0) {
                cells.add(cursorColumn, erased())
                cells.removeAt(cells.lastIndex)
            } else {
                cells.removeAt(cursorColumn)
                cells.add(erased())
            }
        }
        row.cells = cells.toTypedArray()
        row.dirty()
    }

    private fun graphics(numbers: List<Int>) {
        var index = 0
        fun extended(): Int? = when (numbers.getOrNull(index + 1)) {
            5 -> numbers.getOrNull(index + 2)?.coerceIn(0, 255).also { index += 2 }
            2 -> {
                val rgb = (2..4).map { numbers.getOrNull(index + it)?.coerceIn(0, 255) ?: 0 }
                index += 4
                TermStyle.RGB or (rgb[0] shl 16) or (rgb[1] shl 8) or rgb[2]
            }
            else -> null
        }
        while (index < numbers.size) {
            val code = numbers[index]
            style = when (code) {
                0 -> TermStyle()
                1 -> style.copy(bold = true)
                2 -> style.copy(dim = true)
                3 -> style.copy(italic = true)
                4 -> style.copy(underline = true)
                7 -> style.copy(inverse = true)
                22 -> style.copy(bold = false, dim = false)
                23 -> style.copy(italic = false)
                24 -> style.copy(underline = false)
                27 -> style.copy(inverse = false)
                in 30..37 -> style.copy(foreground = code - 30)
                38 -> extended()?.let { style.copy(foreground = it) } ?: style
                39 -> style.copy(foreground = -1)
                in 40..47 -> style.copy(background = code - 40)
                48 -> extended()?.let { style.copy(background = it) } ?: style
                49 -> style.copy(background = -1)
                in 90..97 -> style.copy(foreground = code - 90 + 8)
                in 100..107 -> style.copy(background = code - 100 + 8)
                else -> style
            }
            index++
        }
    }
}

/** 0 for combining and format characters, 2 for East Asian wide characters and emoji. */
internal fun columnsOf(point: Int): Int {
    val type = Character.getType(point).toByte()
    if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT) return 0
    val wide = point in 0x1100..0x115F || point in 0x2E80..0x303E || point in 0x3041..0xA4CF ||
        point in 0xAC00..0xD7A3 || point in 0xF900..0xFAFF || point in 0xFE30..0xFE4F ||
        point in 0xFF00..0xFF60 || point in 0xFFE0..0xFFE6 || point in 0x1F300..0x1F64F ||
        point in 0x1F900..0x1F9FF || point in 0x20000..0x3FFFD
    return if (wide) 2 else 1
}
