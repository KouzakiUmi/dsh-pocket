package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTimelineProjection
import kotlinx.serialization.json.*
import kotlin.math.roundToLong

private fun JsonElement?.number() = (this as? JsonPrimitive)?.takeUnless { it.isString }
    ?.doubleOrNull?.takeIf { it.isFinite() }
private fun JsonElement?.stamp() = number()?.roundToLong()
private fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.text(key: String) = get(key).presetString().orEmpty()
private fun JsonObject.lines(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull {
    it.presetString()?.takeIf(String::isNotBlank)
}

internal fun newestTimeline(control: NativeTimelineProjection?, follow: NativeTimelineProjection?) = when {
    control == null -> follow
    follow != null && follow.asOfSeq > control.asOfSeq -> follow
    else -> control
}

/** A report-only or unavailable Timeline never substitutes a plan-mode card. */
fun hasTimeline(progress: NativeChatProgress): Boolean =
    (progress.timeline?.value?.get("trees") as? JsonArray).orEmpty().any {
        it is JsonObject && it["id"].presetString() != null && it["title"].presetString() != null
    }

internal data class TimelineRevision(
    val at: Long, val status: String, val progress: Double, val previous: Double?,
    val title: String, val note: String, val details: String, val priority: String?,
)

internal class TimelineTask(row: JsonObject, val done: Double, val total: Double) {
    val id = row.text("id")
    val parent = row["parent"].presetString()
    val title = row.text("title")
    val status = row.text("status")
    val weight = row["timeShare"].number()?.takeIf { it >= 0 } ?: 1.0
    val progress = if (status == "done") 1.0 else (done / total).coerceIn(0.0, 1.0)
    val description = row.text("description")
    val note = row.text("note")
    val details = row.text("details")
    val priority = row["priority"].presetString()
    val parallel = row.text("mode") == "parallel"
    val updatedAt = row["updatedAt"].stamp() ?: 0L
    val createdAt = row["createdAt"].stamp() ?: 0L
    val history = row.rows("history").mapNotNull {
        val at = it["at"].stamp()?.takeIf { stamp -> stamp > 0 } ?: return@mapNotNull null
        TimelineRevision(at, it["status"].presetString() ?: "pending", it["progress"].number()?.coerceIn(0.0, 1.0) ?: 0.0,
            it["previousProgress"].number()?.coerceIn(0.0, 1.0), it.text("title"), it.text("note"),
            it.text("details"), it["priority"].presetString())
    }

    companion object {
        fun parse(row: JsonObject): TimelineTask? {
            if (row["id"].presetString() == null || row["title"].presetString() == null ||
                row["status"].presetString() == null) return null
            val units = row["done"] as? JsonArray ?: return null
            if (units.size != 2) return null
            val total = units[1].number()?.takeIf { it > 0 } ?: return null
            return TimelineTask(row, units[0].number() ?: 0.0, total)
        }
    }
}

internal data class TimelineRow(val task: TimelineTask, val depth: Int)

internal class TimelineTree(row: JsonObject) {
    val id = row.text("id")
    val title = row.text("title")
    val description = row.text("description")
    val createdAt = row["createdAt"].stamp() ?: 0L
    val tasks = row.rows("tasks").mapNotNull(TimelineTask::parse).distinctBy { it.id }
    val byId = tasks.associateBy { it.id }
    val children = tasks.filter { it.status != "retired" }.groupBy { it.parent }
    val working = tasks.filter { it.status == "active" && it.id !in children }
    val updatedAt = tasks.maxOfOrNull { it.updatedAt } ?: 0L
    val rows: List<TimelineRow> by lazy {
        // Traverse iteratively. Only rows reachable from the virtual root contribute. Duplicate
        // ids and detached parent cycles must not recurse or inflate completion.
        val stack = ArrayDeque<TimelineRow>()
        children[null].orEmpty().asReversed().forEach { stack.addLast(TimelineRow(it, 0)) }
        buildList {
            while (stack.isNotEmpty()) {
                val next = stack.removeLast()
                add(next)
                children[next.task.id].orEmpty().asReversed().forEach {
                    stack.addLast(TimelineRow(it, next.depth + 1))
                }
            }
        }
    }
    val measures by lazy { measureTimeline(this) }

    fun visible(folded: Set<String>): List<TimelineRow> {
        var hiddenBelow = Int.MAX_VALUE
        return rows.filter {
            if (it.depth > hiddenBelow) false else {
                hiddenBelow = if (it.task.id in folded) it.depth else Int.MAX_VALUE
                true
            }
        }
    }
}

/** Slot order matches the plugin's four-part ring and bar. */
internal val timelineSegments = listOf("done", "active", "pending", "blocked")
internal class TimelineMeasure(
    val progress: Double, val status: String, val parts: DoubleArray, val leaves: IntArray,
) {
    var share: Double = 1.0
}

private fun remainder(status: String) = when (status) { "active" -> 1; "blocked" -> 3; else -> 2 }

internal fun timelinePercent(value: Double): Int = when {
    value >= 1.0 -> 100
    value <= 0.0 -> 0
    else -> (value * 100).toInt().coerceIn(1, 99)
}

/** Groups occupy only their own sibling slot. Normalize by the largest share before summing
 * to avoid overflow. A group is complete only when all its children are done. */
internal fun measureTimeline(tree: TimelineTree): Map<String?, TimelineMeasure> {
    val measured = mutableMapOf<String?, TimelineMeasure>()
    fun group(children: List<TimelineTask>): TimelineMeasure {
        val largest = children.maxOf { it.weight }
        fun weight(task: TimelineTask) = if (largest > 0) task.weight / largest else 1.0
        val total = children.sumOf(::weight)
        val parts = DoubleArray(4)
        val leaves = IntArray(4)
        val states = mutableSetOf<String>()
        var weighted = 0.0
        for (child in children) {
            val item = measured.getValue(child.id)
            states.add(item.status)
            item.share = weight(child) / total
            weighted += weight(child) * item.progress
            for (i in parts.indices) {
                parts[i] += item.share * item.parts[i]
                leaves[i] += item.leaves[i]
            }
        }
        val status = when {
            states.size == 1 && "done" in states -> "done"
            "active" in states -> "active"
            "blocked" in states -> "blocked"
            "paused" in states -> "paused"
            else -> "pending"
        }
        val progress = if (status == "done") 1.0 else (weighted / total).coerceIn(0.0, 0.9999)
        parts[0] = progress
        val rest = parts[1] + parts[2] + parts[3]
        if (rest == 0.0) parts[remainder(status)] = 1 - progress
        else for (i in 1..3) parts[i] = parts[i] / rest * (1 - progress)
        return TimelineMeasure(progress, status, parts, leaves)
    }
    for (row in tree.rows.asReversed()) {
        val task = row.task
        measured[task.id] = tree.children[task.id]?.let(::group) ?: run {
            val index = remainder(task.status)
            val parts = DoubleArray(4)
            parts[0] = task.progress
            parts[index] = 1 - task.progress
            val leaves = IntArray(4)
            leaves[if (task.status == "done") 0 else index] = 1
            TimelineMeasure(task.progress, task.status, parts, leaves)
        }
    }
    tree.children[null]?.let { measured[null] = group(it) }
    return measured
}

internal class TimelineReport private constructor(
    row: JsonObject, summary: JsonObject, val id: String, val level: Long, val start: Long, val end: Long,
) {
    val progress = summary.lines("progress")
    val uncertainties = summary.lines("uncertainties")
    val userActions = summary.lines("userActions")
    val children = row.lines("children")
    val calls = row["toolCount"].stamp() ?: 0L
    val burst = (row["ranges"] as? JsonArray).orEmpty().mapNotNull {
        if (it !is JsonArray || it.size != 2) return@mapNotNull null
        val from = it[0].stamp() ?: return@mapNotNull null
        val to = it[1].stamp() ?: return@mapNotNull null
        (from..to).takeIf { to > from }
    }.maxByOrNull { it.last }
    val window = burst ?: (start..end)
    val quiet = row.text("source") == "no-activity" && (row["workMs"].stamp() ?: 0L) <= 0 && burst == null
    val workedMs = row["workMs"].stamp() ?: (window.last - window.first).coerceAtLeast(0L)
    private val policy = row.text("policy")
    val periodMs: Long? by lazy {
        val steps = runCatching { Json.parseToJsonElement(policy) as? JsonArray }.getOrNull() ?: return@lazy null
        if (level < 0 || level >= steps.size) return@lazy null
        var period = 1L
        for (i in 0..level.toInt()) {
            val scale = steps[i].number()?.takeIf { it > 0.0 } ?: return@lazy null
            period = (period * scale).roundToLong()
        }
        period
    }

    companion object {
        fun parse(row: JsonObject): TimelineReport? {
            return TimelineReport(row, row["summary"] as? JsonObject ?: return null,
                row["id"].presetString() ?: return null, row["level"].stamp() ?: return null,
                row["start"].stamp() ?: return null, row["end"].stamp() ?: return null)
        }
    }
}

internal class TimelineNote private constructor(
    val id: String, val tree: String?, val task: String?, val report: String?, val text: String,
    val at: Long, val reply: String?, val replyAt: Long?, val action: String?, val delivery: String?, val outcome: String?,
) {
    companion object {
        fun parse(row: JsonObject): TimelineNote? {
            val target = row["target"] as? JsonObject ?: return null
            val kind = target.text("kind")
            if (kind !in setOf("task", "tree", "report")) return null
            val tree = if (kind == "report") null else (target["tree"].presetString() ?: return null)
            val task = if (kind != "task") null else (target["task"].presetString() ?: return null)
            val report = if (kind != "report") null else (target["report"].presetString() ?: return null)
            val reply = row["reply"] as? JsonObject
            val control = row["control"] as? JsonObject
            val outcome = control?.get("outcome") as? JsonObject
            if (reply != null && (reply["text"].presetString() == null || reply["createdAt"].stamp() == null)) return null
            if (control != null && (control["action"].presetString() == null || control["delivery"].presetString() == null)) return null
            return TimelineNote(row["id"].presetString() ?: return null, tree, task, report,
                row["text"].presetString() ?: return null, row["createdAt"].stamp() ?: return null,
                reply?.text("text"), reply?.get("createdAt").stamp(), control?.text("action"),
                control?.text("delivery"), outcome?.text("status"))
        }
    }
}

internal class SessionTimeline(value: JsonObject) {
    val trees = value.rows("trees").filter { it["id"].presetString() != null && it["title"].presetString() != null }
        .map(::TimelineTree)
    val shown = trees.firstOrNull { it.id == value["activeTreeId"].presetString() } ?: trees.lastOrNull()
    val reports = value.rows("reports").mapNotNull(TimelineReport::parse).distinctBy { it.id }.filterNot { it.quiet }
    val notes = value.rows("annotations").mapNotNull(TimelineNote::parse)
    val error = value["error"].presetString()
    val chronicle by lazy { TimelineChronicle(this) }
}
