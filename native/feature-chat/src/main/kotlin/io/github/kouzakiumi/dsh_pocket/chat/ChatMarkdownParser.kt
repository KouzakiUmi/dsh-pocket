package io.github.kouzakiumi.dsh_pocket.chat

import java.net.URI
import kotlin.math.min

/** GitHub-style alert severities rendered inside blockquotes (`> [!NOTE]`). */
enum class MarkdownAlertKind {
    NOTE,
    TIP,
    IMPORTANT,
    WARNING,
    CAUTION,
}

/** Column alignment parsed from Markdown table delimiter rows. */
enum class TableAlign {
    START,
    CENTER,
    END,
}

/** One item inside a [MarkdownBlock.ListBlock]. */
data class MarkdownListItem(
    val marker: String,
    val checked: Boolean?,
    val blocks: List<MarkdownBlock>,
)

/** Block-level AST nodes produced by [ChatMarkdownParser]. */
sealed interface MarkdownBlock {
    data class Heading(val level: Int, val inlines: List<MarkdownInline>) : MarkdownBlock
    data class Paragraph(val inlines: List<MarkdownInline>) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String, val closed: Boolean = true) : MarkdownBlock {
        val isMermaid: Boolean get() = language.equals("mermaid", ignoreCase = true)
    }
    data class BlockQuote(val blocks: List<MarkdownBlock>) : MarkdownBlock
    data class Alert(val kind: MarkdownAlertKind, val blocks: List<MarkdownBlock>) : MarkdownBlock
    data class ListBlock(
        val ordered: Boolean,
        val startIndex: Int,
        val items: List<MarkdownListItem>,
    ) : MarkdownBlock
    data class Table(
        val alignments: List<TableAlign>,
        val header: List<List<MarkdownInline>>,
        val rows: List<List<List<MarkdownInline>>>,
        val groupId: Int,
        val showHeader: Boolean = true,
    ) : MarkdownBlock
    data class DisplayMath(val tex: String) : MarkdownBlock
    data class Image(val alt: String, val url: String, val safe: Boolean) : MarkdownBlock
    data object ThematicBreak : MarkdownBlock
    data class PlainChunk(val text: String) : MarkdownBlock
}

/** Inline-level AST nodes produced by [ChatMarkdownParser]. */
sealed interface MarkdownInline {
    data class Text(val text: String) : MarkdownInline
    data class Strong(val children: List<MarkdownInline>) : MarkdownInline
    data class Emphasis(val children: List<MarkdownInline>) : MarkdownInline
    data class Strikethrough(val children: List<MarkdownInline>) : MarkdownInline
    data class Code(val code: String) : MarkdownInline
    data class Link(val label: List<MarkdownInline>, val url: String, val safe: Boolean) : MarkdownInline
    data class InlineMath(val tex: String) : MarkdownInline
    data class InlineImage(val alt: String, val url: String, val safe: Boolean) : MarkdownInline
    data object LineBreak : MarkdownInline
}

/** Parsed document result plus safety truncation flag. */
data class ParsedMarkdown(
    val blocks: List<MarkdownBlock>,
    val truncated: Boolean = false,
)

/**
 * Pure Kotlin, linear-time Markdown parser with safety caps designed for long LLM replies.
 *
 * Guarantees:
 * - No catastrophic regex backtracking (all block and inline loops advance monotonically).
 * - Hard bounds on total input length, block count, table dimensions, inline nesting depth,
 *   and plain-chunk size without splitting UTF-16 surrogate pairs.
 * - Strict URL and image scheme allowlists (blocks `javascript:`, `vbscript:`, `data:text/html`,
 *   `data:image/svg+xml`, `intent:`, etc.).
 * - Splits oversized tables into synchronized bands sharing a single `groupId`.
 * - Avoids misclassifying currency strings such as `$5 and $10` as inline math.
 */
