package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import androidx.compose.material3.*
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import io.github.kouzakiumi.dsh_pocket.settings.AgentEnginePickerRows
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.relay.*
import io.github.kouzakiumi.dsh_pocket.settings.DevicesPage
import io.github.kouzakiumi.dsh_pocket.settings.rememberDevicesAvailable
import io.github.kouzakiumi.dsh_pocket.ssh.SshBookmark
import io.github.kouzakiumi.dsh_pocket.ssh.sshBookmarks
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.computer.ComputerSettings
import io.github.kouzakiumi.dsh_pocket.computer.ComputerBookmark
import io.github.kouzakiumi.dsh_pocket.computer.computerBookmarks
import io.github.kouzakiumi.dsh_pocket.computer.agentCarrier
import io.github.kouzakiumi.dsh_pocket.hive.HiveEntryMarks
import io.github.kouzakiumi.dsh_pocket.hive.LocalHiveNetwork
import io.github.kouzakiumi.dsh_pocket.hive.entryStatus
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.ssh.SshSettings

private enum class Destination { SSH, COMPUTER, RELAY, LOCAL, BACKUP, CONSOLE, DEVICES }

internal fun ShellEntry.opensRemote() = this is ShellEntry.Pairing || this == ShellEntry.RelaySwitch ||
    (this is ShellEntry.Page && page == ShellPage.Remote)

