package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.agent.SubagentNode
import io.github.kouzakiumi.dsh_pocket.agent.subagentLineage
import io.github.kouzakiumi.dsh_pocket.chat.ChatChildOpener
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame

/** A tool result only suggests a child id. The current host's lineage must independently
 * establish the relationship before opening the full-screen child route. */
@Composable
internal fun rememberComposerChildren(
    model: ChatHostModel, chat: Conversation, frame: NativeChatFrame, s: L10n, visible: Boolean,
    onOpenSubagent: ((SubagentNode) -> Unit)? = null,
): ChatChildOpener? {
    val carrier = model.carrier ?: return null
    val actions = frame.actions ?: return null
    if (frame.phase != NativeChatFrame.Phase.READY) return null
    val rows = model.hostSessions
    val nodes = remember(chat, rows) { subagentLineage(chat.id, rows) }
    if (nodes.isEmpty()) return null
    val mounted = remember(chat, actions) { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(mounted) { onDispose { mounted.set(false) } }
    // Keep the verified lineage (and its button width) while a panel covers the chat.
    val interactive by rememberUpdatedState(visible)
    val openChild by rememberUpdatedState(onOpenSubagent)
    fun current() = interactive && mounted.get() && model.selection === chat && model.owns(carrier) && chat.owns(actions) &&
        chat.session.state.value.phase == NativeChatFrame.Phase.READY
    return remember(chat, actions, rows, visible) {
        ChatChildOpener(nodes.mapTo(mutableSetOf()) { it.id }, enabled = visible) { id ->
            val node = nodes.singleOrNull { it.id == id }
            val open = openChild
            if (node == null || open == null || !current() || model.hostSessions !== rows) false
            else {
                open(node)
                true
            }
        }
    }
}
