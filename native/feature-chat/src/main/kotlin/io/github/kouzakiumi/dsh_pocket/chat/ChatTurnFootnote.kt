package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

internal val ChatItem.turnPoint: Int? get() = when (this) {
    is UserChatItem -> seq
    is AssistantChatItem -> seq?.takeUnless { streaming || screenLine }
    is ToolChatItem -> callSeq ?: seq
    is NoticeChatItem -> seq
}

/** Only a real turn/end settles a footer. An interjection ends a reply, not the enclosing turn. */
internal fun completedTurnRows(items: List<ChatItem>, turns: List<SessionTurn>): Map<Int, SessionTurn> {
    if (turns.isEmpty()) return emptyMap()
    val last = arrayOfNulls<Int>(turns.size)
    val answer = arrayOfNulls<Int>(turns.size)
    for (item in items) {
        val seq = item.turnPoint ?: continue
        val hit = turns.binarySearchBy(seq) { it.startSeq }
        val index = if (hit >= 0) hit else -hit - 2
        val trace = turns.getOrNull(index) ?: continue
        if (trace.end == null || trace.endSeq == null || seq > trace.endSeq) continue
        if (item is AssistantChatItem && item.turn != null && item.turn != trace.turn) continue
        last[index] = seq
        if (item is UserChatItem) answer[index] = null
        if (item is AssistantChatItem && item.text.isNotBlank()) answer[index] = seq
    }
    return buildMap {
        for (i in turns.indices) (answer[i] ?: last[i])?.let { put(it, turns[i]) }
    }
}

class ChatTurnFootnotes internal constructor(
    private val rows: Map<Int, SessionTurn>, private val showTokens: Boolean,
    private val notes: @Composable (Int) -> List<Pair<String, String?>>, private val onOpen: (Int) -> Unit,
) {
    internal fun forItem(item: ChatItem): ChatTurnFootnote? {
        val turn = rows[item.turnPoint ?: return null] ?: return null
        return ChatTurnFootnote(turn, showTokens, notes, onOpen)
    }
}

@Composable
fun rememberChatTurnFootnotes(
    frame: NativeChatFrame, notes: @Composable (Int) -> List<Pair<String, String?>> = { emptyList() },
    showTokens: Boolean = true, onOpen: (Int) -> Unit,
): ChatTurnFootnotes {
    // Streaming chunks change frame.items, but never the durable history marker.
    val rows = remember(frame.session, frame.artifactLog) {
        completedTurnRows(frame.items, sessionTurns(frame.artifactLog))
    }
    return remember(rows, showTokens, notes, onOpen) { ChatTurnFootnotes(rows, showTokens, notes, onOpen) }
}

internal class ChatTurnFootnote(
    val turn: SessionTurn, val showTokens: Boolean,
    val notes: @Composable (Int) -> List<Pair<String, String?>>, val onOpen: (Int) -> Unit,
)

internal fun SessionTurn.footnoteVariants(s: L10n, showTokens: Boolean, note: String?): List<String> {
    val duration = durationMs?.let { sessionSpanLabel(it, s) } ?: s.commonInProgress
    val count = if (steps > 0) s.chatTurnSteps(steps.toLong()) else null
    val tokens = if (showTokens && !usage.isEmpty) sessionTokenLabel(usage.total) + " tokens" else null
    val rate = if (showTokens) sessionSpeedLabel(speed)?.let { s.activityStepTokenSpeed(it) } else null
    fun label(vararg parts: String?) = (listOf(duration) + parts.filterNotNull()).joinToString(" · ")
    return listOfNotNull(
        if (note != null) label(count, tokens, rate, note) else null,
        label(count, tokens, rate),
        if (rate != null) label(count, rate) else null,
        label(count), duration,
    ).distinct()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TurnActionLine(footnote: ChatTurnFootnote?, strings: L10n?, buttons: @Composable () -> Unit) {
    Layout(content = {
        FlowRow { buttons() }
        if (strings != null && footnote != null) TurnLabel(footnote, strings, end = true)
    }, modifier = Modifier.fillMaxWidth()) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val actions = children.first().measure(loose)
        val remaining = constraints.maxWidth - actions.width
        val inline = remaining >= 88.dp.roundToPx()
        val footer = children.getOrNull(1)?.measure(if (inline) loose.copy(maxWidth = remaining) else loose)
        val below = footer != null && !inline
        val height = if (below) actions.height + checkNotNull(footer).height else maxOf(actions.height, footer?.height ?: 0)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else actions.width + (footer?.width ?: 0)
        layout(width, height) {
            actions.placeRelative(0, 0)
            footer?.placeRelative(width - footer.width, if (below) actions.height else 0)
        }
    }
}

@Composable
internal fun TurnLabel(footer: ChatTurnFootnote, strings: L10n, end: Boolean = false) {
    val turn = footer.turn
    val notes = footer.notes(turn.turn).take(2)
    val suffix = notes.takeIf { it.isNotEmpty() }?.joinToString(" · ") { it.first }
    val options = remember(turn, strings, footer.showTokens, suffix) {
        turn.footnoteVariants(strings, footer.showTokens, suffix)
    }
    val colors = DshThemeTokens.colors
    val style = MaterialTheme.typography.labelSmall.copy(
        color = colors.textTertiary, fontSize = 12.sp, lineHeight = 15.6.sp, fontFeatureSettings = "tnum",
    )
    val measure = rememberTextMeasurer()
    val spoken = strings.chatTurnFootnoteSemantics(options.first())
    BoxWithConstraints(Modifier.heightIn(min = 36.dp).testTag("chat-turn-footnote-" + turn.startSeq)
        .clickable(role = Role.Button) { footer.onOpen(turn.turn) }
        .clearAndSetSemantics { contentDescription = spoken }
        .padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart) {
        val room = Constraints(maxWidth = (constraints.maxWidth - with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.roundToPx() }).coerceAtLeast(0))
        val text = options.firstOrNull {
            !measure.measure(it, style = style, maxLines = 1, softWrap = false, constraints = room).hasVisualOverflow
        } ?: options.last()
        val line = buildAnnotatedString {
            if (suffix == null || text != options.first()) append(text) else {
                append(text.removeSuffix(suffix))
                for ((index, entry) in notes.withIndex()) {
                    if (index > 0) append(" · ")
                    val color = when (entry.second) {
                        "good" -> colors.success
                        "warn" -> colors.warning
                        "bad" -> colors.danger
                        "info" -> colors.info
                        else -> colors.textTertiary
                    }
                    withStyle(SpanStyle(color = color)) { append(entry.first) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(line, Modifier.weight(1f, fill = false), maxLines = 1, softWrap = false,
                overflow = TextOverflow.Clip, style = style)
            ChatGlyph(0xe006, size = 16, color = colors.textTertiary)
        }
    }
}
