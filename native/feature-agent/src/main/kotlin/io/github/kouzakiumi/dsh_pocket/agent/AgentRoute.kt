package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import io.github.kouzakiumi.dsh_pocket.chat.secondLookAgents
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaultsStore
import io.github.kouzakiumi.dsh_pocket.chat.chatImageLoader
import io.github.kouzakiumi.dsh_pocket.chat.resolveAgentBusySteer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

internal typealias AgentImageReader = suspend (ImageAttachment) -> ByteArray

typealias AgentWorkspacePicker = @Composable (String?, (String?) -> Unit, () -> Unit) -> Unit
typealias AgentShareReply = @Composable (List<ChatItem>, String, String, () -> Boolean, () -> Unit) -> Unit
/** Resolve the tab while the sidebar is visible. Only the selected tab composes its contents. */
typealias AgentPluginPane = @Composable (backend: String, sessionId: String, current: () -> Boolean) -> (@Composable () -> Unit)?
class AgentReplyReader(val reading: Boolean, val read: (String) -> Unit, val stop: () -> Unit)

/** Host keys are backend/sessionId. Reattaching the same key still retires the old controls. */
internal data class AgentPluginSession(
    val backend: String, val sessionId: String, val instanceId: String?, val attachment: AgentWorkId,
)

internal fun AgentUiState.pluginSession(): AgentPluginSession? {
    val shown = chat ?: return null
    val id = shown.sessionId?.takeIf { it.isNotBlank() } ?: return null
    if (history != null || shown.connection != AgentConnection.Connected || shown.backendId.isBlank() ||
        shown.backendId == "dsh" || shown.key != "${shown.backendId}/$id") return null
    return AgentPluginSession(shown.backendId, id, shown.instanceId, shown.activity.attachment)
}

internal fun connectedDefaultBackend(
    chat: AgentChat?,
    overHive: Boolean,
    disabled: Set<String>,
): String? {
    if (overHive || chat == null || chat.connection != AgentConnection.Connected) return null
    val id = chat.backendId.trim()
    return id.takeIf { it.isNotBlank() && it !in disabled }
}

/** A local-only projection of the pending turn when a member overlay is popped. */
class AgentReplyTail(
    val active: () -> Boolean,
    val take: (List<ChatItem>, Boolean, Boolean) -> Boolean,
    val close: () -> Unit,
)

/** One channel and controller for one carrier. Closing it does not close the carrier. */
private class AgentBinding(
    val carrier: DshCarrier,
    val lang: String,
    parent: CoroutineScope, allowTail: Boolean,
) {
    val channel = AgentSocketChannel(carrier)
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(if (allowTail) null else parent.coroutineContext.job))
    val controller = AgentController(AgentOperations(channel), channel.pushes, scope, lang)

    fun images(chat: AgentChat): AgentImageReader? {
        if (chat.connection != AgentConnection.Connected) return null
        val key = chat.key ?: return null
        val owner = chat.activity.attachment
        return chatImageLoader(
            current = {
                val active = controller.state.value.chat
                scope.isActive && active != null && active.key == key &&
                    active.connection == AgentConnection.Connected && active.activity.attachment === owner
            },
            read = { channel.image(key, it.attachmentId) },
        )
    }

    // The original channel is kept only while its accepted, still-running prompt is pending.
    // Never attach again or follow another chat after navigating away.
    fun finish(key: String, tail: AgentReplyTail) {
        controller.onAcceptedText = null
        scope.launch {
            try {
                withTimeoutOrNull(30 * 60_000L) {
                    controller.state.first { state ->
                        val chat = state.chat
                        if (!tail.active() || chat == null || chat.key != key) return@first true
                        if (chat.connection != AgentConnection.Connected || chat.awaitingHistory) return@first false
                        val live = chat.timeline
                        !tail.take(live.items, live.running, live.queue.isNotEmpty())
                    }
                }
            } finally {
                tail.close()
                close()
            }
        }
    }

    fun close() {
        scope.cancel()
        controller.localDrafts.close()
        // Outlives the view model so the Host observers are released.
        CoroutineScope(Dispatchers.Default).launch { channel.close() }
    }
}

