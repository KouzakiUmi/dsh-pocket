package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import kotlin.math.min

/**
 * Pure text splitting, OSC stripping, SGR state carry-over across rows, and
 * ANSI span parsing for [NativeOutputDialog]. Matches `output_page.dart` and
 * `render/ansi_text.dart`.
 */
internal object NativeOutputText {
    const val MAX_ROW_CHARS = 4000
    const val DRAG_ROWS = 1500
    private const val CSI_MAX = 4000
    private const val ESCAPE_LOOK_BACK = 4096

    data class Document(
        val source: String,
        val bounds: IntArray,
        val carried: Map<Int, String>,
        val coloured: Boolean,
        val lines: Int,
        val chars: Int,
    ) {
        val rowCount: Int get() = bounds.size / 2

        fun rawRow(index: Int): String = source.substring(bounds[index * 2], bounds[index * 2 + 1])

        fun renderRow(index: Int, baseColor: Int, ansi16: IntArray): CharSequence {
            val text = rawRow(index)
            if (!coloured) return text
            val prefix = carried[index]
            return parseAnsi(if (prefix == null) text else prefix + text, baseColor, ansi16)
        }
    }

    fun prepare(text: String, ansi: Boolean): Document {
        val coloured = ansi && hasAnsi(text)
        val source = if (coloured) stripOsc(text) else text
        val (bounds, lines) = rowBounds(source, ansi = coloured)
        val state = if (coloured) SgrCarry(source) else null
        val carried = if (state == null) emptyMap() else carry(state, bounds)
        // Count original line breaks even when a removed OSC contained a newline.
        val originalLines = if (source === text) lines else 1 + text.count { it == '\n' }
        return Document(source, bounds, carried, coloured, originalLines, source.length - (state?.escapeChars ?: 0))
    }

    fun hasAnsi(input: String): Boolean = input.indexOf('\u001B') >= 0

    fun stripOsc(input: String): String {
        val first = input.indexOf("\u001B]")
        if (first < 0) return input
        val out = StringBuilder(input.length)
        var pos = 0
        var esc = first
        while (esc >= 0) {
            var i = esc + 2
            var end = -1
            while (i < input.length) {
                val c = input[i]
                if (c == '\u0007') {
                    end = i + 1
                    break
                }
                if (c == '\u001B') {
                    if (i + 1 < input.length && input[i + 1] == '\\') {
                        end = i + 2
                    }
                    break
                }
                i++
            }
            if (end >= 0) {
                out.append(input, pos, esc)
                pos = end
                esc = input.indexOf("\u001B]", pos)
            } else {
                esc = input.indexOf("\u001B]", esc + 2)
            }
        }
        out.append(input, pos, input.length)
        return out.toString()
    }

    fun stripAnsi(input: String): String {
        if (!hasAnsi(input)) return input
        val noOsc = stripOsc(input)
        val first = noOsc.indexOf("\u001B[")
        if (first < 0) return noOsc
        val out = StringBuilder(noOsc.length)
        var pos = 0
        var esc = first
        while (esc >= 0) {
            var i = esc + 2
            while (i < noOsc.length) {
                val c = noOsc[i]
                if ((c in '0'..'9') || c == ';' || c == '?') {
                    i++
                } else {
                    break
                }
            }
            if (i < noOsc.length && (noOsc[i] in 'A'..'Z' || noOsc[i] in 'a'..'z')) {
                out.append(noOsc, pos, esc)
                pos = i + 1
                esc = noOsc.indexOf("\u001B[", pos)
            } else {
                esc = noOsc.indexOf("\u001B[", esc + 2)
            }
        }
        out.append(noOsc, pos, noOsc.length)
        return out.toString()
    }

    private fun rowBounds(text: String, ansi: Boolean): Pair<IntArray, Int> {
        var lines = 1
        val bounds = ArrayList<Int>(256)
        var start = 0
        while (true) {
            val nl = text.indexOf('\n', start)
            val end = if (nl < 0) text.length else nl
            var from = start
            while (end - from > MAX_ROW_CHARS) {
                var cut = from + MAX_ROW_CHARS
                if (ansi) {
                    val escape = ansiEscapeStartAround(text, cut)
                    if (escape > from) cut = escape
                }
                if (cut > from && Character.isHighSurrogate(text[cut - 1])) cut--
                if (cut <= from) cut = min(end, from + MAX_ROW_CHARS)
                bounds.add(from)
                bounds.add(cut)
                from = cut
            }
            bounds.add(from)
            bounds.add(end)
            if (nl < 0) break
            lines++
            start = nl + 1
        }
        return bounds.toIntArray() to lines
    }

