package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeGoalActivation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

@Composable
fun SessionProgressPage(
    carrier: DshCarrier,
    sessionId: String,
    strings: L10n,
    onBack: () -> Unit,
    running: Boolean,
    embedded: NativeChatProgress? = null,
    activation: NativeGoalActivation? = null,
    current: () -> Boolean,
) {
    key(PresetOwnerKey(carrier), sessionId) {
        val owner by rememberUpdatedState(current)
        val host = remember { PresetHost(carrier) { owner() } }
        val client = remember { SessionProgressClient(host, sessionId) }
        DisposableEffect(host) { onDispose { host.retire() } }
        // The shell also invalidates current when this route is already leaving.
        if (host.live()) ProgressContent(client, strings, onBack, running, embedded, activation)
    }
}

internal enum class GoalDialog { Actions, Edit, Clear }

/** A detail tab already has the session bar and its back action. */
@Composable
internal fun SessionDetailList(
    title: String, modifier: Modifier, back: () -> Unit, backLabel: String, embedded: Boolean,
    content: LazyListScope.() -> Unit,
) {
    if (embedded) LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(DshSettingsMetrics.groupGap), content = content)
    else DshSettingsScaffold(title, modifier, onNavigateBack = back, backContentDescription = backLabel, content = content)
}

@Composable
private fun ProgressContent(
    client: SessionProgressClient, s: L10n, back: () -> Unit, running: Boolean,
    embedded: NativeChatProgress?, activation: NativeGoalActivation?,
) {
    val scope = rememberCoroutineScope()
    val reads = remember { Channel<Unit>(Channel.CONFLATED) }
    var state by remember { mutableStateOf<SessionProgress?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var watchFailed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var actionFailure by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<GoalDialog?>(null) }
    var opened by remember { mutableStateOf<ProgressGoal?>(null) }

    // The standalone page suspends the reader. In a tab the existing reader supplies invalidations.
    LaunchedEffect(running, attempt, embedded?.goal, embedded?.planActive, embedded?.planPending,
        embedded?.todos, activation) { reads.trySend(Unit) }
    if (embedded == null) LaunchedEffect(attempt) {
        try {
            client.watch { reads.trySend(Unit) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            watchFailed = true
        }
    }
    LaunchedEffect(client) {
        for (ignored in reads) {
            try {
                val refreshed = client.read()
                if (dialog != null && refreshed.goal?.ref != opened?.ref) {
                    dialog = null
                    actionFailure = s.stateGoalStale
                }
                state = refreshed
                failure = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                dialog = null
                failure = error.progressMessage(s)
            }
        }
    }

    fun apply(shown: ProgressGoal, action: GoalAction, input: String = "") {
        if (busy || failure != null || shown.ref == null || shown.ref != state?.goal?.ref || !client.writable) return
        busy = true
        dialog = null
        actionFailure = null
        scope.launch {
            try {
                state = client.change(shown, action, input)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                actionFailure = error.progressMessage(s, action)
                // Refresh a stale revision or an uncertain result. Never replay the mutation.
                reads.trySend(Unit)
            } finally {
                busy = false
            }
        }
    }

    val value = remember(state, embedded?.todos) { state?.withLoggedTodos(embedded) }
    val goal = value?.goal
    SessionDetailList(s.catalogPlanGoal, Modifier.testTag("session-progress"), back, s.commonBack, embedded != null) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (failure != null || watchFailed) item {
            DshSettingsSection {
                DshSettingsRow(
                    s.commonRetry, Modifier.testTag("progress-retry"),
                    subtitle = failure ?: s.commonFailedTryAgain,
                    enabled = !busy, onClick = {
                        watchFailed = false
                        failure = null
                        attempt++
                    },
                )
            }
        }
        actionFailure?.let { notice ->
            item { Text(notice, Modifier.padding(horizontal = 16.dp), color = DshThemeTokens.colors.danger) }
        }
        if (value == null) {
            if (failure == null) item { DshSettingsSection { DshSettingsRow(s.stateLoading) } }
            return@SessionDetailList
        }
        if (value.empty) item {
            DshSettingsSection { DshSettingsRow(s.hubSessionNoGoal, subtitle = s.hubSessionGoalHint) }
        }
        if (goal != null) item {
            DshSettingsSection(title = s.hubSessionGoal) {
                val phase = goal.blockedReason?.let { s.hubSessionBlockedReason(it) } ?: goal.status(s)
                val rounds = goal.maxRounds?.let { s.hubSessionTurnOf(goal.rounds, it) } ?: s.hubSessionTurn(goal.rounds)
                DshSettingsRow(
                    goal.objective.ifBlank { s.hubSessionGoal }, Modifier.testTag("progress-goal"),
                    subtitle = "$phase · $rounds",
                    enabled = !busy && failure == null,
                    onClick = if (!goal.editable) null else ({
                        opened = goal
                        dialog = GoalDialog.Actions
                    }),
                )
            }
        }
        if (value.planActive || value.planPending) item {
            DshSettingsSection {
                DshSettingsRow(
                    if (value.planActive) s.hubSessionPlanMode else s.hubSessionPlanSwitching,
                    subtitle = if (value.planActive) s.hubSessionPlanHint else null,
                )
            }
        }
        if (value.todos.isNotEmpty()) item {
            DshSettingsSection {
                DshSettingsRow(s.hubSessionTodos + " · " + value.done + "/" + value.todos.size)
                LinearProgressIndicator(
                    progress = { value.done.toFloat() / value.todos.size },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
                value.todos.forEach { todo ->
                    DshSettingsDivider()
                    DshSettingsRow(todo.content.ifBlank { "—" }, subtitle = when (todo.status) {
                        "completed" -> s.commonCompleted
                        "in_progress" -> s.commonInProgress
                        else -> s.hubSessionNotStarted
                    })
                }
            }
        }
    }

    if (goal == null || goal.ref != opened?.ref || !goal.editable) return
    ProgressGoalDialog(s, goal, dialog, !busy && client.writable, { dialog = it }) { action, text ->
        apply(goal, action, text)
    }
}

@Composable
internal fun ProgressGoalDialog(
    s: L10n, goal: ProgressGoal, dialog: GoalDialog?, enabled: Boolean,
    show: (GoalDialog?) -> Unit, apply: (GoalAction, String) -> Unit,
) {
    when (dialog) {
        GoalDialog.Actions -> GoalSheet(s, goal, enabled, close = { show(null) }) { action ->
            when (action) {
                GoalAction.Edit -> show(GoalDialog.Edit)
                GoalAction.Clear -> show(GoalDialog.Clear)
                else -> apply(action, "")
            }
        }
        GoalDialog.Edit -> GoalEditor(s, goal.objective, close = { show(null) }) { apply(GoalAction.Edit, it) }
        GoalDialog.Clear -> DshConfirmDialog(
            s.chatClearGoalTitle, goal.objective, s.commonClear, s.commonCancel,
            onConfirm = { apply(GoalAction.Clear, "") }, onDismiss = { show(null) }, destructive = true,
        )
        null -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoalSheet(
    s: L10n,
    goal: ProgressGoal,
    enabled: Boolean,
    close: () -> Unit,
    choose: (GoalAction) -> Unit,
) {
    DshBottomSheet(close, title = s.chatGoal) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = DshSheetGutter).padding(bottom = 16.dp)) {
                Text(goal.objective, fontSize = 15.sp, lineHeight = 24.sp)
                Spacer(Modifier.height(8.dp))
                val rounds = when {
                    goal.rounds <= 0 -> ""
                    goal.maxRounds != null && goal.maxRounds > 0 -> " · " + s.chatGoalRoundLimit(goal.rounds, goal.maxRounds)
                    else -> " · " + s.chatGoalRound(goal.rounds)
                }
                Text(goal.status(s) + rounds, style = MaterialTheme.typography.bodySmall)
                goal.blockedReason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            DshSheetGroup {
                DshSettingsRow(s.chatEditGoal, enabled = enabled, showChevron = false,
                    onClick = { choose(GoalAction.Edit) })
                if (goal.allows(GoalAction.Pause)) {
                    DshSettingsDivider()
                    DshSettingsRow(s.chatPauseGoal, subtitle = s.chatPauseGoalHint, enabled = enabled,
                        showChevron = false, onClick = { choose(GoalAction.Pause) })
                }
                if (goal.allows(GoalAction.Resume)) {
                    DshSettingsDivider()
                    DshSettingsRow(s.chatResumeGoal, subtitle = s.chatResumeGoalHint, enabled = enabled,
                        showChevron = false, onClick = { choose(GoalAction.Resume) })
                }
                DshSettingsDivider()
                DshSettingsRow(s.chatClearGoal, danger = true, enabled = enabled, showChevron = false,
                    onClick = { choose(GoalAction.Clear) })
            }
        }
    }
}

@Composable
private fun GoalEditor(s: L10n, initial: String, close: () -> Unit, save: (String) -> Unit) {
    var value by remember(initial) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val text = value.text.trim()
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(s.chatEditGoal, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value, { value = it },
                    Modifier.fillMaxWidth().focusRequester(focus).testTag("progress-objective"),
                    minLines = 2, maxLines = 6, placeholder = { Text(s.chatGoalHint) },
                )
            }
            LaunchedEffect(focus) { focus.requestFocus() }
        },
        dismissButton = { TextButton(onClick = close) { Text(s.commonCancel) } },
        confirmButton = {
            Button(onClick = { save(text) }, enabled = text.isNotEmpty() && text != initial.trim()) { Text(s.commonSave) }
        },
    )
}
