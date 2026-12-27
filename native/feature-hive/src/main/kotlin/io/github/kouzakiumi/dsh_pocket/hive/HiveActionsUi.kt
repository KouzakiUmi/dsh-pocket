package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Composable
internal fun HivePendingAsks(
    pendingAsks: List<Pair<HiveHostSession, HiveHostAsk>>,
    state: HiveRoomScreenState,
    strings: L10n,
    callbacks: HiveRoomCallbacks,
    shown: Int = 2,
    titled: Boolean = state.selectedRoomId == null,
) {
    if (pendingAsks.isEmpty()) return
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    var all by remember(state.host.id, state.selectedRoomId) { mutableStateOf(false) }
    val more = pendingAsks.size - shown
    val once = pendingAsks.mapNotNull { (session, ask) ->
        if ((session.key to ask) in state.inactiveAsks) return@mapNotNull null
        ask.allowOnce?.let { HiveRoomAskAnswer(session.key, ask.id, optionId = it.id) }
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = DshSpace.gutter, vertical = DshSpace.xs),
        verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
    ) {
        if (titled || once.size > 1) Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
        ) {
            if (titled) {
                val count = if (pendingAsks.size > 1) "  ${pendingAsks.size}" else ""
                Text(strings.hiveAsksTitle + count, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Spacer(Modifier.weight(1f))
            if (once.size > 1) FilledTonalButton(
                onClick = { focus.clearFocus(); once.forEach(callbacks.onAnswerAsk) },
                enabled = state.answersEnabled, modifier = Modifier.testTag("hive-approve-once"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) { Text(strings.hiveAsksApproveAllOnce(once.size.toLong())) }
        }
        val listed = if (all) pendingAsks else pendingAsks.take(shown)
        for ((session, ask) in listed) key(session.key, ask.id) {
            val room = session.room?.let { state.host.rooms[it]?.view() }
            val name = room?.seats?.get(session.seat)?.displayName ?: session.label
            val where = listOfNotNull(room?.title, state.host.name).filter { it.isNotBlank() }.joinToString(" · ")
            val allow = callbacks.onAllowInRoom
            val canAllow = ask.kind == "permission" && session.agent != "acp:perch" &&
                state.host.allowsAgent(session.agent, state.disabledLocally) && !skipsHiveApproval(session.mode)
            HiveAskCard(
                session = session, name = name, where = where, ask = ask, strings = strings,
                enabled = state.answersEnabled && (session.key to ask) !in state.inactiveAsks,
                onAnswer = { answer -> focus.clearFocus(); callbacks.onAnswerAsk(answer) },
                onAllowInRoom = if (allow != null && canAllow) ({ allow(session.key, ask) }) else null,
                onOpen = callbacks.onOpenMemberChat?.let { open -> { open(session) } },
            )
        }
        if (more > 0) TextButton(
            { all = !all }, Modifier.align(Alignment.CenterHorizontally).testTag("hive-asks-more"),
        ) { Text(if (all) strings.roomLess else strings.hiveAsksMore(more.toLong())) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiveAskCard(
    session: HiveHostSession,
    name: String,
    where: String,
    ask: HiveHostAsk,
    strings: L10n,
    enabled: Boolean,
    onAnswer: (HiveRoomAskAnswer) -> Unit,
    onAllowInRoom: (() -> Unit)?,
    onOpen: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var freeText by remember(session.key, ask) { mutableStateOf("") }
    var rejectWithReason by remember(session.key, ask) { mutableStateOf(false) }
    var allowInRoom by remember(session.key, ask, enabled) { mutableStateOf(false) }
    val permission = ask.kind == "permission"
    val reject = ask.options.firstOrNull { it.kind.startsWith("reject") }?.takeIf { permission }
    val once = ask.allowOnce
    val always = ask.options.firstOrNull { it.kind in setOf("allow-always", "allow_always") }?.takeIf { permission }
    val other = ask.options.filterNot { it == once || it == always || it == reject }
    fun choose(option: HiveAskOption) {
        if (enabled) onAnswer(HiveRoomAskAnswer(session.key, ask.id, optionId = option.id, deny = option == reject))
    }
    fun answer() {
        if (enabled && freeText.isNotBlank()) onAnswer(HiveRoomAskAnswer(
            session.key, ask.id, optionId = reject?.id, text = freeText.trim(), deny = permission,
        ))
    }
    if (allowInRoom && onAllowInRoom != null) {
        HiveRiskDialog(name, strings, { allowInRoom = false }) {
            if (allowInRoom && enabled) {
                allowInRoom = false
                onAllowInRoom()
            }
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(HiveRoomTags.ask(ask.id)),
        shape = DshThemeTokens.style.cardShape(),
        color = colors.surface,
        border = BorderStroke(1.dp, DshThemeTokens.surfaces.card.hairline),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(DshSpace.xs),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ChatAgentMark(session.agent, session.label, 22)
                Spacer(Modifier.width(8.dp))
                Text(name + "  " + if (permission) strings.hiveAskWantsLeave else strings.hiveAskAsksYou,
                    Modifier.weight(1f), color = colors.primary, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (where.isNotEmpty()) Text(where, Modifier.widthIn(max = 125.dp),
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onOpen != null) IconButton(onOpen, Modifier.size(32.dp).testTag("hive-ask-open-${ask.id}")) {
                    Icon(DshIcons.ChevronRight, strings.hiveOpenChat, Modifier.size(16.dp))
                }
            }
            Text(ask.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (!ask.text.isNullOrBlank()) {
                if (permission) Surface(color = colors.surfaceVariant.copy(alpha = .4f)) {
                    Text(ask.text, Modifier.fillMaxWidth().padding(8.dp), style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace, maxLines = 4, overflow = TextOverflow.Ellipsis)
                } else Text(ask.text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (other.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in other) OutlinedButton(
                    { choose(option) }, Modifier.testTag(HiveRoomTags.askOption(ask.id, option.id)),
                    enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) { Text(option.label) }
            }
            if (reject != null || once != null) FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            ) {
                if (reject != null) {
                    TextButton({ choose(reject) }, Modifier.testTag(HiveRoomTags.askOption(ask.id, reject.id)),
                        enabled = enabled) { Text(strings.hiveAskDeny) }
                    TextButton({ rejectWithReason = !rejectWithReason },
                        Modifier.testTag("hive-reject-reason-${ask.id}"), enabled = enabled) {
                        Text(strings.hiveAskRejectWithReason)
                    }
                }
                if (once != null) Button({ choose(once) },
                    Modifier.testTag(HiveRoomTags.askOption(ask.id, once.id)), enabled = enabled) {
                    Text(strings.hiveAskAllow)
                }
            }
            if ((!permission && ask.free) || (reject != null && rejectWithReason)) {
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    OutlinedTextField(
                        value = freeText,
                        onValueChange = { if (it.length <= 100_000) freeText = it },
                        enabled = enabled, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { answer() }),
                        placeholder = { Text(if (permission) strings.hiveAskRejectReasonHint else strings.hiveAskOwnWords,
                            maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f).testTag(HiveRoomTags.askFreeText(ask.id)),
                    )
                    Button(::answer, Modifier.testTag(HiveRoomTags.askSubmit(ask.id)),
                        enabled = enabled && freeText.isNotBlank()) {
                        Text(if (permission) strings.hiveAskDeny else strings.commonSend)
                    }
                }
            }
            if (always != null || onAllowInRoom != null) FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            ) {
                if (always != null) FilledTonalButton({ choose(always) },
                    Modifier.testTag(HiveRoomTags.askOption(ask.id, always.id)), enabled = enabled) {
                    Text(always.label.ifBlank { strings.hiveAskAlways })
                }
                if (onAllowInRoom != null) TextButton(
                    { allowInRoom = true }, Modifier.testTag("hive-allow-room-${ask.id}"), enabled = enabled,
                ) { Text(strings.hiveAskAllowForRoom(name), color = DshThemeTokens.colors.warning) }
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
