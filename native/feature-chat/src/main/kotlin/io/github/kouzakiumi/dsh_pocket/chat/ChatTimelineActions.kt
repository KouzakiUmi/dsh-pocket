package io.github.kouzakiumi.dsh_pocket.chat

import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

internal enum class MessageAction { Edit, Quote, More }

/** Supplied only by the owning transcript. Nested previews must not share another room's reply. */
class ChatReplyMenu(
    val onShare: (AssistantChatItem) -> Unit,
    val onRead: (AssistantChatItem, String) -> Unit,
    val reading: String? = null,
    val onReadSelection: ((String) -> Unit)? = null,
    val hostCard: (@Composable (AssistantChatItem) -> Unit)? = null,
)

/** Keep inline selection available. The sheet is also reachable via the selection toolbar. */
internal fun Modifier.messageGestures(
    labels: ChatTimelineLabels,
    onTap: () -> Unit,
    onMenu: () -> Unit,
    onEdit: (() -> Unit)? = null,
): Modifier = appendTextContextMenuComponents {
    separator()
    if (onEdit != null) item(MessageAction.Edit, labels.visualStrings?.chatEditAndResend ?: labels.edit) {
        close()
        onEdit()
    }
    item(MessageAction.More, labels.visualStrings?.commonMore ?: labels.expand) {
        close()
        onMenu()
    }
}.combinedClickable(onClick = onTap, onLongClick = onMenu)

@Composable
internal fun MessageStamp(time: Long, model: String? = null) {
    val label = remember(time, model) {
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
        if (model.isNullOrBlank()) date else "$date · $model"
    }
    Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp).testTag("chat-message-stamp"),
        style = MaterialTheme.typography.labelSmall, color = DshThemeTokens.colors.textTertiary)
}

@Composable
@Suppress("DEPRECATION")
internal fun copyAction(text: () -> String, labels: ChatTimelineLabels, copied: () -> Unit): () -> Unit {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    return {
        try {
            clipboard.setText(AnnotatedString(text()))
            copied()
        } catch (_: RuntimeException) {
            labels.visualStrings?.let { Toast.makeText(context, it.commonFailedTryAgain, Toast.LENGTH_SHORT).show() }
        }
    }
}

@Composable
internal fun ReplyActions(
    itemKey: String,
    text: String,
    labels: ChatTimelineLabels,
    onFork: (() -> Unit)?,
    onMenu: () -> Unit,
    regenerate: ChatReplyActions? = null,
    footnote: ChatTurnFootnote? = null,
    extra: @Composable () -> Unit,
) {
    val tag = "$TIMELINE_ITEM_TAG-$itemKey"
    var copied by remember(text) { mutableStateOf(false) }
    if (copied) LaunchedEffect(text) {
        delay(1_400)
        copied = false
    }
    TurnActionLine(footnote, labels.visualStrings) {
        val label = if (copied) labels.visualStrings?.commonCopied ?: labels.markdown.copied
            else labels.visualStrings?.commonCopy ?: labels.markdown.copy
        if (label.isNotBlank()) ReplyButton(
            if (copied) MarkdownIcons.Check else MarkdownIcons.Copy, label, "$tag-copy",
            copyAction({ labels.visualStrings?.let { chatReplyPlainText(text, it) } ?: text }, labels) { copied = true },
        )
        extra()
        if (onFork != null) ReplyButton(branchIcon, labels.fork, "$tag-fork", onFork)
        if (regenerate != null) IconButton(onClick = regenerate.onRegenerate, enabled = !regenerate.regenerating,
            modifier = Modifier.size(36.dp).testTag("$tag-regenerate")) {
            if (regenerate.regenerating) androidx.compose.material3.CircularProgressIndicator(
                Modifier.size(18.dp), strokeWidth = 2.dp)
            else ChatGlyph(0xe024, labels.visualStrings?.chatRegenerate, 20, DshThemeTokens.colors.textTertiary)
        }
        ReplyButton(moreIcon, labels.visualStrings?.commonMore ?: labels.expand, "$tag-more", onMenu)
    }
}

