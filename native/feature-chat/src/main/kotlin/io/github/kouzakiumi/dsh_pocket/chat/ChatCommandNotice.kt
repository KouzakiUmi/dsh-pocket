package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandNotice

fun permissionDisplayName(id: String, s: L10n, fallback: String? = null): String = when (id) {
    "read-only" -> s.featuresPermissionReadOnly
    "workspace-write" -> s.featuresPermissionWorkspaceWrite
    "danger-full-access" -> s.featuresPermissionFullAccess
    "auto" -> s.featuresPermissionAutoReview
    "custom" -> s.featuresPermissionCustom
    else -> fallback?.takeIf { it.isNotBlank() } ?: id
}

private const val goalUsage = "Usage: /goal [<objective>|clear|edit <objective>|pause|resume]"
private val compacted = Regex("""Compacted (\d+) history items \(~(\d+) tokens\)\.""")
private val selectedPermission = Regex("""preset ([\w.-]+)""")
private const val options = """\(available: [\w.-]+(?:, [\w.-]+)*\)"""
private val currentPermission = Regex("""current preset ([\w.-]+) $options""")
private val unknownPermission = Regex("""unknown preset "[^"\n]+" $options""")
private val feedback = Regex("""Feedback recorded for session [^\n]+\nAnonymous user: [^\n]+\.""")
private val existingGoal = Regex(
    """A goal is already (active|paused|blocked|complete)\. Use /goal edit <objective> to change it or /goal clear before replacing it\.""")
private val goalReport = Regex(
    """(Goal(?: created| updated| paused| resumed)?)\nStatus: (active|paused|blocked|complete)\n""" +
        """(?:Blocker: [^\n]+\n)?Objective: ([\s\S]+)\nRounds: (\d+)/(\d+)\n""" +
        """Activation: [\w-]+\n\nCommands: (/goal edit <objective>, /goal (?:pause|resume), /goal clear|/goal <objective>, /goal clear)""")

/** Only whole official results are localized. Plugins may register the same name. */
internal fun commandResultCopy(name: String, raw: String, s: L10n): String? {
    val text = raw.trim()
    return when (name) {
        "compact" -> when (text) {
            "No compactable history yet." -> s.chatCommandNothingToCompact
            "Compaction cancelled." -> s.chatCommandCompactionCancelled
            "Compaction is unavailable because this process has an active compaction, or the agent is not idle." ->
                s.chatCommandCompactionBusy
            "Compaction finished, but the session could not be saved." -> s.chatCommandCompactedSaveFailed
            "Usage: /compact (no arguments)" -> s.chatCommandCompactUsage
            "The history selected for compaction changed before it could be replaced. The attempt is recorded in the session log." ->
                s.chatCommandHistoryChanged
            "Compaction could not produce a useful summary. The attempt is recorded in the session log." ->
                s.chatCommandCompactionFailed
            "Compaction did not finish cleanly; some session history may have changed. Inspect the current session state before retrying." ->
                s.chatCommandCompactionIncomplete
            else -> {
                val m = compacted.matchEntire(text)?.groupValues ?: return null
                s.chatCommandCompacted(m[1].toLongOrNull() ?: return null,
                    sessionTokenLabel(m[2].toLongOrNull() ?: return null))
            }
        }
        "plan" -> when (text) {
            "Plan mode on. Use /plan off to leave." -> s.chatCommandPlanEnabled
            "Entering plan mode (applies from the next step). Use /plan off to leave." -> s.chatCommandPlanEnabling
            "Plan mode off." -> s.chatCommandPlanDisabled
            "Leaving plan mode (applies from the next step)." -> s.chatCommandPlanDisabling
            "Plan mode entry cancelled." -> s.chatCommandPlanCancelled
            "Plan mode is already inactive." -> s.chatCommandPlanInactive
            "Attachments cannot accompany /plan off." -> s.chatCommandPlanNoAttachments
            else -> null
        }
        "permission" -> {
            fun label(match: MatchResult) = permissionDisplayName(match.groupValues[1], s).replace("（实验性）", "")
            selectedPermission.matchEntire(text)?.let { return s.chatCommandPermissionChanged(label(it)) }
            currentPermission.matchEntire(text)?.let { return s.chatCommandCurrentPermission(label(it)) }
            if (unknownPermission.matches(text)) s.chatCommandUnknownPermission else null
        }
        "goal" -> goalResult(text, s)
        "feedback" -> when {
            text == "Feedback text is required. Usage: /feedback <text>" -> s.chatCommandFeedbackRequired
            feedback.matches(text) -> s.chatCommandFeedbackSubmitted
            else -> null
        }
        else -> null
    }
}

