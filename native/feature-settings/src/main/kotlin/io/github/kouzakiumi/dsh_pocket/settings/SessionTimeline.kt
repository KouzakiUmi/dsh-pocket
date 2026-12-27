package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTimelineProjection
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

/** The shared control baseline owns the live view. Seed a cold session once when even the
 * follow snapshot has no Timeline key. A live clear supersedes an older seed, including one
 * that is still in flight. A replaced socket always has a different SessionActions identity. */
@Composable
fun rememberTimelineProgress(frame: NativeChatFrame): NativeChatProgress {
    val actions = frame.actions
    val progress = frame.progress
    if (actions == null || frame.phase != NativeChatFrame.Phase.READY || actions.sessionId != frame.session) {
        return progress.copy(timeline = null)
    }
    return key(actions) {
        val control by actions.timeline.collectAsState()
        val cut = control
        var seed by remember(cut) { mutableStateOf<NativeTimelineProjection?>(null) }
        LaunchedEffect(actions, cut) {
            if (cut?.needsSeed == true || (cut == null && progress.timeline == null)) {
                try {
                    val block = actions.directory.projections(actions.sessionId) ?: return@LaunchedEffect
                    if (actions.timeline.value === cut) {
                        seed = NativeTimelineProjection(block.asOfSeq, block.values["timeline"] as? JsonObject)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // The plugin is optional. No second connection, retry loop or activation.
                }
            }
        }
        val effective = when {
            cut?.needsSeed == true && seed == null -> null
            else -> newestTimeline(cut?.takeUnless { it.needsSeed } ?: seed, progress.timeline)
        }
        remember(progress, effective) { progress.copy(timeline = effective) }
    }
}

@Composable
fun TimelinePill(s: L10n, progress: NativeChatProgress, stacked: Boolean) {
    val projection = progress.timeline ?: return
    val view = remember(projection) { projection.value?.let(::SessionTimeline) } ?: return
    val tree = view.shown ?: return
    val measure = tree.measures[null]
    val title = tree.working.firstOrNull()?.title ?: tree.title
    val percent = timelinePercent(measure?.progress ?: 0.0).toString() + "%"
    val label = s.chatTimelineSemantics(title, percent)
    val muted = DshThemeTokens.colors.textTertiary
    val haptic = LocalHapticFeedback.current
    var open by remember(tree.id) { mutableStateOf(false) }
    val action = if (stacked) Modifier else Modifier.testTag("timeline-pill")
        .clickable(role = Role.Button) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            open = true
        }.clearAndSetSemantics { contentDescription = label }
    Row(action.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            TimelineMeter(measure, Modifier.size(16.dp), ring = true, check = true)
        }
        Spacer(Modifier.width(12.dp))
        Text(s.chatTimeline, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Crossfade(title, Modifier.weight(1f), label = "task") {
            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(percent, Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.bodySmall,
            color = if (measure?.status == "done") DshThemeTokens.colors.success else muted)
        Canvas(Modifier.size(20.dp)) {
            for (x in 5..15 step 5) drawCircle(muted, 1.4.dp.toPx(), Offset(x.dp.toPx(), center.y))
        }
    }
    if (open) TimelineSheet(s, view, tree) { open = false }
}

@Composable
internal fun TimelineMeter(
    measure: TimelineMeasure?, modifier: Modifier, ring: Boolean = false, check: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val finished = measure?.status == "done"
    val palette = listOf(if (finished) DshThemeTokens.colors.success else colors.primary,
        colors.primary.copy(alpha = 0.42f), colors.onSurface.copy(alpha = 0.1f), DshThemeTokens.colors.warning)
    Canvas(modifier) {
        if (check && finished) {
            drawLine(palette[0], Offset(1.dp.toPx(), center.y), Offset(6.dp.toPx(), 13.dp.toPx()), 2.dp.toPx())
            drawLine(palette[0], Offset(6.dp.toPx(), 13.dp.toPx()), Offset(15.dp.toPx(), 3.dp.toPx()), 2.dp.toPx())
            return@Canvas
        }
        val stroke = if (check) 2.4.dp.toPx() else 5.dp.toPx()
        val origin = Offset(stroke / 2, stroke / 2)
        val bounds = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f))
        var start = 0f
        val parts = measure?.parts ?: doubleArrayOf(0.0, 0.0, 1.0, 0.0)
        for (i in parts.indices) {
            val part = parts[i].toFloat()
            if (part <= 0f) continue
            if (ring) drawArc(palette[i], -90f + start * 360, part * 360, false, origin, bounds, style = Stroke(stroke))
            else drawRect(palette[i], Offset(size.width * start, 0f), Size(size.width * part, size.height))
            start += part
        }
    }
}

