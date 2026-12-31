package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveSearch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveTool
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveWebpage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveWrite
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionAnswer
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import java.util.IdentityHashMap
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

/** UI draft for one question inside a [UserQuestionRequest]. */
data class QuestionDraft(
    val selected: Set<Int> = emptySet(),
    val customOpen: Boolean = false,
    val customText: String = "",
)

/**
 * Pure state transitions and validation for [ChatRequestCard].
 * Final payload validation always delegates to [HostOutcome.Answers.of].
 */
object ChatRequestLogic {
    private const val SCHEDULE_AUTH_PURPOSE = "schedule-authorization"
    private const val SCHEDULE_AUTH_PREFIX = "dsh-go-schedule-authorization-"

    /** Schedule authorization questions accept explicit offered options only. */
    fun isScheduleAuthorization(request: UserQuestionRequest, question: UserQuestion): Boolean =
        request.raw.optString("purpose") == SCHEDULE_AUTH_PURPOSE &&
            question.id.startsWith(SCHEDULE_AUTH_PREFIX)

    fun initialDrafts(request: UserQuestionRequest): List<QuestionDraft> =
        request.questions.map { question ->
            QuestionDraft(
                customOpen = question.options.isEmpty() && !isScheduleAuthorization(request, question),
            )
        }

    /**
     * Restores a saved draft for the same question card, dropping out-of-range indices and
     * never restoring schedule-authorization custom text as an implicit permission choice.
     */
    fun restoreDrafts(request: UserQuestionRequest, saved: List<QuestionDraft>): List<QuestionDraft> {
        if (saved.size != request.questions.size) return initialDrafts(request)
        val defaults = initialDrafts(request)
        return request.questions.mapIndexed { index, question ->
            val candidate = saved[index]
            if (isScheduleAuthorization(request, question) &&
                candidate.customOpen && candidate.customText.trim().isNotEmpty()
            ) return@mapIndexed defaults[index]
            QuestionDraft(
                selected = candidate.selected.filter { it in question.options.indices }.toSet(),
                customOpen = candidate.customOpen && !isScheduleAuthorization(request, question),
                customText = candidate.customText,
            )
        }
    }

    fun toggleOption(draft: QuestionDraft, optionIndex: Int, multiSelect: Boolean): QuestionDraft {
        val next = if (multiSelect) {
            if (optionIndex in draft.selected) draft.selected - optionIndex else draft.selected + optionIndex
        } else {
            if (optionIndex in draft.selected) emptySet() else setOf(optionIndex)
        }
        return draft.copy(selected = next)
    }

    fun toggleCustom(draft: QuestionDraft): QuestionDraft =
        draft.copy(customOpen = !draft.customOpen)

    fun updateCustomText(draft: QuestionDraft, text: String): QuestionDraft =
        draft.copy(customText = text, customOpen = true)

    fun customAnswer(
        request: UserQuestionRequest,
        question: UserQuestion,
        draft: QuestionDraft,
    ): String? {
        if (!draft.customOpen || isScheduleAuthorization(request, question)) return null
        return draft.customText.trim().takeIf { it.isNotEmpty() }
    }

    fun isComplete(request: UserQuestionRequest, drafts: List<QuestionDraft>): Boolean {
        val questions = request.questions
        if (questions.isEmpty() || drafts.size != questions.size) return false
        if (questions.any { it.id.isBlank() } || questions.distinctBy { it.id }.size != questions.size) {
            return false
        }
        for (i in questions.indices) {
            val question = questions[i]
            val draft = drafts[i]
            val validSelected = draft.selected.count { it in question.options.indices }
            val hasValidSelection = if (question.multiSelect) validSelected > 0 else validSelected == 1
            val hasCustom = customAnswer(request, question, draft) != null
            if (!hasValidSelection && !hasCustom) return false
        }
        return true
    }

