package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.ui.text.TextRange

private const val separators = "，。；：！？、…（）【】《》「」『』“”‘’,;!?"
private val referenceSyntax = Regex(
    """@\[((?:\\.|[^\\\]\n])*)\]\(dsh-session:[A-Za-z0-9_-]+\)|(?<![^\s($separators])@(?:"([^"\n]+)"|"([^"\n]*?/)(?=[\s$separators]|$)|([^\s"$separators]+))""",
)
private val escaped = Regex("""\\(.)""")
private val filename = Regex("""^(?:[^.]+\.[a-zA-Z0-9]|\.[a-zA-Z0-9])""")

internal data class MentionSpan(val start: Int, val end: Int, val label: String)

/** Indices are always in the unmodified wire text, including when a label contains escaped brackets. */
internal fun mentionSpans(text: String, editing: Boolean = false): List<MentionSpan> {
    if ('@' !in text) return emptyList()
    return referenceSyntax.findAll(text).mapNotNull { match ->
        val start = match.range.first
        val end = match.range.last + 1
        val title = match.groups[1]?.value
        if (title != null) return@mapNotNull MentionSpan(start, end, escaped.replace(title) { it.groupValues[1] })
        val plain = match.groups[4]?.value
        val path = plain?.trimEnd('.', ',', ';', ':', '!', '?', ')')
            ?: match.groups[2]?.value ?: match.groups[3]?.value ?: return@mapNotNull null
        val after = if (plain == null) end else start + path.length + 1
        if (plain != null && '/' !in path && !path.startsWith('~') && !filename.containsMatchIn(path)) return@mapNotNull null
        // Leave the unfinished query visible while navigating into a directory.
        if (editing && (end == text.length || (text[end] !in separators && !text[end].isWhitespace()))) return@mapNotNull null
        val label = path.trimEnd('/').substringAfterLast('/').ifBlank { path }
        MentionSpan(start, after, if (path.endsWith('/') && !label.endsWith('/')) "$label/" else label)
    }.toList()
}

fun chatMentionDisplay(text: String): String {
    val spans = mentionSpans(text)
    if (spans.isEmpty()) return text
    return buildString {
        var at = 0
        for (span in spans) {
            append(text, at, span.start)
            append('@').append(span.label)
            at = span.end
        }
        append(text, at, text.length)
    }
}

internal val referenceOutput = OutputTransformation {
    for (span in mentionSpans(asCharSequence().toString(), editing = true).asReversed()) {
        replace(span.start, span.end, "@" + span.label)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal val referenceInput = InputTransformation {
    if (changes.changeCount == 1 && '@' in originalText) {
        val range = changes.getOriginalRange(0)
        val after = changes.getRange(0)
        var start = range.min
        var end = range.max
        for (token in mentionSpans(originalText.toString(), editing = true)) {
            if (start == end) {
                if (start > token.start && start < token.end) {
                    start = token.end
                    end = token.end
                }
            } else if (start < token.end && token.start < end) {
                val overlap = minOf(end, token.end) - maxOf(start, token.start)
                if (overlap * 2 <= token.end - token.start) {
                    start = minOf(start, token.start)
                    end = maxOf(end, token.end)
                }
            }
        }
        if (start != range.min || end != range.max) {
            val inserted = asCharSequence().subSequence(after.min, after.max).toString()
            revertAllChanges()
            replace(start, end, inserted)
            selection = TextRange(start + inserted.length)
        }
    }
}
