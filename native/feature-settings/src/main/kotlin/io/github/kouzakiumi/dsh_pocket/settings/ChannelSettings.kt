package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsValueRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

@Composable
fun ChannelSettings(carrier: DshCarrier, strings: L10n, onBack: () -> Unit) =
    ChannelSettings(carrier, strings, null, onBack)

@Composable
fun ChannelSettings(carrier: DshCarrier, strings: L10n, backend: String?, onBack: () -> Unit) =
    ChannelSettings(carrier, strings, backend, onBack, engine = null)

@Composable
fun ChannelSettings(
    carrier: DshCarrier, strings: L10n, backend: String?, onBack: () -> Unit,
    engine: DshCarrier?, localKeys: SecretStore? = null, workOnly: Boolean = false,
    piModelsChanged: (suspend (String, Set<String>, Set<String>) -> Unit)? = null,
    current: () -> Boolean = { true }, onConfigurationChanged: () -> Unit = {},
) {
    key(EngineOwner(carrier), backend, engine?.let(::EngineOwner), localKeys, workOnly) {
        val live by rememberUpdatedState(current)
        val changed by rememberUpdatedState(onConfigurationChanged)
        val piChanged by rememberUpdatedState(piModelsChanged)
        val context = LocalContext.current.applicationContext
        val channel = remember { AgentSocketChannel(carrier) }
        DisposableEffect(channel) {
            val grant = agentChannelGrant(channel)
            onDispose {
                leaveChannelManager(channel, grant)
                CoroutineScope(Dispatchers.Default).launch { channel.close() }
            }
        }
        val routes = remember(channel) {
            val links = engine?.takeIf { host ->
                listOf("settings/describe", "settings/mutate", "credentials/describe", "credentials/set").all(host::allowsEndpoint)
            }?.let { ChannelProviders(it, localKeys?.let(::DeviceProviderKeys), workOnly, { live() }, { changed() }) }
            val issuer = if (localKeys != null && engine != null) LocalChannelCredentials(context.filesDir) else null
            ModelRoutes(channel, issuer, links, piModelsChanged = { provider, offered, offOnly ->
                piChanged?.invoke(provider, offered, offOnly)
            }, current = { live() })
        }
        ModelRouteList(routes, strings, backend, { live() }, onBack)
    }
}

