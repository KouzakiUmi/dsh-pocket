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
    val hidden: Boolean = false,
    val strike: Boolean = false,
) {
    companion object {
        const val RGB = 0x1000000
    }
}

private enum class Parse { TEXT, ESCAPE, CHARSET, CSI, STRING, STRING_ESCAPE }

private const val DEC_GRAPHICS = "◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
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

    var cursorVisible = true
        private set
    val alternate: Boolean get() = mainScreen != null
    val cursorLine: Int get() = if (alternate) cursorRow else history.size + cursorRow

    private var nextId = 0L
    private val history = ArrayDeque<ScreenRow>()
    private var screen = MutableList(this.rows) { blankRow() }
    private var mainScreen: MutableList<ScreenRow>? = null
    private var style = TermStyle()
    private var top = 0
    private var bottom = this.rows - 1
    private var wrapPending = false
    private var saved = Triple(0, 0, TermStyle())
    private var mainCursor = ScreenCursor(0, 0)
    private var mainStyle = TermStyle()
    private var autoWrap = true
    private var originMode = false
    private var insertMode = false

    private var state = Parse.TEXT
    private val params = StringBuilder()
    private var highSurrogate: Char? = null
    private var designateGraphics = false
    private var lineDrawing = false

    /** Scrollback followed by the screen. */
    fun lines(): List<TermLine> = buildList {
        if (!alternate) for (row in history) add(row.line())
        for (row in screen) add(row.line())
    }

    fun write(data: String, reply: ((String) -> Unit)? = null) {
        for (char in data) {
            // JSON frames arrive as decoded strings. A supplementary code point can
            // still straddle two writes. Never join across an intervening control.
            val high = highSurrogate
            if (high != null) {
                highSurrogate = null
                if (char.isLowSurrogate()) {
                    glyph("$high$char")
                    continue
                }
                glyph("\uFFFD")
            }
            if (char == '\u0018' || char == '\u001a') {
                state = Parse.TEXT
                continue
            }
            when (state) {
                Parse.TEXT -> text(char)
                Parse.ESCAPE -> escape(char)
                Parse.CHARSET -> {
                    if (designateGraphics) lineDrawing = char == '0'
                    state = Parse.TEXT
                }
                Parse.CSI -> when {
                    char in '@'..'~' -> {
                        state = Parse.TEXT
                        if (params.length <= MAX_PARAMS) control(char, params.toString(), reply)
                    }
                    char == '\u001b' -> state = Parse.ESCAPE
                    char < ' ' -> text(char)
                    params.length <= MAX_PARAMS -> params.append(char)
                }
                // Titles, links and device strings are not shown.
                Parse.STRING -> when (char) {
                    '\u0007', '\u009c' -> state = Parse.TEXT
                    '\u001b' -> state = Parse.STRING_ESCAPE
                }
                Parse.STRING_ESCAPE -> state = when (char) {
                    '\\', '\u0007', '\u009c' -> Parse.TEXT
                    '\u001b' -> Parse.STRING_ESCAPE
                    else -> Parse.STRING
                }
            }
        }
    }

    fun resize(newCols: Int, newRows: Int) {
        val width = newCols.coerceIn(2, 1000)
        val height = newRows.coerceIn(1, 500)
        if (width == cols && height == rows) return
        val oldCols = cols
        cols = width
        val active = ScreenCursor(cursorRow, cursorColumn, wrapPending)
        val main = mainScreen ?: screen
        val current = if (alternate) mainCursor else active
        val absolute = current.copy(row = history.size + current.row)
        val (all, mapped) = if (oldCols != width) {
            reflow(history + main, absolute, width, height, scrollbackLimit.coerceAtLeast(0), ::blankRow)
        } else {
            val retained = ArrayDeque(history)
            retained.addAll(main)
            retained to absolute
        }
        while (all.size > height && all.lastIndex > mapped.row && all.last().end() == 0) all.removeLast()
        while (all.size < height) all.addLast(blankRow())
        val start = (all.size - height).coerceAtMost(mapped.row)
        history.clear()
        repeat(start) { remember(all.removeFirst()) }
        main.clear()
        repeat(height) { main.add(all.removeFirst()) }
        val adjusted = mapped.copy(row = mapped.row - start)

        // A full-screen application owns a fixed grid. It redraws on SIGWINCH, while
        // the inactive shell and its scrollback still reflow behind it.
        if (alternate) {
            mainCursor = adjusted
            screen = MutableList(height) { index ->
                blankRow().also { dest ->
                    screen.getOrNull(index)?.let { old ->
                        val count = minOf(width, old.cells.size)
                        old.cells.copyInto(dest.cells, endIndex = count)
                        if (old.cells.getOrNull(count)?.text == "") dest.cells[count - 1] = Blank
                    }
                }
            }
        }
        val target = if (alternate) active.copy(pending = false) else adjusted
        rows = height
        top = 0
        bottom = height - 1
        cursorRow = target.row.coerceIn(0, rows - 1)
        cursorColumn = target.column.coerceIn(0, cols - 1)
        wrapPending = target.pending
    }

    private fun blankRow() = ScreenRow(++nextId, Array(cols) { Blank })

    private fun erased() = if (style.background == -1) Blank else Cell(" ", TermStyle(background = style.background))

    private fun remember(row: ScreenRow) {
        history.addLast(row)
        while (history.size > scrollbackLimit.coerceAtLeast(0)) history.removeFirst()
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
            '\u009b' -> escape('[')
            '\u0090', '\u0098', '\u009d', '\u009e', '\u009f' -> state = Parse.STRING
            else -> when {
                char < ' ' || char in '\u007f'..'\u009f' -> Unit
                char.isHighSurrogate() -> highSurrogate = char
                char.isLowSurrogate() -> glyph("\uFFFD")
                lineDrawing && char in '`'..'~' -> glyph(DEC_GRAPHICS[char - '`'].toString())
                else -> glyph(char.toString())
            }
        }
    }

    private fun glyph(value: String) {
        val point = value.codePointAt(0)
        val width = columnsOf(point)
        if (point >= 0x300 && combine(value, point, width)) return
        if (width == 0) return
        put(value, width, style)
    }

    private fun put(value: String, width: Int, rendition: TermStyle) {
        if (wrapPending || cursorColumn + width > cols) {
            if (autoWrap) {
                screen[cursorRow].wrapAt = if (wrapPending) cols else cursorColumn
                cursorColumn = 0
                lineFeed(soft = true)
            } else if (cursorColumn + width > cols) {
                return
            }
        }
        val row = screen[cursorRow]
        if (insertMode) shift(width)
        clearWide(row, cursorColumn)
        if (width == 2) clearWide(row, cursorColumn + 1)
        row.cells[cursorColumn] = Cell(value, rendition)
        if (width == 2) row.cells[cursorColumn + 1] = Cell("", rendition)
        row.dirty()
        wrapPending = cursorColumn + width >= cols
        cursorColumn = (cursorColumn + width).coerceAtMost(cols - 1)
    }

    /** Overwriting half of a wide character blanks the other half. */
    private fun clearWide(row: ScreenRow, column: Int) {
        if (row.cells[column].text.isEmpty() && column > 0) row.cells[column - 1] = Blank
        if (column + 1 < cols && row.cells[column + 1].text.isEmpty()) row.cells[column + 1] = Blank
    }

    private fun combine(mark: String, point: Int, width: Int): Boolean {
        var column = if (wrapPending) cursorColumn else cursorColumn - 1
        val row = screen[cursorRow]
        if (column > 0 && row.cells[column].text.isEmpty()) column--
        if (column < 0) return false
        val cell = row.cells[column]
        val flagPair = point in 0x1F1E6..0x1F1FF &&
            cell.text.length == 2 && cell.text.codePointAt(0) in 0x1F1E6..0x1F1FF
        if (width != 0 && !cell.text.endsWith('\u200D') && !flagPair) return false
        // Bound a stream of zero-width marks without splitting an accepted code point.
        if (cell.text.length + mark.length > 64) return true
        val combined = cell.text + mark
        val isWide = row.cells.getOrNull(column + 1)?.text == ""
        if (!isWide && (point == 0xFE0F || point == 0x20E3 || width == 2)) {
            row.cells[column] = Blank
            cursorColumn = column
            wrapPending = false
            put(combined, 2, cell.style)
        } else {
            row.cells[column] = cell.copy(text = combined)
        }
        row.dirty()
        return true
    }

    private fun lineFeed(soft: Boolean = false) {
        if (!soft && screen[cursorRow].wrapAt > 0) screen[cursorRow].wrapAt = 0
        wrapPending = false
        if (cursorRow == bottom) scrollUp(1) else if (cursorRow < rows - 1) cursorRow++
    }

    private fun scrollUp(count: Int, from: Int = top, record: Boolean = true) {
        repeat(count.coerceAtMost(bottom - from + 1)) {
            val gone = screen.removeAt(from)
            if (record && from == 0 && bottom == rows - 1 && !alternate) remember(gone)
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
            '(', ')', '*', '+', '#' -> {
                designateGraphics = char == '('
                state = Parse.CHARSET
            }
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
        cursorVisible = true
        originMode = false
        autoWrap = true
        insertMode = false
        lineDrawing = false
        saved = Triple(0, 0, TermStyle())
    }

    private fun moveTo(row: Int, column: Int) {
        cursorRow = if (originMode) row.coerceIn(top, bottom) else row.coerceIn(0, rows - 1)
        cursorColumn = column.coerceIn(0, cols - 1)
        wrapPending = false
    }

    private fun control(command: Char, raw: String, reply: ((String) -> Unit)?) {
        val isPrivate = raw.startsWith("?")
        // Other prefixes (`>`, `=`, `<`) are keyboard protocol extensions, not SGR.
        if (raw.isNotEmpty() && raw[0] in "<=>") return
        val args = raw.removePrefix("?")
        if (args.any { it !in '0'..'9' && it != ';' && it != ':' }) return
        val values = if (command == 'm') args.replace(":2::", ":2:") else args
        val numbers = values.split(';', ':')
            .map { it.toIntOrNull()?.coerceIn(0, MAX_VALUE) ?: 0 }
        fun number(index: Int, fallback: Int = 1) = numbers.getOrNull(index)?.takeIf { it > 0 } ?: fallback
        if (isPrivate) {
            if (command == 'h' || command == 'l') numbers.forEach { mode(it, command == 'h') }
            return
        }
        val origin = if (originMode) top else 0
        when (command) {
            'h', 'l' -> if (4 in numbers) insertMode = command == 'h'
            'A' -> moveTo(cursorRow - number(0), cursorColumn)
            'B', 'e' -> moveTo(cursorRow + number(0), cursorColumn)
            'C', 'a' -> moveTo(cursorRow, cursorColumn + number(0))
            'D' -> moveTo(cursorRow, cursorColumn - number(0))
            'E' -> moveTo(cursorRow + number(0), 0)
            'F' -> moveTo(cursorRow - number(0), 0)
            'G', '`' -> moveTo(cursorRow, number(0) - 1)
            'd' -> moveTo(origin + number(0) - 1, cursorColumn)
            'H', 'f' -> moveTo(origin + number(0) - 1, number(1) - 1)
            'J' -> eraseDisplay(numbers[0])
            'K' -> eraseLine(numbers[0])
            'L' -> if (cursorRow in top..bottom) scrollDown(number(0), cursorRow)
            'M' -> if (cursorRow in top..bottom) scrollUp(number(0), cursorRow, record = false)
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
                    moveTo(if (originMode) first else 0, 0)
                }
            }
            's' -> saved = Triple(cursorColumn, cursorRow, style)
            'u' -> restore()
            'm' -> graphics(numbers)
            'n' -> when (numbers[0]) {
                5 -> reply?.invoke("\u001b[0n")
                6 -> reply?.invoke("\u001b[${cursorRow - origin + 1};${cursorColumn + 1}R")
            }
        }
    }

    private fun mode(number: Int, on: Boolean) {
        when (number) {
            1 -> applicationCursor = on
            6 -> {
                originMode = on
                moveTo(if (on) top else 0, 0)
            }
            7 -> autoWrap = on
            25 -> cursorVisible = on
            2004 -> bracketedPaste = on
            47, 1047, 1049 -> useAlternate(on)
            1048 -> if (on) saved = Triple(cursorColumn, cursorRow, style) else restore()
        }
    }

    private fun useAlternate(on: Boolean) {
        if (alternate == on) return
        if (on) {
            mainCursor = ScreenCursor(cursorRow, cursorColumn, wrapPending)
            mainStyle = style
            mainScreen = screen
            screen = MutableList(rows) { blankRow() }
            cursorRow = 0
            cursorColumn = 0
            wrapPending = false
        } else {
            screen = checkNotNull(mainScreen)
            mainScreen = null
            cursorRow = mainCursor.row
            cursorColumn = mainCursor.column
            wrapPending = mainCursor.pending
            style = mainStyle
        }
        top = 0
        bottom = rows - 1
    }

    private fun erase(row: Int, from: Int, until: Int) {
        val line = screen[row]
        val start = from.coerceAtLeast(0)
        val end = until.coerceAtMost(cols)
        if (end <= start) return
        clearWide(line, start)
        clearWide(line, end - 1)
        line.cells.fill(erased(), start, end)
        if (end >= line.wrapAt && line.wrapAt > 0) line.wrapAt = 0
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
            3 -> if (!alternate) history.clear()
        }
    }

    /** Inserts blanks at the cursor, or deletes cells when [count] is negative. */
    private fun shift(count: Int) {
        val row = screen[cursorRow]
        val cells = row.cells
        val size = kotlin.math.abs(count).coerceAtMost(cols - cursorColumn)
        // Repair both edges before moving a run of cells across them.
        fun split(at: Int) {
            if (at in 1 until cols && cells[at].text.isEmpty()) {
                cells[at - 1] = Blank
                cells[at] = Blank
            }
        }
        split(cursorColumn)
        if (count > 0) {
            split(cols - size)
            cells.copyInto(cells, cursorColumn + size, cursorColumn, cols - size)
            cells.fill(erased(), cursorColumn, cursorColumn + size)
        } else {
            split(cursorColumn + size)
            cells.copyInto(cells, cursorColumn, cursorColumn + size, cols)
            cells.fill(erased(), cols - size, cols)
        }
        row.wrapAt = 0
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
                8 -> style.copy(hidden = true)
                9 -> style.copy(strike = true)
                22 -> style.copy(bold = false, dim = false)
                23 -> style.copy(italic = false)
                24 -> style.copy(underline = false)
                27 -> style.copy(inverse = false)
                28 -> style.copy(hidden = false)
                29 -> style.copy(strike = false)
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
    if (point < 0x300) return 1
    if (point in 0x1F3FB..0x1F3FF || point in 0xFE00..0xFE0F) return 0
    val type = Character.getType(point).toByte()
    if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT ||
        type == Character.COMBINING_SPACING_MARK
    ) return 0
    val wide = point in 0x1100..0x115F || point in 0x2E80..0x303E || point in 0x3041..0xA4CF ||
        point in 0xAC00..0xD7A3 || point in 0xF900..0xFAFF || point in 0xFE30..0xFE4F ||
        point in 0xFF00..0xFF60 || point in 0xFFE0..0xFFE6 || point in 0x1F1E6..0x1F1FF ||
        point in 0x1F300..0x1F6FF || point in 0x1F900..0x1FAFF || point in 0x20000..0x3FFFD
    return if (wide) 2 else 1
}
