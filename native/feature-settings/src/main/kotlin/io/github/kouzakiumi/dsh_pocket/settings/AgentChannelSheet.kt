package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import android.widget.Toast
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*

@Composable
fun AgentChannelSheet(
    carrier: DshCarrier, strings: L10n, backend: String, current: () -> Boolean,
    onManage: () -> Unit, onSwitched: () -> Unit, onDismiss: () -> Unit,
) {
    key(EngineOwner(carrier), backend) {
        val channel = remember { AgentSocketChannel(carrier) }
        DisposableEffect(channel) {
            onDispose { CoroutineScope(Dispatchers.Default).launch { channel.close() } }
        }
        AgentChannelChoices(remember(channel) { ModelRoutes(channel) }, strings, backend, current,
            onManage, onSwitched, onDismiss)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentChannelChoices(
    routes: ModelRoutes, s: L10n, backend: String, current: () -> Boolean,
    onManage: () -> Unit, onSwitched: () -> Unit, onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val live by rememberUpdatedState(current)
    val changed by rememberUpdatedState(onSwitched)
    var revision by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<ChannelDirectory?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<ChannelSummary?>(null) }
    var busy by remember { mutableStateOf(false) }
    var updated by remember { mutableStateOf(false) }
    fun active() = scope.isActive && live()
    LaunchedEffect(routes, revision) {
        if (!active()) return@LaunchedEffect
        data = null
        error = null
        try {
            val fresh = routes.load()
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
        if (!busy && pending == null && active() && data === snapshot) pending = row
    }
    DshBottomSheet(
        onDismissRequest = { if (updated && active()) changed() else onDismiss() },
        modifier = Modifier.testTag("agent-channel-sheet"),
        title = target?.let { s.channelSheetTitleOf(it.label) } ?: s.channelSheetTitle,
        closeContentDescription = s.commonClose,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            val message = error
            if (busy || snapshot == null && message == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message != null) DshSettingsRow(s.commonRetry, subtitle = message, onClick = {
                if (!busy && active()) revision++
            })
            if (snapshot != null && target == null) Text(s.modelChannelsUnsupported)
            if (snapshot != null && target != null) {
                val choices = snapshot.forBackend(backend)
                val selected = choices.singleOrNull { backend in it.uses }
                DshSettingsSection(title = s.channelOfficialGroup) {
                    val status = when (target.oauth) {
                        "ok" -> s.channelOauthSignedIn
                        "missing" -> s.channelOauthMissing
                        else -> s.channelOauthUnknown
                    }
                    DshSettingsRow(s.channelOfficialTitle, Modifier.testTag("channel-official"), subtitle = status,
                        value = if (!target.many && selected == null && target.active == null) s.channelInUse else null,
                        enabled = !busy, onClick = if (!target.many && selected != null) ({ choose(selected) }) else null)
                }
                if (choices.isNotEmpty()) DshSettingsSection(title = s.channelCustomGroup) {
                    choices.forEach { row ->
                        val used = backend in row.uses
                        val transport = if (row.transport == "gateway") s.channelTransportGateway else s.channelTransportDirect
                        DshSettingsRow(row.name, Modifier.testTag("channel-choice-${row.id}"),
                            subtitle = listOf(transport, row.note).filter { it.isNotBlank() }.joinToString(" · "),
                            enabled = !busy && (!used || target.many),
                            trailing = {
                                if (target.many) Switch(used, null)
                                else RadioButton(used, null)
                            }, onClick = { choose(row) })
                    }
                }
            }
            TextButton({ if (!busy && active()) onManage() },
                Modifier.fillMaxWidth().testTag("channel-sheet-manage"), enabled = !busy) { Text(s.channelManage) }
        }
    }
    val row = pending
    if (row != null && snapshot != null && target != null) {
        val enable = backend !in row.uses
        val name = if (enable || target.many) row.name else s.channelOfficial
        DshConfirmDialog(
            title = "${target.label} · $name",
            message = if (enable) s.modelChannelSwitches else s.modelChannelsAccount,
            confirmLabel = s.commonConfirm, dismissLabel = s.commonCancel,
            onDismiss = { pending = null },
            onConfirm = {
                if (!busy && pending === row && active() && data === snapshot) {
                    pending = null
                    busy = true
                    scope.launch {
                        try {
                            val result = routes.assign(row, backend, enable, snapshot, ::active)
                            if (active()) {
                                val notice = if (result.hot) s.channelSwitchedHot(name) else s.channelSwitchedNewChats(name)
                                Toast.makeText(context, notice, Toast.LENGTH_LONG).show()
                                if (target.many) {
                                    updated = true
                                    data = result.directory
                                } else changed()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (active()) {
                                data = null
                                error = s.commonSaveFailed
                            }
                        } finally { busy = false }
                    }
                }
            },
        )
    }
}