@Composable
fun ChatReplyVoiceButton(active: Boolean, strings: L10n, onClick: () -> Unit) {
    ReplyButton(if (active) ChatComposerIcons.Stop else speakerIcon,
        if (active) strings.speechReadAloudStop else strings.speechReadAloud, "chat-reply-read", onClick)
}

@Composable
private fun ReplyButton(image: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(36.dp).testTag(tag)) {
        Icon(image, label, Modifier.size(20.dp), tint = DshThemeTokens.colors.textTertiary)
    }
}

/** A durable message has a host id independent of the timeline row and turn. */
data class ChatMessageAction(
    val label: String, val source: String, val key: String, val busy: Boolean,
    val run: (id: String, text: String) -> Unit,
)

val LocalChatMessageActions = androidx.compose.runtime.compositionLocalOf<List<ChatMessageAction>> { emptyList() }

@Composable
private fun MessageExtensions(id: String?, passage: String, close: () -> Unit) {
    if (id.isNullOrBlank() || passage.isBlank()) return
    val actions = LocalChatMessageActions.current
    actions.groupBy { it.source }.forEach { (source, group) ->
        DshSheetGroup {
            group.forEach { action ->
                DshSettingsRow(action.label, Modifier.testTag("message-action-" + action.key), subtitle = source,
                    showChevron = false, enabled = !action.busy, onClick = { close(); action.run(id, passage) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageMenu(
    itemKey: String,
    text: String,
    labels: ChatTimelineLabels,
    onQuote: ((String) -> Unit)?,
    wholeQuote: String = text,
    onEdit: (() -> Unit)? = null,
    onFork: (() -> Unit)? = null,
    messageId: String? = null,
    regenerate: ChatReplyActions? = null,
    pluginText: String = text,
    onShare: (() -> Unit)? = null,
    onRead: (() -> Unit)? = null,
    reading: Boolean = false,
    onSecondLook: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val strings = labels.visualStrings
    val reader = LocalChatReader.current
    val tag = "$TIMELINE_ITEM_TAG-$itemKey"
    var selecting by remember(text) { mutableStateOf(false) }
    val context = LocalContext.current
    val copy = copyAction({ text }, labels) {
        strings?.let { Toast.makeText(context, it.commonCopied, Toast.LENGTH_SHORT).show() }
        onClose()
    }
    DshBottomSheet(onDismissRequest = onClose) {
        if (selecting && strings != null) {
            val field = remember(text) { TextFieldState(initialText = text) }
            val selection = field.selection
            fun quoteSelection() {
                val passage = text.substring(field.selection.min, field.selection.max)
                if (passage.isNotBlank()) {
                    onClose()
                    onQuote?.invoke(passage)
                }
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.chatSelectText, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = copy) { Text(strings.chatCopyAll) }
                    if (onQuote != null) TextButton(onClick = ::quoteSelection, enabled = !selection.collapsed,
                        modifier = Modifier.testTag("$tag-quote-selection")) { Text(labels.quote) }
                }
                BasicTextField(
                    state = field, readOnly = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 16),
                    modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("$tag-selection")
                        .appendTextContextMenuComponents {
                            if (onQuote != null && !field.selection.collapsed) {
                                item(MessageAction.Quote, labels.quote) { close(); quoteSelection() }
                            }
                        },
                )
                if (!selection.collapsed) MessageExtensions(messageId,
                    text.substring(selection.min, selection.max), onClose)
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(remember(text) { chatQuotePreview(text) }, Modifier.padding(horizontal = 20.dp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                DshSheetGroup {
                    var added = false
                    @Composable fun itemRow(
                        label: String, rowTag: String, icon: Int,
                        subtitle: String? = null, enabled: Boolean = true, onClick: () -> Unit,
                    ) {
                        if (added) DshSettingsDivider()
                        added = true
                        DshSettingsRow(label, Modifier.testTag(rowTag), subtitle = subtitle,
                            leading = { ChatGlyph(icon) }, showChevron = false, enabled = enabled, onClick = onClick)
                    }
                    if (strings != null) {
                        itemRow(strings.commonCopy, "$tag-menu-copy", 0xe01e, onClick = copy)
                        if (!needsMessageReader(text)) itemRow(strings.chatSelectText,
                            "$tag-select", 0xe022) { selecting = true }
                        if (reader != null) itemRow(strings.nativeReaderTitle,
                            "$tag-reader", 0xe0a2) { onClose(); reader() }
                    }
                    if (onQuote != null && wholeQuote.isNotBlank()) itemRow(labels.quote,
                        "$tag-quote", 0xe01f) { onClose(); onQuote(wholeQuote) }
                    if (onShare != null && strings != null) itemRow(strings.commonShare,
                        "$tag-menu-share", 0xe020) { onClose(); onShare() }
                    if (onRead != null && strings != null) itemRow(
                        if (reading) strings.speechReadAloudStop else strings.speechReadAloud,
                        "$tag-menu-read", if (reading) 0xe0e7 else 0xe0e8) { onClose(); onRead() }
                    if (onSecondLook != null && strings != null) itemRow(strings.hiveLook,
                        "$tag-menu-second-look", 0xe09c, subtitle = strings.hiveLookHint) { onClose(); onSecondLook() }
                }
                MessageExtensions(messageId, pluginText, onClose)
                if (onEdit != null || onFork != null || regenerate != null) DshSheetGroup {
                    var addedFork = false
                    @Composable fun forkRow(
                        label: String, rowTag: String, icon: Int,
                        subtitle: String? = null, enabled: Boolean = true, onClick: () -> Unit,
                    ) {
                        if (addedFork) DshSettingsDivider()
                        addedFork = true
                        DshSettingsRow(label, Modifier.testTag(rowTag), subtitle = subtitle,
                            leading = { ChatGlyph(icon) }, showChevron = false, enabled = enabled, onClick = onClick)
                    }
                    if (regenerate != null && strings != null) forkRow(strings.chatRegenerate,
                        "$tag-menu-regenerate", 0xe024, subtitle = strings.chatRegenerateHint,
                        enabled = !regenerate.regenerating) { onClose(); regenerate.onRegenerate() }
                    if (onFork != null) forkRow(labels.fork, "$tag-menu-fork", 0xe023,
                        subtitle = strings?.chatBranchHint) { onClose(); onFork() }
                    if (onEdit != null) forkRow(strings?.chatEditAndResend ?: labels.edit,
                        "$tag-edit", 0xe025,
                        subtitle = if (labels.editAsDraft) strings?.chatRestoreDraft else strings?.chatEditResendHint) {
                        onClose(); onEdit()
                    }
                }
            }
        }
    }
}

private val branchIcon by lazy {
    glyph("Branch") {
        moveTo(6f, 7f); lineTo(6f, 17f)
        moveTo(6f, 17f); curveTo(6f, 10f, 18f, 15f, 18f, 7f)
        for ((x, y) in listOf(6f to 5f, 18f to 5f, 6f to 19f)) {
            moveTo(x - 2f, y); arcTo(2f, 2f, 0f, true, true, x - 2f, y - 0.01f)
        }
    }
}

private val moreIcon by lazy {
    glyph("More") {
        for (x in listOf(5f, 12f, 19f)) {
            moveTo(x - 0.5f, 12f); lineTo(x + 0.5f, 12f)
        }
    }
}

private val speakerIcon by lazy {
    glyph("ReadAloud") {
        moveTo(4f, 9f); lineTo(8f, 9f); lineTo(13f, 5f); lineTo(13f, 19f)
        lineTo(8f, 15f); lineTo(4f, 15f); close()
        moveTo(16f, 9f); curveTo(18f, 10f, 18f, 14f, 16f, 15f)
        moveTo(19f, 6f); curveTo(23f, 9f, 23f, 15f, 19f, 18f)
    }
}

private fun glyph(name: String, draw: PathBuilder.() -> Unit) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw)
    }.build()