@Composable
internal fun ModelRouteList(
    routes: ModelRoutes, strings: L10n, initial: String? = null,
    current: () -> Boolean = { true }, onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val owner by rememberUpdatedState(current)
    fun active() = scope.isActive && owner()
    var data by remember { mutableStateOf<ChannelDirectory?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ChannelSummary?>(null) }
    var assignment by remember { mutableStateOf<Pair<ChannelSummary, String>?>(null) }
    var removing by remember { mutableStateOf<ChannelSummary?>(null) }
    var filter by remember(routes, initial) { mutableStateOf(initial) }

    fun execute(failure: String, closeEditor: Boolean = false, request: suspend () -> ChannelDirectory) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = request()
                ensureActive()
                if (!active()) return@launch
                data = result
                if (closeEditor) editor = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: DshRemoteException) {
                if (!active()) return@launch
                error = if (e.code == "agent-backends/unknown-op" || e.code == "agent-backends/unsupported") {
                    strings.modelChannelsUnsupported
                } else failure
            } catch (_: Exception) {
                // Never display a provider response or a URL that could contain a secret.
                if (active()) error = failure
            } finally {
                if (active()) busy = false
            }
        }
    }

    fun reload() = execute(strings.modelChannelsLoadFailed) { routes.loadWhenReady(::active) }
    LaunchedEffect(routes) { reload() }

    DshSettingsScaffold(
        title = filter?.let { data?.targets?.get(it) }?.let { strings.channelSheetTitleOf(it.label) }
            ?: strings.modelChannelsTitle,
        onNavigateBack = onBack,
        backContentDescription = strings.commonBack,
        actions = { TextButton(onClick = ::reload, enabled = !busy) { Text(strings.webRefresh) } },
    ) {
        item {
            DshSettingsSection {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                data?.failedTargets?.takeIf { it.isNotEmpty() }?.let {
                    DshSettingsRow(strings.modelChannelGiveFailed(it.joinToString()), Modifier.testTag("channel-give-failed"))
                }
                if (data?.restartRequired == true) DshSettingsRow(strings.channelSavedRestartHint)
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
        val backend = filter?.takeIf { it in snapshot.targets }
        if (backend != null) item("channel-all") {
            DshSettingsSection {
                DshSettingsRow(strings.channelAllView, Modifier.testTag("channel-all"), onClick = { filter = null })
            }
        }
        val rows = if (backend == null) snapshot.rows else snapshot.forBackend(backend)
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
        items(rows.size, key = { "row-" + rows[it].id }) { index ->
            val row = rows[index]
            val transportLabel = if (row.transport == "gateway") {
                strings.channelTransportGateway
            } else {
                strings.channelTransportDirect
            }
            val editSubtitle = buildString {
                val aliases = (listOfNotNull(row.mapping.slots["default"]) + row.models + row.mapping.slots.values).distinct()
                if (aliases.isNotEmpty()) {
                    append(aliases.joinToString())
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
                snapshot.targets.forEach { (id, target) ->
                    if ((backend == null || backend == id) && (id in row.fits || target.uses(id, row))) {
                        val active = target.active?.let { selectedId -> snapshot.rows.find { it.id == selectedId } }
                        val used = target.uses(id, row)
                        DshSettingsDivider()
                        DshSettingsRow(
                            target.label,
                            modifier = Modifier.semantics { toggleableState = ToggleableState(used) },
                            subtitle = when {
                                target.many -> strings.modelChannelsManyHint
                                active != null -> strings.modelChannelsRunsOn(active.name)
                                target.oauth == "ok" -> strings.channelOauthSignedIn
                                target.oauth == "missing" -> strings.channelOauthMissing
                                else -> strings.channelOauthUnknown
                            },
                            enabled = !busy,
                            role = Role.Switch,
                            trailing = { DshSwitch(checked = used, onCheckedChange = null, mergeWithRowSemantics = true) },
                            onClick = { assignment = row to id },
                        )
                    }
                }
                DshSettingsDivider()
                DshSettingsRow(
                    strings.modelChannelRemove,
                    modifier = Modifier.testTag("channel-delete-${row.id}"),
                    subtitle = if (row.linkedToDsh) strings.modelChannelsDshHint + " · " + strings.channelInUse else null,
                    danger = true,
                    enabled = !busy && !row.linkedToDsh,
                    onClick = { error = null; removing = row },
                )
            }
        }
    }

    assignment?.let { (row, id) ->
        val target = data?.targets?.get(id) ?: return@let
        val turnOn = !target.uses(id, row)
        DshConfirmDialog(
            title = target.label + " · " + row.name,
            message = if (turnOn) strings.modelChannelSwitches else strings.modelChannelsAccount,
            confirmLabel = strings.commonConfirm,
            dismissLabel = strings.commonCancel,
            onDismiss = { assignment = null },
            onConfirm = {
                assignment = null
                val before = data ?: return@DshConfirmDialog
                execute(strings.commonSaveFailed) {
                    val change = routes.assign(row, id, turnOn, before)
                    change.directory.copy(restartRequired = change.restartRequired)
                }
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
                others = data?.rows.orEmpty().filter { it.id != old?.id },
                targets = data?.targets.orEmpty(),
                routes = routes,
                strings = strings,
                busy = busy,
                error = error,
                onDismiss = { if (!busy) editor = false },
                onSave = { draft ->
                    execute(strings.commonSaveFailed, closeEditor = true) {
                        routes.save(
                            old = old,
                            name = draft.name,
                            endpoints = draft.endpoints,
                            models = draft.models,
                            key = draft.key,
                            note = draft.note,
                            transport = draft.transport,
                            authHeader = draft.authHeader,
                            mapping = draft.mapping,
                            options = draft.options,
                            users = draft.users,
                        )
                    }
                },
            )
        }
    }
}