/** An external link can only present the computer's own consent UI. No credentials in a route. */
@Composable
internal fun RemoteHostPicker(
    strings: L10n,
    model: ChatHostModel,
    source: DshCarrier?,
    offer: ShellEntry.Pairing?,
    reopenRelay: Boolean = false,
    previous: RemoteProfile? = null,
    onAccepted: () -> Unit = {},
    addSsh: Boolean = false,
    switcher: HostSwitcher? = null,
    focus: String? = null,
    onBack: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val initial = when {
        addSsh -> Destination.SSH
        offer != null -> Destination.COMPUTER
        reopenRelay -> Destination.RELAY
        previous?.kind == "ssh" -> Destination.SSH
        previous?.kind == "computer" -> Destination.COMPUTER
        previous?.kind == "relay" -> Destination.RELAY
        else -> null
    }
    var page by remember(source, offer) { mutableStateOf(if (source == null || addSsh) initial else null) }
    var confirm by remember(source, offer) { mutableStateOf(if (source == null || addSsh) null else initial) }
    var initialId by remember(source, offer) { mutableStateOf(previous?.id.takeIf { source == null && offer == null && !reopenRelay }) }
    var editingHost by remember(source, offer) { mutableStateOf(addSsh) }
    var attempted by remember(source) { mutableStateOf(false) }
    if (source != null) LifecycleStartEffect(model, source) {
        onStopOrDispose { model.cancelSwitch(source) }
    }

    fun active() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && model.carrier === source
    fun takeLogin(destination: Destination, current: Boolean, create: () -> ChatConnection): Boolean {
        if (!current || !active() || page != destination || model.connecting) return false
        attempted = true
        val accepted = model.connectRemote(source, create)
        if (accepted) {
            page = null
            onAccepted()
        }
        return accepted
    }
    fun choose(target: Destination, id: String? = null, edit: Boolean = false) {
        if (!active() || model.connecting) return
        val selected = model.remoteProfile
        if (!edit && id != null && id == selected?.id && target.name.equals(selected.kind, ignoreCase = true)) {
            onBack()
            return
        }
        initialId = id
        editingHost = edit
        if (source == null || edit) page = target else confirm = target
    }
    fun leavePage() {
        initialId = null
        editingHost = false
        if (addSsh || offer != null) onBack() else page = null
    }
    BackHandler {
        when {
            model.connecting -> Unit
            page != null -> leavePage()
            else -> onBack()
        }
    }
    val proposed = confirm
    if (proposed != null) DshConfirmDialog(
        title = strings.remoteSwitchHost,
        message = if (proposed == Destination.RELAY && model.relayHost) strings.remoteRelaySwitchWarning
            else strings.remoteSwitchWarning,
        confirmLabel = if (proposed == Destination.LOCAL) strings.remoteSwitchToPhone else strings.commonContinue,
        dismissLabel = strings.commonCancel,
        onDismiss = {
            confirm = null
            if (offer != null) onBack()
        },
        onConfirm = {
            if (active() && confirm == proposed && !model.connecting) {
                confirm = null
                when {
                    proposed == Destination.LOCAL -> model.disconnect()
                    proposed == Destination.RELAY && source != null && model.relayHost -> model.reopenRelay(source)
                    else -> page = proposed
                }
            }
        },
    )
    val history = rememberSaveableStateHolder()
    // Keep the same directory data under utility pages so the first restored layout has the same row heights.
    if (page == null || page == Destination.BACKUP || page == Destination.DEVICES || page == Destination.CONSOLE) {
        RemoteDirectoryPage(strings, model, attempted, ::choose, onBack, history, visible = page == null, switcher = switcher, focus = focus,
            openDevices = { if (active() && source != null) page = Destination.DEVICES },
            openBackup = { if (active()) page = Destination.BACKUP },
            openConsole = { if (active()) page = Destination.CONSOLE })
    }
    when (page) {
        Destination.SSH -> SshSettings(strings, ::leavePage, initialId, editingHost) { tunnel ->
            takeLogin(Destination.SSH, tunnel.current()) {
                ChatConnection.forwarded(
                    RemoteProfile("ssh", tunnel.id, tunnel.workingDirectory, viewId = tunnel.viewId),
                    tunnel.localPort, tunnel.remotePort, tunnel.cookie, tunnel.lost, tunnel::current, tunnel::close,
                    webLogin = tunnel::webCookie,
                )
            }
        }
        Destination.COMPUTER -> ComputerSettings(strings, offer?.link, ::leavePage, initialId, editingHost) { tunnel ->
            takeLogin(Destination.COMPUTER, !editingHost && tunnel.current()) {
                ChatConnection.forwarded(
                    RemoteProfile("computer", tunnel.id), tunnel.localPort, tunnel.remotePort,
                    tunnel.cookie, tunnel.lost, tunnel::current, tunnel::close, hasDsh = tunnel.hasDsh,
                    agents = { dsh -> tunnel.agentCarrier(dsh) },
                )
            }
        }
        Destination.RELAY -> {
            val origin = model.localOrigin.takeIf { source != null && model.carrier === source }
            RelaySettings(strings, ::leavePage, source.takeIf { origin != null }, origin, initialId) { relay ->
                takeLogin(Destination.RELAY, relay.current()) {
                    ChatConnection.relay(relay.id, relay.carrier, relay.lost, relay::current, relay::close)
                }
            }
        }
        else -> Unit
    }
    val motion = LocalPageMotion.current
    androidx.compose.animation.AnimatedVisibility(
        visible = page == Destination.BACKUP || page == Destination.DEVICES || page == Destination.CONSOLE,
        enter = motion.enter(pop = false), exit = motion.exit(pop = true),
    ) {
        // Hold the outgoing content until it leaves the screen. The callbacks keep using
        // the live page so a departing editor cannot start work on the new destination.
        val overlay = page?.takeIf {
            it == Destination.BACKUP || it == Destination.DEVICES || it == Destination.CONSOLE
        }
        var lastOverlay by remember { mutableStateOf(overlay) }
        SideEffect { if (overlay != null) lastOverlay = overlay }
        when (overlay ?: lastOverlay) {
            Destination.BACKUP -> WorkspaceBackupPage(source, strings, ::leavePage,
                current = { page == Destination.BACKUP && model.carrier === source && (source == null || model.owns(source)) },
                onChanged = { if (source != null && model.owns(source)) model.refresh() })
            Destination.DEVICES -> DevicesPage(source, strings, ::leavePage,
                current = { page == Destination.DEVICES && source != null && model.owns(source) })
            Destination.CONSOLE -> RemoteConsole(strings, ::leavePage)
            else -> Unit
        }
    }
}

private const val AUTO = "remote_auto_connect_on_startup"
private const val COMPACT = "remote_compact_history"

