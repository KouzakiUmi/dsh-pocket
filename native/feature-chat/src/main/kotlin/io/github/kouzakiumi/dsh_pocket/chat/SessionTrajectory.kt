package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun TrajectoryTab(
    frame: NativeChatFrame, strings: L10n, loadingOlder: Boolean, onLoadOlder: () -> Unit,
    onOpen: (Int) -> Unit, modifier: Modifier = Modifier, initialTurn: Int? = null,
) {
    key(frame.session) {
        val turns = remember(frame.artifactLog) { sessionTurns(frame.artifactLog) }
        // Live text chunks leave the durable marker unchanged. Never rebuild the index for a token.
        val durable = remember(frame.artifactLog) { frame.items }
        SessionTrajectory(turns, durable, strings, frame.hasMore, loadingOlder, onLoadOlder, onOpen, modifier, initialTurn)
    }
}

@Composable
internal fun SessionTrajectory(
    turns: List<SessionTurn>, items: List<ChatItem>, s: L10n, hasMore: Boolean, loadingOlder: Boolean,
    onLoadOlder: () -> Unit, onOpen: (Int) -> Unit, modifier: Modifier = Modifier, initialTurn: Int? = null,
) {
    val rows = remember(items) { SessionRows(items) }
    val list = rememberLazyListState()
    val target = remember(initialTurn, turns) {
        initialTurn?.let { id -> turns.indexOfLast { it.turn == id }.takeIf { it >= 0 } }
    }
    // Jump once, including a late initial snapshot. Newer turns must not drag a reader back.
    LaunchedEffect(initialTurn, target != null) {
        if (target != null) list.scrollToItem(turns.lastIndex - target)
    }
    LazyColumn(modifier.fillMaxSize().testTag("session-trajectory"), state = list,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (turns.isEmpty() && !hasMore) item { SessionEmpty(0xe0b0, s.hubSessionNoTurns, s.hubSessionTrajectoryHint) }
        items(turns.size, key = { turns[turns.lastIndex - it].startSeq }) { index ->
            val i = turns.lastIndex - index
            val turn = turns[i]
            SessionTurnCard(turn, rows, rows.prompt(turn, turns.getOrNull(i + 1)?.startSeq), s, onOpen, target == i)
        }
        if (hasMore) item {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (loadingOlder) CircularProgressIndicator(Modifier.padding(12.dp).size(18.dp), strokeWidth = 2.dp)
                else TextButton(onClick = onLoadOlder) { Text(s.hubSessionLoadEarlier) }
            }
        }
    }
}

private fun SessionTurn.facts(s: L10n) = listOfNotNull(
    if (steps > 0) s.hubSessionStepCount(steps.toLong()) else null,
    if (!usage.isEmpty) sessionTokenLabel(usage.total) + " tokens" else null,
    sessionSpeedLabel(speed)?.let { s.activityStepTokenSpeed(it) },
    if (waitMs > 0) s.hubSessionWaitTime(sessionSpanLabel(waitMs, s)) else null,
).joinToString(" · ")

internal fun sessionWhen(ms: Long, s: L10n): String {
    val zone = ZoneId.systemDefault()
    val local = Instant.ofEpochMilli(ms).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val time = local.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
    return when (local.toLocalDate()) {
        today -> s.featuresTodayTime(time)
        today.minusDays(1) -> s.featuresYesterdayTime(time)
        today.plusDays(1) -> s.featuresTomorrowTime(time)
        else -> local.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(Locale.forLanguageTag(s.locale.tag))) + " " + time
    }
}