internal sealed interface TimelinePage {
    data class Task(val tree: String, val task: String) : TimelinePage
    data class Report(val id: String) : TimelinePage
    data class Discussion(val id: String) : TimelinePage
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimelineSheet(s: L10n, view: SessionTimeline, tree: TimelineTree, close: () -> Unit) {
    val feedback = LocalDshFeedback.current
    val stack = remember { mutableStateListOf<TimelinePage>() }
    val page = stack.lastOrNull()
    val tasks = rememberLazyListState()
    val journal = rememberLazyListState()
    var history by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(TimelineFilter.All) }
    var folded by remember { mutableStateOf(tree.measures.filter { (id, m) ->
        id != null && id in tree.children && m.status == "done"
    }.keys.filterNotNull().toSet()) }
    var opened by remember { mutableStateOf(emptySet<String>()) }
    val notes = remember(view, tree.id) { view.notes.filter { it.tree == tree.id }.groupBy { it.task } }
    var overview by remember(tree.id) { mutableStateOf(emptySet<OverviewPart>()) }
    var scrolled by remember { mutableStateOf(false) }
    val navigate: (TimelinePage) -> Unit = { target ->
        feedback.emit(DshBeat.Tick)
        val index = stack.indexOf(target)
        if (index < 0) stack.add(target) else {
            while (stack.lastIndex > index) stack.removeAt(stack.lastIndex)
        }
    }
    fun back() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else close() }
    val all = view.chronicle.entries.getValue(TimelineFilter.All)
    val hasHistory = all.isNotEmpty() || view.error != null
    val leaves = tree.measures[null]?.leaves?.sum() ?: 0
    DshBottomSheet(onDismissRequest = close, modifier = Modifier.testTag("timeline-sheet")) {
        BackHandler(enabled = page != null) { back() }
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.86f)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter), verticalAlignment = Alignment.CenterVertically) {
                if (page != null) IconButton(onClick = ::back) { Icon(DshIcons.ArrowBack, s.commonBack) }
                Text(s.chatTimeline, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { Icon(DshIcons.Close, s.commonClose) }
            }
            TimelineActionOverlay(s, view)
            if (page != null) {
                key(page) { TimelineDetail(s, view, page, navigate) }
            } else {
                if (hasHistory) Row(Modifier.padding(horizontal = DshSheetGutter, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!history, { if (history) { feedback.emit(DshBeat.Tick); history = false } },
                        label = { Text(s.chatTimelineTasks + if (leaves > 0) " $leaves" else "") },
                        modifier = Modifier.testTag("timeline-tasks"))
                    FilterChip(history, { if (!history) { feedback.emit(DshBeat.Tick); history = true } },
                        label = { Text(s.chatTimelineChronicle + if (all.isNotEmpty()) " ${all.size}" else "") },
                        modifier = Modifier.testTag("timeline-chronicle"))
                }
                if (history && hasHistory) {
                    TimelineJournal(s, view, journal, filter, {
                        if (filter != it) {
                            feedback.emit(DshBeat.Tick)
                            filter = it
                        }
                    }, navigate)
                } else {
                    val rows = remember(tree, folded) { tree.visible(folded) }
                    LaunchedEffect(tree) {
                        if (!scrolled) {
                            scrolled = true
                            val index = rows.indexOfFirst { it.task.id == tree.working.firstOrNull()?.id }
                            if (index >= 0) {
                                val visible = tasks.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                                if (visible < index + 1) tasks.scrollToItem((index - 1).coerceAtLeast(0))
                            }
                        }
                    }
                    LazyColumn(Modifier.fillMaxWidth().testTag("timeline-tree"), state = tasks,
                        contentPadding = PaddingValues(horizontal = DshSheetGutter, vertical = 6.dp)) {
                        item {
                            TimelineOverview(s, view, tree, notes[null].orEmpty(), overview, { part ->
                                feedback.emit(DshBeat.Tick)
                                overview = if (part in overview) overview - part else overview + part
                            }, navigate)
                        }
                        items(rows, key = { it.task.id }) { row ->
                            val id = row.task.id
                            val group = id in tree.children
                            TimelineTaskRow(s, tree, row, tree.measures[id], group, notes[id].orEmpty(),
                                expanded = if (group) id !in folded else id in opened,
                                toggle = {
                                    feedback.emit(DshBeat.Tick)
                                    if (group) folded = if (id in folded) folded - id else folded + id
                                    else opened = if (id in opened) opened - id else opened + id
                                }, detail = { navigate(TimelinePage.Task(tree.id, id)) })
                        }
                    }
                }
            }
        }
    }
}