    /** Builds a validated [HostOutcome.Answers], or returns `null` when incomplete or rejected by contract. */
    fun buildAnswers(request: UserQuestionRequest, drafts: List<QuestionDraft>): HostOutcome.Answers? {
        val items = answerItems(request, drafts) ?: return null
        return try {
            HostOutcome.Answers.of(request, items)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Validates completeness and option labels, returning plain [QuestionAnswer] items for `userQuestions/answer`. */
    fun answerItems(request: UserQuestionRequest, drafts: List<QuestionDraft>): List<QuestionAnswer>? {
        if (!isComplete(request, drafts)) return null
        val answers = request.questions.mapIndexed { index, question ->
            val draft = drafts[index]
            val selectedLabels = question.options.indices
                .filter { it in draft.selected }
                .map { question.options[it].label }
            QuestionAnswer(
                id = question.id,
                selected = selectedLabels,
                custom = customAnswer(request, question, draft),
            )
        }
        return try {
            HostOutcome.Answers.of(request, answers)
            answers
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun approvalTitle(request: ApprovalRequest, strings: L10n): String = when (chatToolName(request.toolName)) {
        "bash", "pwsh" -> strings.chatApproveCommand
        "write" -> strings.chatApproveWrite
        "edit", "apply_patch", "str_replace_editor" -> strings.chatApproveEdit
        "web_fetch" -> strings.chatApproveWebpage
        "web_search" -> strings.chatApproveSearch
        else -> strings.chatApproveTool(request.toolName)
    }

    /** Resolves localized approval reason using full tag, base language, English, then plain `reason`. */
    fun approvalReason(request: ApprovalRequest, localeTag: String): String? {
        val base = localeTag.substringBefore('-').substringBefore('_').lowercase()
        val candidate = request.displayReason[localeTag]
            ?: request.displayReason.entries.firstOrNull {
                it.key.substringBefore('-').substringBefore('_').lowercase() == base
            }?.value
            ?: request.displayReason["en"]
            ?: request.reason
        return candidate?.trim()?.takeIf { it.isNotEmpty() }
    }

    internal class ApprovalInput(val text: String, val command: Boolean)

    fun approvalPreview(request: ApprovalRequest): String? = approvalInput(request, null)?.text

    /** Never borrow input from a previous delivery, even on a reused call/event id. */
    internal fun approvalInput(request: ApprovalRequest, tool: ToolChatItem?): ApprovalInput? {
        val name = chatToolName(request.toolName)
        val shell = name == "bash" || name == "pwsh"
        val sources = listOfNotNull(request.raw, request.raw.optJSONObject("arguments"), request.raw.optJSONObject("input"))
        val command = sources.firstNotNullOfOrNull { source ->
            when (val value = source.opt("command") ?: source.opt("cmd") ?: source.optJSONArray("argv")) {
                is String -> value.takeIf(String::isNotBlank)
                is JSONArray -> runCatching { commandText(Json.parseToJsonElement(value.toString())) }.getOrNull()
                else -> null
            }
        }
        if (shell) {
            if (command != null) return ApprovalInput(command, true)
            if (tool != null && tool.pendingApproval === request && tool.status == ToolStatus.AWAITING_APPROVAL &&
                tool.callId.isNotBlank() && tool.callId == request.callId && chatToolName(tool.name) == name
            ) {
                tool.toolCommand()?.submittedText?.let { return ApprovalInput(it, true) }
            }
        }
        if (name == "apply_patch") {
            val patch = sources.firstNotNullOfOrNull { (it.opt("input") as? String)?.takeIf(String::isNotBlank) }
            if (patch != null) {
                val paths = chatPatchPaths(patch)
                if (paths.isNotEmpty()) return ApprovalInput(paths.joinToString("\n"), false)
            }
        }
        val path = sources.firstNotNullOfOrNull { source ->
            listOf("path", "file_path", "notebook_path", "url", "query", "pattern")
                .firstNotNullOfOrNull { (source.opt(it) as? String)?.takeIf(String::isNotBlank) }
        }
        if (path != null) return ApprovalInput(path, false)
        if (command != null) return ApprovalInput(command, false)
        val rawArgs = (request.raw.optJSONObject("arguments") ?: request.raw.optJSONObject("input"))
            ?.takeIf { it.length() > 0 }
        if (rawArgs != null) {
            val formatted = formatToolArguments(rawArgs.toString())
            if (formatted.isNotEmpty()) return ApprovalInput(formatted, false)
        }
        if (!shell && tool != null && tool.pendingApproval === request &&
            tool.status == ToolStatus.AWAITING_APPROVAL &&
            tool.callId.isNotBlank() && tool.callId == request.callId &&
            chatToolName(tool.name) == name
        ) {
            val formatted = formatToolArguments(tool.arguments)
            if (formatted.isNotEmpty()) return ApprovalInput(formatted, false)
        }
        return null
    }
}

/**
 * Cross-remount drafts for live pending question tickets, owned by one session/host selection.
 * Keyed by [PendingHostRequest] object identity (`===`): a redelivered ticket (new object, same
 * eventId) starts clean, while a card that scrolls offscreen and remounts with the same ticket
 * restores its selections and custom text. Only memory; never cookies or approval grants.
 */
class QuestionDraftStore {
    private val drafts = IdentityHashMap<PendingHostRequest, List<QuestionDraft>>()

    @Synchronized
    fun initial(ticket: PendingHostRequest, request: UserQuestionRequest): List<QuestionDraft> {
        val saved = drafts[ticket] ?: return ChatRequestLogic.initialDrafts(request)
        return ChatRequestLogic.restoreDrafts(request, saved)
    }

    @Synchronized
    fun save(ticket: PendingHostRequest, value: List<QuestionDraft>) {
        drafts[ticket] = value.map { it.copy(selected = it.selected.toSet()) }
    }

    @Synchronized
    fun retainOnly(tickets: Collection<PendingHostRequest>) {
        val keep = IdentityHashMap<PendingHostRequest, Boolean>()
        tickets.forEach { keep[it] = true }
        val stale = drafts.keys.filter { !keep.containsKey(it) }
        for (ticket in stale) drafts.remove(ticket)
    }

    @Synchronized
    fun clear(ticket: PendingHostRequest) {
        drafts.remove(ticket)
    }

    @Synchronized
    fun clearAll() {
        drafts.clear()
    }

    @Synchronized
    internal fun size(): Int = drafts.size
}

/** Round a positive fraction up without overflowing on a large Host duration. */
internal fun countdownSeconds(ms: Long): Long = if (ms <= 0L) 0L else 1L + (ms - 1L) / 1_000L

/** Pure countdown state of one blocking question (mirrors Dart `question_card.dart`). */
data class QuestionDeadlineState(
    val remainingMs: Long? = null,
    val anchoredAtMs: Long = 0L,
    val held: Boolean = false,
    val holding: Boolean = false,
) {
    /** Remaining ms on the device clock at [nowMs], or null when held or no deadline is known. */
    fun remainingAt(nowMs: Long): Long? =
        if (held || remainingMs == null) null else (remainingMs - (nowMs - anchoredAtMs).coerceAtLeast(0L)).coerceAtLeast(0L)
}

sealed interface QuestionTimeoutEvent {
    data class Remaining(val ms: Long) : QuestionTimeoutEvent
    data object Held : QuestionTimeoutEvent
    data object Ended : QuestionTimeoutEvent
    data object Failed : QuestionTimeoutEvent
}

object QuestionDeadlineLogic {
    fun apply(state: QuestionDeadlineState, event: QuestionTimeoutEvent, nowMs: Long): QuestionDeadlineState =
        when (event) {
            is QuestionTimeoutEvent.Remaining ->
                if (state.held) state else state.copy(remainingMs = event.ms.coerceAtLeast(0L), anchoredAtMs = nowMs)
            QuestionTimeoutEvent.Held -> state.copy(remainingMs = null, held = true)
            QuestionTimeoutEvent.Ended ->
                if (state.held) state else state.copy(remainingMs = null)
            // A failed stream can no longer broadcast a hold; keep the last deadline on the device clock.
            QuestionTimeoutEvent.Failed -> state
        }

    fun beginHold(state: QuestionDeadlineState): QuestionDeadlineState? =
        if (state.held || state.holding) null else state.copy(holding = true)

    /** Confirmed hold stops the countdown at once; a failure re-arms the next edit/pause gesture. */
    fun finishHold(state: QuestionDeadlineState, confirmed: Boolean): QuestionDeadlineState =
        if (confirmed) state.copy(remainingMs = null, held = true, holding = false)
        else state.copy(holding = false)
}

/** Pure wait countdown state of one foreground timed question (`userQuestions/attachWait`). */
data class QuestionWaitState(
    val remainingMs: Long? = null,
    val anchoredAtMs: Long = 0L,
    val closed: Boolean = false,
) {
    /** Remaining ms on the device clock at [nowMs], or null before first frame or after end/error. */
    fun remainingAt(nowMs: Long): Long? =
        if (closed || remainingMs == null) null
        else (remainingMs - (nowMs - anchoredAtMs).coerceAtLeast(0L)).coerceAtLeast(0L)
}

object QuestionWaitLogic {
    /**
     * Applies one stream observation to a timed wait countdown.
     * Unlike blocking deadlines, timed waits cannot be held and both normal end and failure
     * remove the countdown without ever rejecting the request locally.
     */
    fun apply(state: QuestionWaitState, event: QuestionTimeoutEvent, nowMs: Long): QuestionWaitState =
        when (event) {
            is QuestionTimeoutEvent.Remaining ->
                if (state.closed) state else state.copy(remainingMs = event.ms.coerceAtLeast(0L), anchoredAtMs = nowMs)
            // Timed waits have no hold/pause action; ignore unexpected hold frames.
            QuestionTimeoutEvent.Held -> state
            QuestionTimeoutEvent.Ended,
            QuestionTimeoutEvent.Failed -> QuestionWaitState(closed = true)
        }
}
