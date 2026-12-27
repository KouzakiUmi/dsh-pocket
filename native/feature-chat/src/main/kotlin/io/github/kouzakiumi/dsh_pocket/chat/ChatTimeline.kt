package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.FileAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem

/** Caller-supplied copy. No user-visible string is hard-coded in the timeline. */
data class ChatTimelineLabels(
    val fork: String,
    val edit: String,
    val quote: String,
    val thinking: String,
    val tool: String,
    val notice: String,
    val process: String,
    val changedFiles: String,
    val created: String,
    val modified: String,
    val deleted: String,
    val image: String,
    val file: String,
    val attachment: String,
    val streaming: String,
    val expand: String,
    val collapse: String,
    val toolStatus: Map<ToolStatus, String>,
    val markdown: ChatMarkdownLabels = ChatMarkdownLabels(),
    val fullText: String = expand,
    val close: String = collapse,
    val visualStrings: L10n? = null,
)

/**
 * Native chat transcript backed by one LazyColumn.
 *
 * Stable keys preserve the first visible row when older history is prepended.
 * While pinned, streaming updates scroll to the true end; a user drag locks the
 * current reading position until the reader returns to the bottom.
 */
@Composable
fun ChatTimeline(
    items: List<ChatItem>,
    labels: ChatTimelineLabels,
    modifier: Modifier = Modifier,
    state: ChatTimelineState = rememberChatTimelineState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    onFork: ((AssistantChatItem) -> Unit)? = null,
    onEdit: ((UserChatItem) -> Unit)? = null,
    onQuote: ((String) -> Unit)? = null,
    onLink: (String) -> Unit = {},
    onImage: (String) -> Unit = {},
    onTool: ((ToolChatItem) -> Unit)? = null,
    onNotice: ((NoticeChatItem) -> Unit)? = null,
    onFileChange: ((ChatFileChange) -> Unit)? = null,
    onImageAttachment: ((ImageAttachment) -> Unit)? = null,
    onFileAttachment: ((FileAttachment) -> Unit)? = null,
    loadImage: (suspend (ImageAttachment) -> ByteArray)? = null,
    replyActions: (@Composable (AssistantChatItem) -> Unit)? = null,
    visualOwner: AssistantChatItem? = null,
    onVisualDraft: ((String) -> Unit)? = null,
    workspaceCwd: String? = null,
    onWorkspaceFile: ((String) -> Unit)? = null,
    turnFootnotes: ChatTurnFootnotes? = null,
) {
    var previousKeys by remember(state) { mutableStateOf(emptyList<String>()) }
    val keys = remember(items) { chatTimelineKeys(items, previousKeys) }

    LaunchedEffect(state) { state.followLayouts() }
    val keyboard = LocalSoftwareKeyboardController.current
    val gestures = remember(state, keyboard) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    if (state.touching && state.pinned) keyboard?.hide()
                    state.onUserScroll()
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(keys, state) {
        val list = state.listState
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
        val anchor = first?.let {
            ChatTimelineAnchor(it.key.toString(), list.firstVisibleItemScrollOffset)
        }
        val decision = chatTimelineScrollDecision(previousKeys, keys, anchor, state.pinned)
        previousKeys = keys
        // LazyColumn already preserves stable anchors. Only correct one that has actually moved,
        // and never queue a stale scroll to run after a drag or fling.
        val target = decision.anchor ?: return@LaunchedEffect
        val index = keys.indexOf(target.key)
        if (index >= 0 && index != list.firstVisibleItemIndex && !state.touching && !list.isScrollInProgress) {
            list.requestScrollToItem(index, target.scrollOffset)
        }
    }

    ChatTextScale {
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .testTag(TIMELINE_TAG)
                .nestedScroll(gestures)
                .pointerInput(state) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        state.touching = true
                        try {
                            while (awaitPointerEvent().changes.any { it.pressed }) Unit
                        } finally {
                            state.touching = false
                        }
                    }
                },
            state = state.listState,
            contentPadding = contentPadding,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            itemsIndexed(
                items = items,
                key = { index, _ -> keys[index] },
                contentType = { _, item -> item.contentType() },
            ) { index, item ->
                ChatTimelineItem(
                    item = item,
                    itemKey = keys[index],
                    timeline = state,
                    showActions = item is AssistantChatItem && items.endsReply(index),
                    labels = labels,
                    onFork = onFork,
                    onEdit = onEdit,
                    onQuote = onQuote,
                    onLink = onLink,
                    onImage = onImage,
                    onTool = onTool,
                    onNotice = onNotice,
                    onFileChange = onFileChange,
                    workspaceCwd = workspaceCwd,
                    onWorkspaceFile = onWorkspaceFile,
                    onImageAttachment = onImageAttachment,
                    onFileAttachment = onFileAttachment,
                    loadImage = loadImage,
                    replyActions = replyActions,
                    footnote = turnFootnotes?.forItem(item),
                    onVisualDraft = if (item === visualOwner) onVisualDraft else null,
                )
            }
        }
    }
}

private fun ChatItem.contentType(): String = when (this) {
    is UserChatItem -> "user"
    is AssistantChatItem -> "assistant"
    is ToolChatItem -> "tool"
    is NoticeChatItem -> "notice"
}

internal const val TIMELINE_TAG = "chat_timeline"
internal const val TIMELINE_ITEM_TAG = "chat_item"
