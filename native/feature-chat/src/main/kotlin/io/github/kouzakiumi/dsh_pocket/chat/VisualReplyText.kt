package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.text.NumberFormat
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

private val whitespace = Regex("\\s+")
private val tags = Regex("<[^<>]*>")
private val quote = Regex("[ \\t]{0,3}>[ \\t]?")

private fun String.clippedPart(): String {
    val line = replace(whitespace, " ").trim()
    return if (line.length <= 40) line else line.take(if (line[39].isHighSurrogate()) 39 else 40)
}

private fun String.appTitle(s: L10n): String {
    val head = take(8192)
    val open = head.indexOf("<title", ignoreCase = true)
    if (open < 0) return s.viewAppUntitled
    val start = head.indexOf('>', open)
    if (start < 0) return s.viewAppUntitled
    val end = head.indexOf("</title", start, ignoreCase = true)
    if (end < 0) return s.viewAppUntitled
    return head.substring(start + 1, end).replace(tags, "").clippedPart().ifBlank { s.viewAppUntitled }
}

internal fun VisualReply.summary(s: L10n): String {
    val parts = mutableListOf<String>()
    fun visit(node: ReplyPart) {
        if (parts.size >= 8) return
        val part = when (node) {
            is ReplyInput -> node.label
            is ReplyLayout -> {
                node.items.forEach { visit(it) }
                return
            }
            is ReplyDisplay -> when (node.kind) {
                "badge", "tag" -> node.raw.firstValue("text", "label").panelText()
                "progress" -> node.raw["label"].panelText()
                else -> null
            } ?: return
            is ReplyForm -> node.fields.joinToString("/") { it.label }
            is ReplyPart.Group -> {
                if (node.items.all { it is ReplyPart.Rows && it.title != null }) {
                    s.viewUiSummaryCompare(node.items.joinToString("/") { (it as ReplyPart.Rows).title.orEmpty() })
                } else {
                    node.items.forEach { visit(it) }
                    return
                }
            }
            is ReplyPart.Metric -> node.label + "=" + node.shown(s)
            is ReplyPart.Note -> if (node.callout) s.viewUiSummaryCallout(node.text) else s.viewUiSummaryText(node.text)
            is ReplyPart.Rows -> node.items.joinToString("/") { it.label }.let {
                if (node.items.firstOrNull()?.status != null) s.viewUiSummarySteps(it) else it
            }
            is ReplyPart.Options -> node.question?.let { s.viewUiSummaryQuiz(it) }
                ?: s.viewUiSummaryOptions(node.choices.joinToString("/") { it.label })
            is ReplyPart.Checklist -> s.viewUiSummaryChecklist(
                listOfNotNull(node.label, node.items.joinToString("/") { it.label }).joinToString(": "))
            is ReplyPart.Confirm -> s.viewUiSummaryConfirm(node.yes ?: s.commonConfirm, node.no ?: s.commonCancel)
            is ReplyPart.Timer -> s.viewUiSummaryTimer(listOfNotNull(node.label, when {
                node.until != null -> Instant.ofEpochMilli(node.until).toString()
                node.seconds > 0 -> node.seconds.toString() + "s"
                else -> "+"
            }).joinToString(" "))
            is ReplyPart.Table -> node.columns.joinToString("/")
            is ReplyPlot -> node.summary(s)
            is ReplyGraph -> node.summary(s)
            is ReplyPart.Chart -> {
                val format = NumberFormat.getNumberInstance(Locale.US)
                val unit = node.unitFor(node.series.first())
                val suffix = if (unit.isEmpty()) "" else " $unit"
                s.viewUiSummaryChart(node.categories.indices.joinToString(", ") { i ->
                    val n = node.series.first().at(i) ?: return@joinToString node.categories[i] + "=—"
                    format.maximumFractionDigits = when { abs(n) >= 100 -> 0; abs(n) >= 10 -> 1; else -> 2 }
                    node.categories[i] + "=" + format.format(n) + suffix
                })
            }
        }
        parts += part.clippedPart()
    }
    visit(body)
    val text = parts.joinToString(s.viewSemicolonSeparator)
    return if (title == null) s.viewUiSummaryBody(text) else s.viewUiSummaryTitleBody(title, text)
}

