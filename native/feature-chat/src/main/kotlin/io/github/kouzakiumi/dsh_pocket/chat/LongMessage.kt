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
    val chunks = remember(text) { MessageChunks(text) }
    var open by remember { mutableStateOf(false) }
    val preview = remember(chunks, maskPreview) { if (maskPreview) chatMaskedText(chunks[0]) else chunks[0] }
    Text(preview, maxLines = 12, overflow = TextOverflow.Ellipsis)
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
