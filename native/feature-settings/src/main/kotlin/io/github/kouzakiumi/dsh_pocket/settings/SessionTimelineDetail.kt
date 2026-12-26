package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private fun stamp(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
private fun range(window: LongRange) = stamp(window.first) + " – " + stamp(window.last)
private fun number(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

private fun L10n.span(ms: Long): String {
    val minutes = ms.coerceAtLeast(0L) / 60_000L
    val hours = minutes / 60L
    return when {
        hours >= 24 && hours % 24 == 0L -> chatTimelineSpanDaysOnly(hours / 24)
        hours >= 24 -> chatTimelineSpanDays(hours / 24, hours % 24)
        minutes < 1 -> progressClock(ms)
        hours == 0L -> chatTimelineReportMinutes(minutes)
        minutes % 60 == 0L -> chatTimelineReportHours(hours)
        else -> chatTimelineReportHours(hours) + " " + chatTimelineReportMinutes(minutes % 60)
    }
}

private fun L10n.filterName(filter: TimelineFilter) = when (filter) {
    TimelineFilter.All -> chatTimelineChronicleAll
    TimelineFilter.Reports -> chatTimelineChronicleReports
    TimelineFilter.Updates -> chatTimelineChronicleMilestones
    TimelineFilter.Discussions -> chatTimelineChronicleDiscussions
}

@Composable
internal fun TimelineJournal(
    s: L10n, view: SessionTimeline, state: LazyListState, selected: TimelineFilter,
    select: (TimelineFilter) -> Unit, navigate: (TimelinePage) -> Unit,
) {
    val chronicle = view.chronicle
    val filter = selected.takeIf { chronicle.entries.getValue(it).isNotEmpty() } ?: TimelineFilter.All
    val rows = chronicle.entries.getValue(filter)
    val gaps = remember(rows) { chronicle.gaps(rows) }
    val filters = TimelineFilter.entries.filter { chronicle.entries.getValue(it).isNotEmpty() }
    view.error?.let {
        Text(s.chatTimelineReportError(it), Modifier.padding(horizontal = DshSheetGutter),
            color = DshThemeTokens.colors.warning)
    }
    if (filters.size > 2) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = DshSheetGutter),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in filters) {
            FilterChip(filter == option, { select(option) }, label = { Text(s.filterName(option)) })
        }
    }
    LazyColumn(Modifier.fillMaxWidth().testTag("timeline-journal"), state = state,
        contentPadding = PaddingValues(horizontal = DshSheetGutter, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rows.isEmpty()) item { Text(s.chatTimelineChronicleEmpty) }
        itemsIndexed(rows) { index, entry ->
            val report = entry.report
            val note = entry.note
            Text(stamp(entry.at), style = MaterialTheme.typography.labelSmall)
            when {
                note != null -> TimelineNoteCard(s, note) { navigate(TimelinePage.Discussion(note.id)) }
                report != null -> Column(Modifier.timelineCard().testTag("timeline-report-" + report.id)
                    .clickable { navigate(TimelinePage.Report(report.id)) }.padding(14.dp)) {
                    Text(s.chatTimelineChronicleReports + " · " + s.chatTimelineCalls(report.calls), fontWeight = FontWeight.SemiBold)
                    Text(s.chatTimelineWorkedFor(s.span(report.workedMs)), style = MaterialTheme.typography.labelSmall)
                    for (line in report.progress.take(3)) Text(line, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    report.userActions.firstOrNull()?.let { Text(s.chatTimelineAsk + " · " + it, color = DshThemeTokens.colors.warning) }
                    report.uncertainties.firstOrNull()?.let { Text(s.chatTimelineUncertain + " · " + it) }
                    if (entry.edits.isNotEmpty()) ChangeSummary(s, entry.edits, navigate)
                    if (view.chronicle.children(report).isNotEmpty()) Text(s.chatTimelineChildReports,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                else -> Column(Modifier.timelineCard().padding(14.dp)) {
                    Text(s.chatTimelineChronicleMilestones, fontWeight = FontWeight.SemiBold)
                    ChangeSummary(s, entry.edits, navigate)
                }
            }
            if (gaps[index] > 0L) Text(s.chatTimelineHiatus(s.span(gaps[index])),
                Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Modifier.timelineCard() = fillMaxWidth().clip(RoundedCornerShape(16.dp))
    .background(MaterialTheme.colorScheme.surfaceContainerLow)

@Composable
private fun ChangeSummary(s: L10n, changes: List<TimelineEdit>, navigate: (TimelinePage) -> Unit) {
    var expanded by remember(changes) { mutableStateOf(false) }
    Text(s.chatTimelineMoved(changes.size.toLong()), style = MaterialTheme.typography.labelMedium)
    for (edit in if (expanded) changes else changes.take(3)) ChangeRow(s, edit, navigate)
    if (changes.size > 3) TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) s.chatTimelineShowLess else s.chatTimelineShowMore(changes.size.toLong() - 3))
    }
}

@Composable
private fun ChangeRow(s: L10n, edit: TimelineEdit, navigate: (TimelinePage) -> Unit) {
    val movement = edit.before?.takeIf { (it * 100).roundToInt() != (edit.after * 100).roundToInt() }
        ?.let { timelinePercent(it).toString() + "% → " }.orEmpty()
    Link(edit.title, s.timelineStatus(edit.status) + " · " + movement + timelinePercent(edit.after) + "%") {
        navigate(TimelinePage.Task(edit.tree.id, edit.task.id))
    }
}

@Composable
internal fun TimelineNoteCard(s: L10n, note: TimelineNote, click: (() -> Unit)? = null) {
    Column(Modifier.timelineCard().then(if (click == null) Modifier else Modifier.clickable(onClick = click))
        .padding(12.dp)) {
        Text(s.chatTimelineYou + " · " + stamp(note.at), style = MaterialTheme.typography.labelMedium)
        Text(note.text, maxLines = if (click == null) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
        if (note.action != null) {
            val action = if (note.action == "resume") s.chatTimelineResume else s.chatTimelinePause
            val status = when (note.outcome) {
                "applied" -> s.chatTimelineOutcomeApplied
                "completed" -> s.chatTimelineOutcomeCompleted
                "answered" -> s.chatTimelineOutcomeAnswered
                "unavailable" -> s.chatTimelineOutcomeUnavailable
                "superseded" -> s.chatTimelineOutcomeSuperseded
                else -> when (note.delivery) {
                    "unknown" -> s.chatTimelineReceiptUnknown
                    "sending" -> s.chatTimelineReceiptSending
                    else -> s.chatTimelineReceiptWaiting
                }
            }
            Text("$action · $status", style = MaterialTheme.typography.labelMedium)
        }
        if (note.reply != null) {
            Text(note.reply, Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.primary,
                maxLines = if (click == null) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
        } else if (note.action == null) Text(s.chatTimelineAwaitingReply, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Heading(label: String) {
    Text(label, Modifier.padding(top = 10.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Link(title: String, detail: String = "", open: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 8.dp)) {
        Text(title, color = MaterialTheme.colorScheme.primary)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun TimelineDetail(s: L10n, view: SessionTimeline, page: TimelinePage, navigate: (TimelinePage) -> Unit) {
    LazyColumn(Modifier.fillMaxWidth().testTag("timeline-detail"),
        contentPadding = PaddingValues(horizontal = DshSheetGutter, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (page) {
            is TimelinePage.Task -> {
                val tree = view.trees.firstOrNull { it.id == page.tree }
                val task = tree?.byId?.get(page.task)
                if (tree == null || task == null) {
                    item { Text(s.chatTimelineGone) }
                    return@LazyColumn
                }
                val measure = tree.measures[task.id]
                val status = measure?.status ?: task.status
                val children = tree.children[task.id].orEmpty()
                val related = view.chronicle.related(task)
                item {
                    Text(tree.title, style = MaterialTheme.typography.labelMedium)
                    task.parent?.let { tree.byId[it] }?.let { parent ->
                        Link(parent.title) { navigate(TimelinePage.Task(tree.id, parent.id)) }
                    }
                    Text(task.title, style = MaterialTheme.typography.titleLarge)
                    Text(s.timelineStatus(status) + " · " + timelinePercent(measure?.progress ?: task.progress) + "%")
                    TimelineTaskButtons(s, TimelineTarget(tree, task))
                    TimelineMeter(measure, Modifier.fillMaxWidth().height(5.dp))
                    val units = if (children.isEmpty()) number(if (status == "done") task.total else task.done) + " / " +
                        number(task.total) else (measure?.leaves?.get(0) ?: 0).toString() + " / " + (measure?.leaves?.sum() ?: 0)
                    Text(s.chatTimelineUnits + " · " + units)
                    val share = measure?.share?.let { " · " + s.chatTimelineShare((100 * it).roundToInt().toString() + "%") }.orEmpty()
                    Text(s.chatTimelineWeight + " · " + number(task.weight) + share)
                    if (children.isNotEmpty()) Text(if (task.parallel) s.chatTimelineParallel else s.chatTimelineSerial)
                    task.priority?.let { Text(s.chatTimelinePriority + " · " + it) }
                    if (task.createdAt > 0) Text(s.chatTimelineCreated + " · " + stamp(task.createdAt))
                    if (task.updatedAt > 0) Text(s.chatTimelineLastUpdate + " · " + stamp(task.updatedAt))
                    if (task.note.isNotBlank()) {
                        Heading(if (status == "blocked") s.chatTimelineBlocked else s.chatTimelineLatestNote)
                        Text(task.note)
                    }
                    if (task.description.isNotBlank()) { Heading(s.chatTimelineDescription); Text(task.description) }
                    if (task.details.isNotBlank()) { Heading(s.chatTimelineDetailsText); Text(task.details) }
                }
                if (children.isNotEmpty()) item { Heading(s.chatTimelineSubtasks) }
                items(children) { child -> Link(child.title, s.timelineStatus(tree.measures[child.id]?.status ?: child.status)) {
                    navigate(TimelinePage.Task(tree.id, child.id))
                } }
                if (task.history.isNotEmpty()) item { Heading(s.chatTimelineHistory) }
                items(task.history.asReversed()) { revision ->
                    Text(stamp(revision.at) + " · " + s.timelineStatus(revision.status) + " · " +
                        timelinePercent(revision.progress) + "%", style = MaterialTheme.typography.labelMedium)
                    if (revision.title.isNotBlank() && revision.title != task.title) Text(s.chatTimelineRenamed(revision.title))
                    if (revision.note.isNotBlank()) Text(revision.note)
                    if (revision.details.isNotBlank()) Text(revision.details)
                }
                if (related.isNotEmpty()) item { Heading(s.chatTimelineRelatedReports) }
                items(related) { report -> Link(range(report.window)) { navigate(TimelinePage.Report(report.id)) } }
                items(view.notes.filter { it.tree == tree.id && it.task == task.id }) { note ->
                    TimelineNoteCard(s, note) { navigate(TimelinePage.Discussion(note.id)) }
                }
            }
            is TimelinePage.Report -> {
                val report = view.reports.firstOrNull { it.id == page.id }
                if (report == null) {
                    item { Text(s.chatTimelineGone) }
                    return@LazyColumn
                }
                val changed = view.chronicle.changes(report)
                val children = view.chronicle.children(report)
                item {
                    Heading(s.chatTimelineChronicleReports)
                    TimelineTaskButtons(s, TimelineTarget(report = report))
                    Text(s.chatTimelineActiveWindow + " · " + range(report.window))
                    if (report.burst != null) Text(s.chatTimelineCoverage + " · " + range(report.start..report.end))
                    Text(s.chatTimelineWorked + " · " + s.span(report.workedMs))
                    Text(s.chatTimelineToolCalls + " · " + s.chatTimelineCalls(report.calls))
                    report.periodMs?.let { Text(s.chatTimelineCadence + " · " + s.span(it)) }
                }
                for ((heading, lines) in listOf(s.chatTimelineForYou to report.userActions,
                    s.chatTimelineUncertain to report.uncertainties, s.chatTimelineProgressLines to report.progress)) {
                    if (lines.isNotEmpty()) item { Heading(heading) }
                    items(lines) { line -> Text(line) }
                }
                if (changed.isNotEmpty()) item { Heading(s.chatTimelineWindowTasks) }
                items(changed) { change -> ChangeRow(s, change, navigate) }
                if (children.isNotEmpty()) item { Heading(s.chatTimelineChildReports) }
                items(children) { child -> Link(range(child.window), s.chatTimelineCalls(child.calls)) {
                    navigate(TimelinePage.Report(child.id))
                } }
                items(view.notes.filter { it.report == report.id }) { note ->
                    TimelineNoteCard(s, note) { navigate(TimelinePage.Discussion(note.id)) }
                }
            }
            is TimelinePage.Discussion -> {
                val note = view.notes.firstOrNull { it.id == page.id }
                item {
                    if (note == null) Text(s.chatTimelineGone) else {
                        TimelineNoteCard(s, note)
                        val tree = view.trees.firstOrNull { it.id == note.tree }
                        val task = note.task?.let { tree?.byId?.get(it) }
                        if (tree != null && task != null) Link(task.title) { navigate(TimelinePage.Task(tree.id, task.id)) }
                        note.report?.let { id -> Link(s.chatTimelineChronicleReports) { navigate(TimelinePage.Report(id)) } }
                    }
                }
            }
        }
    }
}