@Composable
private fun RemoteDirectoryPage(
    s: L10n, model: ChatHostModel, attempted: Boolean,
    choose: (Destination, String?, Boolean) -> Unit, back: () -> Unit,
    history: SaveableStateHolder, visible: Boolean, switcher: HostSwitcher?, focus: String?,
    openBackup: () -> Unit, openDevices: () -> Unit, openConsole: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { FlutterSharedPrefsStore(context) }
    val scope = rememberCoroutineScope()
    var request by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var hosts by remember { mutableStateOf<List<SshBookmark>?>(null) }
    var computers by remember { mutableStateOf<List<ComputerBookmark>?>(null) }
    val localOrigin = model.localOrigin
    val account = rememberRelayDirectory(s, model.carrier.takeIf { localOrigin != null }, localOrigin, visible)
    var auto by remember { mutableStateOf(true) }
    var compact by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val active = model.remoteProfile
    val enabled = !model.connecting
    LaunchedEffect(request) {
        loading = true
        try {
            val saved = withContext(Dispatchers.IO) {
                (store.boolean(AUTO) != false) to (store.boolean(COMPACT) == true)
            }
            auto = saved.first
            compact = saved.second
            ready = true
            failed = false
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
        try { hosts = sshBookmarks(context) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { hosts = null }
        try { computers = computerBookmarks(context) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { computers = null }
        if (request > 0) account.refresh()
        loading = false
    }
    fun save(key: String, value: Boolean) {
        if (!ready || writing || model.connecting) return
        writing = true
        scope.launch {
            try {
                check(withContext(Dispatchers.IO) { store.putBoolean(key, value) })
                if (key == AUTO) auto = value else compact = value
                failed = false
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
            finally { writing = false }
        }
    }
    val carrier = model.carrier
    if (switcher != null) {
        if (visible) HostChooser(s, model, switcher, account, computers, hosts, loading, { request++ }, choose, back)
        return
    }
    val devices = rememberDevicesAvailable(carrier) { carrier != null && model.owns(carrier) }
    RemoteDirectoryFrame(history, visible) {
        val list = androidx.compose.foundation.lazy.rememberLazyListState()
        var located by androidx.compose.runtime.saveable.rememberSaveable(focus) { mutableStateOf(false) }
        LaunchedEffect(focus, visible, loading, account.busy) {
            if (located || focus == null || !visible || loading || account.busy) return@LaunchedEffect
            val computersIndex = 2 + listOf(model.remoteHost, account.signedIn).count { it }
            val offset = when (focus) {
                "computerPairEntry" -> 0
                "remoteAddSshHost" -> 1
                "remoteCompactHistory", "remoteAutoConnectOnStartup" -> 2
                "sessionBackup" -> 3
                else -> return@LaunchedEffect
            }
            list.scrollToItem(computersIndex + offset)
            located = true
        }
        DshSettingsScaffold(title = s.commonRemoteHost, listState = list, onNavigateBack = { if (enabled) back() },
            backContentDescription = s.commonBack, modifier = Modifier.testTag("remote-hosts"),
            actions = {
                AskGuideButton(GuideTopic.Remote, s.askAiTooltip, enabled = enabled && !writing)
                IconButton(
                    onClick = { request++ },
                    enabled = enabled && !loading && !writing && !account.busy,
                    modifier = Modifier.testTag("remote-refresh"),
                ) { ChatGlyph(0xe024, s.remoteRefreshHosts) }
            }) {
            item {
                if (!enabled || loading) LinearProgressIndicator()
                Text(s.remoteHostsIntro, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                if (model.loginFailed && attempted) DshSettingsRow(s.remoteErrSignIn)
                RelayDirectoryCard(s, account, enabled) { choose(Destination.RELAY, null, false) }
            }
            if (model.remoteHost) item {
                val ssh = hosts?.firstOrNull { active?.kind == "ssh" && it.id == active.id }
                val label = ssh?.name ?: account.hosts.firstOrNull { active?.kind == "relay" && it.id == active.id }?.name
                    ?: computers?.firstOrNull { active?.kind == "computer" && it.id == active.id }?.name
                    ?: when (active?.kind) {
                        "relay" -> s.remotePathRelay
                        "ssh" -> "SSH"
                        else -> s.remotePairComputer
                    }
                DshSettingsSection {
                    if (active?.kind == "relay" && carrier != null) {
                        RelayConnectionRow(carrier, s, label, enabled,
                            current = { model.owns(carrier) && model.remoteProfile?.id == active.id },
                            leading = { ChatGlyph(0xe079) }, switchToPhone = { choose(Destination.LOCAL, null, false) })
                    } else DshSettingsRow(s.remoteActiveHost(label), Modifier.testTag("remote-local"),
                        subtitle = ssh?.let { s.remoteConnectedSsh(it.address) } ?: s.remoteConnected,
                        leading = { ChatGlyph(if (ssh == null) 0xe079 else 0xe04d) },
                        value = s.remoteSwitchToPhone, enabled = enabled, onClick = { choose(Destination.LOCAL, null, false) })
                }
            }
            if (account.signedIn) item {
                DshSettingsSection(title = "DSH Remote", footer = s.remoteRelaySwitchWarning) {
                    if (account.busy) LinearProgressIndicator()
                    else if (account.hosts.isEmpty()) DshSettingsRow(s.remoteNoHosts, subtitle = s.remoteRelaySetupHelp,
                        onClick = { choose(Destination.RELAY, null, false) })
                    for (host in account.hosts) {
                        val connected = active?.kind == "relay" && active.id == host.id
                        DshSettingsRow(host.name, Modifier.testTag("remote-relay-" + host.id),
                            leading = { ChatGlyph(0xe079) },
                            value = when {
                                connected -> s.remoteConnected
                                host.online -> s.remoteOnline
                                else -> s.remoteOffline
                            }, enabled = enabled && !loading && !account.busy,
                            onClick = { choose(Destination.RELAY, host.id, false) })
                    }
                }
            }
            item("computers") {
                RemoteComputerRows(s, computers, loading, enabled, active?.id.takeIf { active?.kind == "computer" },
                    reload = { request++ }, select = { id, edit -> choose(Destination.COMPUTER, id, edit) })
            }
            item {
                DshSettingsSection(title = s.remoteSshHosts, footer = s.remoteSshRequirements) {
                    if (hosts == null && !loading) DshSettingsRow(s.commonRetry, subtitle = s.commonFailedTryAgain,
                        enabled = !writing, onClick = { request++ })
                    for (host in hosts.orEmpty()) {
                        DshSettingsRow(host.name, Modifier.testTag("remote-ssh-" + host.id),
                            subtitle = host.address, leading = { ChatGlyph(0xe04d) }, enabled = enabled, onClick = { choose(Destination.SSH, host.id, false) },
                            value = s.remoteConnected.takeIf { active?.kind == "ssh" && active.id == host.id },
                            trailing = {
                                androidx.compose.material3.TextButton(
                                    onClick = { choose(Destination.SSH, host.id, true) }, enabled = enabled,
                                ) { androidx.compose.material3.Text(s.commonEdit) }
                            })
                    }
                    DshSettingsRow(s.remoteAddSshHost, settingFocus("remoteAddSshHost").testTag("remote-ssh"),
                        leading = { ChatGlyph(0xe030) }, subtitle = s.remoteSshDirect.takeIf { hosts.isNullOrEmpty() }, enabled = enabled,
                        onClick = { choose(Destination.SSH, null, true) })
                }
            }
            item {
                DshSettingsSection(title = s.remoteConnectionSettings) {
                    if (!hosts.isNullOrEmpty() || account.signedIn || active?.kind == "computer") {
                        DshSettingsSwitchRow(s.remoteAutoConnectOnStartup, auto, { save(AUTO, it) },
                            settingFocus("remoteAutoConnectOnStartup").testTag("remote-auto-connect"), subtitle = s.remoteAutoConnectOnStartupHint,
                            enabled = ready && enabled && !writing)
                    }
                    DshSettingsSwitchRow(s.remoteCompactHistory, compact, { save(COMPACT, it) },
                        settingFocus("remoteCompactHistory").testTag("remote-compact-history"), subtitle = s.remoteCompactHistoryHint,
                        enabled = ready && enabled && !writing)
                    if (failed) DshSettingsRow(s.commonRetry, subtitle = s.commonFailedTryAgain,
                        enabled = !loading && !writing, onClick = { request++ })
                }
            }
            item("more") { RemoteDirectoryMore(s, enabled, devices, openBackup, openDevices, openConsole) }
        }
    }
}

@Composable
internal fun RemoteComputerRows(
    s: L10n, saved: List<ComputerBookmark>?, loading: Boolean, enabled: Boolean, active: String?,
    reload: () -> Unit, select: (String?, Boolean) -> Unit,
) {
    DshSettingsSection(title = s.computerSectionTitle, footer = s.computerSectionFooter) {
        if (saved == null && !loading) DshSettingsRow(s.commonRetry, subtitle = s.commonFailedTryAgain,
            enabled = enabled, onClick = reload)
        for (computer in saved.orEmpty()) {
            DshSettingsRow(computer.name, Modifier.testTag("remote-computer-" + computer.id),
                subtitle = computer.address, leading = { ChatGlyph(0xe079) },
                value = s.remoteConnected.takeIf { computer.id == active }, enabled = enabled && !loading,
                onClick = { select(computer.id, false) },
                trailing = {
                    TextButton({ select(computer.id, true) }, Modifier.testTag("remote-computer-edit-" + computer.id),
                        enabled = enabled && !loading) { Text(s.commonEdit) }
                })
        }
        DshSettingsRow(s.computerPairEntry, settingFocus("computerPairEntry").testTag("remote-computer"), enabled = enabled,
            onClick = { select(null, false) })
    }
}

@Composable
internal fun RemoteDirectoryFrame(history: SaveableStateHolder, visible: Boolean, content: @Composable () -> Unit) {
    val motion = LocalPageMotion.current
    androidx.compose.animation.AnimatedVisibility(
        visible = visible, enter = motion.enter(pop = true), exit = motion.exit(pop = false),
    ) { history.SaveableStateProvider("remote-directory", content) }
}

@Composable
internal fun RemoteDirectoryMore(
    s: L10n, enabled: Boolean, devices: Boolean, openBackup: () -> Unit, openDevices: () -> Unit, openConsole: () -> Unit,
) {
    DshSettingsSection(title = s.commonMore) {
        DshSettingsRow(s.backupTitle, settingFocus("sessionBackup").testTag("remote-session-backup"),
            enabled = enabled, onClick = openBackup)
        if (devices) DshSettingsRow(s.devicesTitle, Modifier.testTag("remote-devices"),
            subtitle = s.devicesEntryHint, enabled = enabled, onClick = openDevices)
        DshSettingsRow(s.remoteWebConsole, Modifier.testTag("remote-console"),
            subtitle = s.remoteWebConsoleProvider, enabled = enabled, onClick = openConsole)
    }
}

internal class HostSwitcher(
    val hive: () -> Unit,
    val manage: () -> Unit,
    val agents: () -> Unit,
    val selectAgent: (SelectedBackend) -> Unit,
)

/** The picker shares only the current login's read. A stored directory is never actionable. */
@Composable
private fun LiveAgentPicker(
    s: L10n, model: ChatHostModel, carrier: DshCarrier, agent: DshCarrier,
    select: (SelectedBackend) -> Unit, manage: () -> Unit, modifier: Modifier = Modifier,
) = key(model.loginIdentity, model.agentDirectory, agent, s.locale.tag) {
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt) {
        val scope = rememberCoroutineScope()
        val directory = model.agentDirectory
        val language = s.locale.tag
        var detecting by remember { mutableStateOf(true) }
        var failed by remember { mutableStateOf(false) }
        fun owns() = scope.isActive && model.owns(carrier) && model.agentCarrier === agent &&
            directory != null && directory === model.agentDirectory && agent.allowsEndpoint("agentBackends/call")
        fun current() = owns() && !model.connecting && directory?.active() == true
        LaunchedEffect(model.connecting) {
            if (directory == null || !current()) {
                detecting = false
                return@LaunchedEffect
            }
            if (attempt == 0 && directory.snapshot(language) != null && model.disabledAgents != null) {
                detecting = false
                return@LaunchedEffect
            }
            detecting = true
            try {
                model.refreshKnownAgents(carrier)
                if (!current()) return@LaunchedEffect
                val snapshot = directory.list(language, refresh = attempt != 0)
                if (current()) model.rememberAgents(carrier, agent, snapshot.backends)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (current()) failed = true }
            finally { detecting = false }
        }
        val snapshot = directory?.snapshot(language)
        val unavailable = failed || !detecting && snapshot == null
        fun pick(row: AgentBackendInfo?, details: Boolean) {
            if (!current()) return
            if (row != null) {
                val disabled = model.disabledAgents ?: return
                if (detecting || unavailable || row.id in disabled || snapshot == null ||
                    directory?.snapshot(language) !== snapshot || snapshot.backends.singleOrNull { it.id == row.id } !== row) return
            }
            select(SelectedBackend(row, details))
        }
        val disabled = model.disabledAgents
        val rows = if (disabled == null) emptyList() else snapshot?.backends ?: model.knownAgents
        AgentEnginePickerRows(s, rows, disabled.orEmpty(),
            selected = model.chatView?.engine?.selected, hasNativeDsh = !model.agentOnly,
            onPick = { pick(it, false) }, onSettings = { pick(it, true) },
            onManage = { if (current()) manage() }, modifier = modifier,
            loading = detecting || (!unavailable && disabled == null), failed = unavailable,
            onRetry = { if (current() && unavailable && !detecting) attempt++ }, enabled = current())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatEngineSheet(
    s: L10n, model: ChatHostModel, carrier: DshCarrier, agent: DshCarrier,
    open: (Any) -> Unit, dismiss: () -> Unit,
) {
    DshBottomSheet(dismiss, Modifier.testTag("chat-engine-sheet"), title = s.agentsPick,
        closeContentDescription = s.commonClose) {
        DshSettingsSection(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            LiveAgentPicker(s, model, carrier, agent, { open(it) }, { open(AgentSettingsPage) })
        }
    }
}

internal data class HostChooserRelayItem(val id: String, val name: String, val online: Boolean)

@Composable
internal fun HostChooserRows(
    s: L10n,
    profile: RemoteProfile?,
    available: Boolean,
    computers: List<ComputerBookmark>?,
    hosts: List<SshBookmark>?,
    relaySignedIn: Boolean,
    relayHosts: List<HostChooserRelayItem>,
    relayBusy: Boolean,
    loading: Boolean,
    reload: () -> Unit,
    choose: (String, String) -> Unit,
) {
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("switcher-loading"))
    if (!loading && (computers == null || hosts == null)) DshSettingsRow(s.commonRetry,
        subtitle = s.commonFailedTryAgain, onClick = reload)
    for (pc in computers.orEmpty()) DshSettingsRow(pc.name,
        Modifier.testTag("switcher-computer-" + pc.id), subtitle = pc.address,
        leading = { ChatGlyph(0xe079) }, enabled = available,
        value = s.remoteConnected.takeIf { profile?.kind == "computer" && profile.id == pc.id },
        onClick = { choose("computer", pc.id) })
    for (ssh in hosts.orEmpty()) DshSettingsRow(ssh.name,
        Modifier.testTag("switcher-ssh-" + ssh.id), subtitle = "SSH · " + ssh.address,
        leading = { ChatGlyph(0xe04d) }, enabled = available,
        value = s.remoteConnected.takeIf { profile?.kind == "ssh" && profile.id == ssh.id },
        onClick = { choose("ssh", ssh.id) })
    if (relaySignedIn) for (remote in relayHosts) DshSettingsRow(remote.name,
        Modifier.testTag("switcher-relay-" + remote.id), subtitle = s.remoteRemoteLabel,
        leading = { ChatGlyph(0xe07b) }, enabled = available && !relayBusy,
        value = when {
            profile?.kind == "relay" && profile.id == remote.id -> s.remoteConnected
            remote.online -> s.remoteOnline
            else -> s.remoteOffline
        }, onClick = { choose("relay", remote.id) })
}

/** The drawer host pill is a chooser. Only the last row opens the remote directory. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HostChooser(
    s: L10n, model: ChatHostModel, switcher: HostSwitcher, account: RelayDirectory,
    computers: List<ComputerBookmark>?, hosts: List<SshBookmark>?, loading: Boolean,
    reload: () -> Unit, choose: (Destination, String?, Boolean) -> Unit, back: () -> Unit,
) {
    val profile = model.remoteProfile
    val available = !model.connecting
    val overview = LocalHiveNetwork.current?.watch()?.view?.collectAsState()?.value
    val noHosts = computers.isNullOrEmpty() && hosts.isNullOrEmpty() && account.hosts.isEmpty()
    val agent = model.agentCarrier
    val carrier = model.carrier
    var expanded by remember(carrier) { mutableStateOf(false) }
    val maxHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * .8f
    val scope = rememberCoroutineScope()
    val canDismiss by rememberUpdatedState(available)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss },
    )
    DshBottomSheet(
        onDismissRequest = { if (canDismiss) back() else scope.launch { sheet.show() } },
        modifier = Modifier.testTag("host-switcher"),
        title = s.remoteSwitchHost,
        closeContentDescription = s.commonClose,
        sheetState = sheet,
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DshSettingsSection {
                DshSettingsRow(s.hiveTitle, Modifier.testTag("switcher-hive"), subtitle = overview?.entryStatus(s) ?: s.hiveSubtitle,
                    leading = { ChatGlyph(0xe09c) },
                    trailing = overview?.takeIf { it.agents.isNotEmpty() }?.let { view -> { HiveEntryMarks(view) } },
                    enabled = available, onClick = switcher.hive)
                if (model.engine != null || profile == null) {
                    DshSettingsRow(s.commonThisPhone, Modifier.testTag("switcher-local"),
                        subtitle = s.remoteThisPhoneDsh, leading = { ChatGlyph(0xe079) },
                        value = s.remoteConnected.takeIf { profile == null },
                        enabled = available, onClick = {
                            if (profile == null) back() else choose(Destination.LOCAL, null, false)
                        })
                }
                HostChooserRows(
                    s = s,
                    profile = profile,
                    available = available,
                    computers = computers,
                    hosts = hosts,
                    relaySignedIn = account.signedIn,
                    relayHosts = account.hosts.map { HostChooserRelayItem(it.id, it.name, it.online) },
                    relayBusy = account.busy,
                    loading = loading,
                    reload = reload,
                    choose = { kind, id ->
                        val target = when (kind) {
                            "computer" -> Destination.COMPUTER
                            "ssh" -> Destination.SSH
                            else -> Destination.RELAY
                        }
                        choose(target, id, false)
                    },
                )
            }
            if (account.hosts.size > 1) Text(s.remoteRelaySwitchWarning, style = MaterialTheme.typography.bodySmall)
            if (carrier != null && agent != null && agent.allowsEndpoint("agentBackends/call")) {
                DshSettingsSection {
                    val choice = model.chatView?.engine?.selected
                    DshSettingsRow(s.agentBackendGroup, Modifier.testTag("switcher-agents"),
                        value = model.knownAgents.find { it.id == choice }?.label ?: choice ?: s.agentBackendDsh,
                        enabled = available, onClick = { expanded = !expanded })
                    if (expanded) {
                        LiveAgentPicker(s, model, carrier, agent, switcher.selectAgent, switcher.agents,
                            Modifier.fillMaxWidth().heightIn(max =
                                (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * .36f)
                                    .coerceIn(144.dp, 336.dp)).verticalScroll(rememberScrollState()))
                    }
                }
            }
            DshSettingsSection {
                DshSettingsRow(if (noHosts) s.remoteConnectComputer else s.remoteManageHosts,
                    Modifier.testTag("switcher-manage"),
                    subtitle = s.remoteConnectionMethods.takeIf { noHosts },
                    leading = { ChatGlyph(if (noHosts) 0xe03f else 0xe07b) },
                    enabled = available, onClick = switcher.manage)
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