internal class AgentRouteModel(initialMember: String? = null) : ViewModel() {
    private var binding: AgentBinding? = null
    val entry = AgentRouteEntry()
    var signIn by mutableStateOf<String?>(null)
    var refreshOnReturn = false

    var onDismiss: ((String) -> AgentReplyTail?)? = null
    var member by mutableStateOf(initialMember)
    var cancelCreation: (() -> Unit)? = null

    fun bind(carrier: DshCarrier, lang: String, allowTail: Boolean = false): AgentController {
        binding?.let {
            if (it.carrier === carrier && it.lang == lang) return it.controller
            signIn = null
            refreshOnReturn = false
            it.close()
        }
        return AgentBinding(carrier, lang, viewModelScope, allowTail).also { binding = it }.controller
    }

    fun images(chat: AgentChat): AgentImageReader? = binding?.images(chat)
    fun channel(controller: AgentController) = binding?.takeIf { it.controller === controller }?.channel

    override fun onCleared() {
        val live = binding ?: return
        binding = null
        val key = member
        if (key == null) cancelCreation?.invoke()
        val tail = key?.let { onDismiss?.invoke(it) }
        if (tail != null) live.finish(key, tail) else live.close()
    }
}

/** Claim the handoff once per back stack entry, before the list request can suspend. */
internal class AgentEntryTarget(
    val backend: String,
    val live: AgentLiveSession? = null,
    val created: ((String) -> Unit)? = null,
    val room: AgentSessionSummary? = null,
    val fromLogin: Boolean = false,
    val browseOnly: Boolean = false,
    val embedded: Boolean = false,
    val current: () -> Boolean,
)

internal class AgentRouteEntry {
    private var entered: AgentController? = null
    private var backend: String? = null
    private var live: AgentLiveSession? = null

    fun enter(
        controller: AgentController, initialSessionKey: String?, target: AgentEntryTarget? = null,
        newChat: Boolean = false, handled: () -> Unit,
    ) {
        val changed = entered === controller && initialSessionKey == null && target != null &&
            (backend != target.backend || live?.key != target.live?.key || live?.instanceId != target.live?.instanceId)
        // Only an explicit, consumed grant can reopen the same backend. Keep the old
        // editor until loadList has verified the backend and the current visit.
        val start = newChat && initialSessionKey == null && target != null && !target.browseOnly &&
            target.live == null && target.room == null
        if (entered === controller && !changed && !start) return
        if (changed) controller.leaveForTarget()
        val requested = target.takeIf { entered == null || changed || start }
        backend = target?.backend
        live = target?.live
        val initial = initialSessionKey.takeIf { entered == null }
        entered = controller
        controller.loadList(initial, target = requested)
        if (initial != null) handled()
    }
}

/**
 * External agent sessions of the Host behind [carrier]. The caller keeps owning the carrier
 * and applies no insets; [onBack] leaves the route from its first page.
 */
