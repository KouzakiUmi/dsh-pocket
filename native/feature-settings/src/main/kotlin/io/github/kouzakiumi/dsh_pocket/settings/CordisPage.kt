package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.kouzakiumi.dsh_pocket.chat.LocalHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

private class CordisVisit(val id: CordisId)

@Composable
fun CordisPage(
    carrier: DshCarrier, sessionId: String?, strings: L10n, onBack: () -> Unit, current: () -> Boolean,
    host: PluginWebHost?, local: Boolean, relay: Boolean, refreshKey: Long = 0L,
) {
    key(PresetOwnerKey(carrier), sessionId, host, local, relay) {
        CordisPageBody(carrier, sessionId, strings, onBack, current, host, local, relay, refreshKey)
    }
}

@Composable
private fun CordisPageBody(
    carrier: DshCarrier, sessionId: String?, strings: L10n, onBack: () -> Unit, current: () -> Boolean,
    host: PluginWebHost?, local: Boolean, relay: Boolean, refreshKey: Long,
) {
    val owner by rememberUpdatedState(current)
    val source = remember { PresetHost(carrier) { owner() } }
    DisposableEffect(source) { onDispose { source.retire() } }
    if (!source.live()) {
        LaunchedEffect(source) { onBack() }
        return
    }
    val client = remember { CordisClient(source, relay) }
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(emptyList<CordisPlugin>()) }
    var loading by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<CordisVisit?>(null) }
    var web by remember { mutableStateOf<CordisVisit?>(null) }
    var busy by remember { mutableStateOf<CordisAction?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val revision by rememberUpdatedState(refreshKey)
    var readRevision by remember { mutableLongStateOf(refreshKey) }

    fun refresh() {
        if (!source.live() || loading || busy != null || !client.supported || web != null) return
        loading = true
        readRevision = revision
        scope.launch {
            try {
                val inventory = client.inventory()
                rows = inventory
                loaded = true
                failed = false
                if (selection != null && inventory.none { it.id == selection?.id }) {
                    selection = null
                    notice = strings.catalogCordisPluginGone
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isActive && source.live()) failed = true
            } finally {
                if (isActive && source.live()) {
                    loading = false
                    loaded = true
                }
            }
        }
    }
    LifecycleStartEffect(source) {
        refresh()
        onStopOrDispose { }
    }
    // A change arriving during an inventory read needs one more read once it finishes.
    LaunchedEffect(refreshKey, busy, loading, web) {
        if (readRevision != refreshKey) refresh()
    }
    val page = web
    if (page != null) {
        fun closeWeb() {
            if (web !== page) return
            web = null
            refresh()
        }
        BackHandler(onBack = ::closeWeb)
        SessionWeb(host, page.id.session, local, relay, strings, current = { web === page && source.live() },
            onClose = ::closeWeb, cordis = true)
        return
    }

    BackHandler(onBack = onBack)
    CordisInventory(strings, client.supported, sessionId, rows, loading, loaded, failed,
        if (selection == null) notice else null, onBack, ::refresh) { plugin ->
        if (selection == null && busy == null && !loading && source.live() && plugin in rows) {
            notice = null
            selection = CordisVisit(plugin.id)
        }
    }
    val visit = selection ?: return
    val plugin = rows.singleOrNull { it.id == visit.id } ?: return
    var titles by remember(visit) { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(visit) {
        // Session metadata is optional. Keep the plugin usable without it.
        val loaded = try {
            client.titles { selection === visit }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
        if (isActive && selection === visit && source.live()) titles = loaded
    }
    fun active() = selection === visit && web == null && !loading && source.live() && plugin in rows
    key(visit) {
        CordisSheet(strings, plugin, titles[visit.id.session], client, loading, busy, notice,
            onDismiss = {
                if (selection === visit) {
                    selection = null
                    notice = null
                }
            },
            onWeb = { if (active() && busy == null) web = CordisVisit(visit.id) },
            island = {
                if (host != null && !relay) CordisIslandSeat(plugin, host, local, strings) {
                    source.live() && selection === visit && web == null && plugin in rows
                }
            },
            onAction = { action ->
                if (active() && busy == null) {
                    busy = action
                    notice = null
                    scope.launch {
                        try {
                            val changed = client.change(plugin, action, ::active)
                            if (active()) {
                                if (!changed) notice = strings.catalogCordisPluginGone
                                else if (action == CordisAction.Remove) {
                                    selection = null
                                    notice = strings.catalogCordisRemoved
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            if (active()) notice = if (action == CordisAction.Stop) strings.catalogCordisStopFailed
                                else strings.catalogCordisRemoveFailed
                        } finally {
                            busy = null
                            refresh()
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun CordisInventory(
    s: L10n, supported: Boolean, session: String?, rows: List<CordisPlugin>, loading: Boolean, loaded: Boolean,
    failed: Boolean, notice: String?, back: () -> Unit, reload: () -> Unit, select: (CordisPlugin) -> Unit,
) {
    val groups = remember(rows, session) { cordisGroups(rows, session) }
    DshSettingsScaffold("Cordis", onNavigateBack = back, backContentDescription = s.commonBack,
        actions = { if (supported) TextButton(onClick = reload, enabled = !loading) { Text(s.pluginsRefresh) } }) {
        item {
            Text(s.featuresCordisSubtitle, Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = DshThemeTokens.colors.textTertiary)
            if (notice != null) Text(notice, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            if (loading || !loaded && supported && !failed) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!supported) DshSettingsSection {
                DshSettingsRow(s.featuresCordisUnavailable, subtitle = s.featuresCordisRemoteUnavailable)
            } else if (failed) DshSettingsSection {
                DshSettingsRow(s.featuresCordisReadFailed, value = s.commonRetry, enabled = !loading, onClick = reload)
            } else if (loaded && rows.isEmpty() && !loading) DshSettingsSection {
                DshSettingsRow(s.featuresCordisEmpty, subtitle = s.featuresCordisEmptyHint)
            }
        }
        groups.forEachIndexed { index, group ->
            item {
                if (index > 0) Spacer(Modifier.height(24.dp))
                DshSettingsSection(title = when {
                    groups.size == 1 -> null
                    index == 0 -> s.featuresCurrentChat
                    else -> s.featuresOtherChats
                }) {
                    group.forEach { plugin ->
                        val colors = DshThemeTokens.colors
                        val tone = when (plugin.status) {
                            CordisStatus.Failed -> colors.danger
                            CordisStatus.Pending -> colors.warning
                            CordisStatus.Starting -> MaterialTheme.colorScheme.primary
                            CordisStatus.Running -> colors.success
                            CordisStatus.Idle -> colors.textTertiary
                        }
                        DshSettingsRow(plugin.name, subtitle = plugin.shown?.purpose?.ifBlank { null },
                            leading = { Box(Modifier.size(8.dp).background(tone, CircleShape)) },
                            value = plugin.status.label(s), enabled = !loading, onClick = { select(plugin) })
                    }
                }
            }
        }
    }
}

/** A Cordis sheet still has its explicit web entry when this particular dynamic
 * owner has no renderable region or when the renderer cannot start. */
@Composable
private fun CordisIslandSeat(
    plugin: CordisPlugin, host: PluginWebHost, local: Boolean, strings: L10n, current: () -> Boolean,
) {
    val views = PluginWebHost.views ?: return
    val owner by rememberUpdatedState(current)
    val seats = PluginSeats(LocalHostUiConfig.current.seats)
    var seat by remember(host, plugin, seats) { mutableStateOf<PluginIsland?>(null) }
    LaunchedEffect(host, plugin, seats) {
        try {
            val inventory = host.pluginInventory(local) { owner() }
            if (inventory != null && owner()) seat = plugin.island(inventory, seats)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (isActive && owner()) seat = null
        }
    }
    val spec = seat ?: return
    val height = (LocalConfiguration.current.screenHeightDp * .4f).coerceIn(240f, 360f).dp
    Surface(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(height), shape = MaterialTheme.shapes.large) {
        PluginWebFrame(host, views, null, spec.session, local, strings, current,
            island = spec, onIslandFailure = { seat = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CordisSheet(
    s: L10n, plugin: CordisPlugin, title: String?, client: CordisClient, loading: Boolean,
    busy: CordisAction?, notice: String?, onDismiss: () -> Unit, onWeb: () -> Unit, onAction: (CordisAction) -> Unit,
    island: @Composable () -> Unit,
) {
    val versions = plugin.packages.size.toLong()
    var confirm by remember(plugin) { mutableStateOf<Any?>(null) }
    val idle = busy == null && !loading
    DshBottomSheet(onDismissRequest = onDismiss, title = plugin.name, closeContentDescription = s.commonClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val inset = Modifier.padding(horizontal = 20.dp)
            plugin.shown?.purpose?.takeIf { it.isNotBlank() }?.let {
                Text(it, inset, style = MaterialTheme.typography.bodyMedium)
            }
            plugin.failure?.let { error ->
                var details by remember(error) { mutableStateOf(false) }
                Row(inset, verticalAlignment = Alignment.CenterVertically) {
                    Text(error.label(s), Modifier.weight(1f), color = DshThemeTokens.colors.danger)
                    if (error.message != null) TextButton(onClick = { details = !details }) {
                        Text(if (details) s.commonCollapse else s.commonDetails)
                    }
                }
                if (details && error.message != null) SelectionContainer(inset) {
                    Text(error.message, style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall))
                }
            }
            DshSheetGroup {
                DshSettingsRow(s.commonStatus, value = plugin.status.label(s))
                DshSettingsRow(s.catalogCordisChat, value = title?.takeIf { it.isNotBlank() } ?: s.commonUntitledChat)
                if (versions > 1) DshSettingsRow(s.commonVersion, value = s.catalogCordisVersionCount(versions))
                plugin.shown?.let { DshSettingsRow(s.catalogCordisMakeup, value = it.makeup(s)) }
            }
            island()
            Column(inset, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onWeb, enabled = idle, modifier = Modifier.fillMaxWidth()) { Text(s.commonOpenInWeb) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { onAction(CordisAction.Stop) }, modifier = Modifier.weight(1f),
                        enabled = idle && plugin.running && client.allows(CordisAction.Stop)) {
                        Text(if (busy == CordisAction.Stop) s.catalogCordisStopping else s.commonStop)
                    }
                    OutlinedButton(onClick = { confirm = Any() }, modifier = Modifier.weight(1f),
                        enabled = idle && client.allows(CordisAction.Remove)) {
                        Text(if (busy == CordisAction.Remove) s.catalogCordisRemoving else s.catalogCordisRemove)
                    }
                }
                if (notice != null) Text(notice, color = DshThemeTokens.colors.danger)
            }
        }
    }
    val token = confirm ?: return
    DshConfirmDialog(
        title = s.catalogCordisRemoveTitle(plugin.name),
        message = if (versions > 1) s.catalogCordisRemoveVersions(versions) else s.catalogCordisRemoveOne,
        confirmLabel = s.catalogCordisRemove, dismissLabel = s.commonCancel,
        onConfirm = {
            if (confirm === token) {
                confirm = null
                onAction(CordisAction.Remove)
            }
        },
        onDismiss = { if (confirm === token) confirm = null },
        destructive = true, modifier = Modifier.testTag("cordis-confirm"),
    )
}