@Composable
private fun SessionTurnCard(
    turn: SessionTurn, rows: SessionRows, prompt: UserChatItem?, s: L10n, onOpen: (Int) -> Unit,
    selectedTurn: Boolean,
) {
    var expanded by rememberSaveable(turn.startSeq, selectedTurn) { mutableStateOf(selectedTurn || turn.end == null) }
    var selected by remember { mutableStateOf<SessionSpan?>(null) }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "turn")
    val elapsed = sessionElapsed(turn.start, turn.end)
    val colors = DshThemeTokens.colors
    val state = when {
        turn.end == null -> s.commonInProgress to MaterialTheme.colorScheme.primary
        turn.reason == "aborted" -> s.commonStopped to colors.textTertiary
        turn.reason == "error" -> s.hubSessionError to colors.danger
        turn.reason == "interrupted" -> s.hubSessionInterrupted to colors.warning
        turn.reason == "max-tokens" -> s.hubSessionOutputLimit to colors.warning
        else -> null
    }
    val question = remember(prompt) { prompt?.let { sessionPrompt(it.text) } }
    val facts = remember(s, turn) { turn.facts(s) }
    val date = remember(turn.start, s) { sessionWhen(turn.start, s) }
    val toggle = if (expanded) s.commonCollapse else s.hubSessionShowSteps
    Surface(Modifier.fillMaxWidth(), shape = DshThemeTokens.style.cardShape(),
        color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled)) {
        Column {
            Box {
                Column(Modifier.fillMaxWidth().testTag("session-turn-" + turn.startSeq)
                    .clickable(role = Role.Button, onClickLabel = if (prompt != null) s.hubSessionShowInChat else toggle) {
                        if (prompt == null) expanded = !expanded else onOpen(prompt.seq)
                    }.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(s.hubSessionTurn(turn.turn.toLong()), color = colors.textTertiary,
                                style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            Text(" · $date", Modifier.weight(1f, fill = false), color = colors.textTertiary,
                                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (state != null) Text(state.first, Modifier.padding(horizontal = 8.dp), color = state.second,
                                style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                        Text(if (turn.end == null) sessionClock(elapsed) else sessionSpanLabel(elapsed, s),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.padding(start = 2.dp).rotate(rotation)) { ChatGlyph(0xe007, size = 18) }
                    }
                    if (!question.isNullOrBlank()) Text(question, Modifier.padding(top = 8.dp), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, fontSize = 15.sp, lineHeight = 22.5.sp)
                    if (facts.isNotEmpty()) Text(facts, Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
                }
                if (prompt != null) Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.End) {
                    Box(Modifier.width(48.dp).fillMaxHeight().testTag("session-steps-" + turn.startSeq)
                        .semantics { contentDescription = toggle }.clickable(role = Role.Button) { expanded = !expanded })
                }
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    if (turn.spans.isEmpty()) Text(s.activityTraceNoSteps, Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
                    val groups = remember(turn) { sessionSpanGroups(turn.spans) }
                    for (group in groups) key(group.first().seq, group.first().step) {
                        SessionSpanRow(group, turn, elapsed, s, rows) { selected = it }
                    }
                }
            }
        }
    }
    selected?.let { chosen ->
        val live = turn.spans.firstOrNull { it.seq == chosen.seq && it.kind == chosen.kind && it.step == chosen.step }
            ?: turn.spans.firstOrNull { chosen.seq < 0 && it.kind == SpanKind.Model && it.step == chosen.step }
        SessionStepDetail(turn, live ?: chosen, rows, s) { selected = null }
    }
}

internal fun SessionSpan.label(s: L10n): String = when (kind) {
    SpanKind.Model -> when {
        end == null || !hasText || toolCalls > 0 -> s.activityThinking
        failed -> s.activityReplyInterrupted
        else -> s.commonReply
    }
    SpanKind.Approval -> if (end == null) s.commonWaitingApproval else s.activityWaitingApproval
    SpanKind.Question -> if (end == null) s.commonWaitingAnswer else s.activityWaitingAnswer
    SpanKind.Tool -> when (name?.let(::chatToolName)) {
        "bash", "pwsh", "shell", "exec_command" -> s.activityVerbRun
        "write" -> s.activityVerbWrite
        "read" -> s.activityVerbRead
        "read_image" -> s.activityVerbImage
        "edit", "apply_patch", "str_replace_editor" -> s.activityVerbEdit
        "grep" -> s.activityVerbSearch
        "glob" -> s.activityVerbFind
        "web_fetch" -> s.activityVerbWebView
        "web_search" -> s.activityVerbWebSearch
        "todo_write" -> s.activityVerbTodo
        "subagent", "subagent_fork" -> s.activityVerbSubagent
        else -> name?.let { toolHeading(it, s, "").label } ?: s.activityTools
    }
}

@Composable
private fun SessionSpanRow(
    group: List<SessionSpan>, turn: SessionTurn, elapsed: Long, s: L10n, rows: SessionRows, open: (SessionSpan) -> Unit,
) {
    val span = group.first()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val grouped = group.size > 1
    val end = if (grouped) group.maxOf { it.end!! } else span.end ?: (turn.start + elapsed)
    val title = if (grouped) s.activitySummaryTotal(group.size.toLong()) else span.label(s)
    val detail = remember(group, rows, s) {
        when {
            grouped -> null
            span.kind == SpanKind.Model -> listOfNotNull(
                if (span.retries > 0) s.activitySpanRetries(span.retries.toLong()) else null,
                if (span.toolCalls > 0) s.activitySpanToolCalls(span.toolCalls.toLong()) else null,
            ).joinToString(" · ")
            else -> rows.tool(span)?.let { chatToolSummary(it).detail?.let(::chatMaskedText) }
        }
    }
    val color = when {
        group.any { it.failed } -> DshThemeTokens.colors.danger
        span.waiting || span.cutShort -> DshThemeTokens.colors.warning
        span.kind == SpanKind.Model -> MaterialTheme.colorScheme.primary
        else -> DshThemeTokens.colors.success
    }
    val ms = (end - span.start).coerceAtLeast(0)
    Column(Modifier.fillMaxWidth().testTag((if (grouped) "session-group-" else "session-span-") + span.seq)
        .clickable(role = Role.Button) { if (grouped) expanded = !expanded else open(span) }
        .padding(horizontal = 16.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatGlyph(when (span.kind) {
                SpanKind.Model -> 0xe0c4
                SpanKind.Tool -> span.name?.let { toolHeading(it, s, "").icon } ?: 0xe04d
                SpanKind.Question -> 0xe063
                SpanKind.Approval -> 0xe085
            }, size = 16, color = color)
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail.orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
            Text(if (span.end == null) sessionClock(ms) else sessionSpanLabel(ms, s),
                style = MaterialTheme.typography.labelMedium)
            ChatGlyph(if (grouped && expanded) 0xe007 else 0xe006, size = 14)
        }
        Canvas(Modifier.padding(top = 6.dp).height(4.dp).fillMaxWidth()) {
            val scale = size.width / elapsed.coerceAtLeast(1).toFloat()
            val x = ((span.start - turn.start) * scale).coerceIn(0f, (size.width - 2f).coerceAtLeast(0f))
            drawRoundRect(color.copy(alpha = 0.08f), cornerRadius = CornerRadius(size.height))
            drawRoundRect(color, Offset(x, 0f), Size((ms * scale).coerceAtLeast(2f).coerceAtMost(size.width - x), size.height),
                cornerRadius = CornerRadius(size.height))
        }
    }
    if (grouped && expanded) Column(Modifier.padding(start = 16.dp)) {
        for (member in group) SessionSpanRow(listOf(member), turn, elapsed, s, rows, open)
    }
}
