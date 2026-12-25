package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsValueRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelAuthHeader
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelGateway
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelGatewayOff
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportDirect
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportGateway
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonConfirm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDelete
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRunning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSaveFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelRemove
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelRemoveBody
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelSwitches
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsAccount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsAdd
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsLoadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.webRefresh
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.modelChannelsUnsupported
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
fun ChannelSettings(carrier: DshCarrier, strings: L10n, onBack: () -> Unit) {
    key(carrier) {
        val channel = remember { AgentSocketChannel(carrier) }
        DisposableEffect(channel) {
            onDispose { CoroutineScope(Dispatchers.Default).launch { channel.close() } }
        }
        ModelRouteList(remember(channel) { ModelRoutes(channel) }, strings, onBack)
    }
}

@Composable
internal fun ModelRouteList(routes: ModelRoutes, strings: L10n, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<ChannelDirectory?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ChannelSummary?>(null) }
    var assignment by remember { mutableStateOf<Pair<ChannelSummary, String>?>(null) }
    var removing by remember { mutableStateOf<ChannelSummary?>(null) }

    fun execute(failure: String, closeEditor: Boolean = false, request: suspend () -> ChannelDirectory) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = request()
                ensureActive()
                data = result
                if (closeEditor) editor = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: DshRemoteException) {
                error = if (e.code == "agent-backends/unknown-op" || e.code == "agent-backends/unsupported") {
                    strings.modelChannelsUnsupported
                } else failure
            } catch (_: Exception) {
                // Never display a provider response or a URL that could contain a secret.
                error = failure
            } finally {
                busy = false
            }
        }
    }

    fun reload() = execute(strings.modelChannelsLoadFailed) { routes.load() }
    LaunchedEffect(routes) { reload() }

    DshSettingsScaffold(
        title = strings.modelChannelsTitle,
        onNavigateBack = onBack,
        backContentDescription = strings.commonBack,
        actions = { TextButton(onClick = ::reload, enabled = !busy) { Text(strings.webRefresh) } },
    ) {
        item {
            DshSettingsSection {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { message ->
                    DshSettingsRow(strings.commonRetry, subtitle = message, onClick = ::reload)
                }
                DshSettingsRow(
                    strings.modelChannelsAdd,
                    modifier = Modifier.testTag("channel-add"),
                    enabled = data != null && !busy,
                    onClick = { selected = null; error = null; editor = true },
                )
            }
        }
        val snapshot = data ?: return@DshSettingsScaffold
        snapshot.gateway?.let { gateway ->
            item(key = "channel-gateway") {
                DshSettingsSection(title = strings.channelGateway) {
                    DshSettingsValueRow(
                        title = if (gateway.running) strings.commonRunning else strings.channelGatewayOff,
                        value = if (gateway.port > 0) "${gateway.host}:${gateway.port}" else "",
                        modifier = Modifier.testTag("channel-gateway"),
                    )
                }
            }
        }
        items(snapshot.rows.size, key = { "row-" + snapshot.rows[it].id }) { index ->
            val row = snapshot.rows[index]
            val transportLabel = if (row.transport == "gateway") {
                strings.channelTransportGateway
            } else {
                strings.channelTransportDirect
            }
            val editSubtitle = buildString {
                if (row.models.isNotEmpty()) {
                    append(row.models.joinToString())
                    append(" · ")
                }
                append(transportLabel)
                if (row.authHeader.isNotBlank() && row.authHeader != "auto") {
                    append(" · ")
                    append(strings.channelAuthHeader)
                    append(": ")
                    append(row.authHeader)
                }
            }
            DshSettingsSection(title = row.name, footer = row.note.ifBlank { null }) {
                DshSettingsRow(
                    strings.commonEdit,
                    subtitle = editSubtitle,
                    modifier = Modifier.testTag("channel-edit-${row.id}"),
                    enabled = !busy,
                    onClick = { selected = row; error = null; editor = true },
                )
                snapshot.targets.forEach { (id, label) ->
                    if ((id in row.fits || id in row.uses) && id != "dsh") {
                        DshSettingsDivider()
                        DshSettingsRow(
                            label,
                            enabled = !busy,
                            trailing = { Switch(checked = id in row.uses, onCheckedChange = null) },
                            onClick = { assignment = row to id },
                        )
                    }
                }
                DshSettingsDivider()
                DshSettingsRow(
                    strings.modelChannelRemove,
                    modifier = Modifier.testTag("channel-delete-${row.id}"),
                    danger = true,
                    enabled = !busy,
                    onClick = { error = null; removing = row },
                )
            }
        }
    }

    assignment?.let { (row, id) ->
        val turnOn = id !in row.uses
        DshConfirmDialog(
            title = data?.targets?.get(id).orEmpty() + " · " + row.name,
            message = if (turnOn) strings.modelChannelSwitches else strings.modelChannelsAccount,
            confirmLabel = strings.commonConfirm,
            dismissLabel = strings.commonCancel,
            onDismiss = { assignment = null },
            onConfirm = {
                assignment = null
                execute(strings.commonSaveFailed) { routes.assign(row, id, turnOn) }
            },
        )
    }

    removing?.let { row ->
        DshConfirmDialog(
            title = "${strings.modelChannelRemove} · ${row.name}",
            message = strings.modelChannelRemoveBody,
            confirmLabel = strings.commonDelete,
            dismissLabel = strings.commonCancel,
            destructive = true,
            onDismiss = { removing = null },
            onConfirm = {
                removing = null
                execute(strings.commonSaveFailed) { routes.remove(row) }
            },
        )
    }

    if (editor) {
        val old = selected
        key(old?.id) {
            ChannelSettingsForm(
                old = old,
                routes = routes,
                strings = strings,
                busy = busy,
                error = error,
                onDismiss = { if (!busy) editor = false },
                onSave = { name, endpoints, models, key, note, transport, authHeader ->
                    execute(strings.commonSaveFailed, closeEditor = true) {
                        routes.save(
                            old = old,
                            name = name,
                            endpoints = endpoints,
                            models = models,
                            key = key,
                            note = note,
                            transport = transport,
                            authHeader = authHeader,
                        )
                    }
                },
            )
        }
    }
}
