package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/**
 * Keep parsed blocks, never views, callbacks or image bytes. The owner is one mounted
 * timeline and image registration. LazyColumn may dispose and remount a visible reply
 * many times during a fling, so reparsing a long table as plain text first is visible.
 */
internal class TimelineMarkdownCache {
    private val entries = LinkedHashMap<Pair<String, Boolean>, ParsedMarkdown>(16, .75f, true)
    private var characters = 0

    fun read(text: String, repair: Boolean): ParsedMarkdown {
        val key = text to repair
        entries[key]?.let { return it }
        val parsed = ChatMarkdownParser.parse(if (repair) fenceBareVisualReplies(text) else text)
        if (text.length in ChatMarkdownParser.ASYNC_PARSE_THRESHOLD..MaxTimelineMessageChars) {
            entries[key] = parsed
            characters += text.length
            while (entries.size > 24 || characters > 128 * 1024) {
                val oldest = entries.entries.iterator()
                characters -= oldest.next().key.first.length
                oldest.remove()
            }
        }
        return parsed
    }
}

internal val LocalTimelineMarkdown = compositionLocalOf<TimelineMarkdownCache?> { null }

private class StreamLayout(val text: String, val parsed: ParsedMarkdown)

/** A new token must not replace the full formatted reply with raw text for a frame.
 * Only an append to this exact noninteractive stream may keep its last measured body.
 * A splice, a card, or a different owner always starts from the new content. */
@Composable
internal fun timelineMarkdown(text: String, repair: Boolean, cache: TimelineMarkdownCache): ParsedMarkdown {
    if (repair || !LocalAppStreaming.current || text.length < ChatMarkdownParser.ASYNC_PARSE_THRESHOLD) {
        return remember(cache, text, repair) { cache.read(text, repair) }
    }
    // Initial layout is bounded by BoundedMessage. Subsequent appends use one background
    // parser. Conflation keeps yielding real layouts even when tokens outpace parsing.
    val current by rememberUpdatedState(text)
    var rendered by remember(cache) { mutableStateOf(StreamLayout(text, cache.read(text, false))) }
    LaunchedEffect(cache) {
        snapshotFlow { current }.conflate().collect { source ->
            if (source != rendered.text) {
                val parsed = withContext(Dispatchers.Default) { ChatMarkdownParser.parse(source) }
                if (current.startsWith(source)) rendered = StreamLayout(source, parsed)
            }
        }
    }
    val last = rendered
    return if (text.startsWith(last.text)) last.parsed else remember(text, cache) { cache.read(text, false) }
}