    private fun ansiEscapeStartAround(text: String, index: Int): Int {
        if (index <= 0 || index >= text.length) return -1
        var esc = -1
        val floor = if (index > ESCAPE_LOOK_BACK) index - ESCAPE_LOOK_BACK else 0
        for (i in index - 1 downTo floor) {
            if (text[i] == '\u001B') {
                esc = i
                break
            }
        }
        if (esc < 0 || esc + 1 >= text.length) return -1
        return when (text[esc + 1]) {
            ']' -> {
                val limit = min(esc + ESCAPE_LOOK_BACK, text.length)
                for (i in esc + 2 until limit) {
                    val c = text[i]
                    if (c == '\u0007') return if (i >= index) esc else -1
                    if (c == '\u001B') {
                        val st = i + 1 < text.length && text[i + 1] == '\\'
                        val end = if (st) i + 2 else i
                        return if (end > index) esc else -1
                    }
                }
                -1
            }
            '\\' -> if (index == esc + 1) esc else -1
            '[' -> {
                val (params, end) = csiAt(text, esc)
                if (end > 0) {
                    if (end > index) esc else -1
                } else {
                    if (params >= index) esc else -1
                }
            }
            else -> -1
        }
    }

    private fun csiAt(text: String, esc: Int): Pair<Int, Int> {
        var i = esc + 2
        val limit = min(esc + CSI_MAX, text.length)
        while (i < limit) {
            val c = text[i]
            if (!((c in '0'..'9') || c == ';' || c == '?')) break
            i++
        }
        if (i >= limit) return i to -1
        val c = text[i]
        val isLetter = (c in 'A'..'Z') || (c in 'a'..'z')
        return i to (if (isLetter) i + 1 else -1)
    }

    private fun carry(state: SgrCarry, bounds: IntArray): Map<Int, String> {
        val carried = HashMap<Int, String>()
        val rows = bounds.size / 2
        for (row in 0 until rows) {
            val prefix = state.prefix()
            if (prefix.isNotEmpty()) carried[row] = prefix
            state.advanceTo(bounds[row * 2 + 1])
        }
        return carried
    }

    private class SgrCarry(private val source: String) {
        private var fg: String? = null
        private var bg: String? = null
        private var bold = false
        private var italic = false
        private var underline = false
        private var cachedPrefix: String? = ""
        private var nextEsc = -2
        private var from = 0
        var escapeChars = 0
            private set

        fun advanceTo(end: Int) {
            while (true) {
                if (nextEsc == -2) nextEsc = source.indexOf('\u001B', from)
                if (nextEsc < 0 || nextEsc >= end) return
                val esc = nextEsc
                val isCsi = esc + 1 < source.length && source[esc + 1] == '['
                val (paramsEnd, stop) = if (isCsi) csiAt(source, esc) else (esc to -1)
                if (stop > end) return
                from = esc + 1
                nextEsc = -2
                if (stop < 0) continue
                escapeChars += stop - esc
                if (source[paramsEnd] == 'm') apply(source.substring(esc + 2, paramsEnd))
            }
        }

        private fun apply(raw: String) {
            val params = parseSgrParams(raw)
            var i = 0
            while (i < params.size) {
                val code = params[i]
                when {
                    code == 0 -> {
                        fg = null
                        bg = null
                        bold = false
                        italic = false
                        underline = false
                    }
                    code == 1 -> bold = true
                    code == 3 -> italic = true
                    code == 4 -> underline = true
                    code == 22 -> bold = false
                    code == 23 -> italic = false
                    code == 24 -> underline = false
                    code == 39 -> fg = null
                    code == 49 -> bg = null
                    code in 30..37 || code in 90..97 -> fg = code.toString()
                    code in 40..47 || code in 100..107 -> bg = code.toString()
                    code == 38 || code == 48 -> {
                        if (i + 1 >= params.size) break
                        var colour: String? = null
                        if (params[i + 1] == 5) {
                            if (i + 2 >= params.size) {
                                i += 1
                            } else {
                                val n = params[i + 2]
                                if (n in 0..255) colour = "$code;5;$n"
                                i += 2
                            }
                        } else if (params[i + 1] == 2) {
                            if (i + 4 >= params.size) {
                                i = params.size - 1
                            } else {
                                colour = "$code;2;${params[i + 2]};${params[i + 3]};${params[i + 4]}"
                                i += 4
                            }
                        }
                        if (colour != null) {
                            if (code == 38) fg = colour else bg = colour
                        }
                    }
                }
                i++
            }
            cachedPrefix = null
        }

