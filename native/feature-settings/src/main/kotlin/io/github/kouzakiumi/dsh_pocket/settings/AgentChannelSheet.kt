package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import android.widget.Toast
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*

private class ChannelChoice(val row: ChannelSummary, val sessions: List<AgentLiveSession>)

@Composable
fun AgentChannelSheet(
    carrier: DshCarrier, strings: L10n, backend: String, current: () -> Boolean,
    onManage: () -> Unit, onSwitched: () -> Unit, onDismiss: () -> Unit,
    onRestart: (List<AgentLiveSession>, String) -> Unit, onLogin: (() -> Unit)?,
) {
    key(EngineOwner(carrier), backend) {
        val channel = remember { AgentSocketChannel(carrier) }
        DisposableEffect(channel) {
            onDispose { CoroutineScope(Dispatchers.Default).launch { channel.close() } }
        }
        AgentChannelChoices(remember(channel) { ModelRoutes(channel) }, strings, backend, current,
            onManage, onSwitched, onDismiss, onRestart, onLogin)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentChannelChoices(
    routes: ModelRoutes, s: L10n, backend: String, current: () -> Boolean,
    onManage: () -> Unit, onSwitched: () -> Unit, onDismiss: () -> Unit,
    onRestart: ((List<AgentLiveSession>, String) -> Unit)? = null, onLogin: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val live by rememberUpdatedState(current)
    val changed by rememberUpdatedState(onSwitched)
    var revision by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<ChannelDirectory?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val restart by rememberUpdatedState(onRestart)
    var pending by remember { mutableStateOf<ChannelChoice?>(null) }
    var busy by remember { mutableStateOf(false) }
    var stale by remember { mutableStateOf(false) }
    var updated by remember { mutableStateOf(false) }
    fun active() = scope.isActive && live()
    LaunchedEffect(routes, revision) {
        if (!active()) return@LaunchedEffect
        data = null
        error = null
        stale = false
        try {
            val fresh = routes.loadWhenReady(::active)
            if (active()) data = fresh
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (active()) error = if (failure is DshRemoteException &&
                failure.code in setOf("agent-backends/unknown-op", "agent-backends/unsupported"))
                s.modelChannelsUnsupported else s.modelChannelsLoadFailed
        }
    }
    val snapshot = data
    val target = snapshot?.targets?.get(backend)
    fun choose(row: ChannelSummary) {
        if (busy || stale || pending != null || !active() || data !== snapshot || target == null) return
        busy = true
        error = null
        scope.launch {
            try {
                val sessions = if (restart == null) emptyList() else
                    routes.restartCandidates(row, backend, target, s.locale.tag)
                if (active() && data === snapshot) pending = ChannelChoice(row, sessions)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (active()) error = s.modelChannelsLoadFailed
            } finally { busy = false }
        }
    }
    val canDismiss by rememberUpdatedState(!busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true, confirmValueChange = { canDismiss || it != SheetValue.Hidden },
    )
    DshBottomSheet(
        onDismissRequest = { if (!busy) { if (updated && active()) changed() else onDismiss() } },
        sheetState = sheetState,
        modifier = Modifier.testTag("agent-channel-sheet"),
        title = target?.let { s.channelSheetTitleOf(it.label) } ?: s.channelSheetTitle,
        closeContentDescription = s.commonClose,
    ) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(DshSpace.md)) {
            val message = error
            if (busy || snapshot == null && message == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter))
            if (message != null) DshSheetGroup {
                DshSettingsRow(s.commonRetry, subtitle = message, onClick = {
                    if (!busy && active()) revision++
                })
            }
            if (snapshot != null && target == null) Text(s.modelChannelsUnsupported, Modifier.padding(horizontal = DshSheetGutter))
            if (snapshot != null && target != null) {
                val choices = snapshot.forBackend(backend)
                val assigned = choices.singleOrNull { target.uses(backend, it) }
                val official = !target.many && assigned == null && target.active == null
                DshSheetGroup(title = s.channelOfficialGroup) {
                    val status = when (target.oauth) {
                        "ok" -> s.channelOauthSignedIn
                        "missing" -> s.channelOauthMissing
                        else -> s.channelOauthUnknown
                    }
                    DshSettingsRow(s.channelOfficialTitle, Modifier.testTag("channel-official")
                        .semantics { if (!target.many) selected = official }, subtitle = status,
                        value = if (official) s.channelInUse else null,
                        enabled = !busy && !stale, onClick = when {
                            !target.many && assigned != null -> ({ choose(assigned) })
                            onLogin != null && (target.many || target.oauth == "missing") ->
                                ({ if (!busy && active()) onLogin() })
                            else -> null
                        })
                }
                if (choices.isNotEmpty()) DshSheetGroup(title = s.channelCustomGroup) {
                    choices.forEachIndexed { index, row ->
                        if (index > 0) DshSettingsDivider()
                        val used = target.uses(backend, row)
                        val transport = if (row.transport == "gateway") s.channelTransportGateway else s.channelTransportDirect
                        DshSettingsRow(row.name, Modifier.testTag("channel-choice-${row.id}").semantics {
                            if (target.many) toggleableState = ToggleableState(used) else selected = used
                        }, role = if (target.many) Role.Switch else Role.RadioButton,
                            subtitle = listOf(transport, row.note).filter { it.isNotBlank() }.joinToString(" · "),
                            enabled = !busy && !stale && (!used || target.many),
                            trailing = {
                                if (target.many) DshSwitch(used, null, mergeWithRowSemantics = true)
                                else RadioButton(used, null)
                            }, onClick = { choose(row) })
                    }
                }
            }
            TextButton({ if (!busy && active()) onManage() },
                Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter).testTag("channel-sheet-manage"),
                enabled = !busy) { Text(s.channelManage) }
        }
    }
    val choice = pending
    if (choice != null && snapshot != null && target != null) {
        val row = choice.row
        val enable = !target.uses(backend, row)
        val name = if (enable || target.many) row.name else s.channelOfficial
        var working by remember(choice) { mutableStateOf(false) }
        fun apply(restartNow: Boolean) {
            if (busy || stale || pending !== choice || !active() || data !== snapshot) return
            pending = null
            busy = true
            error = null
            scope.launch {
                try {
                    val result = routes.assign(row, backend, enable, snapshot, ::active)
                    if (active()) {
                        val wake = restart
                        if (restartNow && result.restartRequired && !result.hot && wake != null) {
                            wake(choice.sessions, name)
                        } else {
                            val notice = if (result.hot) s.channelSwitchedHot(name) else s.channelSwitchedNewChats(name)
                            Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
                            if (target.many) {
                                updated = true
                                data = result.directory
                            } else changed()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (active()) {
                        stale = true
                        error = s.commonSaveFailed
                    }
                } finally { busy = false }
            }
        }
        if (working) DshConfirmDialog(
            title = if (choice.sessions.size == 1) s.agentLiveEndTitle else s.agentLiveEndAllTitle(choice.sessions.size.toLong()),
            message = s.agentLiveEndBody, destructive = true,
            confirmLabel = s.agentLiveEnd, dismissLabel = s.commonCancel,
            onDismiss = { pending = null }, onConfirm = { apply(true) },
        ) else if (choice.sessions.isNotEmpty()) AlertDialog(
            title = { Text(s.channelRestartTitle) },
            text = { Text(s.channelRestartBody(target.label, name)) },
            shape = DshThemeTokens.style.groupShape(),
            containerColor = DshThemeTokens.surfaces.sheet.fallbackFill,
            tonalElevation = 0.dp,
            onDismissRequest = { pending = null },
            dismissButton = { TextButton({ apply(false) }) { Text(s.channelRestartLater) } },
            confirmButton = {
                Button({
                    if (choice.sessions.any { it.status == "running" }) working = true else apply(true)
                }, shape = DshShapeTokens.radiusMd) { Text(s.channelRestartNow) }
            },
        ) else DshConfirmDialog(
            title = "${target.label} · $name",
            message = if (enable) s.modelChannelSwitches else s.modelChannelsAccount,
            confirmLabel = s.commonConfirm, dismissLabel = s.commonCancel,
            onDismiss = { pending = null }, onConfirm = { apply(false) },
        )
    }
}
