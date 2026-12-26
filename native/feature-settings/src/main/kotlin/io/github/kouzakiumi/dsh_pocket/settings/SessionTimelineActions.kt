package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal data class TimelineTarget(
    val tree: TimelineTree? = null, val task: TimelineTask? = null, val report: TimelineReport? = null,
) {
    init {
        require((tree != null) != (report != null))
        require(task == null || tree?.byId?.get(task.id) === task)
    }
    val status: String = tree?.measures?.get(task?.id)?.status ?: task?.status ?: "pending"
    val paused get() = status == "paused"
    val canControl get() = tree != null && status != "done" && status != "retired"
    val wire = buildJsonObject {
        if (report != null) {
            put("kind", "report")
            put("report", report.id)
        } else {
            put("kind", if (task == null) "tree" else "task")
            put("tree", checkNotNull(tree).id)
            if (task != null) put("task", task.id)
        }
    }

    fun resolve(view: SessionTimeline): TimelineTarget? {
        if (report != null) return view.reports.firstOrNull { it.id == report.id }?.let { TimelineTarget(report = it) }
        val parent = view.trees.firstOrNull { it.id == tree?.id } ?: return null
        if (task == null) return TimelineTarget(parent)
        return parent.byId[task.id]?.takeUnless { it.status == "retired" }?.let { TimelineTarget(parent, it) }
    }
}

internal sealed interface TimelineChoice {
    data object Control : TimelineChoice
    data class Note(val text: String) : TimelineChoice
    data class Priority(val value: String?) : TimelineChoice
}

internal enum class TimelineResult { Requested, Noted, Prioritized, SavedOnly, ReceiptUnknown, Unavailable, Failed, Busy }

/** The Timeline channel saves the request. Only an ordinary session prompt tells the agent.
 * Never repeat an edit or a prompt on a missing reply, a changed login or a new session. */
