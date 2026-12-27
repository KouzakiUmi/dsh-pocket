package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** Mirrors 2.3.25 timeline_tool.dart. Applied work comes from meta.timeline only.
 * Keep the original wire text available even if a newer host adds unknown fields. */
internal data class LocalizedToolText(
    val title: String, val arguments: String, val result: String, val receipt: String?,
    val summary: String = result.ifBlank { arguments }.lineSequence().take(2).joinToString(" · ").take(512),
    val omitEmptyArguments: Boolean = false,
)

private fun JSONObject.text(key: String) = (opt(key) as? String)?.trim().orEmpty()
private fun JSONObject.number(key: String) = opt(key) as? Number
private fun JSONObject.whole(key: String) = when (val value = number(key)) {
    is Int, is Long -> value.toLong()
    else -> null
}
private fun JSONObject.percent(key: String) = number(key)?.toDouble()?.takeIf { it in 0.0..1.0 }
    ?.let { (it * 100).roundToInt().toString() + "%" }
private fun JSONObject.change(): String? {
    val before = percent("before") ?: return null
    val after = percent("after") ?: return null
    return "$before → $after"
}

internal fun planToolText(item: ToolChatItem, s: L10n): LocalizedToolText? {
    val title = when (item.name) {
        "timeline_tree" -> s.timelineChooseTree
        "timeline_tasks" -> s.timelineUpdateTasks
        "timeline_pull" -> s.timelineNextWork
        "timeline_read" -> s.timelineReadPlan
        "timeline_reply" -> s.timelineReply
        else -> return null
    }
    fun decode(raw: String) = if (raw.length > 512 * 1024) null else runCatching { JSONObject(raw) }.getOrNull()
    val success = item.status == ToolStatus.SUCCEEDED
    val receipt = if (success && item.name == "timeline_tasks") when (val meta = item.meta) {
        is JSONObject -> meta.opt("timeline")
        is Map<*, *> -> meta["timeline"]
        else -> null
    } else null
    val wire = when (receipt) {
        is Map<*, *> -> runCatching { JSONObject(receipt) }.getOrNull()
        is JSONObject -> receipt
        else -> null
    }
    val reader = PlanToolReader(s)
    val args = reader.describe(item.name, decode(item.arguments), true, null)
    val result = if (success) reader.describe(item.name, decode(item.resultText), false, wire) else ""
    return LocalizedToolText(title, args, result, wire?.toString(2))
}

private class PlanToolReader(private val s: L10n) {
    private fun status(value: String) = when (value) {
        "pending" -> s.hubSessionNotStarted
        "active" -> s.commonInProgress
        "done" -> s.commonCompleted
        "paused" -> s.commonPaused
        "blocked" -> s.hubSessionBlocked
        "retired" -> s.timelineRetired
        "unfinished" -> s.timelineQueryUnfinished
        else -> value
    }
    private fun outcome(value: String) = when (value) {
        "unconfirmed" -> s.timelineUnconfirmed
        "applied" -> s.timelineConfirmed
        "completed" -> s.commonCompleted
        "unavailable" -> s.timelineUnavailableControl
        "answered" -> s.timelineDiscussionReplied
        "superseded" -> s.timelineSuperseded
        else -> value
    }

    private fun applied(value: JSONObject): String? {
        if (value.number("version")?.toDouble() != 1.0 || value.opt("tree") !is String) return null
        val title = value.text("title").ifEmpty { return null }
        val progress = value.change() ?: return null
        val tasks = value.optJSONArray("tasks") ?: return null
        val total = value.whole("total") ?: return null
        if (tasks.length() !in 1..6 || total < tasks.length()) return null
        val lines = mutableListOf("$title · $progress")
        value.text("branch").takeIf { it.isNotEmpty() }?.let { lines += s.timelineTaskParent(it) }
        lines += s.timelineChangedTasks(total)
        for (i in 0 until tasks.length()) {
            val row = tasks.optJSONObject(i) ?: return null
            if (listOf("id", "title", "status").any { row.opt(it) !is String }) return null
            lines += listOf(row.text("title"), status(row.text("status")), row.change() ?: return null).joinToString(" · ")
            row.text("note").takeIf { it.isNotEmpty() }?.let { lines += it }
        }
        return lines.joinToString("\n")
    }

