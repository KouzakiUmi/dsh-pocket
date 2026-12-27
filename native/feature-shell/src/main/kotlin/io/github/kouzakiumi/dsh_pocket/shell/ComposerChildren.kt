package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kouzakiumi.dsh_pocket.agent.SubagentNode
import io.github.kouzakiumi.dsh_pocket.agent.SubagentVisit
import io.github.kouzakiumi.dsh_pocket.agent.subagentLineage
import io.github.kouzakiumi.dsh_pocket.chat.ChatChildOpener
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame

/** A tool result only suggests a child id. The current host's lineage must independently
 * establish the relationship. ChildPreview retains its own read and one-visit grant rules. */
@Composable
internal fun rememberComposerChildren(
    model: ChatHostModel, chat: Conversation, frame: NativeChatFrame, s: L10n, visible: Boolean,
): ChatChildOpener? {
    val carrier = model.carrier ?: return null
    val actions = frame.actions ?: return null
    if (!visible || frame.phase != NativeChatFrame.Phase.READY) return null
    val rows = model.hostSessions
    val nodes = remember(chat, rows) { subagentLineage(chat.id, rows) }
    if (nodes.isEmpty()) return null
    var selection by remember(chat, actions) { mutableStateOf<SubagentNode?>(null) }
    val mounted = remember(chat, actions) { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(mounted) { onDispose { mounted.set(false) } }
    fun current() = mounted.get() && model.selection === chat && model.owns(carrier) && chat.owns(actions) &&
        chat.session.state.value.phase == NativeChatFrame.Phase.READY
    val selected = selection
    if (selected != null && current()) {
        fun close() { if (selection === selected) selection = null }
        Dialog(onDismissRequest = ::close,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize()) {
                SubagentVisit(carrier, nodes, frame, selected, s, current = { current() && selection === selected },
                    drafts = model.childDrafts, back = ::close)
            }
        }
    }
    return remember(chat, actions, rows) {
        ChatChildOpener(nodes.mapTo(mutableSetOf()) { it.id }) { id ->
            val node = nodes.singleOrNull { it.id == id }
            if (node == null || !current() || model.hostSessions !== rows) false
            else {
                selection = node
                true
            }
        }
    }
}