private enum class OverviewPart { Description, Facts, Notes }

private fun timelineUnits(value: Double) =
    if (value % 1.0 == 0.0) value.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", value)

@Composable
private fun TimelineOverview(
    s: L10n, view: SessionTimeline, tree: TimelineTree, notes: List<TimelineNote>,
    open: Set<OverviewPart>, toggle: (OverviewPart) -> Unit,
    navigate: (TimelinePage) -> Unit,
) {
    val measure = tree.measures[null]
    val pct = timelinePercent(measure?.progress ?: 0.0)
    val muted = DshThemeTokens.colors.textTertiary
    val facts = OverviewPart.Facts in open
    val blocked = remember(tree) { tree.tasks.filter { it.status == "blocked" } }
    val asks = remember(view) { view.reports.maxByOrNull { it.end }?.userActions.orEmpty() }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(22.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerLow).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                TimelineMeter(measure, Modifier.fillMaxSize(), ring = true)
                Text("$pct%", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tree.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    TimelinePlanButton(s, tree)
                }
                if (tree.description.isNotBlank()) Text(tree.description, Modifier.fillMaxWidth()
                    .testTag("timeline-description").clickable { toggle(OverviewPart.Description) }.padding(top = 3.dp),
                    maxLines = if (OverviewPart.Description in open) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = muted)
                val updated = if (tree.updatedAt > 0) " · " +
                    s.chatTimelineUpdated(lastSeen(s, tree.updatedAt, System.currentTimeMillis())) else ""
                Text(s.chatTimelineTaskCount(measure?.leaves?.sum()?.toLong() ?: 0L) + updated,
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = muted)
            }
        }
        val counts = timelineSegments.mapIndexedNotNull { i, status ->
            val count = measure?.leaves?.get(i) ?: 0
            if (count > 0) s.timelineStatus(status) + " " + count else null
        }
        if (counts.isNotEmpty()) Text(counts.joinToString(" · "), Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall)
        if (tree.working.isNotEmpty() || blocked.isNotEmpty() || asks.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().testTag("timeline-facts").clickable { toggle(OverviewPart.Facts) },
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    for (rows in listOf(tree.working, blocked)) {
                        for (task in if (facts) rows else rows.take(1)) {
                            val blockedTask = task.status == "blocked"
                            val title = if (blockedTask) s.chatTimelineBlocked else s.chatTimelineNow
                            val units = when {
                                blockedTask && task.note.isNotBlank() -> " · " + task.note
                                !blockedTask && task.total > 1 -> "  " + timelineUnits(task.done) + "/" + timelineUnits(task.total)
                                else -> ""
                            }
                            val extra = if (!facts && rows.size > 1) "  +" + (rows.size - 1) else ""
                            val link = if (facts) Modifier.testTag("timeline-fact-" + task.id)
                                .clickable { navigate(TimelinePage.Task(tree.id, task.id)) } else Modifier
                            Text(title + " · " + task.title + units + extra, Modifier.fillMaxWidth().then(link).padding(vertical = 5.dp),
                                maxLines = if (facts) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    for (line in if (facts) asks else asks.take(1)) {
                        val extra = if (!facts && asks.size > 1) "  +" + (asks.size - 1) else ""
                        Text(s.chatTimelineAsk + " · " + line + extra, style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (facts) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                            color = DshThemeTokens.colors.warning)
                    }
                }
                Icon(DshIcons.ChevronRight, null, Modifier.padding(horizontal = 6.dp).size(16.dp)
                    .rotate(if (facts) -90f else 90f), tint = muted)
            }
        }
        val allNotes = OverviewPart.Notes in open
        for (note in if (allNotes) notes else notes.takeLast(2)) {
            TimelineNoteCard(s, note) { navigate(TimelinePage.Discussion(note.id)) }
        }
        if (notes.size > 2) TextButton({ toggle(OverviewPart.Notes) }, Modifier.testTag("timeline-toggle-notes")) {
            Text(if (allNotes) s.chatTimelineShowLess else s.chatTimelineAllNotes(notes.size.toLong()))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimelineTaskRow(
    s: L10n, tree: TimelineTree, row: TimelineRow, measure: TimelineMeasure?, group: Boolean,
    notes: List<TimelineNote>, expanded: Boolean,
    toggle: () -> Unit, detail: () -> Unit,
) {
    val task = row.task
    val status = measure?.status ?: task.status
    val color = when (status) {
        "done" -> DshThemeTokens.colors.success
        "blocked" -> DshThemeTokens.colors.warning
        "active" -> MaterialTheme.colorScheme.primary
        else -> DshThemeTokens.colors.textTertiary
    }
    Column(Modifier.fillMaxWidth().padding(start = (row.depth.coerceAtMost(6) * 13).dp)
        .testTag("timeline-task-" + task.id).combinedClickable(onClick = toggle, onLongClick = detail)
        .padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (row.depth > 0) Text("└ ", color = DshThemeTokens.colors.textTertiary)
            Text(if (group) if (expanded) "⌄ " else "› " else "● ", color = color)
            Text(task.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = if (group || status == "active") FontWeight.SemiBold else null)
            task.priority?.let { Text(it, Modifier.padding(horizontal = 5.dp), style = MaterialTheme.typography.labelSmall) }
            Text(timelinePercent(measure?.progress ?: task.progress).toString() + "%", color = color,
                style = MaterialTheme.typography.labelMedium)
        }
        TimelineMeter(measure, Modifier.fillMaxWidth().padding(top = 5.dp).height(4.dp).clip(RoundedCornerShape(4.dp)))
        if (group && task.description.isNotBlank()) Text(task.description, maxLines = if (expanded) 4 else 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        if (status == "blocked" && task.note.isNotBlank()) Text(s.chatTimelineBlockedBy(task.note),
            style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.warning)
        if (expanded && group && notes.isNotEmpty()) TextButton(onClick = detail) {
            Text(s.chatTimelineAllNotes(notes.size.toLong()))
        }
        if (expanded && !group) {
            val share = measure?.share ?: 1.0
            val label = if (share > 0 && share < 1) " · " + s.chatTimelineShare((share * 100).roundToInt().toString() + "%") else ""
            val updated = if (task.updatedAt > 0) " · " +
                s.chatTimelineUpdated(lastSeen(s, task.updatedAt, System.currentTimeMillis())) else ""
            SelectionContainer {
                Column {
                    if (task.description.isNotBlank()) Text(task.description)
                    if (task.note.isNotBlank() && status != "blocked") Text(task.note)
                    if (task.details.isNotBlank()) Text(task.details)
                }
            }
            Text(s.timelineStatus(status) + label + updated, Modifier.padding(top = 5.dp),
                style = MaterialTheme.typography.bodySmall)
            for (note in notes) TimelineNoteCard(s, note)
            TextButton(onClick = detail) { Text(s.chatTimelineOpenDetails) }
            if (status != "done") TimelineTaskButtons(s, TimelineTarget(tree, task))
        }
    }
}

internal fun L10n.timelineStatus(status: String): String = when (status) {
    "done" -> chatTimelineDone
    "active" -> chatTimelineActive
    "blocked" -> chatTimelineBlocked
    "paused" -> chatTimelinePaused
    else -> chatTimelinePending
}
