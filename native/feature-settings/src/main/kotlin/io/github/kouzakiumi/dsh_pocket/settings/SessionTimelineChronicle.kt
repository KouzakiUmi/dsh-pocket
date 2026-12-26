package io.github.kouzakiumi.dsh_pocket.settings

// Port of timeline_chronicle.dart, based on DSH-better-sidebar (MIT, THIRD_PARTY_NOTICES.md).
private const val minute = 60_000L
internal enum class TimelineFilter { All, Reports, Updates, Discussions }

internal data class TimelineEdit(
    val tree: TimelineTree, val task: TimelineTask, val title: String, val at: Long, val status: String,
    val before: Double?, val after: Double, val note: String,
)

internal class TimelineEntry(
    val at: Long, val start: Long, val edits: List<TimelineEdit> = emptyList(),
    val report: TimelineReport? = null, val note: TimelineNote? = null,
)

private fun List<TimelineEdit>.merged(): List<TimelineEdit> {
    val result = mutableMapOf<Pair<String, String>, TimelineEdit>()
    // Events arrive newest first. A task appears just once, with the earliest initial progress.
    for (edit in asReversed()) {
        val key = edit.tree.id to edit.task.id
        val first = result[key]
        result[key] = if (first == null) edit else edit.copy(
            before = first.before ?: edit.before, note = edit.note.ifEmpty { first.note },
        )
    }
    return result.values.sortedByDescending { it.at }
}

private fun List<TimelineEdit>.bursts(): List<TimelineEntry> = buildList {
    var start = 0
    val source = this@bursts
    while (start < source.size) {
        var end = start + 1
        while (end < source.size && source[end - 1].at - source[end].at <= 5 * minute) end++
        add(TimelineEntry(source[start].at, source[end - 1].at, source.subList(start, end).merged()))
        start = end
    }
}

internal class TimelineChronicle(private val view: SessionTimeline) {
    private val reportsById = view.reports.associateBy { it.id }
    private val nested = view.reports.flatMap { parent -> parent.children.filter { it != parent.id } }.toSet()
    fun children(report: TimelineReport) = report.children.distinct().filter { it != report.id }
        .mapNotNull(reportsById::get).sortedByDescending { it.end }

    private val edits = buildList<TimelineEdit> {
        for (tree in view.trees) for (task in tree.tasks) {
            if (task.status == "retired" || task.id in tree.children) continue
            if (task.history.isEmpty() && task.updatedAt > 0 && task.status != "pending") {
                add(TimelineEdit(tree, task, task.title, task.updatedAt, task.status, null, task.progress, task.note))
            }
            for (revision in task.history) {
                add(TimelineEdit(tree, task, revision.title.ifEmpty { task.title }, revision.at, revision.status,
                    revision.previous, revision.progress, revision.note))
            }
        }
    }.sortedByDescending { it.at }

    /** The latest burst of actual work gets two minutes' slack. Only if it contains no edits
     * does the nominal report period determine which updates it covers. */
    private fun covered(report: TimelineReport): Pair<LongRange, List<TimelineEdit>> {
        fun within(range: LongRange): List<TimelineEdit> {
            val result = mutableListOf<TimelineEdit>()
            for (tree in view.trees) for (task in tree.tasks) {
                if (task.status == "retired") continue
                if (task.history.isEmpty()) {
                    if (task.updatedAt in range) result.add(TimelineEdit(
                        tree, task, task.title, task.updatedAt, task.status, null, task.progress, task.note,
                    ))
                    continue
                }
                val latest = task.history.lastOrNull { it.at in range } ?: continue
                val before = task.history.first { it.at in range }.previous
                val note = latest.note.ifEmpty { if (latest === task.history.last()) task.note else "" }
                result.add(TimelineEdit(tree, task, task.title, latest.at, latest.status, before, latest.progress, note))
            }
            return result.sortedByDescending { it.at }
        }
        report.burst?.let {
            val span = (it.first - 2 * minute)..(it.last + 2 * minute)
            val changed = within(span)
            if (changed.isNotEmpty()) return span to changed
        }
        val period = report.start..report.end
        return period to within(period)
    }

    fun changes(report: TimelineReport) = covered(report).second
    fun related(task: TimelineTask): List<TimelineReport> = view.reports.filter { report ->
        val range = report.start..report.end
        task.updatedAt > 0 && task.updatedAt in range || task.history.any { it.at in range }
    }.sortedWith(compareByDescending<TimelineReport> { it.end }.thenBy { it.level })

    private val windows = mutableListOf<LongRange>()
    private val reports = view.reports.filterNot { it.id in nested }.map { report ->
        val (window, changes) = covered(report)
        windows.add(window)
        TimelineEntry(report.window.last, report.window.first, changes, report)
    }
    private val updates = edits.bursts()
    private val notes = view.notes.map { note ->
        val at = note.replyAt ?: note.at
        TimelineEntry(at, at, note = note)
    }
    val entries = mapOf(
        TimelineFilter.All to (reports + edits.filterNot { e -> windows.any { e.at in it } }.bursts() + notes),
        TimelineFilter.Reports to reports, TimelineFilter.Updates to updates, TimelineFilter.Discussions to notes,
    ).mapValues { (_, rows) -> rows.sortedByDescending { it.at } }

    fun gaps(rows: List<TimelineEntry>): List<Long> {
        var since = Long.MAX_VALUE
        return rows.mapIndexed { index, row ->
            since = minOf(since, row.start)
            if (index == rows.lastIndex) 0L else (since - rows[index + 1].at).takeIf { it >= 30 * minute } ?: 0L
        }
    }
}
