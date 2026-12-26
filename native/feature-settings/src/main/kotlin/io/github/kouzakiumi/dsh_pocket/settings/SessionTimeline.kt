package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    var showOverview by remember { mutableStateOf(false) }
    var scrolled by remember { mutableStateOf(false) }
    val navigate: (TimelinePage) -> Unit = { target ->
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
                    FilterChip(!history, { history = false },
                        label = { Text(s.chatTimelineTasks + if (leaves > 0) " $leaves" else "") },
                        modifier = Modifier.testTag("timeline-tasks"))
                    FilterChip(history, { history = true },
                        label = { Text(s.chatTimelineChronicle + if (all.isNotEmpty()) " ${all.size}" else "") },
                        modifier = Modifier.testTag("timeline-chronicle"))
                }
                if (history && hasHistory) {
                    TimelineJournal(s, view, journal, filter, { filter = it }, navigate)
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
                        item { TimelineOverview(s, view, tree, showOverview, { showOverview = !showOverview }, navigate) }
                        items(rows, key = { it.task.id }) { row ->
                            val id = row.task.id
                            val group = id in tree.children
                            TimelineTaskRow(s, tree, row, tree.measures[id], group,
                                expanded = if (group) id !in folded else id in opened,
                                toggle = {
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

@Composable
private fun TimelineOverview(
    s: L10n, view: SessionTimeline, tree: TimelineTree, open: Boolean, toggle: () -> Unit,
    navigate: (TimelinePage) -> Unit,
) {
    val measure = tree.measures[null]
    val pct = timelinePercent(measure?.progress ?: 0.0)
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(18.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerLow).clickable(onClick = toggle).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                TimelineMeter(measure, Modifier.fillMaxSize(), ring = true)
                Text("$pct%", style = MaterialTheme.typography.labelLarge)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(tree.title, fontWeight = FontWeight.SemiBold)
                Text(s.chatTimelineTaskCount(measure?.leaves?.sum()?.toLong() ?: 0L),
                    style = MaterialTheme.typography.bodySmall)
            }
            TimelinePlanButton(s, tree)
        }
        if (tree.description.isNotBlank()) Text(tree.description, Modifier.padding(top = 6.dp), maxLines = if (open) 100 else 2,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        val counts = timelineSegments.mapIndexedNotNull { i, status ->
            val count = measure?.leaves?.get(i) ?: 0
            if (count > 0) s.timelineStatus(status) + " " + count else null
        }
        if (counts.isNotEmpty()) Text(counts.joinToString(" · "), Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall)
        fun tasks(rows: List<TimelineTask>) = if (open) rows else rows.take(1)
        for (task in tasks(tree.working) + tasks(tree.tasks.filter { it.status == "blocked" })) {
            val title = if (task.status == "blocked") s.chatTimelineBlocked else s.chatTimelineNow
            Text(title + " · " + task.title, Modifier.fillMaxWidth().clickable { navigate(TimelinePage.Task(tree.id, task.id)) }
                .padding(vertical = 5.dp), style = MaterialTheme.typography.bodyMedium)
        }
        val asks = view.reports.maxByOrNull { it.end }?.userActions.orEmpty()
        for (line in if (open) asks else asks.take(1)) Text(s.chatTimelineAsk + " · " + line,
            style = MaterialTheme.typography.bodyMedium, color = DshThemeTokens.colors.warning)
        for (note in view.notes.filter { it.tree == tree.id && it.task == null }.take(if (open) Int.MAX_VALUE else 1)) {
            TimelineNoteCard(s, note) { navigate(TimelinePage.Discussion(note.id)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimelineTaskRow(
    s: L10n, tree: TimelineTree, row: TimelineRow, measure: TimelineMeasure?, group: Boolean, expanded: Boolean,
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
        if (expanded && !group) {
            val share = measure?.share ?: 1.0
            val label = if (share > 0 && share < 1) " · " + s.chatTimelineShare((share * 100).roundToInt().toString() + "%") else ""
            Text(s.timelineStatus(status) + label, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodySmall)
            if (task.description.isNotBlank()) Text(task.description)
            if (task.note.isNotBlank()) Text(if (status == "blocked") s.chatTimelineBlockedBy(task.note) else task.note,
                color = color)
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
