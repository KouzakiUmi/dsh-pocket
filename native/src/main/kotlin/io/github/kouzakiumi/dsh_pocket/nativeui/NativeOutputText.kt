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
            val start = bounds[index * 2]
            val end = bounds[index * 2 + 1]
            if (!coloured) return source.substring(start, end)
            return parseAnsiRange(source, start, end, carried[index], baseColor, ansi16)
        }
    }

    fun prepare(text: String, ansi: Boolean): Document {
        val coloured = ansi && hasAnsi(text)
        if (!coloured) {
            val indexed = indexRows(text, ansi = false, state = null)
            return Document(text, indexed.bounds, emptyMap(), false, indexed.lines, text.length)
        }
        val stripped = stripOscCounted(text)
        val state = SgrCarry(stripped.text)
        val indexed = indexRows(stripped.text, ansi = true, state = state)
        // Count original line breaks even when a removed OSC contained a newline.
        val originalLines = indexed.lines + stripped.removedNewlines
        return Document(
            source = stripped.text,
            bounds = indexed.bounds,
            carried = indexed.carried,
            coloured = true,
            lines = originalLines,
            chars = stripped.text.length - state.escapeChars,
        )
    }

    fun hasAnsi(input: String): Boolean = input.indexOf('\u001B') >= 0

    fun stripOsc(input: String): String = stripOscCounted(input).text

    private class StripResult(val text: String, val removedNewlines: Int)

    private fun stripOscCounted(input: String): StripResult {
        val first = input.indexOf("\u001B]")
        if (first < 0) return StripResult(input, 0)
        val out = StringBuilder(input.length)
        var pos = 0
        var esc = first
        var removedNewlines = 0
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
                for (k in esc until end) {
                    if (input[k] == '\n') removedNewlines++
                }
                pos = end
                esc = input.indexOf("\u001B]", pos)
            } else {
                esc = input.indexOf("\u001B]", esc + 2)
            }
        }
        out.append(input, pos, input.length)
        return StripResult(out.toString(), removedNewlines)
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

    private class IndexedRows(
        val bounds: IntArray,
        val lines: Int,
        val carried: Map<Int, String>,
    )

    private fun indexRows(text: String, ansi: Boolean, state: SgrCarry?): IndexedRows {
        var lines = 1
        var bounds = IntArray(512)
        var boundSize = 0
        var rowCount = 0
        var prefixIds: IntArray? = null

        fun emitRow(from: Int, end: Int) {
            if (boundSize + 2 > bounds.size) {
                bounds = bounds.copyOf(bounds.size * 2)
            }
            bounds[boundSize++] = from
            bounds[boundSize++] = end
            if (state != null) {
                val pid = state.currentPrefixId()
                if (pid != 0) {
                    var ids = prefixIds
                    if (ids == null) {
                        ids = IntArray(maxOf(256, rowCount + 1))
                        prefixIds = ids
                    } else if (rowCount >= ids.size) {
                        ids = ids.copyOf(maxOf(ids.size * 2, rowCount + 1))
                        prefixIds = ids
                    }
                    ids[rowCount] = pid
                }
                state.advanceTo(end)
            }
            rowCount++
        }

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
                // Back off only to keep a valid surrogate pair together. A lone
                // high surrogate before an escape must not push the cut back to
                // the row start and force a blind cut through the sequence.
                if (Character.isHighSurrogate(text[cut - 1]) && Character.isLowSurrogate(text[cut])) cut--
                emitRow(from, cut)
                from = cut
            }
            emitRow(from, end)
            if (nl < 0) break
            lines++
            start = nl + 1
        }

        val finalBounds = if (boundSize == bounds.size) bounds else bounds.copyOf(boundSize)
        val ids = prefixIds
        val carried: Map<Int, String> = if (state == null || ids == null) {
            emptyMap()
        } else {
            val trimmedIds = if (ids.size >= rowCount) ids else ids.copyOf(rowCount)
            CarriedPrefixMap(trimmedIds, rowCount, state.prefixTableArray())
        }
        return IndexedRows(finalBounds, lines, carried)
    }

    /** Compact zero-node read-only map backed by per-row prefix IDs and an interned table. */
    private class CarriedPrefixMap(
        private val prefixIds: IntArray,
        private val rowCount: Int,
        private val table: Array<String>,
    ) : AbstractMap<Int, String>() {
        override fun get(key: Int): String? {
            if (key < 0 || key >= rowCount) return null
            val id = prefixIds[key]
            return if (id == 0) null else table[id]
        }

        override fun containsKey(key: Int): Boolean = get(key) != null

        override val size: Int by lazy(LazyThreadSafetyMode.NONE) {
            var count = 0
            for (i in 0 until rowCount) {
                if (prefixIds[i] != 0) count++
            }
            count
        }

        override val entries: Set<Map.Entry<Int, String>> by lazy(LazyThreadSafetyMode.NONE) {
            val result = LinkedHashSet<Map.Entry<Int, String>>()
            for (i in 0 until rowCount) {
                val id = prefixIds[i]
                if (id != 0) result.add(java.util.AbstractMap.SimpleImmutableEntry(i, table[id]))
            }
            result
        }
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
                val paramsEnd = csiParamsEnd(text, esc)
                val end = csiStop(text, paramsEnd)
                if (end > 0) {
                    if (end > index) esc else -1
                } else {
                    if (paramsEnd >= index) esc else -1
                }
            }
            else -> -1
        }
    }

    private fun csiParamsEnd(text: String, esc: Int): Int {
        var i = esc + 2
        val limit = min(esc + CSI_MAX, text.length)
        while (i < limit) {
            val c = text[i]
            if (!((c in '0'..'9') || c == ';' || c == '?')) break
            i++
        }
        return i
    }

    private fun csiStop(text: String, paramsEnd: Int): Int {
        val limit = text.length
        if (paramsEnd >= limit) return -1
        val c = text[paramsEnd]
        return if ((c in 'A'..'Z') || (c in 'a'..'z')) paramsEnd + 1 else -1
    }

    /** Zero-allocation SGR parameter parser into a reusable [IntArray] buffer. */
    private fun parseSgrParamsInto(source: String, start: Int, end: Int, buf: IntArray): Pair<IntArray, Int> {
        if (start >= end) {
            buf[0] = 0
            return buf to 1
        }
        var target = buf
        var count = 0
        var i = start
        while (true) {
            var value = 0
            var valid = true
            var hasDigit = false
            while (i < end && source[i] != ';') {
                val c = source[i]
                if (c in '0'..'9') {
                    hasDigit = true
                    if (valid) {
                        val next = value.toLong() * 10L + (c - '0')
                        if (next > Int.MAX_VALUE) valid = false else value = next.toInt()
                    }
                } else {
                    valid = false
                }
                i++
            }
            if (count == target.size) {
                target = target.copyOf(target.size * 2)
            }
            target[count++] = if (hasDigit && valid) value else 0
            if (i >= end) break
            i++ // skip ';'
        }
        return target to count
    }

    private class SgrCarry(private val source: String) {
        private var fg = 0
        private var bg = 0
        private var fgRaw: String? = null
        private var bgRaw: String? = null
        private var flags = 0 // bit 0=bold, bit 1=italic, bit 2=underline
        private var paramBuf = IntArray(16)

        private var cachedPrefixId = 0
        private var dirtyPrefix = false
        private val prefixTable = ArrayList<String>(8).apply { add("") }
        private val prefixIndex = HashMap<String, Int>()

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
                val paramsEnd: Int
                val stop: Int
                if (isCsi) {
                    paramsEnd = csiParamsEnd(source, esc)
                    stop = if (paramsEnd < min(esc + CSI_MAX, source.length)) csiStop(source, paramsEnd) else -1
                } else {
                    paramsEnd = esc
                    stop = -1
                }
                if (stop > end) return
                from = if (stop > 0) stop else esc + 1
                nextEsc = -2
                if (stop < 0) continue
                escapeChars += stop - esc
                if (source[paramsEnd] == 'm') apply(esc + 2, paramsEnd)
            }
        }

        private fun apply(start: Int, end: Int) {
            val (params, count) = parseSgrParamsInto(source, start, end, paramBuf)
            paramBuf = params
            var i = 0
            while (i < count) {
                val code = params[i]
                when {
                    code == 0 -> {
                        fg = 0
                        bg = 0
                        fgRaw = null
                        bgRaw = null
                        flags = 0
                    }
                    code == 1 -> flags = flags or FLAG_BOLD
                    code == 3 -> flags = flags or FLAG_ITALIC
                    code == 4 -> flags = flags or FLAG_UNDERLINE
                    code == 22 -> flags = flags and FLAG_BOLD.inv()
                    code == 23 -> flags = flags and FLAG_ITALIC.inv()
                    code == 24 -> flags = flags and FLAG_UNDERLINE.inv()
                    code == 39 -> {
                        fg = 0
                        fgRaw = null
                    }
                    code == 49 -> {
                        bg = 0
                        bgRaw = null
                    }
                    code in 30..37 || code in 90..97 -> {
                        fg = COLOR_BASIC or code
                        fgRaw = null
                    }
                    code in 40..47 || code in 100..107 -> {
                        bg = COLOR_BASIC or code
                        bgRaw = null
                    }
                    code == 38 || code == 48 -> {
                        if (i + 1 >= count) break
                        var packed = 0
                        var raw: String? = null
                        if (params[i + 1] == 5) {
                            if (i + 2 >= count) {
                                i += 1
                            } else {
                                val n = params[i + 2]
                                if (n in 0..255) packed = COLOR_256 or n
                                i += 2
                            }
                        } else if (params[i + 1] == 2) {
                            if (i + 4 >= count) {
                                i = count - 1
                            } else {
                                val r = params[i + 2]
                                val g = params[i + 3]
                                val b = params[i + 4]
                                if (r in 0..255 && g in 0..255 && b in 0..255) {
                                    packed = COLOR_RGB or (r shl 16) or (g shl 8) or b
                                } else {
                                    raw = "$code;2;$r;$g;$b"
                                }
                                i += 4
                            }
                        }
                        if (packed != 0 || raw != null) {
                            if (code == 38) {
                                fg = packed
                                fgRaw = raw
                            } else {
                                bg = packed
                                bgRaw = raw
                            }
                        }
                    }
                }
                i++
            }
            dirtyPrefix = true
        }

        fun currentPrefixId(): Int {
            if (!dirtyPrefix) return cachedPrefixId
            dirtyPrefix = false
            if (flags == 0 && fg == 0 && bg == 0 && fgRaw == null && bgRaw == null) {
                cachedPrefixId = 0
                return 0
            }
            val sb = StringBuilder(24)
            sb.append("\u001B[")
            var first = true
            fun sep() {
                if (first) first = false else sb.append(';')
            }
            if ((flags and FLAG_BOLD) != 0) {
                sep(); sb.append('1')
            }
            if ((flags and FLAG_ITALIC) != 0) {
                sep(); sb.append('3')
            }
            if ((flags and FLAG_UNDERLINE) != 0) {
                sep(); sb.append('4')
            }
            if (fgRaw != null) {
                sep(); sb.append(fgRaw)
            } else if (fg != 0) {
                sep(); appendPackedColor(sb, 38, fg)
            }
            if (bgRaw != null) {
                sep(); sb.append(bgRaw)
            } else if (bg != 0) {
                sep(); appendPackedColor(sb, 48, bg)
            }
            sb.append('m')
            val built = sb.toString()
            val id = prefixIndex.getOrPut(built) {
                val next = prefixTable.size
                prefixTable.add(built)
                next
            }
            cachedPrefixId = id
            return id
        }

        fun prefixTableArray(): Array<String> = prefixTable.toTypedArray()

        private fun appendPackedColor(sb: StringBuilder, channel: Int, packed: Int) {
            when (packed and COLOR_KIND_MASK) {
                COLOR_BASIC -> sb.append(packed and COLOR_VAL_MASK)
                COLOR_256 -> sb.append(channel).append(";5;").append(packed and 0xFF)
                COLOR_RGB -> sb.append(channel)
                    .append(";2;")
                    .append((packed ushr 16) and 0xFF).append(';')
                    .append((packed ushr 8) and 0xFF).append(';')
                    .append(packed and 0xFF)
            }
        }

        companion object {
            private const val FLAG_BOLD = 1
            private const val FLAG_ITALIC = 2
            private const val FLAG_UNDERLINE = 4
            private const val COLOR_KIND_MASK = 0x30000000
            private const val COLOR_VAL_MASK = 0x0FFFFFFF
            private const val COLOR_BASIC = 0x10000000
            private const val COLOR_256 = 0x20000000
            private const val COLOR_RGB = 0x30000000
        }
    }

    fun parseAnsi(input: String, baseColor: Int, ansi16: IntArray): CharSequence {
        val source = stripOsc(input)
        return parseAnsiRange(source, 0, source.length, null, baseColor, ansi16)
    }

    private fun parseAnsiRange(
        source: String,
        rangeStart: Int,
        rangeEnd: Int,
        prefix: String?,
        baseColor: Int,
        ansi16: IntArray,
    ): CharSequence {
        // Rendering one plain row must never scan the rest of a large log.
        fun nextCsi(from: Int): Int {
            var i = from
            while (i + 1 < rangeEnd) {
                if (source[i] == '\u001B' && source[i + 1] == '[') return i
                i++
            }
            return -1
        }
        val firstEsc = nextCsi(rangeStart)
        val hasEscInRange = firstEsc in rangeStart until rangeEnd
        if (!hasEscInRange && prefix == null) {
            return source.substring(rangeStart, rangeEnd)
        }

        val out = SpannableStringBuilder()
        var fg: Int? = null
        var bg: Int? = null
        var bold = false
        var italic = false
        var underline = false
        var paramBuf = IntArray(16)

        fun applySgr(sgrSource: String, sgrStart: Int, sgrEnd: Int) {
            val (params, count) = parseSgrParamsInto(sgrSource, sgrStart, sgrEnd, paramBuf)
            paramBuf = params
            var i = 0
            while (i < count) {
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
                        val (color, consumed) = extendedColor(params, count, i, ansi16)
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

        if (prefix != null && prefix.length > 3 && prefix.startsWith("\u001B[") && prefix.endsWith('m')) {
            applySgr(prefix, 2, prefix.length - 1)
        }

        var last = rangeStart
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

        var esc = if (hasEscInRange) firstEsc else -1
        while (esc >= 0 && esc < rangeEnd) {
            var p = esc + 2
            while (p < rangeEnd) {
                val c = source[p]
                if ((c in '0'..'9') || c == ';' || c == '?') p++ else break
            }
            if (p >= rangeEnd || !(source[p] in 'A'..'Z' || source[p] in 'a'..'z')) {
                esc = nextCsi(esc + 2)
                continue
            }
            flush(esc)
            last = p + 1
            if (source[p] == 'm') {
                applySgr(source, esc + 2, p)
            }
            esc = nextCsi(last)
        }
        flush(rangeEnd)
        return out
    }

    private fun extendedColor(params: IntArray, count: Int, i: Int, ansi16: IntArray): Pair<Int?, Int> {
        if (i + 1 >= count) return null to 0
        return when (params[i + 1]) {
            5 -> {
                if (i + 2 >= count) null to 1
                else xterm256(params[i + 2], ansi16) to 2
            }
            2 -> {
                if (i + 4 >= count) null to (count - i - 1)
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