object ChatMarkdownParser {
    const val MAX_INPUT_CHARS = 512_000
    const val MAX_BLOCKS = 2_000
    const val MAX_CHUNK_CHARS = 4_000
    const val MAX_TABLE_ROWS = 200
    const val MAX_TABLE_COLUMNS = 32
    const val MAX_ROWS_PER_TABLE_BAND = 20
    const val MAX_INLINE_DEPTH = 16
    const val MAX_BLOCK_QUOTE_DEPTH = 6
    const val MAX_DATA_IMAGE_BASE64_CHARS = 10 * 1024 * 1024
    const val ASYNC_PARSE_THRESHOLD = 2_048

    private val ALLOWED_DATA_IMAGE_PREFIXES = listOf(
        "data:image/png;base64,",
        "data:image/jpeg;base64,",
        "data:image/jpg;base64,",
        "data:image/webp;base64,",
        "data:image/gif;base64,",
    )
    private val STANDALONE_IMAGE = Regex("""^!\[([^\]]*)]\((<[^>\r\n]+>|[^)\s]+)(?:\s+"[^"]*")?\)\s*$""")
    private val HEADING = Regex("""^(#{1,6})(?:\s+(.*?))?\s*#*\s*$""")
    internal val FENCE_OPEN = Regex("""^ {0,3}(`{3,}|~{3,})(.*)$""")
    private val UNORDERED_ITEM = Regex("""^ {0,3}[-*+]\s+(.*)$""")
    private val ORDERED_ITEM = Regex("""^ {0,3}(\d{1,9})[.)]\s+(.*)$""")
    private val TASK_PREFIX = Regex("""^\[([ xX])]\s+(.*)$""")
    private val ALERT_TAG = Regex("""^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)]\s*$""", RegexOption.IGNORE_CASE)
    // Repeating a captured group in java.util.regex recurses once per separator character.
    private fun thematicBreak(line: String): Boolean {
        val start = line.indexOfFirst { it != ' ' }
        if (start !in 0..3 || line[start] !in "*-_") return false
        val marker = line[start]
        var count = 0
        for (i in start until line.length) {
            if (line[i] == marker) count++ else if (!line[i].isWhitespace()) return false
        }
        return count >= 3
    }
    private val TABLE_DELIM_CELL = Regex("""^:?-{1,}:?$""")
    private val SCHEME_PREFIX = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):""")

    fun parse(input: String): ParsedMarkdown {
        if (input.isEmpty()) return ParsedMarkdown(emptyList())
        val truncated = input.length > MAX_INPUT_CHARS
        val bounded = if (truncated) safePrefix(input, MAX_INPUT_CHARS) else input
        val normalized = bounded.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val tableGroupCounter = intArrayOf(0)
        val blocks = parseBlocks(lines, quoteDepth = 0, tableGroupCounter = tableGroupCounter)
        return ParsedMarkdown(blocks = blocks, truncated = truncated)
    }

    /** Validates clickable link destinations. */
    fun isSafeLinkUrl(raw: String): Boolean {
        val url = raw.trim()
        if (url.isEmpty() || url.length > 4096) return false
        if (hasControlChars(url)) return false
        if (url.startsWith("//")) return false
        val scheme = SCHEME_PREFIX.find(url)?.groupValues?.get(1)?.lowercase()
        return when (scheme) {
            null -> url.startsWith("/") || url.startsWith("./") || url.startsWith("../") || url.startsWith("#") ||
                !url.any { it.isWhitespace() }
            "https", "http", "mailto" -> true
            else -> false
        }
    }

    /** Only inline raster bytes may be decoded. Web images are links, never loader models. */
    fun isSafeImageUrl(raw: String): Boolean {
        if (raw.startsWith("data:", ignoreCase = true)) {
            val prefix = ALLOWED_DATA_IMAGE_PREFIXES.firstOrNull { raw.startsWith(it, ignoreCase = true) }
                ?: return false
            return raw.length - prefix.length in 1..MAX_DATA_IMAGE_BASE64_CHARS && !hasControlChars(raw)
        }
        if (raw.length > 4096 || !(raw.startsWith("https://") || raw.startsWith("http://"))) return false
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        return !uri.host.isNullOrEmpty() && uri.userInfo == null
    }

    /** Splits long text into chunks bounded by [maxChunkChars] without breaking UTF-16 surrogate pairs. */
    fun splitSafeChunks(text: String, maxChunkChars: Int = MAX_CHUNK_CHARS): List<String> {
        val limit = maxChunkChars.coerceAtLeast(16)
        if (text.length <= limit) return listOf(text)
        val out = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = min(text.length, start + limit)
            if (end < text.length) {
                val nl = text.lastIndexOf('\n', end - 1)
                if (nl > start + limit / 2) {
                    end = nl + 1
                } else if (Character.isHighSurrogate(text[end - 1])) {
                    end--
                }
            }
            if (end <= start) {
                end = min(text.length, start + if (Character.isHighSurrogate(text[start])) 2 else 1)
            }
            out.add(text.substring(start, end))
            start = end
        }
        return out
    }

    private fun safePrefix(text: String, limit: Int): String {
        if (text.length <= limit) return text
        var end = limit
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end)
    }

    private fun hasControlChars(text: String): Boolean {
        for (ch in text) {
            if (ch.code < 0x20 || ch.code == 0x7F) return true
        }
        return false
    }

    private fun parseBlocks(
        lines: List<String>,
        quoteDepth: Int,
        tableGroupCounter: IntArray,
    ): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        var index = 0

        fun addBlock(block: MarkdownBlock): Boolean {
            if (blocks.size >= MAX_BLOCKS) return false
            blocks.add(block)
            return true
        }

        while (index < lines.size && blocks.size < MAX_BLOCKS) {
            val line = lines[index]
            val trimmed = line.trim()

            if (trimmed.isEmpty()) {
                index++
                continue
            }

            // 1. Fenced code blocks (``` or ~~~)
            val fenceMatch = FENCE_OPEN.find(line)
            if (fenceMatch != null) {
                val marker = fenceMatch.groupValues[1]
                val info = fenceMatch.groupValues[2].trim()
                val markerChar = marker[0]
                val markerLen = marker.length
                // Card fences must use the bare marker. Extra instructions remain visible as code.
                val language = if (info.startsWith("dsh-ui")) info else info.substringBefore(' ').substringBefore('\t')
                val body = StringBuilder()
                var closed = false
                index++
                val firstLine = index
                while (index < lines.size) {
                    val candidate = lines[index]
                    if (isClosingFence(candidate, markerChar, markerLen)) {
                        closed = true
                        index++
                        break
                    }
                    if (index > firstLine) body.append('\n')
                    body.append(candidate)
                    index++
                }
                addBlock(MarkdownBlock.CodeBlock(language = language, code = body.toString(), closed = closed))
                continue
            }

            // 2. Display math blocks ($$...$$ or \[...\])
            val mathResult = tryParseDisplayMath(lines, index)
            if (mathResult != null) {
                addBlock(MarkdownBlock.DisplayMath(mathResult.first))
                index = mathResult.second
                continue
            }

            // 3. Thematic breaks
            if (thematicBreak(line)) {
                addBlock(MarkdownBlock.ThematicBreak)
                index++
                continue
            }

            // 4. Headings
            val headingMatch = HEADING.find(line)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val headingText = headingMatch.groupValues[2]
                addBlock(MarkdownBlock.Heading(level, parseInlines(headingText, 0)))
                index++
                continue
            }

            // 5. Blockquotes and GitHub-style alerts
            if (line.trimStart().startsWith(">") && quoteDepth < MAX_BLOCK_QUOTE_DEPTH) {
                val quoteLines = mutableListOf<String>()
                while (index < lines.size && lines[index].trimStart().startsWith(">")) {
                    val stripped = lines[index].trimStart().removePrefix(">").let {
                        if (it.startsWith(" ")) it.substring(1) else it
                    }
                    quoteLines.add(stripped)
                    index++
                }
                val firstTag = quoteLines.firstOrNull()?.trim()?.let { ALERT_TAG.find(it)?.groupValues?.get(1) }
                if (firstTag != null) {
                    val kind = MarkdownAlertKind.valueOf(firstTag.uppercase())
                    val inner = parseBlocks(quoteLines.drop(1), quoteDepth + 1, tableGroupCounter)
                    addBlock(MarkdownBlock.Alert(kind, inner))
                } else {
                    val inner = parseBlocks(quoteLines, quoteDepth + 1, tableGroupCounter)
                    addBlock(MarkdownBlock.BlockQuote(inner))
                }
                continue
            }

            // 6. Tables (header + delimiter row)
            if (index + 1 < lines.size && line.contains('|') && isTableDelimiterRow(lines[index + 1])) {
                val tableResult = parseTable(lines, index, ++tableGroupCounter[0])
                for (band in tableResult.first) {
                    if (!addBlock(band)) break
                }
                index = tableResult.second
                continue
            }

            // 7. Lists (ordered & unordered, including task lists)
            val unordered = UNORDERED_ITEM.find(line)
            val ordered = ORDERED_ITEM.find(line)
            if (unordered != null || ordered != null) {
                val isOrdered = ordered != null
                val startIndex = ordered?.groupValues?.get(1)?.toIntOrNull() ?: 1
                val items = mutableListOf<MarkdownListItem>()
                var currentNum = startIndex
                while (index < lines.size) {
                    val cur = lines[index]
                    val match = if (isOrdered) ORDERED_ITEM.find(cur) else UNORDERED_ITEM.find(cur)
                    if (match == null) break
                    val rawBody = if (isOrdered) match.groupValues[2] else match.groupValues[1]
                    val task = if (!isOrdered) TASK_PREFIX.find(rawBody) else null
                    val checked = task?.let { it.groupValues[1].equals("x", ignoreCase = true) }
                    val firstLine = task?.groupValues?.get(2) ?: rawBody
                    val itemLines = mutableListOf(firstLine)
                    index++
                    // Collect indented continuation lines belonging to this list item.
                    while (index < lines.size) {
                        val cont = lines[index]
                        if (cont.isBlank()) {
                            // Stop on blank line unless the next line is indented continuation.
                            if (index + 1 < lines.size && isIndentedContinuation(lines[index + 1])) {
                                itemLines.add("")
                                index++
                                continue
                            }
                            break
                        }
                        if (isIndentedContinuation(cont)) {
                            itemLines.add(cont.removePrefix("  ").removePrefix("\t"))
                            index++
                        } else {
                            break
                        }
                    }
                    val marker = if (isOrdered) "${currentNum++}." else "•"
                    val itemBlocks = parseBlocks(itemLines, quoteDepth + 1, tableGroupCounter)
                    items.add(MarkdownListItem(marker = marker, checked = checked, blocks = itemBlocks))
                }
                addBlock(MarkdownBlock.ListBlock(ordered = isOrdered, startIndex = startIndex, items = items))
                continue
            }

            // 8. Standalone image paragraph
            val imageMatch = STANDALONE_IMAGE.find(trimmed)
            if (imageMatch != null) {
                val alt = imageMatch.groupValues[1]
                val url = imageMatch.groupValues[2].removeSurrounding("<", ">")
                addBlock(MarkdownBlock.Image(alt = alt, url = url, safe = isSafeImageUrl(url)))
                index++
                continue
            }

            // 9. Paragraph (stops before any other block opener)
            val paragraphLines = mutableListOf(line)
            index++
            while (index < lines.size) {
                val next = lines[index]
                if (next.trim().isEmpty()) break
                if (startsNewBlock(lines, index)) break
                paragraphLines.add(next)
                index++
            }
            val joined = paragraphLines.joinToString("\n")
            if (joined.length > MAX_CHUNK_CHARS) {
                for (chunk in splitSafeChunks(joined)) {
                    if (!addBlock(MarkdownBlock.PlainChunk(chunk))) break
                }
            } else {
                addBlock(MarkdownBlock.Paragraph(parseInlines(joined, 0)))
            }
        }
        return blocks
    }

    private fun isIndentedContinuation(line: String): Boolean =
        line.startsWith("  ") || line.startsWith("\t")

    internal fun isClosingFence(line: String, markerChar: Char, markerLen: Int): Boolean {
        val trimmed = line.trimStart()
        val leadingSpaces = line.length - trimmed.length
        if (leadingSpaces > 3) return false
        var count = 0
        while (count < trimmed.length && trimmed[count] == markerChar) count++
        return count >= markerLen && trimmed.substring(count).isBlank()
    }

    private fun startsNewBlock(lines: List<String>, index: Int): Boolean {
        val line = lines[index]
        val trimmed = line.trim()
        if (FENCE_OPEN.containsMatchIn(line)) return true
        if (trimmed.startsWith("$$") || trimmed.startsWith("\\[")) return true
        if (thematicBreak(line)) return true
        if (HEADING.containsMatchIn(line)) return true
        if (trimmed.startsWith(">")) return true
        if (UNORDERED_ITEM.containsMatchIn(line) || ORDERED_ITEM.containsMatchIn(line)) return true
        if (STANDALONE_IMAGE.matches(trimmed)) return true
        if (index + 1 < lines.size && line.contains('|') && isTableDelimiterRow(lines[index + 1])) return true
        return false
    }

    private fun tryParseDisplayMath(lines: List<String>, startIndex: Int): Pair<String, Int>? {
        val first = lines[startIndex].trim()
        val (open, close) = when {
            first.startsWith("$$") -> "$$" to "$$"
            first.startsWith("\\[") -> "\\[" to "\\]"
            else -> return null
        }
        // Single-line display math: $$ ... $$ or \[ ... \]
        val afterOpen = first.removePrefix(open)
        val sameLineClose = afterOpen.indexOf(close)
        if (sameLineClose >= 0) {
            val tail = afterOpen.substring(sameLineClose + close.length)
            if (tail.isBlank()) {
                val tex = afterOpen.substring(0, sameLineClose).trim()
                if (tex.isNotEmpty()) return tex to (startIndex + 1)
            }
            return null
        }
        // Multi-line display math
        val body = StringBuilder()
        if (afterOpen.isNotEmpty()) body.append(afterOpen)
        var i = startIndex + 1
        while (i < lines.size) {
            val cur = lines[i]
            val trimmed = cur.trim()
            val closePos = trimmed.indexOf(close)
            if (closePos >= 0 && trimmed.substring(closePos + close.length).isBlank()) {
                val beforeClose = trimmed.substring(0, closePos)
                if (beforeClose.isNotEmpty()) {
                    if (body.isNotEmpty()) body.append('\n')
                    body.append(beforeClose)
                }
                val tex = body.toString().trim()
                return if (tex.isNotEmpty()) tex to (i + 1) else null
            }
            if (body.isNotEmpty()) body.append('\n')
            body.append(cur)
            i++
        }
        return null
    }

    private fun isTableDelimiterRow(line: String): Boolean {
        if (!line.contains('|') && !line.contains('-')) return false
        val cells = splitTableRow(line)
        if (cells.isEmpty() || cells.size > MAX_TABLE_COLUMNS) return false
        return cells.all { TABLE_DELIM_CELL.matches(it.trim()) }
    }

    private fun splitTableRow(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith('|')) s = s.substring(1)
        if (s.endsWith('|') && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        var inCode = false
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] == '|') {
                current.append('|')
                i += 2
                continue
            }
            if (c == '`') inCode = !inCode
            if (c == '|' && !inCode) {
                cells.add(current.toString().trim())
                current.clear()
            } else {
                current.append(c)
            }
            i++
        }
        cells.add(current.toString().trim())
        return cells
    }

    private fun parseTable(lines: List<String>, startIndex: Int, groupId: Int): Pair<List<MarkdownBlock.Table>, Int> {
        val rawHeader = splitTableRow(lines[startIndex])
        val rawDelim = splitTableRow(lines[startIndex + 1])
        val colCount = minOf(rawHeader.size, rawDelim.size, MAX_TABLE_COLUMNS)
        val alignments = List(colCount) { col ->
            val token = rawDelim[col].trim()
            val left = token.startsWith(':')
            val right = token.endsWith(':')
            when {
                left && right -> TableAlign.CENTER
                right -> TableAlign.END
                else -> TableAlign.START
            }
        }
        val header = List(colCount) { col -> parseInlines(rawHeader.getOrElse(col) { "" }, 0) }
        val rows = mutableListOf<List<List<MarkdownInline>>>()
        var i = startIndex + 2
        while (i < lines.size && rows.size < MAX_TABLE_ROWS) {
            val line = lines[i]
            if (line.isBlank() || !line.contains('|')) break
            val cells = splitTableRow(line)
            rows.add(List(colCount) { col -> parseInlines(cells.getOrElse(col) { "" }, 0) })
            i++
        }
        // Skip any excess rows beyond MAX_TABLE_ROWS cleanly so they don't spill as broken text.
        while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) i++

        if (rows.size <= MAX_ROWS_PER_TABLE_BAND) {
            return listOf(MarkdownBlock.Table(alignments, header, rows, groupId = groupId, showHeader = true)) to i
        }
        val bands = mutableListOf<MarkdownBlock.Table>()
        var offset = 0
        while (offset < rows.size) {
            val end = min(rows.size, offset + MAX_ROWS_PER_TABLE_BAND)
            bands.add(
                MarkdownBlock.Table(
                    alignments = alignments,
                    header = header,
                    rows = rows.subList(offset, end),
                    groupId = groupId,
                    showHeader = offset == 0,
                ),
            )
            offset = end
        }
        return bands to i
    }

    /** Linear single-pass inline parser with bounded nesting depth. */
    fun parseInlines(input: String, depth: Int = 0): List<MarkdownInline> {
        if (input.isEmpty()) return emptyList()
        if (depth >= MAX_INLINE_DEPTH) return listOf(MarkdownInline.Text(input))

        val out = mutableListOf<MarkdownInline>()
        val text = StringBuilder()

        fun flush() {
            if (text.isNotEmpty()) {
                out.add(MarkdownInline.Text(text.toString()))
                text.clear()
            }
        }

        var i = 0
        val n = input.length
        while (i < n) {
            val c = input[i]

            // Hard/soft line break
            if (c == '\n') {
                flush()
                out.add(MarkdownInline.LineBreak)
                i++
                continue
            }

            // Backslash escapes and \( ... \) inline math
            if (c == '\\' && i + 1 < n) {
                val next = input[i + 1]
                if (next == '(') {
                    val close = input.indexOf("\\)", i + 2)
                    if (close > i + 2) {
                        val tex = input.substring(i + 2, close).trim()
                        if (tex.isNotEmpty()) {
                            flush()
                            out.add(MarkdownInline.InlineMath(tex))
                            i = close + 2
                            continue
                        }
                    }
                }
                if (next in "\\`*_{}[]()#+-.!$|~") {
                    text.append(next)
                    i += 2
                    continue
                }
            }

            // Inline code span (supports multi-backtick delimiters)
            if (c == '`') {
                var ticks = 0
                while (i + ticks < n && input[i + ticks] == '`') ticks++
                val close = findBacktickClose(input, i + ticks, ticks)
                if (close >= 0) {
                    flush()
                    val rawCode = input.substring(i + ticks, close).let { span ->
                        if (span.length >= 2 && span.startsWith(' ') && span.endsWith(' ') && span.any { it != ' ' }) {
                            span.substring(1, span.length - 1)
                        } else {
                            span
                        }
                    }
                    out.add(MarkdownInline.Code(rawCode))
                    i = close + ticks
                    continue
                }
                repeat(ticks) { text.append('`') }
                i += ticks
                continue
            }

            // Inline math $...$ (skips currency like "$5 and $10")
            if (c == '$' && (i + 1 >= n || input[i + 1] != '$')) {
                val mathEnd = findInlineMathEnd(input, i)
                if (mathEnd > i + 1) {
                    val tex = input.substring(i + 1, mathEnd)
                    if (looksLikeMath(tex)) {
                        flush()
                        out.add(MarkdownInline.InlineMath(tex))
                        i = mathEnd + 1
                        continue
                    }
                }
            }

            // Inline image ![alt](url)
            if (c == '!' && i + 1 < n && input[i + 1] == '[') {
                val parsed = parseBracketLink(input, i + 1)
                if (parsed != null) {
                    flush()
                    val safe = isSafeImageUrl(parsed.url)
                    if (safe && !parsed.url.startsWith("data:", ignoreCase = true)) {
                        val label = parsed.label.ifBlank { parsed.url }
                        out.add(MarkdownInline.Link(listOf(MarkdownInline.Text(label)), parsed.url, safe = true))
                    } else {
                        out.add(MarkdownInline.InlineImage(parsed.label, parsed.url, safe))
                    }
                    i = parsed.endIndex
                    continue
                }
            }

            // Inline link [label](url)
            if (c == '[') {
                val parsed = parseBracketLink(input, i)
                if (parsed != null) {
                    flush()
                    out.add(
                        MarkdownInline.Link(
                            label = parseInlines(parsed.label, depth + 1),
                            url = parsed.url,
                            safe = isSafeLinkUrl(parsed.url),
                        ),
                    )
                    i = parsed.endIndex
                    continue
                }
            }

            // Bare HTTP/HTTPS autolink
            if ((c == 'h' || c == 'H') &&
                (input.startsWith("https://", i, ignoreCase = true) ||
                    input.startsWith("http://", i, ignoreCase = true)) &&
                (i == 0 || !input[i - 1].isLetterOrDigit())
            ) {
                var end = i
                while (end < n && !input[end].isWhitespace() && input[end] !in "<>\"'") end++
                while (end > i && input[end - 1] in ".,;:!?)") end--
                val url = input.substring(i, end)
                if (url.length > 8 && isSafeLinkUrl(url)) {
                    flush()
                    out.add(MarkdownInline.Link(listOf(MarkdownInline.Text(url)), url, safe = true))
                    i = end
                    continue
                }
            }

            // Strikethrough ~~...~~
            if (c == '~' && i + 1 < n && input[i + 1] == '~') {
                val close = input.indexOf("~~", i + 2)
                if (close > i + 2) {
                    flush()
                    out.add(MarkdownInline.Strikethrough(parseInlines(input.substring(i + 2, close), depth + 1)))
                    i = close + 2
                    continue
                }
            }

            // Strong (**...** / __...__) and Emphasis (*...* / _..._)
            if (c == '*' || c == '_') {
                if (i + 1 < n && input[i + 1] == c) {
                    val delim = "$c$c"
                    val close = input.indexOf(delim, i + 2)
                    if (close > i + 2 && (c == '*' || isWordBoundary(input, i - 1))) {
                        flush()
                        out.add(MarkdownInline.Strong(parseInlines(input.substring(i + 2, close), depth + 1)))
                        i = close + 2
                        continue
                    }
                } else {
                    val close = findSingleDelimiterClose(input, i, c)
                    if (close > i + 1 && (c == '*' || isWordBoundary(input, i - 1))) {
                        flush()
                        out.add(MarkdownInline.Emphasis(parseInlines(input.substring(i + 1, close), depth + 1)))
                        i = close + 1
                        continue
                    }
                }
            }

            text.append(c)
            i++
        }
        flush()
        return out
    }

    private fun isWordBoundary(text: String, index: Int): Boolean =
        index < 0 || index >= text.length || !text[index].isLetterOrDigit()

    private fun findBacktickClose(input: String, from: Int, count: Int): Int {
        var i = from
        val n = input.length
        while (i < n) {
            if (input[i] == '`') {
                var run = 0
                while (i + run < n && input[i + run] == '`') run++
                if (run == count) return i
                i += run
            } else {
                i++
            }
        }
        return -1
    }

    private fun findSingleDelimiterClose(input: String, openIndex: Int, delim: Char): Int {
        if (openIndex + 1 >= input.length || input[openIndex + 1].isWhitespace()) return -1
        var i = openIndex + 1
        val n = input.length
        while (i < n) {
            val ch = input[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '`') {
                val closeTick = findBacktickClose(input, i + 1, 1)
                if (closeTick < 0) return -1
                i = closeTick + 1
                continue
            }
            if (ch == delim && !input[i - 1].isWhitespace()) {
                if (i + 1 < n && input[i + 1] == delim) {
                    i += 2
                    continue
                }
                if (delim == '*' || isWordBoundary(input, i + 1)) return i
            }
            i++
        }
        return -1
    }

    private fun findInlineMathEnd(input: String, openIndex: Int): Int {
        if (openIndex + 1 >= input.length || input[openIndex + 1].isWhitespace()) return -1
        var i = openIndex + 1
        val n = input.length
        while (i < n) {
            val ch = input[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '\n') return -1
            if (ch == '$') {
                if (input[i - 1].isWhitespace()) return -1
                if (i + 1 < n && input[i + 1].isDigit()) return -1
                return i
            }
            i++
        }
        return -1
    }

    /** Rejects typical currency spans like `$5 and $10` while keeping real LaTeX expressions. */
    private fun looksLikeMath(tex: String): Boolean {
        val trimmed = tex.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.all { it.isDigit() || it == '.' || it == ',' }) return false
        if (trimmed.contains('\\') || trimmed.any { it in "^_=+<>*/{}()" }) return true
        // Single short token like `$x$` or `$n$`, or compact variable expression without prose spaces.
        return trimmed.length <= 16 && trimmed.count { it.isWhitespace() } <= 1 && !trimmed.first().isDigit()
    }

    private data class BracketLink(val label: String, val url: String, val endIndex: Int)

    private fun parseBracketLink(input: String, openBracket: Int): BracketLink? {
        val n = input.length
        var depth = 0
        var closeBracket = -1
        var i = openBracket
        while (i < n) {
            val ch = input[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '[') depth++
            if (ch == ']') {
                depth--
                if (depth == 0) {
                    closeBracket = i
                    break
                }
            }
            i++
        }
        if (closeBracket < 0 || closeBracket + 1 >= n || input[closeBracket + 1] != '(') return null
        var parenDepth = 0
        var closeParen = -1
        var j = closeBracket + 1
        while (j < n) {
            val ch = input[j]
            if (ch == '\\') {
                j += 2
                continue
            }
            if (ch == '(') parenDepth++
            if (ch == ')') {
                parenDepth--
                if (parenDepth == 0) {
                    closeParen = j
                    break
                }
            }
            j++
        }
        if (closeParen < 0) return null
        val label = input.substring(openBracket + 1, closeBracket)
        val raw = input.substring(closeBracket + 2, closeParen).trim()
        val destination = if (raw.startsWith('<') && '>' in raw) raw.substring(1, raw.indexOf('>'))
            else raw.substringBefore(' ')
        if (destination.isEmpty()) return null
        return BracketLink(label = label, url = destination, endIndex = closeParen + 1)
    }
}
