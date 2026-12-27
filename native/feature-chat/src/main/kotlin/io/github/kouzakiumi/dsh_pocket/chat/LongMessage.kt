package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private const val ChunkSize = 1024
internal const val MaxTimelineMessageChars = 32_768

// Fixed boundaries let the lazy reader jump to the end of multi-megabyte records
// without copying or walking the whole message to create a list of strings.
internal class MessageChunks(private val text: String) {
    val size = if (text.isEmpty()) 0 else (text.length - 1) / ChunkSize + 1

    private fun boundary(index: Int): Int {
        if (index >= size) return text.length
        val offset = index * ChunkSize
        if (offset > 0 && ((text[offset].isLowSurrogate() && text[offset - 1].isHighSurrogate()) ||
                (text[offset] == '\n' && text[offset - 1] == '\r'))) return offset - 1
        return offset
    }

    operator fun get(index: Int): String {
        require(index in 0 until size)
        return text.substring(boundary(index), boundary(index + 1))
    }
}

internal fun needsMessageReader(text: String): Boolean {
    if (text.length > MaxTimelineMessageChars) return true
    if (text.length <= 256) return false
    var breaks = 0
    for (ch in text) if ((ch == '\n' || ch == '\r') && ++breaks > 256) return true
    return false
}

internal data class ReplySlice(
    val owner: String, val start: Int, val end: Int?, val fullReader: Boolean, val markdown: Boolean = false,
)

/** Plain text needn't keep thousands of lines measured in one LazyColumn item.
 * Rich replies keep their one parser, table scrollers, gallery and two-card budget.
 * Beyond its existing safety cap the reader was already literal. Use the same
 * literal text inline, retaining the separate lazy reader for very large records. */
internal fun replySlices(owner: String, text: String): List<ReplySlice> {
    if (text.length < 96 || text.length > ChatMarkdownParser.MAX_INPUT_CHARS) return emptyList()
    val fullReader = needsMessageReader(text)
    val richAt = if (fullReader) -1 else text.indexOfFirst { it in "[<|>$*~_#`" }
    if (richAt in 0 until 96) return emptyList()
    val result = ArrayList<ReplySlice>()
    var start = 0
    var lines = 0
    for (i in text.indices) {
        if (i == richAt) break
        val c = text[i]
        if (c == '\r' || c == '\n' && text.getOrNull(i - 1) != '\r') lines++
        if (i + 1 == text.length || lines < 96 && i + 1 - start < ChatMarkdownParser.MAX_CHUNK_CHARS) continue
        if (c.isHighSurrogate() || c == '\r' && text[i + 1] == '\n') continue
        result.add(ReplySlice(owner, start, i + 1, fullReader))
        start = i + 1
        lines = 0
    }
    // A late code fence must not merge the pages above the reader. Only hand
    // complete lines to the literal prefix so a partial line cannot acquire a new
    // heading, list or fence. Keep all rich content in one Markdown renderer.
    if (richAt >= 0) {
        while (start > 0 && text[start - 1] !in "\r\n") {
            start = result.removeAt(result.lastIndex).start
        }
    }
    if (result.isEmpty()) return emptyList()
    result.add(ReplySlice(owner, start, null, fullReader, markdown = richAt >= 0))
    return result
}

/** Keep the timeline row small while preserving the original text for reading, edits and quotes. */
@Composable
internal fun BoundedMessage(
    text: String,
    labels: ChatTimelineLabels,
    maskPreview: Boolean = false,
    render: @Composable () -> Unit,
) {
    if (!remember(text) { needsMessageReader(text) }) {
        render()
        return
    }
    val preview = remember(text, maskPreview) {
        val first = MessageChunks(text)[0]
        if (maskPreview) chatMaskedText(first) else first
    }
    Text(preview, maxLines = 12, overflow = TextOverflow.Ellipsis)
    LongMessageReader(text, labels)
}

@Composable
internal fun LongMessageReader(text: String, labels: ChatTimelineLabels) {
    val chunks = remember(text) { MessageChunks(text) }
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("message-show-full")) {
        Text(labels.fullText)
    }
    if (!open) return
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { open = false }, modifier = Modifier.testTag("message-close")) {
                        Text(labels.close)
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("message-full-text")) {
                    items(chunks.size) { index ->
                        SelectionContainer {
                            Text(chunks[index], style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().testTag("message-chunk-" + index))
                        }
                    }
                }
            }
        }
    }
}
