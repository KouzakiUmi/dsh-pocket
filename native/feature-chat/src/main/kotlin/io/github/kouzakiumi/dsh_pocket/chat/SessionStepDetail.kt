package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import org.json.JSONObject

private class StepSection(
    val title: String, val body: String, val ansi: Boolean = false, val error: Boolean = false,
    val firstLine: Int? = null, val prose: Boolean = false, val command: Boolean = false,
)

@Composable
internal fun SessionStepDetail(
    turn: SessionTurn, span: SessionSpan, rows: SessionRows, s: L10n, close: () -> Unit,
) {
    val tool = rows.tool(span)
    val reply = rows.reply(span)
    val sections = remember(tool, reply, s) {
        buildList {
            if (reply != null) {
                if (reply.reasoning.isNotBlank()) add(StepSection(s.activityStepThinking, reply.reasoning, prose = true))
                if (reply.text.isNotBlank()) add(StepSection(s.commonReply, reply.text, prose = true))
            }
            if (tool != null) {
                val args = tool.arguments.trim()
                val json = if (args.length <= 65536) runCatching { JSONObject(args) }.getOrNull() else null
                val input = tool.toolCommand()
                if (input != null) {
                    input.text?.let { add(StepSection(s.chatCommand, it, command = true)) }
                    input.description?.let { add(StepSection(s.commonDetails, it, prose = true)) }
                    input.parameters?.let { add(StepSection(s.activityStepArguments, it)) }
                } else if (args.isNotBlank() && args != "{}") {
                    add(StepSection(s.activityStepArguments, runCatching { json?.toString(2) }.getOrNull() ?: args))
                }
                val window = tool.sessionReadWindow()
                if (window != null) add(StepSection(s.activityStepReadContent, window.lines.joinToString("\n"),
                    firstLine = window.first))
                if (tool.status == ToolStatus.SUCCEEDED && json != null) {
                    val content = when {
                        tool.name == "write" -> json.opt("content")
                        tool.name == "str_replace_editor" && json.opt("command") == "create" -> json.opt("file_text")
                        else -> null
                    }
                    if (content is String && content.isNotEmpty()) add(StepSection(s.activityStepWrittenContent,
                        content, firstLine = 1))
                }
                val terminal = input != null || tool.name == "job_output"
                val result = if (terminal) tool.resultText.takeUnless { it.isBlank() }.orEmpty() else tool.resultText.trimEnd()
                val failure = tool.failure
                val failed = tool.status == ToolStatus.FAILED
                when {
                    result.isNotEmpty() -> add(StepSection(
                        if (failed) s.activityStepError else if (terminal) s.activityOutput else s.activityStepResult,
                        result, ansi = true, error = failed))
                    failure != null -> add(StepSection(s.activityStepError,
                        listOfNotNull("${failure.name} · ${failure.code}", failure.reason).joinToString("\n"), error = true))
                    tool.status == ToolStatus.DENIED -> add(StepSection(s.activityStepResult, s.activityStepDeclined))
                    tool.status in setOf(ToolStatus.SUCCEEDED, ToolStatus.FAILED, ToolStatus.CANCELLED) ->
                        add(StepSection(s.activityStepResult, s.activityStepNoOutput))
                }
                input?.original?.let { add(StepSection(s.chatViewOriginal, it)) }
            }
        }
    }
    val changes = remember(tool) { tool?.let { chatFileChanges(it) }.orEmpty() }
    var selected by remember { mutableStateOf<ChatDiffSelection?>(null) }
    val elapsed = sessionElapsed(span.start, span.end)
    Dialog(onDismissRequest = { if (selected == null) close() else selected = null },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.SecureOn)) {
        val change = selected
        if (change != null) ChatFileDiff(change.files, change.index, s) { selected = null }
        else DshSettingsScaffold(s.activityStepTitle, modifier = Modifier.testTag("session-step-detail"),
            onNavigateBack = close, backContentDescription = s.commonBack) {
            item {
                DshSettingsSection(title = s.activityStepPosition(turn.turn.toLong(), span.step)) {
                    val status = when {
                        span.end == null -> s.commonInProgress
                        span.cutShort -> s.activityStepIncomplete
                        span.failed -> s.activityStepError
                        span.outcome == ApprovalOutcome.REJECTED -> s.activityStepDeclined
                        span.kind == SpanKind.Approval && span.outcome == ApprovalOutcome.ALLOWED_ONCE -> s.activityApprovalAllowed
                        span.kind == SpanKind.Approval -> s.activityApprovalUnanswered
                        else -> s.activityStepSuccess
                    }
                    DshSettingsRow(span.label(s), subtitle = span.name, value = status)
                    DshSettingsRow(s.activityStepStart, value = sessionWhen(span.start, s))
                    DshSettingsRow(s.hubSessionElapsed,
                        value = if (span.end == null) sessionClock(elapsed) else sessionSpanLabel(elapsed, s))
                    span.firstToken?.takeIf { it >= span.start }?.let {
                        DshSettingsRow(s.activityFirstToken, value = sessionSpanLabel(it - span.start, s))
                    }
                    span.decodingMs?.let { duration ->
                        DshSettingsRow(s.activityStepGeneration, value = sessionSpanLabel(duration, s))
                        val output = span.usage?.outputTokens ?: 0
                        if (duration >= 200 && output > 0) sessionSpeedLabel(output * 1000.0 / duration)?.let {
                            DshSettingsRow(s.activityStepSpeed, value = s.activityStepTokenSpeed(it))
                        }
                    }
                    if (span.retries > 0) {
                        val summary = remember(span, s) {
                            (listOf(s.activityStepRetryCount(span.retries.toLong())) +
                                span.retryFailures.take(2).map(::chatMaskedText)).joinToString(" · ")
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(s.commonRetry, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.width(12.dp))
                            Text(summary, Modifier.weight(1f).testTag("session-step-retries"),
                                color = DshThemeTokens.colors.warning, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            span.usage?.asSessionUsage()?.let { usage ->
                item {
                    DshSettingsSection {
                        DshSettingsRow(s.activityInput, value = sessionTokenLabel(usage.input))
                        DshSettingsRow(s.activityStepCacheHit, value = sessionTokenLabel(usage.cacheRead))
                        DshSettingsRow(s.activityStepCacheMiss, value = sessionTokenLabel(usage.uncachedInput))
                        if (usage.cacheWrite > 0) DshSettingsRow(s.activityStepCacheWrite, value = sessionTokenLabel(usage.cacheWrite))
                        DshSettingsRow(s.activityOutput, value = sessionTokenLabel(usage.output))
                        if (usage.reasoning > 0) DshSettingsRow(s.activityStepReasoning, value = sessionTokenLabel(usage.reasoning))
                    }
                }
            }
            if (changes.isNotEmpty()) item {
                DshSettingsSection(title = s.activityStepChanges) {
                    changes.forEachIndexed { index, file ->
                        DshSettingsRow(file.path, onClick = { selected = ChatDiffSelection(changes, index) })
                    }
                }
            }
            for (section in sections) item {
                DshSettingsSection {
                    SessionOutputBlock(section.title, section.body, s, ansi = section.ansi, error = section.error,
                        firstLine = section.firstLine, prose = section.prose, command = section.command)
                }
            }
        }
    }
}

/** Match the call's sequence as well as its id, since a retry may reuse the id. */
@Composable
fun rememberDelegationRows(
    frame: NativeChatFrame, calls: List<ToolChatItem>, strings: L10n,
): @Composable () -> Unit {
    val rows = remember(frame.items) { SessionRows(frame.items) }
    val matches = remember(frame.artifactLog, rows) {
        buildMap<ToolChatItem, Pair<SessionTurn, SessionSpan>> {
            for (turn in sessionTurns(frame.artifactLog)) {
                for (span in turn.spans) if (span.kind == SpanKind.Tool) {
                    rows.tool(span)?.let { put(it, turn to span) }
                }
            }
        }
    }
    var selected by remember(frame.session) { mutableStateOf<ToolChatItem?>(null) }
    selected?.let { call ->
        matches[call]?.let { (turn, span) -> SessionStepDetail(turn, span, rows, strings) { selected = null } }
    }
    return {
        Column {
            calls.forEach { call ->
                val summary = remember(call) { chatToolSummary(call) }
                val match = matches[call]
                val detail = listOfNotNull(match?.let { strings.hubSessionTurn(it.first.turn.toLong()) },
                    summary.detail).joinToString(" · ")
                DshSettingsRow(summary.title, subtitle = detail.takeIf { it.isNotBlank() },
                    enabled = match != null, onClick = { selected = call })
            }
        }
    }
}
