package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCommandResult
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.util.UUID

internal fun commandNotice(line: String, result: SessionCommandResult, missing: String): SessionCommandNotice {
    val input = line.trim().removePrefix("/")
    val name = input.takeWhile { !it.isWhitespace() }
    val id = result.commandId
    return SessionCommandNotice(
        id = id ?: "local-" + UUID.randomUUID(),
        name = name,
        args = input.drop(name.length).takeIf { it.isNotBlank() },
        done = true,
        success = id != null && result.success,
        text = result.text ?: missing.takeIf { id == null },
    )
}

private fun ChatItem.commandPosition(): Int? = when (this) {
    is UserChatItem -> seq
    is AssistantChatItem -> seq
    is ToolChatItem -> callSeq ?: seq
    is NoticeChatItem -> seq
}

/** Keep commands out of the source transcript and merge only by the Host's commandId. Two devices
 * may run the same command concurrently. Result-only entries stay at the tail until a run arrives. */
internal fun commandTimeline(
    items: List<ChatItem>, durable: List<SessionCommandNotice>, replies: List<SessionCommandNotice>, hidden: Set<String>,
    disconnected: String? = null,
): List<ChatItem> {
    if (durable.isEmpty() && replies.isEmpty()) return items
    val local = replies.filterNot { it.tracked }.associateByTo(linkedMapOf()) { it.id }
    val notices = buildList {
        for (run in durable) {
            val reply = local.remove(run.id)
            if (run.name == "permission" && run.id in hidden) continue
            add(when {
                reply == null -> run
                run.done -> run.copy(text = run.text ?: reply.text)
                else -> run.copy(done = true, success = reply.success, text = reply.text)
            })
        }
        for (row in replies) {
            if (row.tracked) {
                add(if (disconnected != null && (!row.done || row.action != null)) {
                    row.copy(done = true, success = false, neutral = true, text = disconnected, action = null)
                } else row)
            } else if (local[row.id] === row && (row.name != "permission" || row.id !in hidden)) add(row)
        }
    }
    if (notices.isEmpty()) return items
    return buildList(items.size + notices.size) {
        var index = 0
        for (row in notices) {
            val before = row.seq
            while (index < items.size && (before == null ||
                    (items[index].commandPosition() ?: Int.MAX_VALUE) < before)) add(items[index++])
            add(NoticeChatItem(before ?: -1, "command", row.line, command = row))
        }
        while (index < items.size) add(items[index++])
    }
}
