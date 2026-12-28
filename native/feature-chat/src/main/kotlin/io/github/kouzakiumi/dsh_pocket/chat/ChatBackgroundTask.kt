package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatBackgroundTaskMessage
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeBackgroundTask

/** This is technical output. Even when expanded, never interpret Markdown, attachments or reply actions. */
@Composable
internal fun ChatBackgroundTask(task: NativeBackgroundTask, labels: ChatTimelineLabels, onExpand: () -> Unit) {
    // Clear both the disclosure and selection immediately when the host replaces any field.
    key(task) {
        var open by remember { mutableStateOf(false) }
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        val title = if (task.form == "notice") labels.notice else labels.visualStrings?.chatBackgroundTaskMessage ?: labels.notice
        TimelinePinnedBlock(open, header = {
            val beforeToggle = rememberTimelineBlockToggle()
            TextButton(
                enabled = task.text.isNotEmpty(),
                onClick = {
                    if (open) beforeToggle(true) else onExpand()
                    open = !open
                },
                shape = DshThemeTokens.style.pillShape(40f),
                modifier = Modifier.fillMaxWidth().testTag("chat-background-task"),
            ) {
                ChatGlyph(0xe0a7, size = 16, color = color)
                Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), color = color)
                if (task.text.isNotEmpty()) ChatGlyph(if (open) 0xe008 else 0xe007,
                    if (open) labels.collapse else labels.expand, 16, color)
            }
        }, body = {
            if (open) {
                val masked = remember { chatMaskedText(task.text) }
                Column(Modifier.padding(start = 32.dp, end = 8.dp, bottom = 4.dp)) {
                    BoundedMessage(masked, labels) {
                        SelectionContainer { Text(masked, style = MaterialTheme.typography.bodySmall, color = color) }
                    }
                }
            }
        })
    }
}