@Composable
fun AgentRoute(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    disabled: Set<String> = emptySet(),
    initialSessionKey: String? = null,
    initialRoomSession: AgentSessionSummary? = null,
    onInitialSessionHandled: () -> Unit = {},
    drafts: AgentDrafts? = null,
    palette: AgentPalette? = null,
    checklist: (@Composable (List<NativeProgressTodo>, Boolean) -> Unit)? = null,
    current: () -> Boolean = { true },
    local: Boolean = false,
    onLoginTerminal: ((String, () -> Boolean) -> Unit)? = null,
    onChannels: (() -> Unit)? = null,
    onBackendChannels: ((String) -> Unit)? = null,
    channelPicker: AgentChannelPicker? = null,
    busySteer: Boolean = false,
    hostBusyEnter: String? = null,
    onDetected: ((List<AgentBackendInfo>) -> Unit)? = null,
    initialBackend: String? = null,
    takeNewChat: ((String) -> Boolean)? = null,
    initialLive: AgentLiveSession? = null,
    onBackendSettings: ((AgentBackendInfo) -> Unit)? = null,
    onLocalSend: ((String, String, String) -> Unit)? = null,
    onLocalFrame: ((String, List<ChatItem>, Boolean, Boolean) -> Unit)? = null,
    onLocalLeave: (() -> Unit)? = null,
    onLocalDismiss: ((String) -> AgentReplyTail?)? = null,
    onLocalCreated: ((String) -> Boolean)? = null,
    overHive: Boolean = false,
    hive: (@Composable (String?) -> Unit)? = null,
    hiveEntry: (@Composable () -> Unit)? = null,
    channelEntry: (@Composable (AgentChannel, () -> Unit) -> Unit)? = null,
    channelLabel: (@Composable (AgentChannel, String) -> String?)? = null,
    onProviders: (() -> Unit)? = null,
    newChatCwd: () -> String? = { null },
    workspacePicker: AgentWorkspacePicker? = null,
    shareReply: AgentShareReply? = null,
    replyReader: (@Composable (Any, () -> Boolean) -> AgentReplyReader)? = null,
    onOpenDrawer: (() -> Unit)? = null,
    quickPanelEnabled: Boolean = true,
    quickLinks: List<AgentQuickLink> = emptyList(),
    hostLabel: String? = null,
    onPickEngine: ((stillEmpty: () -> Boolean) -> Unit)? = null,
    takeLoginChoice: (String) -> Boolean = { false },
    agentDrawer: AgentDrawerBinding? = null,
    modeDefaults: AgentModeDefaults? = null,
    sessionSnapshots: io.github.kouzakiumi.dsh_pocket.chat.AgentSessionCatalog? = null,
    quotaSnapshots: io.github.kouzakiumi.dsh_pocket.chat.AgentQuotaSnapshotStore? = null,
    initialBackends: List<AgentBackendInfo>? = null,
    pluginPane: AgentPluginPane? = null,
    onTerminal: ((AgentChat, () -> Boolean) -> Unit)? = null,
    directReturn: Boolean = false,
    interceptEmptyBack: Boolean = true,
    engineVisit: Int = 0,
) {
    val model: AgentRouteModel = viewModel { AgentRouteModel(initialSessionKey) }
    // bind compares carrier identity. Equal-valued replacements still own different sockets.
    val controller = model.bind(carrier, strings.locale.tag, onLocalDismiss != null &&
        (initialSessionKey != null || onLocalCreated != null || model.member != null))
    key(controller) {
        controller.composerDrafts = drafts ?: controller.localDrafts
        val state by controller.state.collectAsStateWithLifecycle()
        val shownHistory = state.history
        val catalog = shownHistory?.let { sessionSnapshots?.get(it.backendId) }
        val hidden by rememberUpdatedState(disabled)
        val active by rememberUpdatedState(current)
        val providers by rememberUpdatedState(onProviders)
        val directory by rememberUpdatedState(newChatCwd)
        // The embedded store owns the grant until the host or directory changes.
        // Hiding its surface must not invalidate a pending create or catalog read.
        val embedded = agentDrawer != null
        DisposableEffect(controller, modeDefaults, embedded) {
            controller.modeDefaults = modeDefaults
            onDispose { if (!embedded && controller.modeDefaults === modeDefaults) controller.modeDefaults = null }
        }
        DisposableEffect(controller, sessionSnapshots, embedded) {
            controller.sessionSnapshots = sessionSnapshots
            onDispose { if (!embedded && controller.sessionSnapshots === sessionSnapshots) controller.sessionSnapshots = null }
        }
        val previewCatalog = state.chat?.let { sessionSnapshots?.get(it.backendId) }
        LaunchedEffect(controller, sessionSnapshots, previewCatalog) {
            controller.checkPreviewAccess()
        }
        LaunchedEffect(controller, sessionSnapshots) {
            // Workspace authorization can change while the route and carrier survive.
            val previous = controller.state.value
            if (sessionSnapshots != null && previous.detection > 0 && !previous.loading && active() &&
                previous.backends.any { sessionSnapshots[it.id] == null }) controller.refreshCatalog()
        }
        LaunchedEffect(controller, sessionSnapshots, shownHistory?.backendId, catalog, shownHistory?.catalog) {
            if (shownHistory != null && shownHistory.catalog !== catalog) controller.historyOwnerChanged(shownHistory)
        }
        DisposableEffect(controller, quotaSnapshots) {
            controller.activity.quotaSnapshots = quotaSnapshots
            onDispose { if (controller.activity.quotaSnapshots === quotaSnapshots) controller.activity.quotaSnapshots = null }
        }
        DisposableEffect(controller) {
            controller.newChatCwd = { directory() }
            controller.previewVisit = { active() }
            onDispose {
                controller.newChatCwd = { null }
                controller.previewVisit = null
            }
        }
        // Only a handoff to this exact live member can start a local projection.
        // Never follow a subsequently opened backend from the same list page.
        val created by rememberUpdatedState(onLocalCreated)
        // Claim the initial member once in the route's ViewModel. Recomposition after
        // leaving a member must not re-arm the same key from the original arguments.
        val visit = model.member
        if (onLocalCreated != null && visit == null) model.cancelCreation = onLocalLeave
        if (visit != null) model.onDismiss = onLocalDismiss
        val sent by rememberUpdatedState(onLocalSend)
        val frame by rememberUpdatedState(onLocalFrame)
        val leave by rememberUpdatedState(onLocalLeave)
        var bound by remember(controller) { mutableStateOf(false) }
        if (visit != null) {
            DisposableEffect(controller, visit) {
                controller.onAcceptedText = { key, request, text ->
                    val chat = controller.state.value.chat
                    if (active() && key == visit && chat != null && chat.key == visit && chat.connection == AgentConnection.Connected) {
                        sent?.invoke(key, request, text)
                        // A push may have reached the single existing observer before the receipt.
                        val live = chat.timeline
                        frame?.invoke(key, live.items, live.running, live.queue.isNotEmpty())
                    }
                }
                onDispose {
                    controller.onAcceptedText = null
                    if (model.onDismiss == null) leave?.invoke()
                }
            }
            LaunchedEffect(controller, visit, state.chat?.key, state.chat?.connection, state.chat?.timeline) {
                val chat = controller.state.value.chat
                if (chat != null && chat.key == visit && chat.connection == AgentConnection.Ended) bound = true
                if (active() && chat != null && chat.key == visit && chat.connection == AgentConnection.Connected && !chat.awaitingHistory) {
                    bound = true
                    val live = chat.timeline
                    frame?.invoke(visit, live.items, live.running, live.queue.isNotEmpty())
                } else if (bound && chat?.key != visit) {
                    controller.onAcceptedText = null
                    model.member = null
                    leave?.invoke()
                }
            }
        }
        LifecycleStartEffect(controller) {
            controller.activity.foreground(true)
            onStopOrDispose { controller.activity.foreground(false) }
        }
        LifecycleResumeEffect(controller) {
            if (model.refreshOnReturn && active()) {
                model.refreshOnReturn = false
                controller.loadList(null, refresh = true)
            }
            onPauseOrDispose {}
        }
        LaunchedEffect(controller, initialBackend, initialLive?.key, initialLive?.instanceId, engineVisit) {
            if (!initialBackends.isNullOrEmpty()) controller.seedBackends(initialBackends)
            val target = if (initialSessionKey != null && initialRoomSession != null && overHive) {
                AgentEntryTarget(initialSessionKey.substringBefore('/'), room = initialRoomSession) { active() }
            } else initialBackend?.let { id ->
                val browseOnly = initialLive == null && !overHive && takeNewChat != null &&
                    (!active() || id in hidden || !takeNewChat(id))
                AgentEntryTarget(id, initialLive, embedded = embedded, browseOnly = browseOnly, fromLogin = !browseOnly && initialLive == null && !overHive &&
                    active() && id !in hidden && takeLoginChoice(id), created = { key ->
                    if (created?.invoke(key) == true) {
                        model.cancelCreation = null
                        model.member = key
                        model.onDismiss = onLocalDismiss
                    }
                }) { active() && (initialLive != null || id !in hidden) }
            }
            // Ordinary picker visits are browse-only, even during an Opening attachment.
            model.entry.enter(controller, initialSessionKey, target,
                newChat = embedded && takeNewChat != null && !overHive && target?.browseOnly == false,
                handled = onInitialSessionHandled)
        }
        LaunchedEffect(controller, state.detection) {
            val latest = controller.state.value
            if (latest.detection != 0 && latest.detection == state.detection && !latest.loading &&
                !latest.listFailed && current()) onDetected?.invoke(latest.backends)
        }
        BackHandler(
            // Embedded Agent chats share the main drawer shell: at conversation root,
            // system Back delegates to the host/OS instead of opening the left drawer.
            enabled = state.history != null || overHive || directReturn ||
                (if (agentDrawer != null) interceptEmptyBack else (state.chat != null || interceptEmptyBack)),
        ) {
            when {
                state.history != null -> controller.closeHistory()
                overHive || directReturn || agentDrawer != null -> onBack()
                state.chat != null -> controller.leaveChat()
                else -> onBack()
            }
        }
        // Hide disabled backends from new chat choices without ending live sessions.
        // An identical reply still belongs to a new detection. Do not keep the previous row instances.
        val detection = state.detection
        val chat = state.chat
        val scope = initialBackend.takeIf { takeNewChat != null && chat == null }
        val scoped = scope != null && sessionSnapshots != null
        val selected = scope?.let { sessionSnapshots?.get(it) }
        val backends = if (scoped) listOfNotNull(selected?.backend) else state.backends
        val visible = remember(detection, selected, backends, disabled) { backends.filterNot { it.id in disabled } }
        val images = remember(chat?.activity?.attachment) { chat?.let(model::images) }
        val login = visible.singleOrNull { it.id == model.signIn }
        var custom by remember { mutableStateOf(false) }
        val rosterChannel = model.channel(controller)
        if (custom && rosterChannel != null) {
            AgentCustomPage(rosterChannel, strings, current = {
                custom && current() && model.channel(controller) === rosterChannel
            }) {
                if (custom && current()) {
                    custom = false
                    controller.loadList(null, refresh = true)
                }
            }
        } else if (login != null) key(login.id) {
            AgentSignInPage(carrier, login, strings, local, channelLabel = channelLabel, hostLabel = hostLabel,
                defaults = modeDefaults,
                current = { model.signIn == login.id && current() && login.id !in hidden },
                onTerminal = onLoginTerminal, onChannels = if (onBackendChannels == null) onChannels else ({
                    if (model.signIn == login.id && current() && login.id !in hidden) onBackendChannels(login.id)
                }), back = {
                    if (model.signIn == login.id && current()) {
                        model.signIn = null
                        controller.loadList(null, refresh = true)
                    }
                })
        } else {
            fun rosterCurrent() = active() && !custom && model.signIn == null && rosterChannel != null &&
                model.channel(controller) === rosterChannel
            if (agentDrawer != null && rosterChannel != null && agentDrawer.backendId == initialBackend &&
                agentDrawer.backendId !in hidden && !overHive &&
                (detection != 0 || state.listFailed || state.loading || state.backends.isNotEmpty()) &&
                (chat == null || chat.backendId == agentDrawer.backendId)) {
                agentDrawer.Bind(controller, rosterChannel, state, strings) {
                    rosterCurrent() && agentDrawer.backendId !in hidden
                }
            }
            fun listCurrent() = rosterCurrent() && controller.state.value.let { it.chat == null && it.history == null }
            fun emptyCurrent(): Boolean {
                val shown = chat ?: return false
                val latest = controller.state.value
                return !overHive && rosterCurrent() && !latest.loading && !latest.listFailed &&
                    latest.detection == detection && shown.backendId !in hidden &&
                    latest.chat?.backendId == shown.backendId && latest.chat?.canChooseWorkspace == true &&
                    shown.canChooseWorkspace && controller.activity.canRunCommand(shown) && controller.activity.ownsComposer(shown)
            }
            fun ownsRow(backend: AgentBackendInfo, welcome: Boolean = false): Boolean {
                val latest = controller.state.value
                val currentRow = if (scoped) sessionSnapshots?.get(backend.id)?.backend
                    else latest.backends.singleOrNull { it.id == backend.id }
                return (listCurrent() || (welcome && chat?.backendId == backend.id && emptyCurrent())) && latest.detection == detection && !latest.loading && !latest.listFailed &&
                    backend.id !in hidden && currentRow === backend
            }
            // The roster's actions intentionally reject active chats. Bind this menu to the
            // current attachment and detection instead, including resumed conversations.
            val inventoryActions = if (chat == null || rosterChannel == null || overHive) null else {
                val row = visible.singleOrNull { it.id == chat.backendId }
                fun ownsInventory() = row != null && rosterCurrent() && row.id !in hidden &&
                    controller.activity.ownsComposer(chat) && controller.state.value.let { live ->
                        !live.loading && !live.listFailed && live.detection == detection &&
                            live.backends.singleOrNull { it.id == row.id } === row
                    }
                if (row == null || state.loading || state.listFailed) null else AgentInventoryActions(
                    channelLabel = if (channelLabel == null || onBackendChannels == null) null else ({
                        key(detection) { channelLabel(rosterChannel, row.id) }
                    }),
                    channels = if (onBackendChannels == null) null else ({
                        if (ownsInventory()) {
                            model.refreshOnReturn = true
                            onBackendChannels(row.id)
                        }
                    }),
                    settings = if (onBackendSettings == null) null else ({
                        if (ownsInventory()) {
                            model.refreshOnReturn = true
                            onBackendSettings(row)
                        }
                    }),
                    signIn = if (!row.offerSignIn) null else ({
                        if (ownsInventory()) model.signIn = row.id
                    }),
                )
            }
            val defaultsScope = rememberCoroutineScope()
            val defaultsRev by AgentChatDefaultsStore.revision.collectAsStateWithLifecycle()
            val defaultBackendId by produceState<String?>(null, modeDefaults, defaultsRev, overHive) {
                value = if (!overHive && modeDefaults != null) modeDefaults.loadDefaultBackend() else null
            }
            val connectedBackend = connectedDefaultBackend(state.chat, overHive, disabled)
            LaunchedEffect(modeDefaults, state.chat?.id, connectedBackend) {
                val target = connectedBackend ?: return@LaunchedEffect
                val defaults = modeDefaults ?: return@LaunchedEffect
                defaults.saveDefaultBackend(target) {
                    active() && !overHive && target !in hidden &&
                        controller.state.value.chat?.let {
                            it.backendId == target && it.connection == AgentConnection.Connected
                        } == true
                }
            }
            val activeBackend = state.chat?.backendId ?: initialBackend
            val perAgentBusySend by produceState<String?>(null, modeDefaults, activeBackend, defaultsRev) {
                value = if (modeDefaults != null && !activeBackend.isNullOrBlank() && modeDefaults.supports(activeBackend)) {
                    modeDefaults.loadChatDefaults(activeBackend).busySend
                } else null
            }
            val effectiveBusySteer = if (modeDefaults == null && hostBusyEnter == null) busySteer
                else resolveAgentBusySteer(
                    activeBackend.orEmpty(),
                    perAgentBusySend,
                    hostBusyEnter ?: if (busySteer) "steer" else null,
                )
            val shown = when {
                shownHistory != null && shownHistory.catalog !== catalog ->
                    state.copy(history = shownHistory.copy(sessions = emptyList(), loading = true), live = emptyList())
                shownHistory != null && sessionSnapshots != null -> state.copy(live = catalog?.live.orEmpty())
                scoped -> state.copy(live = selected?.live.orEmpty())
                else -> state
            }
            val screen = if (scope == null) shown.copy(backends = visible) else shown.copy(
                backends = visible.filter { it.id == scope }, live = shown.live.filter { it.backendId == scope },
            )
            AgentScreen(screen, strings, controller.actions(images, { it !in hidden }, current, selectedBackend = scope,
                copyCurrent = { !overHive && rosterCurrent() }, onBack = onBack)
                .copy(onLeaveChat = if (overHive || directReturn || agentDrawer != null) onBack else controller::leaveChat, hive = hive, hiveEntry = hiveEntry,
                    onOpenDrawer = onOpenDrawer.takeUnless { overHive },
                    hideTopBarBack = agentDrawer != null && !overHive && !directReturn && onOpenDrawer == null,
                    sessionNavigation = !overHive, quickPanelEnabled = quickPanelEnabled,
                    quickLinks = quickLinks, hostLabel = hostLabel,
                    pluginPane = if (overHive || pluginPane == null) null else ({
                        val session = state.pluginSession()
                        if (session == null) null else key(session) {
                            fun live() = rosterCurrent() && session.backend !in hidden &&
                                controller.state.value.pluginSession() == session
                            if (live()) pluginPane(session.backend, session.sessionId, ::live) else null
                        }
                    }),
                    onPickEngine = onPickEngine?.let { pick -> { if (emptyCurrent()) pick(::emptyCurrent) } },
                    workspacePicker = workspacePicker.takeUnless { overHive }, shareReply = shareReply, replyReader = replyReader,
                    onTerminal = onTerminal?.let { open -> { shown, valid ->
                        if (rosterCurrent() && valid()) open(shown, { rosterCurrent() && valid() })
                    } },
                    palette = palette, checklist = checklist, channelPicker = channelPicker, busySteer = effectiveBusySteer,
                    busySendChoice = perAgentBusySend,
                    onBusySend = if (modeDefaults == null || activeBackend.isNullOrBlank() || !modeDefaults.supports(activeBackend)) null else ({ next ->
                        defaultsScope.launch {
                            modeDefaults.saveBusySend(activeBackend, next) { rosterCurrent() }
                        }
                    }),
                    onManageLiveSessions = if (overHive) null else if (agentDrawer != null || directReturn) onBack else controller::leaveChat,
                    // Custom agent management also opens from the active chat's inventory.
                    onCustom = { if (rosterCurrent()) custom = true },
                    onChannels = if (onChannels == null) null else ({ if (listCurrent()) onChannels() }),
                    channelEntry = if (channelEntry == null || rosterChannel == null ||
                        (state.detection == 0 && !state.listFailed)) null else ({ open ->
                            key(state.detection) { channelEntry(rosterChannel, open) }
                        }),
                    onProviders = if (onProviders == null) null else ({ if (listCurrent()) providers?.invoke() }),
                    inventoryActions = inventoryActions,
                    onBackendSettings = if (onBackendSettings == null) null else ({ backend ->
                        if (ownsRow(backend)) onBackendSettings(backend)
                    }),
                    keyPage = { id, valid, back ->
                        val channel = model.channel(controller)
                        if (channel != null) AgentKeyPage(channel, id, strings, defaults = modeDefaults, hostLabel = hostLabel, current = {
                            current() && model.channel(controller) === channel && id !in hidden &&
                                controller.state.value.chat?.backendId == id && valid()
                        }, back = { back(); controller.loadList(null, refresh = true) })
                    }, onSignIn = { backend ->
                        if (ownsRow(backend, welcome = true)) model.signIn = backend.id
                    }, defaultBackendId = defaultBackendId))
        }
    }
}