private fun goalResult(text: String, s: L10n): String? {
    when (text) {
        "No goal is currently set.\n$goalUsage", "No goal to clear.",
        "No goal is currently set; /goal edit requires one. $goalUsage",
        "No goal is currently set; /goal pause requires one. $goalUsage",
        "No goal is currently set; /goal resume requires one. $goalUsage" -> return s.chatCommandNoGoal
        "Goal editing requires a replacement objective.\n$goalUsage" -> return s.chatCommandGoalRequired
        "Attachments only accompany a goal objective: /goal <objective> or /goal edit <objective>." ->
            return s.chatCommandGoalAttachments
        "Goal cleared." -> return s.chatCommandGoalCleared
        "The goal command is not valid for the current state. Run /goal to view available commands." ->
            return s.chatCommandGoalInvalid
    }
    if (existingGoal.matches(text)) return s.chatCommandGoalExists
    val match = goalReport.matchEntire(text)?.groupValues ?: return null
    val title = when (match[1]) {
        "Goal created" -> s.chatCommandGoalCreated
        "Goal updated" -> s.chatCommandGoalUpdated
        "Goal paused" -> s.chatCommandGoalPaused
        "Goal resumed" -> s.chatCommandGoalResumed
        else -> s.chatCommandCurrentGoal
    }
    val status = when (match[2]) {
        "active" -> s.commonInProgress
        "paused" -> s.commonPaused
        "blocked" -> s.chatCommandGoalBlocked
        else -> s.commonCompleted
    }
    val objective = match[3].replace("\r\n", " ").replace('\n', ' ')
    return s.chatCommandGoalSummary(title, objective, status,
        match[4].toLongOrNull() ?: return null, match[5].toLongOrNull() ?: return null)
}

private fun commandGlyph(name: String) = when (name) {
    "new" -> 0xe03f
    "model" -> 0xe077
    "compact" -> 0xe052
    "permission" -> 0xe083
    "plan" -> 0xe0a6
    "goal" -> 0xe0a5
    "feedback" -> 0xe0b3
    "features" -> 0xe00c
    "terminal" -> 0xe04d
    else -> 0xe0a0
}

internal fun SessionCommandNotice.displayResult(s: L10n): String? {
    if (!done && !tracked) return null
    val result = text?.trim().orEmpty()
    if (result.isEmpty()) return if (success) s.commonCompleted else s.chatCommandFailed
    return commandResultCopy(name, result, s) ?: result
}

@Composable
internal fun ChatCommandRow(notice: SessionCommandNotice, s: L10n) {
    val colors = MaterialTheme.colorScheme
    val result = remember(notice, s) { notice.displayResult(s) }
    val failed = notice.done && !notice.success && !notice.neutral
    Row(Modifier.fillMaxWidth().testTag("chat-command"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(24.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(8.dp)), Alignment.Center) {
            ChatGlyph(commandGlyph(notice.name), size = 15, color = colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Box(Modifier.heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) {
                Text(notice.line, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (result != null) SelectionContainer {
                Text(result, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, lineHeight = 18.sp,
                    color = if (failed) colors.error else DshThemeTokens.colors.textTertiary)
            }
        }
        notice.action?.let { action ->
            TextButton(action.invoke, Modifier.testTag("chat-command-action")) { Text(action.label) }
        }
        Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
            if (!notice.done) CircularProgressIndicator(Modifier.size(14.dp).testTag("chat-command-running"), strokeWidth = 1.8.dp)
            else if (failed) ChatGlyph(0xe002, s.chatCommandFailed, 16, colors.error)
        }
    }
}