/** Recognise only a complete, supported object occupying whole lines. A quoted brace is data.
 * The caller budgets all candidate scans together to avoid repeated work on partial streams. */
private fun bareView(lines: List<String>, start: Int, spend: (Int) -> Boolean): Pair<String, Int>? {
    val source = StringBuilder()
    var depth = 0
    var quoted = false
    var escaped = false
    for (i in start until lines.size) {
        val line = lines[i]
        if (source.length + line.length > CARD_BYTES || !spend(line.length + 1)) return null
        if (i != start) source.append('\n')
        source.append(line)
        for ((j, ch) in line.withIndex()) when {
            escaped -> escaped = false
            quoted && ch == '\\' -> escaped = true
            ch == '"' -> quoted = !quoted
            !quoted && ch == '{' -> if (++depth > 18) return null
            !quoted && ch == '}' && --depth == 0 -> {
                if (line.substring(j + 1).isNotBlank()) return null
                return source.toString().trim() to (i + 1)
            }
        }
        if (quoted) return null
    }
    return null
}

private fun String.unquoted(depth: Int): String? {
    var pos = 0
    repeat(depth) { pos = (quote.matchAt(this, pos) ?: return null).range.last + 1 }
    return substring(pos)
}

/** Use the same fence and card validators as the renderer. Ordinary code, including examples
 * containing nested shorter fences, passes through verbatim. No HTML is executed or parsed. */
private fun rewriteVisualReplies(markdown: String, s: L10n?): String {
    val bare = '{' in markdown && "\"type\"" in markdown
    if (!bare && (s == null || "dsh-ui" !in markdown && "dsh-app" !in markdown)) return markdown
    val lines = markdown.split('\n')
    val out = mutableListOf<String>()
    var budget = markdown.length.toLong() * 2 + CARD_BYTES
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        var start = 0
        var depth = 0
        while (true) {
            val mark = quote.matchAt(line, start) ?: break
            start = mark.range.last + 1
            depth++
        }
        val match = ChatMarkdownParser.FENCE_OPEN.find(line.substring(start).removeSuffix("\r"))
        if (match != null) {
            val marker = match.groupValues[1]
            val info = match.groupValues[2].trim()
            val app = info.takeWhile { !it.isWhitespace() } == "dsh-app"
            val replace = s != null && (app || info == "dsh-ui")
            val body = StringBuilder()
            if (!replace) out += line
            i++
            while (i < lines.size) {
                val inner = lines[i].unquoted(depth) ?: break
                if (!replace) out += lines[i]
                i++
                if (ChatMarkdownParser.isClosingFence(inner, marker[0], marker.length)) break
                if (replace && body.length <= CARD_BYTES) body.append(inner.take(CARD_BYTES + 1)).append('\n')
            }
            if (replace && s != null) {
                val content = body.toString().removeSuffix("\n")
                val summary = if (app) s.viewUiSummaryApp(content.appTitle(s)) else
                    parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", content))?.summary(s) ?: s.viewUiSummaryInvalid
                out += line.take(start + match.groups[1]!!.range.first) + summary
            }
            continue
        }
        if (bare && depth == 0 && line.trimStart().startsWith('{') && budget > 0) {
            val candidate = bareView(lines, i) { cost -> budget -= cost; budget >= 0 }
            if (candidate != null) {
                val (source, next) = candidate
                val view = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", source))
                if (view != null) {
                    out += if (s == null) "```dsh-ui\n$source\n```" else view.summary(s)
                } else out.addAll(lines.subList(i, next))
                i = next
                continue
            }
        }
        out += line
        i++
    }
    return out.joinToString("\n")
}

internal fun fenceBareVisualReplies(markdown: String): String = rewriteVisualReplies(markdown, null)

/** Human-facing copy, quotation, speech and export. Plugin actions still receive their source. */
fun chatReplyPlainText(markdown: String, strings: L10n): String = rewriteVisualReplies(markdown, strings)
