package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.compositionLocalOf
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem

// Port of app/lib/ui/chat/dsh_ui/dsh_ui_reply.dart, © 2026 Fei2411 and DS Bot
// contributors, Apache-2.0. A transcript is the source of truth for past answers.
internal enum class ReplyKind { Choice, Confirm, Cancel, Form, OtherText, Unknown }

private val replyLabels by lazy {
    buildMap<String, ReplyKind> {
        fun prefix(label: String, kind: ReplyKind) {
            put(label.trim().trimEnd(':', '：').trim(), kind)
        }
        for (locale in L10nLocale.entries) {
            val s = L10n.of(locale)
            prefix(s.viewUiReplyChoice(""), ReplyKind.Choice)
            prefix(s.viewUiReplyConfirm(""), ReplyKind.Confirm)
            prefix(s.viewUiReplyCancel(""), ReplyKind.Cancel)
            prefix(s.viewUiReplyForm(""), ReplyKind.Form)
            prefix(s.viewUiReplyOther(""), ReplyKind.OtherText)
            prefix(s.commonConfirm, ReplyKind.Confirm)
            prefix(s.commonCancel, ReplyKind.Cancel)
        }
    }
}

internal data class PostedAnswer(
    val kind: ReplyKind, val title: String?, val value: String?, val typed: String? = null,
)

internal fun parsePostedAnswer(text: String): PostedAnswer? {
    val input = text.trimStart()
    if (!input.startsWith(REPLY)) return null
    val lines = input.lineSequence().iterator()
    val title = lines.next().drop(REPLY.length).trim().ifEmpty { null }
    val body = lines.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(2).toList()
    fun split(line: String): Pair<ReplyKind, String?> {
        val colon = line.indexOfAny(charArrayOf(':', '：'))
        val prefix = if (colon < 0) line else line.take(colon).trim()
        val value = if (colon < 0) null else line.drop(colon + 1).trim().ifEmpty { null }
        val kind = replyLabels[prefix] ?: return ReplyKind.Unknown to line
        return kind to value
    }
    val (kind, value) = split(body.firstOrNull().orEmpty())
    if (kind == ReplyKind.OtherText) return PostedAnswer(ReplyKind.Choice, title, null, value)
    val typed = if (kind == ReplyKind.Choice) body.getOrNull(1)?.let(::split)
        ?.takeIf { it.first == ReplyKind.OtherText }?.second else null
    return PostedAnswer(kind, title, value, typed)
}

fun visualReplyChip(text: String, s: L10n): String? {
    val reply = parsePostedAnswer(text) ?: return null
    val value = reply.value
    return when (reply.kind) {
        ReplyKind.Choice -> listOfNotNull(value?.let { s.viewUiChosen(it) }, reply.typed?.let { s.viewUiChosenOther(it) })
            .joinToString(" · ").ifEmpty { s.viewUiChosen("") }
        ReplyKind.Confirm -> value?.let { s.viewUiConfirmedValue(it) } ?: s.viewUiConfirmed
        ReplyKind.Cancel -> value?.let { s.viewUiCancelledValue(it) } ?: s.commonCancelled
        ReplyKind.Form -> value?.let { s.viewUiSubmittedValue(it) } ?: s.viewUiSubmitted
        else -> value?.takeIf { it.isNotBlank() } ?: s.viewUiReplied
    }
}

internal sealed interface VisualInteraction {
    data object Ready : VisualInteraction
    data object Running : VisualInteraction
    data object Expired : VisualInteraction
    data class Posted(val reply: PostedAnswer) : VisualInteraction
    class Answered(
        val part: ReplyPart, val selected: Set<Int> = emptySet(), val typed: String? = null,
        val confirmed: Boolean? = null,
    ) : VisualInteraction

    fun caption(s: L10n): String? = when (this) {
        Running -> s.viewUiReplyAfterEnd
        Expired -> s.viewUiExpired
        else -> null
    }
}

internal val LocalVisualInteraction = compositionLocalOf<VisualInteraction> { VisualInteraction.Ready }

/** Scan once per item snapshot using the original indices, before any timeline rows are folded.
 * The first user message wins, even when the same turn included multiple assistant steps. */
internal class VisualReplyHistory(items: List<ChatItem>, running: Boolean) {
    private val states = arrayOfNulls<VisualInteraction>(items.size)

    init {
        var nextUser: VisualInteraction? = null
        var laterAssistant = false
        for (i in items.indices.reversed()) {
            when (val item = items[i]) {
                is UserChatItem -> nextUser = parsePostedAnswer(item.text)?.let { VisualInteraction.Posted(it) }
                    ?: VisualInteraction.Expired
                is AssistantChatItem -> {
                    states[i] = nextUser ?: when {
                        laterAssistant -> VisualInteraction.Expired
                        running || item.streaming -> VisualInteraction.Running
                        else -> VisualInteraction.Ready
                    }
                    if (item.text.isNotBlank()) laterAssistant = true
                }
                else -> Unit
            }
        }
    }

    operator fun get(index: Int): VisualInteraction = states.getOrNull(index) ?: VisualInteraction.Ready
}

/** An answer only identifies a matching card and the first matching node in that card.
 * It cannot supply a form binding, edit a field, or enable an action. */
internal fun VisualInteraction.forCard(card: VisualReply): VisualInteraction {
    if (this !is VisualInteraction.Posted) return this
    if (reply.title != null && card.title != null && reply.title != card.title) return VisualInteraction.Expired
    fun match(part: ReplyPart): VisualInteraction.Answered? {
        if (part is ReplyPart.Group) return part.items.firstNotNullOfOrNull(::match)
        if (part is ReplyLayout) return part.items.firstNotNullOfOrNull(::match)
        return when {
            part is ReplyForm && reply.kind == ReplyKind.Form -> VisualInteraction.Answered(part)
            part is ReplyPart.Confirm && (reply.kind == ReplyKind.Confirm || reply.kind == ReplyKind.Cancel) ->
                VisualInteraction.Answered(part, confirmed = reply.kind == ReplyKind.Confirm)
            part is ReplyPart.Options && part.answer == null && reply.kind == ReplyKind.Choice -> {
                val value = "、" + reply.value.orEmpty() + "、"
                val picked = part.choices.indices.filter { value.contains("、" + part.choices[it].label + "、") }
                val typed = reply.typed?.takeIf { part.freeText != null }
                if (picked.isEmpty() && typed == null) null
                else VisualInteraction.Answered(part, (if (part.multi) picked else picked.take(1)).toSet(), typed)
            }
            else -> null
        }
    }
    return match(card.body) ?: VisualInteraction.Expired
}