internal class TimelineEditor(
    private val sessionId: String,
    private val current: () -> Boolean,
    private val edit: suspend (JsonObject) -> JsonObject?,
    private val tell: suspend (String) -> Unit,
) {
    private val writing = AtomicBoolean()

    companion object {
        fun direct(host: PresetHost, actions: SessionActions, running: () -> Boolean): TimelineEditor? {
            val direct = host.carrier as? HttpWsCarrier ?: return null
            return TimelineEditor(actions.sessionId, host::live, { direct.timelineEdit(it) }) { message ->
                actions.commands.prompt(message, mode = if (running()) PromptMode.STEER else PromptMode.QUEUE,
                    timeZone = TimeZone.getDefault().id)
            }
        }
    }

    private suspend fun verify() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw RetiredSessionOperation()
    }

    suspend fun submit(s: L10n, target: TimelineTarget, choice: TimelineChoice): TimelineResult {
        if (!writing.compareAndSet(false, true)) return TimelineResult.Busy
        try {
            verify()
            if (choice is TimelineChoice.Priority) {
                val task = target.task ?: return TimelineResult.Failed
                if (choice.value != null && choice.value !in listOf("P0", "P1", "P2", "P3")) return TimelineResult.Failed
                if (task.priority == choice.value) return TimelineResult.Prioritized
                val result = edit(buildJsonObject {
                    put("action", "priority")
                    put("sessionId", sessionId)
                    put("tree", checkNotNull(target.tree).id)
                    put("task", task.id)
                    put("priority", choice.value?.let { JsonPrimitive(it) } ?: JsonNull)
                }) ?: return TimelineResult.Unavailable
                verify()
                return if (result["action"].presetString() == "priority") TimelineResult.Prioritized else TimelineResult.Failed
            }

            val control = choice == TimelineChoice.Control
            if (control && !target.canControl) return TimelineResult.Failed
            val text = when {
                choice is TimelineChoice.Note -> choice.text.trim().takeIf { it.isNotEmpty() } ?: return TimelineResult.Failed
                target.paused -> s.chatTimelineMsgResume
                else -> s.chatTimelineMsgPause
            }
            val id = "note-" + (System.currentTimeMillis() * 1000L).toString(36) + Random.nextInt(1 shl 30).toString(36)
            val action = if (control) "control" else "annotate"
            val saved = edit(buildJsonObject {
                put("action", action)
                put("sessionId", sessionId)
                put("target", target.wire)
                put("id", id)
                put("text", text)
                if (control) put("intent", if (target.paused) "resume" else "pause")
            }) ?: return TimelineResult.Unavailable
            verify()
            if (saved["action"].presetString() != action) return TimelineResult.Failed
            val data = saved["annotation"] as? JsonObject ?: return TimelineResult.Failed
            val note = TimelineNote.parse(data) ?: return TimelineResult.Failed
            if (note.id != id || note.tree != target.tree?.id || note.task != target.task?.id ||
                note.report != target.report?.id || note.text != text) return TimelineResult.Failed
            if (control) {
                val dispatch = saved["dispatch"].presetFlag() ?: return TimelineResult.Failed
                if (!dispatch) return TimelineResult.Requested
            } else if (note.reply != null) return TimelineResult.Noted

            val message = notification(s, target, note, saved["context"] as? JsonObject, control)
            verify()
            val delivered = try {
                tell(message)
                true
            } catch (failure: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (failure is RetiredSessionOperation) throw failure
                false
            } catch (_: Exception) {
                false
            }
            verify()
            if (control) {
                val receipt = try {
                    edit(buildJsonObject {
                        put("action", "delivery")
                        put("sessionId", sessionId)
                        put("id", note.id)
                        put("delivery", if (delivered) "accepted" else "unknown")
                    })
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                verify()
                if (receipt?.get("action").presetString() != "delivery") return TimelineResult.ReceiptUnknown
            }
            return when {
                !delivered -> TimelineResult.SavedOnly
                control -> TimelineResult.Requested
                else -> TimelineResult.Noted
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return TimelineResult.Failed
        } finally {
            writing.set(false)
        }
    }
}

private fun notification(
    s: L10n, target: TimelineTarget, note: TimelineNote, context: JsonObject?, control: Boolean,
): String {
    fun field(key: String) = context?.get(key).presetString()?.takeIf { it.isNotEmpty() }
    val lines = mutableListOf<String>()
    val report = target.report
    if (report != null) {
        val start = field("start")
        val end = field("end")
        val period = if (start != null && end != null) "$start – $end (" + report.id + ")" else report.id
        lines.add(s.chatTimelineMsgReport + ": " + period)
        lines.add(s.chatTimelineMsgProgress + ": " + report.progress.joinToString(" "))
        if (report.uncertainties.isNotEmpty()) lines.add(s.chatTimelineMsgUncertain + ": " + report.uncertainties.joinToString(" "))
        if (report.userActions.isNotEmpty()) lines.add(s.chatTimelineMsgUserActions + ": " + report.userActions.joinToString(" "))
    } else {
        val tree = checkNotNull(target.tree)
        val task = target.task
        if (task != null) {
            lines.add(s.chatTimelineMsgTask + ": " + (field("taskTitle") ?: task.title) + " (" + task.id +
                ") · " + s.timelineStatus(field("status") ?: task.status))
        }
        lines.add(s.chatTimelineMsgPlan + ": " + (field("treeTitle") ?: tree.title) + " (" + tree.id + ")")
        val latest = field("note") ?: task?.note?.takeIf { it.isNotEmpty() }
        val body = latest ?: field("description") ?: task?.description?.takeIf { it.isNotEmpty() }
        if (body != null) {
            val clip = if (body.length <= 200) body else body.take(200).trimEnd { it.isHighSurrogate() } + "…"
            lines.add((if (latest != null) s.chatTimelineMsgLatest else s.chatTimelineMsgDetails) + ": " + clip)
        }
    }
    lines.add(s.chatTimelineMsgReference + ": " + note.id)
    val contextText = lines.joinToString("\n")
    return if (control) listOf(s.chatTimeline + " · " + s.chatTimelineMsgControls, contextText,
        note.text + "\n" + s.chatTimelineMsgControlReply).joinToString("\n\n")
    else listOf(s.chatTimeline + " · " + s.chatTimelineMsgNotes, contextText, s.chatTimelineMsgNoteRequest,
        s.chatTimelineMsgUserNote + ":\n" + note.text).joinToString("\n\n")
}
