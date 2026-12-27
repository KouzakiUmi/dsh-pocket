package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.ZoneId

private val spaces = Regex("""\s+""")
private val unsafeStem = Regex("""[\\/:*?"<>|\p{Cc}\p{Cf}]+""")
private fun String.oneLine() = replace(spaces, " ").trim()
internal fun conversationStem(title: String, s: L10n): String = title.replace(unsafeStem, " ")
    .oneLine().trim(' ', '.').limit(40).trim().ifBlank { s.fileChatFallback }

/** Match continue_chat.dart. A model gets the dialogue and one-line tool summaries.
 * Neither the tool's output, arguments and reasoning nor the bundle's binary assets go into the draft. */
internal fun Replay.continuationMarkdown(s: L10n): String = buildString {
    append("# ").append(title.oneLine()).append("\n\n")
    val meta = listOfNotNull(start.atZone(ZoneId.systemDefault()).toLocalDate().toString(), model?.oneLine(),
        range?.let { s.viewContinueRange(it.first, it.last, it.total) })
    append(s.viewContinueHeader(meta.joinToString(" · ")))
    var previous = ""
    for (row in entries) when (row.type) {
        "user" -> {
            append(s.viewContinueUser)
            if (row.text.isNotBlank()) appendLine(row.text.trim())
            val attached = buildList {
                if (row.imageCount > 0) add(s.viewImageCount(row.imageCount.toLong()))
                addAll(row.files.map { it.oneLine() })
            }
            if (attached.isNotEmpty()) append(s.viewContinueAttachments(attached.joinToString(s.viewAttachmentSeparator)))
            previous = "user"
        }
        "reply" -> {
            val text = (row.plain ?: row.text).trim()
            if (text.isEmpty()) continue
            if (previous != "reply") append(s.viewContinueAssistant)
            appendLine(text)
            if (row.interrupted) append(s.viewContinueInterrupted)
            previous = "reply"
        }
        "tool" -> {
            val verb = (row.verb ?: row.name)?.oneLine() ?: continue
            if (previous != "reply" && previous != "tool") append(s.viewContinueAssistant)
            append("\n- ").append(verb)
            row.summary?.oneLine()?.takeIf { it.isNotEmpty() }?.let {
                append(" ").append('`').append(it.replace('`', '\'')).append('`')
            }
            appendLine(when (row.status) {
                "failed" -> s.viewContinueFailed
                "denied" -> s.viewContinueDeclined
                "cancelled" -> s.viewContinueCancelled
                else -> ""
            })
            previous = "tool"
        }
        "notice" -> if ((row.noticeKind == "error" || row.noticeKind == "aborted") && row.text.isNotBlank()) {
            append(s.viewContinueNotice(row.text.oneLine()))
        }
        "command" -> row.line?.let { append('\n').append('`').append(it.oneLine()).append('`').append('\n') }
    }
}

internal fun Replay.continuation(s: L10n): IncomingShareFile {
    require(conversation && entries.isNotEmpty())
    val bytes = markdown(s).encodeToByteArray()
    if (bytes.size > 20 * 1024 * 1024) throw TooLarge()
    return IncomingShareFile(conversationStem(title, s) + ".md", "text/markdown", bytes)
}
