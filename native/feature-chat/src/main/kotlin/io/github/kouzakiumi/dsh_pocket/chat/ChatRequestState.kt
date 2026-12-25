package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveSearch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveTool
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveWebpage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveWrite
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionAnswer
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest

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

    fun toggleOption(draft: QuestionDraft, optionIndex: Int, multiSelect: Boolean): QuestionDraft {
        val next = if (multiSelect) {
            if (optionIndex in draft.selected) draft.selected - optionIndex else draft.selected + optionIndex
        } else {
            setOf(optionIndex)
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
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun approvalTitle(request: ApprovalRequest, strings: L10n): String = when (request.toolName) {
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

    /** Extracts a concise command or path preview from the raw approval payload if present. */
    fun approvalPreview(request: ApprovalRequest): String? {
        val command = request.raw.optString("command").trim()
        if (command.isNotEmpty()) return command
        val path = request.raw.optString("path").trim()
        if (path.isNotEmpty()) return path
        val args = request.raw.optJSONObject("arguments") ?: return null
        val argCmd = args.optString("command").trim()
        if (argCmd.isNotEmpty()) return argCmd
        return args.optString("path").trim().takeIf { it.isNotEmpty() }
    }
}
