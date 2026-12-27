package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimelineActive
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimelineDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimelineEmpty
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskDeny
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskAllowForRoom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskRejectWithReason
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskRejectReasonHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAsksApproveAllOnce
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAskOwnWords
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveAsksTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveNobodyYet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomAddTask
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.roomGiveTo
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveWaitsForYou

@Composable
internal fun HivePendingAsks(
    pendingAsks: List<Pair<HiveHostSession, HiveHostAsk>>,
    state: HiveRoomScreenState,
    strings: L10n,
    callbacks: HiveRoomCallbacks,
) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    if (pendingAsks.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DshSpace.gutter, vertical = DshSpace.xs),
            verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
        ) {
            Text(
                text = strings.hiveAsksTitle,
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
            )
            val once = pendingAsks.mapNotNull { (session, ask) ->
                if (ask.kind != "permission" || (session.key to ask) in state.inactiveAsks) return@mapNotNull null
                ask.options.firstOrNull { it.kind == "allow-once" }?.let {
                    HiveRoomAskAnswer(session.key, ask.id, optionId = it.id)
                }
            }
            if (once.size > 1) TextButton(
                onClick = { once.forEach(callbacks.onAnswerAsk) },
                enabled = state.answersEnabled, modifier = Modifier.testTag("hive-approve-once"),
            ) { Text(strings.hiveAsksApproveAllOnce(once.size.toLong())) }
            for ((session, ask) in pendingAsks) {
                HiveAskCard(
                    session = session,
                    ask = ask,
                    strings = strings,
                    enabled = state.answersEnabled && (session.key to ask) !in state.inactiveAsks,
                    onAnswer = { answer -> focus.clearFocus(); callbacks.onAnswerAsk(answer) },
                    onAllowInRoom = if (session.room != null && callbacks.onAllowInRoom != null &&
                        session.agent != "acp:perch" && !skipsHiveApproval(session.mode)
                    ) ({ callbacks.onAllowInRoom?.invoke(session.key, ask) }) else null,
                )
            }
        }
    }
}


@Composable
private fun HiveAskCard(
    session: HiveHostSession,
    ask: HiveHostAsk,
    strings: L10n,
    enabled: Boolean,
    onAnswer: (HiveRoomAskAnswer) -> Unit,
    onAllowInRoom: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var freeText by remember(session.key, ask) { mutableStateOf("") }
    var rejectWithReason by remember(session.key, ask) { mutableStateOf(false) }
    var allowInRoom by remember(session.key, ask, enabled) { mutableStateOf(false) }
    var always by remember(session.key, ask, enabled) { mutableStateOf<HiveAskOption?>(null) }
    val permission = ask.kind == "permission"
    val reject = ask.options.firstOrNull { it.kind == "reject" }?.takeIf { permission }
    if (allowInRoom && onAllowInRoom != null) {
        HiveRiskDialog(session.label, strings, { allowInRoom = false }) {
            if (allowInRoom && enabled) {
                allowInRoom = false
                onAllowInRoom()
            }
        }
    }
    always?.let { option ->
        AlertDialog(
            onDismissRequest = { always = null },
            title = { Text(option.label) },
            text = { Text(listOfNotNull(session.label, ask.title, ask.text).joinToString("\n")) },
            confirmButton = {
                TextButton({
                    if (enabled && always == option) {
                        always = null
                        onAnswer(HiveRoomAskAnswer(session.key, ask.id, optionId = option.id))
                    }
                }, Modifier.testTag("hive-ask-always-confirm")) { Text(strings.commonConfirm) }
            },
            dismissButton = { TextButton({ always = null }) { Text(strings.commonCancel) } },
        )
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(HiveRoomTags.ask(ask.id)),
        shape = DshThemeTokens.style.cardShape(),
        color = colors.primaryContainer.copy(alpha = 0.25f),
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(DshSpace.md),
            verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
        ) {
            Text(
                text = "${session.label} · ${ask.title}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!ask.text.isNullOrBlank()) {
                Text(
                    text = ask.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ask.options.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    for (option in ask.options) {
                        OutlinedButton(
                            onClick = {
                                if (permission && option.kind in setOf("allow-always", "allow_always")) {
                                    always = option
                                } else onAnswer(
                                    HiveRoomAskAnswer(
                                        sessionKey = session.key,
                                        askId = ask.id,
                                        optionId = option.id,
                                        deny = option.kind == "reject",
                                    ),
                                )
                            },
                            enabled = enabled,
                            contentPadding = PaddingValues(horizontal = DshSpace.md, vertical = DshSpace.xs),
                            modifier = Modifier.testTag(HiveRoomTags.askOption(ask.id, option.id)),
                        ) {
                            Text(text = option.label, maxLines = 1)
                        }
                    }
                    if (permission && onAllowInRoom != null && ask.options.any { it.kind == "allow-once" }) {
                        TextButton(
                            { allowInRoom = true }, Modifier.testTag("hive-allow-room-${ask.id}"), enabled = enabled,
                        ) { Text(strings.hiveAskAllowForRoom(session.label)) }
                    }
                    if (reject != null) TextButton(
                        { rejectWithReason = !rejectWithReason }, enabled = enabled,
                        modifier = Modifier.testTag("hive-reject-reason-${ask.id}"),
                    ) { Text(strings.hiveAskRejectWithReason) }
                }
            }
            if ((!permission && ask.free) || (reject != null && rejectWithReason)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    OutlinedTextField(
                        value = freeText,
                        onValueChange = { if (it.length <= 100_000) freeText = it },
                        enabled = enabled,
                        singleLine = true,
                        placeholder = { Text(if (permission) strings.hiveAskRejectReasonHint else strings.hiveAskOwnWords, maxLines = 1) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag(HiveRoomTags.askFreeText(ask.id)),
                    )
                    Button(
                        onClick = {
                            onAnswer(
                                HiveRoomAskAnswer(
                                    sessionKey = session.key,
                                    askId = ask.id,
                                    optionId = reject?.id,
                                    text = freeText.trim(),
                                    deny = permission,
                                ),
                            )
                        },
                        enabled = enabled && freeText.isNotBlank(),
                        modifier = Modifier.testTag(HiveRoomTags.askSubmit(ask.id)),
                    ) {
                        Text(if (permission) strings.hiveAskDeny else strings.commonSend)
                    }
                }
            }
        }
    }
}


