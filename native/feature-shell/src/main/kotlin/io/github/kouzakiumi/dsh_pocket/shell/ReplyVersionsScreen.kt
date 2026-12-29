package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

internal data class ReplyReveal(val prompt: Int, val afterReply: Boolean)
internal data class ForkNotice(val original: String, val text: String, val left: Int)
internal class ReplyTray(val images: ReplyImages) {
    val ready = CompletableDeferred<ChatImageInput?>()
}

/** The selected reader owns navigation, receipt reconciliation and the image tray. No dispatch from composition. */
@Composable
internal fun WithReplyVersions(
    model: ChatHostModel, chat: Conversation, frame: NativeChatFrame, strings: L10n,
    timeline: ChatTimelineState, images: ChatImageInput, imageLoader: (suspend (ImageAttachment) -> ByteArray)?,
    editor: ExtensionEditor, content: @Composable () -> Unit,
) {
    val view = model.chatView ?: return
    val versions = view.versions
    val index = versions.index
    val owner = frame.actions
    val points = remember(frame.artifactLog) { frame.artifactLog?.replyPoints() }
    val branchable = points?.branchable.orEmpty()
    val candidate = remember(frame.artifactLog, frame.running, frame.inbox.isNotEmpty(), owner) {
        if (owner == null) null else regenerableReply(
            frame.items, points?.regenerable.orEmpty(), frame.running, frame.inbox.isNotEmpty(),
        )
    }
    val available = remember(model.sessions, model.workspace) {
        val archived = model.workspace?.archivedIds.orEmpty()
        model.sessions.asSequence().filter { !it.isSubagent && it.sessionId !in archived }
            .map { it.sessionId }.toSet()
    }
    // A draft delta changes frame.items on every token. Only durable changes can add a version or an anchor.
    val anchors = remember(chat, index, frame.artifactLog) {
        if (!index.contains(chat.id) || points == null) emptyMap() else replyAnchors(frame.items, points.finished)
    }
    val (byPrompt, byReply) = remember(chat, index, owner, anchors, available) {
        val prompts = mutableMapOf<Int, ChatVersionPager>()
        val replies = mutableMapOf<Int, ChatVersionPager>()
        if (owner != null) for ((seq, response) in anchors) {
            val page = index.selectionFor(chat.id, seq, available) ?: continue
            val after = !page.hasEdits && response != null
            val pager = ChatVersionPager(page.index, page.versions.size) { next ->
                val target = page.versions.getOrNull(next)
                if (target != null && model.selection === chat && chat.owns(owner) && !chat.busy &&
                    model.chatView === view && view.versions.index === index) {
                    model.open(target.sessionId)
                    val selected = model.selection
                    if (selected != null && selected !== chat && selected.id == target.sessionId) {
                        selected.revealReply = ReplyReveal(target.promptSeq, after)
                    }
                }
            }
            if (after && response != null) replies[response] = pager else prompts[seq] = pager
        }
        prompts to replies
    }
    val controls = remember(chat, owner, candidate, branchable, byPrompt, byReply, chat.regenerating, imageLoader, strings) {
        ChatReplyActions(branchable, candidate?.replySeq, chat.regenerating, {
            if (owner != null && candidate != null) model.regenerate(chat, owner, candidate, imageLoader, strings)
        }, byPrompt, byReply)
    }
    val incoming = chat.replyTray
    LaunchedEffect(chat, images, incoming) {
        if (incoming == null || model.selection !== chat || chat.replyTray !== incoming) return@LaunchedEffect
        val attached = images.restoreReplyImages(chat.inputKey, incoming.images)
        chat.replyTray = null
        incoming.ready.complete(images.takeIf { attached })
        if (!attached) model.error = strings.chatReadOriginalImageFailed
    }
    LaunchedEffect(chat, owner, frame.artifactLog ?: frame.items, frame.inbox, chat.busy, chat.heldPrompts) {
        if (owner == null || model.selection !== chat || !chat.owns(owner)) return@LaunchedEffect
        versions.observe(chat.id, frame.items)
        if (!chat.busy) model.reconcileReceipt(chat, owner, images, strings,
            editorText = editor.field?.text?.toString() ?: chat.draft)
    }
    RevealVersion(model, chat, frame, timeline, anchors, strings)
    CompositionLocalProvider(LocalChatReplyActions provides controls,
        LocalSessionContextFraction provides sessionContextFraction(frame)) {
        Box(Modifier.fillMaxSize()) {
            content()
            val notice = chat.forkNotice
            if (notice != null) {
                LaunchedEffect(chat, notice) {
                    delay(5_000)
                    if (chat.forkNotice === notice) chat.forkNotice = null
                }
                Snackbar(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp),
                    action = {
                        TextButton(onClick = {
                            if (model.selection === chat && model.chatView === view && chat.forkNotice === notice) {
                                model.open(notice.original)
                            }
                        }, modifier = Modifier.testTag("chat-return-original")) { Text(strings.chatReturnToOriginal) }
                    }) {
                    Text(if (notice.left > 0) strings.chatForkQueuedLeft(notice.text, notice.left.toLong()) else notice.text)
                }
            }
        }
    }
}

@Composable
private fun RevealVersion(
    model: ChatHostModel, chat: Conversation, frame: NativeChatFrame, timeline: ChatTimelineState,
    anchors: Map<Int, Int?>, strings: L10n,
) {
    val target = chat.revealReply ?: return
    var requested by remember(chat, target) { mutableStateOf<Int?>(null) }
    LaunchedEffect(chat, target, frame.actions, frame.artifactLog, frame.oldestSeq, chat.loading) {
        val owner = frame.actions ?: return@LaunchedEffect
        if (chat.loading || !chat.owns(owner) || model.selection !== chat) return@LaunchedEffect
        val reply = anchors[target.prompt].takeIf { target.afterReply }
        val position = frame.items.indexOfFirst {
            if (reply == null) it is UserChatItem && it.seq == target.prompt
            else it is AssistantChatItem && it.seq == reply
        }
        if (position >= 0) {
            timeline.onUserScroll()
            withFrameNanos { }
            if (!chat.owns(owner) || model.selection !== chat) return@LaunchedEffect
            timeline.scrollToSourceItem(position)
            timeline.refreshPinned()
            chat.revealReply = null
            return@LaunchedEffect
        }
        val before = frame.oldestSeq
        if (frame.hasMore && before != null && before > target.prompt && requested != before) {
            requested = before
            model.history(chat, frame, strings.stateChatHistoryFailed)
        } else {
            model.error = strings.activityStepMissing
            chat.revealReply = null
        }
    }
}