    fun describe(name: String, data: JSONObject?, input: Boolean, receipt: JSONObject?): String {
        val applied = receipt?.let(::applied)
        if (data == null) return applied.orEmpty()
        val lines = mutableListOf<String>()
        fun line(raw: Any?) { (raw as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it } }
        fun row(vararg parts: String?) = line(parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · "))
        fun progress(p: JSONObject?) {
            if (p != null) row(status(p.text("status")), p.percent("progress"))
        }
        fun tree(t: JSONObject) {
            line(t.text("title"))
            line(t.text("description"))
            progress(t.optJSONObject("progress"))
        }
        fun task(t: JSONObject?) {
            if (t == null) return
            val title = t.text("title").ifEmpty { t.text("id") }.ifEmpty { return }
            val priority = t.text("effectivePriority").ifEmpty { t.text("priority") }
            val done = t.optJSONArray("done")?.takeIf {
                it.length() == 2 && it.opt(0) is Number && it.opt(1) is Number
            }
            row(title, status(t.text("status")), priority.takeIf { it.isNotEmpty() }?.let(s::timelinePriorityLabel),
                when {
                    t.has("parent") && t.isNull("parent") -> s.timelineRootTask
                    t.text("parent").isNotEmpty() -> s.timelineTaskParent(t.text("parent"))
                    else -> null
                },
                t.number("weight")?.toDouble()?.takeIf(Double::isFinite)?.let(s::timelineTaskWeight),
                s.timelineIncludeDescendants.takeIf { t.opt("subtree") == true },
                if (done != null) done.opt(0).toString() + "/" + done.opt(1) else t.percent("progress"),
                t.whole("openAnnotations")?.takeIf { it > 0 }?.let(s::timelineOpenDiscussions), t.text("note"))
            line(t.text("description"))
            line(t.text("details"))
        }
        fun tasks(list: JSONArray?) {
            if (list == null) return
            for (i in 0 until minOf(list.length(), 24)) task(list.optJSONObject(i))
            if (list.length() > 24) line(s.commonItemCount(list.length().toLong()))
        }
        fun note(n: JSONObject?) {
            if (n == null) return
            line(n.text("text"))
            n.optJSONObject("target")?.let { line(it.opt("task") ?: it.opt("tree") ?: it.opt("report")) }
            n.optJSONObject("control")?.let {
                val action = when (it.text("action")) {
                    "pause" -> s.timelineControlPause
                    "resume" -> s.timelineControlResume
                    else -> null
                }
                val delivery = when (it.text("delivery")) {
                    "sending" -> s.timelineDeliverySending
                    "accepted" -> s.timelineDeliveryAccepted
                    "unknown" -> s.timelineDeliveryUnknown
                    else -> null
                }
                row(action, delivery, when (val result = it.opt("outcome")) {
                    null, JSONObject.NULL -> s.timelineUnconfirmed
                    is JSONObject -> outcome(result.text("status"))
                    else -> null
                })
            }
            n.optJSONObject("reply")?.text("text")?.takeIf { it.isNotEmpty() }?.let {
                line(s.timelineReply)
                line(it)
            }
        }
        fun report(r: JSONObject?) {
            val summary = r?.optJSONObject("summary") ?: return
            for ((key, label) in listOf("progress" to s.timelineProgress, "uncertainties" to s.timelineUncertainties,
                "userActions" to s.timelineUserActions)) {
                val entries = summary.optJSONArray(key) ?: continue
                if (entries.length() > 0) line(label)
                for (i in 0 until entries.length()) line(entries.opt(i))
            }
        }
        val selected = data.opt("tree")
        val list = data.optJSONArray("trees")
        fun trees(id: Any?) {
            if (list == null) return
            val names = (0 until list.length()).mapNotNull { i ->
                list.optJSONObject(i)?.takeIf { it.opt("id") != id }?.text("title")?.takeIf(String::isNotEmpty)
            }
            if (names.isNotEmpty()) line(s.timelineOtherTrees)
            lines.addAll(names)
        }
        when {
            input -> {
                if (name == "timeline_tree") when (data.text("action")) {
                    "start" -> line(s.timelineStartTree)
                    "select" -> line(s.timelineChooseTree)
                }
                line(data.opt("title") ?: selected ?: data.opt("id"))
                line(data.opt("description"))
                line(data.opt("task") ?: data.opt("annotation") ?: data.opt("report"))
                line(data.text("text"))
                line(status(data.text("status")))
                data.whole("limit")?.let { line(s.timelineQueryLimit(it)) }
                tasks(data.optJSONArray("tasks"))
            }
            applied != null -> {
                line(applied)
                data.optJSONArray("priorities")?.takeIf { it.length() > 0 }?.let {
                    line(s.timelineNextWork)
                    tasks(it)
                }
            }
            name == "timeline_tree" -> if (list != null) {
                val id = data.opt("activeTree")
                val current = (0 until list.length()).firstNotNullOfOrNull { i ->
                    list.optJSONObject(i)?.takeIf { it.opt("id") == id }
                }
                line(current?.opt("title") ?: id)
                trees(id)
            }
            name == "timeline_reply" -> {
                if (data.opt("resolved") == true) line(s.timelineDiscussionResolved)
                if (data.opt("replied") == true) {
                    line(s.timelineDiscussionReplied)
                    line(outcome(data.text("planState")))
                }
            }
            else -> {
                if (selected is JSONObject) tree(selected) else line(selected)
                progress(data.optJSONObject("progress"))
                line(when (val next = data.text("next")) {
                    "work" -> s.timelineNextWork
                    "recheck-blocked" -> s.timelineNextBlocked
                    "plan" -> s.timelineNoTasks
                    "paused" -> s.commonPaused
                    "done" -> s.commonCompleted
                    else -> next
                })
                data.optJSONObject("counts")?.let { counts ->
                    val values = listOf("active", "pending", "blocked", "paused", "done").mapNotNull { key ->
                        counts.whole(key)?.let { status(key) + " " + it }
                    }
                    if (values.isNotEmpty()) row(s.timelineTaskCounts, values.joinToString(" · "))
                }
                trees(if (selected is JSONObject) selected.opt("id") else selected)
                task(data.optJSONObject("task"))
                tasks(data.optJSONArray("tasks") ?: (selected as? JSONObject)?.optJSONArray("tasks"))
                tasks(data.optJSONArray("priorities"))
                if (name == "timeline_read" && data.has("tree") && data.isNull("tree") && data.isNull("error")) {
                    line(s.timelineNoTrees)
                }
                if (data.opt("hasMore") == true) data.whole("total")?.let { line(s.commonItemCount(it)) }
                note(data.optJSONObject("annotation"))
                data.optJSONObject("context")?.let {
                    line(s.hubTabContext)
                    when {
                        it.has("summary") -> report(it)
                        it.has("tasks") -> { tree(it); tasks(it.optJSONArray("tasks")) }
                        else -> task(it)
                    }
                }
                report(data.optJSONObject("report"))
                line(data.text("error"))
                data.optJSONArray("annotations")?.let { notes ->
                    for (i in 0 until minOf(8, notes.length())) note(notes.optJSONObject(i))
                }
                data.optJSONObject("reports")?.optJSONArray("recent")?.let { entries ->
                    for (i in 0 until entries.length()) report(entries.optJSONObject(i))
                }
            }
        }
        return lines.joinToString("\n")
    }
}
