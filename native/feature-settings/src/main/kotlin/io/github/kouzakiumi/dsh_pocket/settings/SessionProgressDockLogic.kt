package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.chatToolName
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

internal enum class DockCard { Timeline, Todos, Goal, Activity }

internal fun NativeProgressGoal.toDockGoal() = ProgressGoal(
    ProgressGoalRef(id, revision), objective, phase, rounds, maxRounds, blockedReason,
).takeIf { it.editable }

internal val ProgressGoal.headline: String
    get() = objective.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()

/** Keep the successful result visible during the gap between the RPC and its log event.
 * No result is carried to a different goal or a revision past the acknowledgement. */
internal data class DockGoalResult(
    val before: ProgressGoalRef, val after: ProgressGoal?, val edgeAtWrite: NativeGoalActivation?,
) {
    fun covers(goal: ProgressGoal?): Boolean {
        val ref = goal?.ref ?: return false
        return ref.id == before.id && ref.revision <= before.revision
    }
}

internal fun NativeGoalActivation.matches(sessionId: String, ref: ProgressGoalRef?) =
    ref != null && this.sessionId == sessionId && id == ref.id && revision == ref.revision

internal class DockTodos(val rows: List<NativeProgressTodo>, running: Boolean, s: L10n) {
    val done: Int = rows.count { it.status == "completed" }
    val current = rows.indexOfFirst { it.status == "in_progress" }.takeIf { it >= 0 }
        ?: rows.indexOfFirst { it.status != "completed" }
    val count: String = "$done/${rows.size}"
    val fraction = if (rows.isEmpty()) 0f else done.toFloat() / rows.size
    val label = when {
        current < 0 -> s.chatTodoAllDone
        running && rows[current].status == "in_progress" -> s.chatTodoCurrent(rows[current].content)
        else -> s.chatTodoNext(rows[current].content)
    }
}

internal data class DockActivity(val title: String, val detail: String = "", val copy: ActivityCopy? = null)

internal fun NativeChatProgress.visibleCards(hide: Set<String>) = if (hide.isEmpty()) this else copy(
    goal = goal.takeUnless { "goalBar" in hide },
    todos = if ("todoPill" in hide) emptyList() else todos,
)

internal fun NativeChatProgress.dockClock(sameClock: Boolean, running: Boolean): NativeChatProgress {
    val skew = if (sameClock) 0L else clockSkewMs
    val turn = turnStartedAt.takeIf { running } ?: compactingSince
    return copy(
        clockSkewMs = skew,
        turnStartedAt = turn?.plus(skew),
        stepStartedAt = (compactingSince ?: stepStartedAt)?.plus(skew),
        rate = rate.takeIf { running },
    )
}

/** Retain the original rate hysteresis so short bursts do not toggle Umi's playback. */
internal class DockSpeedGauge {
    private var level = 1
    private var changed: Long? = null

    fun update(tps: Double, now: Long): Int {
        val target = when {
            tps <= 0 -> 1
            tps >= 75 || level == 4 && tps >= 60 -> 4
            tps >= 30 || level >= 3 && tps >= 24 -> 3
            else -> 2
        }
        val previous = changed
        if (target != level && (previous == null || now - previous >= 900)) {
            level = target
            changed = now
        }
        return level
    }
}

internal fun dockActivity(
    s: L10n, stopping: Boolean, requests: List<HostEvent>, items: List<ChatItem>, retry: Int?,
    rateLimited: Boolean = false,
): DockActivity {
    if (stopping) return DockActivity(s.commonStopping)
    requests.firstNotNullOfOrNull { (it as? UserQuestionRequestedEvent)?.request }?.let {
        return DockActivity(s.commonWaitingAnswer, it.questions.firstOrNull()?.question.orEmpty().trim())
    }
    requests.firstNotNullOfOrNull { (it as? ApprovalRequestedEvent)?.request }?.let {
        return DockActivity(s.commonWaitingApproval, it.toolName)
    }
    // LiveChatItems can share a long durable prefix. Only inspect the current prompt's tail.
    var tool: ToolChatItem? = null
    var running = 0L
    for (index in items.lastIndex downTo 0) {
        when (val item = items[index]) {
            is UserChatItem -> break
            is AssistantChatItem -> if (tool == null && item.streaming) return DockActivity(
                if (item.text.isNotBlank()) s.activityWriting else s.activityThinkingNow,
                copy = activityCopy(items, when {
                    item.text.isNotBlank() -> ActivityPhase.Writing
                    item.reasoning.isNotBlank() -> ActivityPhase.Thinking
                    else -> ActivityPhase.Waiting
                }),
            )
            is ToolChatItem -> when (item.status) {
                ToolStatus.RUNNING, ToolStatus.STREAMING, ToolStatus.AWAITING_APPROVAL -> {
                    if (tool == null) tool = item
                    if (item.status == ToolStatus.RUNNING) running++
                }
                else -> Unit
            }
            else -> Unit
        }
    }
    if (tool != null) {
        val verb = when (chatToolName(tool.name)) {
            "bash", "pwsh", "shell", "exec_command" -> s.activityVerbRun
            "write" -> s.activityVerbWrite
            "edit", "apply_patch" -> s.activityVerbEdit
            "read_image" -> s.activityVerbImage
            "read" -> s.activityVerbRead
            "glob" -> s.activityVerbFind
            "grep" -> s.activityVerbSearch
            "web_search" -> s.activityVerbWebSearch
            "web_fetch" -> s.activityVerbWebView
            "subagent" -> s.activityVerbSubagent
            "todo", "todo_write" -> s.activityVerbTodo
            else -> s.activityToolCall
        }
        return DockActivity(verb, if (running > 1) tool.name + "  " + s.activityRunningItems(running) else tool.name)
    }
    if (retry != null && retry > 0) return DockActivity(s.activityRetrying, s.activityRetryAttempt(retry.toLong()),
        copy = activityCopy(emptyList(), if (rateLimited) ActivityPhase.RateLimit else ActivityPhase.Retry))
    return DockActivity(s.activityThinkingNow, copy = activityCopy(items, ActivityPhase.Waiting))
}

internal fun progressClock(elapsedMillis: Long): String {
    val seconds = elapsedMillis.coerceAtLeast(0L) / 1000
    val h = seconds / 3600
    val m = (seconds % 3600 / 60).toString()
    val sec = (seconds % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.padStart(2, '0')}:$sec" else "$m:$sec"
}

/** The lowest card faces out. Down moves to the one behind it, up brings the back one forward. */
internal fun <T> List<T>.dockFront(turns: Int): T = this[lastIndex - Math.floorMod(turns, size)]

internal fun dockTurn(distanceDp: Float, velocityDp: Float): Int = when {
    velocityDp > 300f || distanceDp > 0.35f * 48f -> 1
    velocityDp < -300f || distanceDp < -0.35f * 48f -> -1
    else -> 0
}