@Composable
internal fun HiveTaskBoardContent(
    roomId: String?,
    roomView: HiveRoomView?,
    strings: L10n,
    onAnswerTask: ((String, String, String) -> Unit)?,
    onAssign: ((String, String) -> Unit)?,
    inactiveTasks: Set<String>,
    onAddTask: ((String) -> Unit)? = null,
    state: HiveRoomScreenState = HiveRoomScreenState(),
    onAction: (suspend (HiveTaskAction) -> Unit)? = null,
) {
    val tasks = roomView?.tasks?.values?.toList().orEmpty()
    val ordered = remember(tasks) {
        tasks.sortedBy { task ->
            when (task.state) {
                HiveRoomTaskState.Need -> 0
                HiveRoomTaskState.Doing -> 1
                HiveRoomTaskState.Open -> 2
                HiveRoomTaskState.Done -> 3
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag(HiveRoomTags.Board),
        contentPadding = PaddingValues(horizontal = DshSpace.gutter, vertical = DshSpace.sm),
        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        items(ordered, key = { it.id }) { task ->
            val stateLabel = when (task.state) {
                HiveRoomTaskState.Open -> strings.hiveNobodyYet
                HiveRoomTaskState.Doing -> strings.chatTimelineActive
                HiveRoomTaskState.Need -> strings.hiveWaitsForYou
                HiveRoomTaskState.Done -> strings.chatTimelineDone
            }
            val stateColor = when (task.state) {
                HiveRoomTaskState.Need -> colors.primary
                HiveRoomTaskState.Doing -> dshColors.warning
                HiveRoomTaskState.Done -> dshColors.success
                HiveRoomTaskState.Open -> colors.onSurfaceVariant
            }
            val assignee = task.who?.let { roomView?.seats?.get(it)?.displayName ?: it }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(HiveRoomTags.task(task.id)),
                shape = DshThemeTokens.style.cardShape(),
                color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled),
                border = BorderStroke(1.dp, DshThemeTokens.surfaces.card.hairline),
            ) {
                Column(
                    modifier = Modifier.padding(DshSpace.md),
                    verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = task.title.ifBlank { task.id },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(DshSpace.sm))
                        Text(
                            text = stateLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = stateColor,
                        )
                    }
                    if (task.state != HiveRoomTaskState.Done && roomId != null && onAssign != null) {
                        TextButton(onClick = { onAssign(roomId, task.id) },
                            modifier = Modifier.testTag("hive-assign-" + task.id)) { Text(strings.roomGiveTo) }
                    }
                    if (!assignee.isNullOrBlank()) {
                        Text(
                            text = assignee,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    if (task.steps.isNotEmpty() || task.state == HiveRoomTaskState.Done) {
                        LinearProgressIndicator(
                            progress = { task.progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = stateColor,
                        )
                    }
                    if (!task.question.isNullOrBlank()) {
                        Text(
                            text = task.question,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                        )
                    }
                    if (task.state == HiveRoomTaskState.Need && roomId != null && onAnswerTask != null) {
                        HiveTaskAnswer(task, roomId, onAnswerTask, task.id !in inactiveTasks, strings)
                    }
                    if (!task.result.isNullOrBlank()) {
                        Text(
                            text = task.result,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    task.made.forEach { HiveDocumentChip(HiveDocument.Made(task.id, task.rev, it), strings) }
                    if (!task.why.isNullOrBlank()) {
                        Text(
                            text = task.why,
                            style = MaterialTheme.typography.bodySmall,
                            color = dshColors.warning,
                        )
                    }
                }
            }
        }
        if (roomId != null && onAddTask != null) item {
            TextButton(onClick = { onAddTask(roomId) }, modifier = Modifier.testTag("hive-board-add")) {
                Text(strings.roomAddTask)
            }
        } else if (tasks.isEmpty()) item { Text(strings.chatTimelineEmpty) }
    }
}