internal fun AgentController.actions(
    loadImage: AgentImageReader? = null,
    enabled: (String) -> Boolean = { true },
    current: () -> Boolean = { true },
    copyCurrent: () -> Boolean = current,
    selectedBackend: String? = null,
    onBack: () -> Unit,
) = AgentScreenActions(
    loadImage = loadImage,
    controls = this.controlActions { current() && state.value.chat?.backendId?.let(enabled) == true },
    activity = this.activity,
    onBack = onBack,
    onRefresh = this::refresh,
    onRestart = { chat, sessions, name ->
        restartForChannel(chat, sessions, name) { current() && enabled(chat.backendId) }
    },
    onNew = this::startNew,
    onInit = this::initialize,
    onGoal = this::goal,
    onHistory = this::openHistory,
    onFilterHistory = { shown, all -> if (current()) filterHistory(shown, all) },
    onCloseHistory = this::closeHistory,
    onResume = { session, backend ->
        val history = state.value.history
        if (current() && history?.backendId == backend && history.catalog === sessionSnapshots?.get(backend)) {
            history.sessions.singleOrNull { it.id == session.id && it.cwd == session.cwd }?.let { saved ->
                selectSession(saved, backend, history.catalog?.live ?: state.value.live)
            }
        }
    },
    onWorkspace = { shown, path -> if (current() && enabled(shown.backendId)) selectWorkspace(shown, path) },
    ownsReply = { shown, reply ->
        current() && activity.ownsComposer(shown) && state.value.chat?.timeline?.items?.any { it === reply } == true
    },
    onAttach = { item ->
        val history = state.value.history
        val roster = when {
            sessionSnapshots == null -> state.value.live
            history != null -> history.catalog?.takeIf { it === sessionSnapshots?.get(history.backendId) }?.live.orEmpty()
            selectedBackend != null -> sessionSnapshots?.get(selectedBackend)?.live.orEmpty()
            else -> state.value.live // Explicit running-process management includes retained instances.
        }
        if (current() && item in roster) {
            selectSession(AgentSessionSummary(item.sessionId, item.title.orEmpty(), item.cwd), item.backendId, roster,
                liveOnly = history != null || !hasSavedRow(item))
        }
    },
    onLeaveChat = this::leaveChat,
    onCodexCopy = { shown, action ->
        val backend = shown.backendId
        codexCopy(shown, action) { copyCurrent() && enabled(backend) }
    },
    onReconnect = state.value.chat.let { shown ->
        {
            val latest = state.value.chat
            if (shown != null && latest != null && current() && enabled(shown.backendId) &&
                latest.activity.attachment === shown.activity.attachment && latest.connection == shown.connection) {
                reconnect()
            }
        }
    },
    onSend = this::send,
    onRetrySend = this::retryFailedSend,
    onRenameChat = this::renameLive,
    onCloseChat = this::closeChat,
    onCloseLive = { target ->
        if (current() && (selectedBackend == null || sessionSnapshots == null ||
                sessionSnapshots?.get(selectedBackend)?.accepts(target) == true)) closeLive(target)
    },
    onCloseAllLive = { targets ->
        if (current() && (selectedBackend == null || sessionSnapshots == null ||
                sessionSnapshots?.get(selectedBackend)?.let { targets.all(it::accepts) } == true)) closeAllLive(targets)
    },
    onDelivery = { shown, id, withdraw ->
        if (current() && enabled(shown.backendId)) deliveryAction(shown, id, withdraw)
    },
    onReview = { shown, peers, ask ->
        val latest = state.value
        if (current() && latest.chat === shown && activity.ownsComposer(shown) && !shown.timeline.running &&
            secondLookAgents(shown.backendId, latest.backends.filter { enabled(it.id) }) == peers) {
            send(ask)
        }
    },
    onSendMode = this::sendWithMode,
    onSendAttachments = this::sendAttachments,
    onInterrupt = { turn, message, images, files ->
        interruptAndSend(turn, message, images, files) { current() && state.value.chat?.backendId?.let(enabled) == true }
    },
    ownsRequest = { current() && activity.ownsRequest(it) },
    composerDrafts = composerDrafts,
    ownsComposer = { shown -> current() && enabled(shown.backendId) && activity.ownsComposer(shown) },
    onStop = this::stop,
    onRespond = this::respond,
    onAllowForSession = { chat, request, accepted ->
        allowForSession(chat, request, accepted) { current() && enabled(chat.backendId) }
    },
    onAnswer = this::answerQuestion,
    onComposerAnswer = this::answerFromComposer,
    onHandoff = { shown, target, draft -> enabled(target) && continueInAgent(shown, target, draft) },
    onDismissNotice = this::dismissNotice,
)
