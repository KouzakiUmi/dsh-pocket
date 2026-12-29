package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

val LocalChatQuote = compositionLocalOf<String?> { null }
val LocalChatReplyActions = compositionLocalOf<ChatReplyActions?> { null }

class ChatReplyActions(
    val branchable: Set<Int>,
    val regenerateSeq: Int?,
    val regenerating: Boolean,
    val onRegenerate: () -> Unit,
    val byPrompt: Map<Int, ChatVersionPager>,
    val byReply: Map<Int, ChatVersionPager>,
)

class ChatVersionPager(val index: Int, val count: Int, val select: (Int) -> Unit)

data class RegenerableReply(val replySeq: Int, val prompt: UserChatItem)

/** A user-stopped partial answer can have a durable turn end. The reader rules
 * out crash-interrupted turns before publishing branchable sequence numbers. */
internal fun AssistantChatItem.canBranch(branchable: Set<Int>?): Boolean =
    if (branchable == null) settledReply
    else !streaming && !screenLine && seq?.let { it in branchable } == true

/** Only the last settled human exchange is reproducible. Files cannot be fetched back as prompt bytes. */
fun regenerableReply(
    items: List<ChatItem>, regenerable: Set<Int>, running: Boolean, queued: Boolean,
): RegenerableReply? {
    if (running || queued || regenerable.isEmpty()) return null
    var reply: Int? = null
    for (at in items.indices.reversed()) {
        val item = items[at]
        if (reply == null) {
            if (item is NoticeChatItem || item is AssistantChatItem && item.screenLine) continue
            if (item !is AssistantChatItem || !item.settledReply || item.text.isBlank()) return null
            reply = item.seq?.takeIf { it in regenerable } ?: return null
        } else if (item is UserChatItem) {
            if (item.sourceKind != "user" || item.files.isNotEmpty() ||
                item.requestId?.startsWith("peer-") == true || parsePeerDelivery(item.requestId, item.text) != null ||
                item.text.isBlank() && item.images.isEmpty()) return null
            return RegenerableReply(reply, item)
        }
    }
    return null
}

/** The final visible reply between two user prompts, if it belongs to a closed turn. */
fun replyAnchors(items: List<ChatItem>, finished: Set<Int>): Map<Int, Int?> {
    val anchors = mutableMapOf<Int, Int?>()
    var prompt: Int? = null
    for (item in items) {
        if (item is UserChatItem) {
            prompt = item.seq
            anchors[prompt] = null
        } else if (prompt != null && item is AssistantChatItem && item.settledReply && item.text.isNotBlank()) {
            anchors[prompt] = item.seq?.takeIf { it in finished }
        }
    }
    return anchors
}

/** Keep the original bytes visible if converting the quote to a chip would clip content. */
fun restoreChatDraft(text: String): ChatDraftSubmission {
    val split = chatBubbleText(text)
    val quote = split.quote
    return if (quote == null || quote.codePointCount(0, quote.length) > 1200) ChatDraftSubmission(text)
    else ChatDraftSubmission(split.body, quote)
}

@Composable
internal fun VersionNavigation(pager: ChatVersionPager?, strings: L10n?, tag: String) {
    if (pager == null || strings == null) return
    val color = DshThemeTokens.colors.textTertiary
    Row(verticalAlignment = Alignment.CenterVertically) {
        @Composable fun arrow(target: Int, glyph: Int, label: String, action: String) {
            val enabled = target in 0 until pager.count
            IconButton(onClick = { pager.select(target) }, enabled = enabled,
                modifier = Modifier.size(36.dp).testTag("$tag-version-$action")) {
                ChatGlyph(glyph, label, 17, if (enabled) color else color.copy(alpha = .38f))
            }
        }
        arrow(pager.index - 1, 0xe012, strings.chatPreviousReplyVersion, "previous")
        Text("${pager.index + 1}/${pager.count}", style = MaterialTheme.typography.labelMedium, color = color)
        arrow(pager.index + 1, 0xe006, strings.chatNextReplyVersion, "next")
    }
}