        fun prefix(): String {
            cachedPrefix?.let { return it }
            val parts = ArrayList<String>(5)
            if (bold) parts.add("1")
            if (italic) parts.add("3")
            if (underline) parts.add("4")
            fg?.let(parts::add)
            bg?.let(parts::add)
            return (if (parts.isEmpty()) "" else "\u001B[${parts.joinToString(";")}m").also { cachedPrefix = it }
        }
    }

    fun parseAnsi(input: String, baseColor: Int, ansi16: IntArray): CharSequence {
        val source = stripOsc(input)
        if (!hasAnsi(source)) return source
        val out = SpannableStringBuilder()
        var fg: Int? = null
        var bg: Int? = null
        var bold = false
        var italic = false
        var underline = false
        var last = 0
        var esc = source.indexOf("\u001B[")

        fun flush(end: Int) {
            if (end <= last) return
            val start = out.length
            out.append(source, last, end)
            val stop = out.length
            if (fg != null && fg != baseColor) {
                out.setSpan(ForegroundColorSpan(fg!!), start, stop, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (bg != null) {
                out.setSpan(BackgroundColorSpan(bg!!), start, stop, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val style = when {
                bold && italic -> Typeface.BOLD_ITALIC
                bold -> Typeface.BOLD
                italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL) {
                out.setSpan(StyleSpan(style), start, stop, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (underline) {
                out.setSpan(UnderlineSpan(), start, stop, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        while (esc >= 0) {
            var p = esc + 2
            while (p < source.length) {
                val c = source[p]
                if ((c in '0'..'9') || c == ';' || c == '?') p++ else break
            }
            if (p >= source.length || !(source[p] in 'A'..'Z' || source[p] in 'a'..'z')) {
                esc = source.indexOf("\u001B[", esc + 2)
                continue
            }
            flush(esc)
            last = p + 1
            if (source[p] == 'm') {
                val params = parseSgrParams(source.substring(esc + 2, p))
                var i = 0
                while (i < params.size) {
                    val code = params[i]
                    when {
                        code == 0 -> {
                            fg = null
                            bg = null
                            bold = false
                            italic = false
                            underline = false
                        }
                        code == 1 -> bold = true
                        code == 3 -> italic = true
                        code == 4 -> underline = true
                        code == 22 -> bold = false
                        code == 23 -> italic = false
                        code == 24 -> underline = false
                        code == 39 -> fg = null
                        code == 49 -> bg = null
                        code in 30..37 -> fg = ansi16.getOrNull(code - 30)
                        code in 90..97 -> fg = ansi16.getOrNull(code - 82)
                        code in 40..47 -> bg = ansi16.getOrNull(code - 40)?.let(::bgAlpha)
                        code in 100..107 -> bg = ansi16.getOrNull(code - 92)?.let(::bgAlpha)
                        code == 38 || code == 48 -> {
                            val (color, consumed) = extendedColor(params, i, ansi16)
                            if (code == 38) {
                                if (color != null) fg = color
                            } else if (color != null) {
                                bg = bgAlpha(color)
                            }
                            i += consumed
                        }
                    }
                    i++
                }
            }
            esc = source.indexOf("\u001B[", last)
        }
        flush(source.length)
        return out
    }

    private fun parseSgrParams(raw: String): IntArray {
        if (raw.isEmpty()) return intArrayOf(0)
        val parts = raw.split(';')
        return IntArray(parts.size) { idx -> parts[idx].toIntOrNull() ?: 0 }
    }

    private fun extendedColor(params: IntArray, i: Int, ansi16: IntArray): Pair<Int?, Int> {
        if (i + 1 >= params.size) return null to 0
        return when (params[i + 1]) {
            5 -> {
                if (i + 2 >= params.size) null to 1
                else xterm256(params[i + 2], ansi16) to 2
            }
            2 -> {
                if (i + 4 >= params.size) null to (params.size - i - 1)
                else rgb(
                    params[i + 2].coerceIn(0, 255),
                    params[i + 3].coerceIn(0, 255),
                    params[i + 4].coerceIn(0, 255),
                ) to 4
            }
            else -> null to 0
        }
    }

    private fun xterm256(n: Int, ansi16: IntArray): Int? {
        if (n !in 0..255) return null
        if (n < 16) return ansi16.getOrNull(n)
        if (n < 232) {
            val v = n - 16
            val steps = intArrayOf(0, 95, 135, 175, 215, 255)
            return rgb(steps[v / 36], steps[(v % 36) / 6], steps[v % 6])
        }
        val gray = 8 + (n - 232) * 10
        return rgb(gray, gray, gray)
    }

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun bgAlpha(color: Int): Int = (color and 0x00FFFFFF) or (0x2E shl 24)

    private fun IntArray.getOrNull(index: Int): Int? = if (index in indices) this[index] else null
}
