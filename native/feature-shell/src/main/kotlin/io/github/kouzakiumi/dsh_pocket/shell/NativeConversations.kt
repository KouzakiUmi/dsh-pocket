package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshSurfaces
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.settings.AgentAvailability
import io.github.kouzakiumi.dsh_pocket.settings.pluginToolCard
import io.github.kouzakiumi.dsh_pocket.settings.LocalRelayWeb
import io.github.kouzakiumi.dsh_pocket.settings.LocalWebPhoneLayout
import io.github.kouzakiumi.dsh_pocket.settings.rememberSessionJobs
import io.github.kouzakiumi.dsh_pocket.settings.QuickPanelPreferences
import io.github.kouzakiumi.dsh_pocket.settings.QuickPanelDestination
import io.github.kouzakiumi.dsh_pocket.settings.QuickPanelState
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import io.github.kouzakiumi.dsh_pocket.agent.hasSharedChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import kotlinx.serialization.Serializable
import io.github.kouzakiumi.dsh_pocket.settings.WorkspaceBrowser
import io.github.kouzakiumi.dsh_pocket.settings.share.isShareLink
import io.github.kouzakiumi.dsh_pocket.settings.AgentSettings
import io.github.kouzakiumi.dsh_pocket.settings.EngineSettings
import io.github.kouzakiumi.dsh_pocket.settings.AccountSettings
import io.github.kouzakiumi.dsh_pocket.settings.WithHostBalance
import io.github.kouzakiumi.dsh_pocket.settings.LowBalanceBanner
import io.github.kouzakiumi.dsh_pocket.settings.ChatUsageFooter
import io.github.kouzakiumi.dsh_pocket.settings.VoiceSettings
import io.github.kouzakiumi.dsh_pocket.settings.LocalVoiceModel
import io.github.kouzakiumi.dsh_pocket.settings.VoiceModelNotices
import io.github.kouzakiumi.dsh_pocket.settings.rememberVoiceSession
import io.github.kouzakiumi.dsh_pocket.settings.PermissionSettings
import io.github.kouzakiumi.dsh_pocket.settings.PresetSettings
import io.github.kouzakiumi.dsh_pocket.settings.PersonalizationSettings
import io.github.kouzakiumi.dsh_pocket.settings.UnavailableLocalSkillGateway
import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneSettings
import io.github.kouzakiumi.dsh_pocket.settings.ChannelSettings
import io.github.kouzakiumi.dsh_pocket.settings.ProviderSettings
import io.github.kouzakiumi.dsh_pocket.settings.SkillSettings
import io.github.kouzakiumi.dsh_pocket.terminal.TerminalRoute
import io.github.kouzakiumi.dsh_pocket.settings.ScheduleSettings
import io.github.kouzakiumi.dsh_pocket.settings.McpSettings
import io.github.kouzakiumi.dsh_pocket.settings.PluginSettings
import io.github.kouzakiumi.dsh_pocket.settings.marketPluginLinkName
import io.github.kouzakiumi.dsh_pocket.settings.MediaGenerationSheet
import io.github.kouzakiumi.dsh_pocket.settings.WithGeneratedMedia
import io.github.kouzakiumi.dsh_pocket.settings.rememberWorkspaceReplyImages
import io.github.kouzakiumi.dsh_pocket.settings.MediaSettings
import io.github.kouzakiumi.dsh_pocket.agent.AgentModeDefaults
import io.github.kouzakiumi.dsh_pocket.agent.AgentRoute
import io.github.kouzakiumi.dsh_pocket.agent.AgentChannelPicker
import io.github.kouzakiumi.dsh_pocket.agent.AgentDrawerBinding
import io.github.kouzakiumi.dsh_pocket.agent.AgentQuickLink
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.hive.HiveRoute
import io.github.kouzakiumi.dsh_pocket.hive.LocalHiveWorkspacePicker
import io.github.kouzakiumi.dsh_pocket.settings.share.ShareScreen
import io.github.kouzakiumi.dsh_pocket.hive.LocalHiveHostPreferenceKey
import io.github.kouzakiumi.dsh_pocket.settings.SessionLibrary
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.chat.chatBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshBackdrop
import io.github.kouzakiumi.dsh_pocket.core.design.DshHoldToConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame.Phase
import io.github.kouzakiumi.dsh_pocket.settings.WorktreeSession
import io.github.kouzakiumi.dsh_pocket.settings.rememberWorktreeSession
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

// null is the normal home. An empty member id opens the unsent draft over Hive.
@Serializable internal data class ChatListRoute(val hiveSession: String? = null)
@Serializable internal data class RemoteHostsPage(
    val focus: String? = null,
    val fromSettings: Boolean = false,
    val reopenRelay: Boolean = false,
)
@Serializable internal object AddSshHostPage
@Serializable internal data class RoomsRoute(val room: String? = null)
@Serializable internal object WorkspaceBrowserPage
@Serializable internal object WorkspacesPage
// File paths and conversation references stay in memory, outside the saved navigation stack.
private class ChatFilePreview(val chat: Conversation, val cwd: String?, val path: String)
@Serializable internal object AgentSettingsPage
@Serializable internal data class EngineSettingsPage(val section: String? = null)
@Serializable internal data class HostSettingsPage(val destination: ShellPage)
@Serializable internal object ChannelSettingsPage
@Serializable internal data class AgentChannelsPage(val backend: String)
@Serializable internal object ProviderSettingsPage
@Serializable internal data class ProviderSetupPage(val enterKey: Boolean)
@Serializable internal object SkillSettingsPage
@Serializable internal object SessionWebRoute
@Serializable internal data class CatalogWebRoute(val voiceInput: Boolean)
@Serializable internal object TeamRoute
@Serializable internal object ArtifactsRoute
@Serializable internal object ProgressRoute
@Serializable internal object CordisRoute
@Serializable internal object BotsRoute
@Serializable internal object JobsRoute
@Serializable internal object ExportRoutePage
@Serializable internal object TerminalRoutePage
@Serializable internal object DraftTerminalPage
@Serializable internal object SubagentTerminalPage
@Serializable internal data class ScheduleSettingsPage(val task: String? = null)
@Serializable internal object McpSettingsPage
@Serializable internal data class PluginSettingsPage(val plugin: String? = null, val initialBundle: String? = null)
@Serializable internal data class SubagentVisitRoute(
    val rootId: String, val parent: String, val id: String, val label: String? = null,
    val title: String? = null, val mode: String, val depth: Int, val running: Boolean = false,
    val model: String? = null, val teamMember: Boolean = false, val provider: String? = null,
)

internal fun subagentRouteOf(rootId: String, node: io.github.kouzakiumi.dsh_pocket.agent.SubagentNode) =
    SubagentVisitRoute(rootId, node.parent, node.id, node.label, node.title, node.mode, node.depth,
        node.running, node.model, node.teamMember, node.provider)

internal fun SubagentVisitRoute.subagentAddress() = io.github.kouzakiumi.dsh_pocket.agent.SubagentNode(
    parent, id, label, title, mode, depth, running, model, teamMember, provider,
)
@Serializable internal object MediaSettingsPage
@Serializable internal object AgentRoutePage
@Serializable internal data class LibraryRoute(val archivedOnly: Boolean = false)

internal tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext?.findComponentActivity()
    else -> null
}

/** Keeps the selected session subscribed only when the hosting Activity itself stopped. */
internal fun shouldKeepSessionOnStop(activityStarted: Boolean, routeLeaving: Boolean): Boolean =
    !activityStarted && !routeLeaving

internal class SettingsVisit(val page: ShellPage, val back: () -> Unit, val chat: () -> Unit, val focus: String? = null)

// Host-bound settings share the active connection but must have their own route stack.
internal fun ShellPage.menuRoute(): Any? = when {
    this == ShellPage.Remote -> RemoteHostsPage()
    availableBeforeLogin -> HostSettingsPage(this)
    else -> ShellEntry.Page(this).hostRoute()
}

@Composable
internal fun NativeConversations(
    strings: L10n,
    publisher: ShellNotificationPublisher,
    inbox: ShellInbox,
    options: ShellOptions, shell: ShellModel, config: ShellConfiguration,
    onVisualReplies: (Boolean) -> Unit,
    onSimple: (Boolean) -> Unit,
    onSetupPage: (ShellPage) -> Unit,
    onEngine: () -> Unit,
    onSettings: () -> Unit,
    quickPanel: QuickPanelPreferences,
    onSettingsSearch: () -> Unit = onSettings,
    model: ChatHostModel = viewModel(),
    menu: SettingsVisit? = null,
    onCloseRemoteMenu: () -> Unit = {},
) {
    SideEffect {
        model.bindInbox(inbox)
        model.setNotificationPrefs(options.alerts)
    }
    LaunchedEffect(inbox.current) { if (inbox.current == null) model.resumeAfterEntry() }
    val carrier = model.carrier
    val repair = inbox.current?.takeIf { it.routed && it.entry is ShellEntry.Repair }
    if (repair != null) LaunchedEffect(repair, model.loginIdentity, options.webHome) {
        val request = repair.entry as? ShellEntry.Repair ?: return@LaunchedEffect
        if (options.webHome || !request.accepts(model.loginIdentity, model.managedLocal, model.safeMode)) {
            model.finishEntry(repair)
        }
    }
    val localContext = LocalContext.current
    ObserveHostUi(shell.hostUi, model, strings)
    val context = localContext.applicationContext
    val activityLifecycle = remember(localContext) {
        localContext.findComponentActivity()?.lifecycle
    } ?: LocalLifecycleOwner.current.lifecycle
    if (menu != null && carrier == null) {
        val page = menu.page
        when {
            page == ShellPage.Remote -> RemoteHostPicker(strings, model, null, null, focus = menu.focus, onBack = menu.back)
            page.voiceLink != null -> VoiceSettings(strings, page.voiceLink, onBack = menu.back)
            page.phone != null -> {
                val service = remember(menu.page) { (context as? StandaloneChatHost)?.phoneSettings() }
                if (service == null) EntryProblem(strings.stateLinkOpenFailed, strings, menu.back)
                else PhoneSettings(strings, service, initialPage = page.phone.link,
                    onOpenEngine = onEngine, onBack = menu.back)
            }
            else -> EntryProblem(strings.stateLinkOpenFailed, strings, menu.back)
        }
        return
    }
    if (carrier == null) {
        LifecycleStartEffect(model) {
            model.foreground(true)
            onStopOrDispose { model.foreground(false) }
        }
        Surface(Modifier.fillMaxSize()) {
            BeforeLocalLogin(strings, model, shell, config, onSimple, onSetupPage) { setup, previous, refresh, skipKey ->
                val engine = model.engine
                var remote by remember(model, setup) { mutableStateOf(previous != null || setup == LaunchPage.Remote) }
                // Inline remote, phone and voice pages replace the login subtree. Keep their return target here.
                val home = rememberSaveable(model, setup) { mutableStateOf(SignedOutPage.InitialEngine) }
                val request = inbox.current?.takeIf { it.routed }
                val incoming = request?.takeIf { it.entry.opensRemote() }
                val page = (request?.entry as? ShellEntry.Page)?.page
                val phone = page?.phone
                if (page?.voiceLink != null) {
                    VoiceSettings(strings, page.voiceLink) { model.finishEntry(request) }
                } else if (phone != null && request != null) {
                    val service = remember(request) { (context as? StandaloneChatHost)?.phoneSettings() }
                    if (service == null) EntryProblem(strings.stateLinkOpenFailed, strings) { model.finishEntry(request) }
                    else PhoneSettings(strings, service, initialPage = phone.link,
                        onOpenEngine = onEngine, onBack = { model.finishEntry(request) })
                } else if (remote || incoming != null) {
                    key(incoming) {
                        RemoteHostPicker(
                            strings, model, source = null, offer = incoming?.entry as? ShellEntry.Pairing,
                            reopenRelay = incoming?.entry == ShellEntry.RelaySwitch,
                            focus = (incoming?.entry as? ShellEntry.Page)?.focus,
                            previous = if (incoming == null && model.firstLogin) previous else null,
                            onAccepted = {
                                remote = true
                                incoming?.let(model::finishEntry)
                            },
                            onBack = {
                                model.askRemoteSlim = false
                                if (setup == LaunchPage.Remote) refresh()
                                remote = false
                                model.stayOnLogin()
                                val returnToMenu = incoming === inbox.current &&
                                    (incoming?.entry as? ShellEntry.Page)?.fromSettings == true
                                incoming?.let(model::finishEntry)
                                if (returnToMenu) onCloseRemoteMenu()
                            },
                        )
                    }
                } else if (engine == null) LocalSignIn(model, strings) { remote = true }
                else ManagedHomeLogin(
                    strings, setup == LaunchPage.Home && model.maySignInLocally,
                    model.setupRuntime.report, model.setupRuntime.active, model.setupRuntime.failed,
                    model.connecting, model.localLoginFailed, connect = { model.connectManaged(automatic = true) },
                    chooseControls = model::stayOnLogin,
                ) {
                    fun pickRemote() { model.stayOnLogin(); remote = true }
                    SignedOutEngine(strings, home, model.setupRuntime.report, model.connecting,
                        loginFailed = model.localLoginFailed, readFailed = model.setupRuntime.failed, remoteLost = model.remoteLost,
                        settings = { model.stayOnLogin(); onSettings() }, remote = ::pickRemote,
                        signIn = { model.connectManaged() }) { back ->
                        EngineStatus(engine, strings, login = model, onRemote = ::pickRemote,
                            setup = setup, refreshSetup = refresh, skipKey = skipKey,
                            onDiagnostics = { inbox.offer(ShellEntry.Page(ShellPage.Diagnostics)) }, back = back)
                    }
                }
            }
        }
        return
    }
    if (model.askRemoteSlim && model.remoteHost && !model.workOnly) {
        OnboardingScaffold(step = 2, count = 2) {
            SlimOptions(strings, true) { value ->
                onSimple(value)
                model.askRemoteSlim = false
            }
        }
        return
    }
    val login = model.loginIdentity
    val shortcutRows = model.sessions
    val archived = model.workspace?.archivedIds
    val loaded = model.status == ChatHomeStatus.Ready && model.workspaceActions != null
    LaunchedEffect(login, strings, shortcutRows, archived, loaded) {
        if (loaded && archived != null && model.carrier === carrier) {
            model.publishRecents(strings, shortcutRows, archived)
        }
    }
    DisposableEffect(model, login, publisher, strings) {
        publisher.prepare(strings)
        val subscription = model.attachNotifications(strings) { effects ->
            publisher.publish(effects, model::openNotification)
        }
        val access = publisher.observeAccessChanges {
            model.refreshNotificationRequests()
            publisher.refreshAccess()
        }
        onDispose {
            access.close()
            subscription.close()
            publisher.clear()
        }
    }
    // Use the Activity's current visibility before connecting. A previous host might have
    // been disposed while hidden, and leaving an inner destination is not an Activity stop.
    val settings = (context as? StandaloneChatHost)?.deviceSettings
    val device = settings?.takeIf { model.managedLocal }
    val remote = settings?.remoteProtection?.takeIf { model.remoteHost && !model.safeMode }
    if (remote != null) {
        RemoteProtectionEffect(remote, model, activityLifecycle)
    } else {
        val service = device?.localServiceRunning
        val scope = rememberCoroutineScope()
        DisposableEffect(login, activityLifecycle, service) {
            if (!model.owns(carrier)) return@DisposableEffect onDispose {}
            fun updateVisibility() {
                if (!model.owns(carrier)) return
                NativeShellBackgroundService.setActivityVisible(
                    context, activityLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
                    engineRunning = service?.value == true,
                )
            }
            val observer = LifecycleEventObserver { _, _ -> updateVisibility() }
            updateVisibility()
            NativeShellBackgroundService.start(context)
            activityLifecycle.addObserver(observer)
            // Keep observing while STOPPED. The service can be replaced without replacing
            // the running engine. Its wake lock and foreground notification cover this login.
            val monitor = service?.let { running -> scope.launch { running.collect { updateVisibility() } } }
            onDispose {
                monitor?.cancel()
                activityLifecycle.removeObserver(observer)
                NativeShellBackgroundService.stop(context)
            }
        }
    }
    val selected = model.selection
    // Collect directly in a Composition-scoped effect (not collectAsStateWithLifecycle) so
    // background turn starts and completions keep updating the wake-lock gate while STOPPED.
    val liveStrings by rememberUpdatedState(strings)
    LaunchedEffect(selected, device, login, remote) {
        val liveOwner = Any()
        var live = false
        var active = false
        var binding: java.io.Closeable? = null
        val phone = if (device != null && !model.safeMode) (context as? StandaloneChatHost)?.phoneSettings() else null
        try {
            selected?.session?.state?.collect { frame ->
                if (phone != null && frame.phase == NativeChatFrame.Phase.READY && binding == null) {
                    binding = phone.bindOperator(carrier, selected.id) {
                        model.selection === selected && model.owns(carrier) && model.managedLocal && !model.safeMode &&
                            when (selected.session.state.value.phase) {
                                NativeChatFrame.Phase.READY, NativeChatFrame.Phase.PAUSED -> true
                                else -> false
                            }
                    }
                } else if (binding != null && frame.phase != NativeChatFrame.Phase.READY &&
                    frame.phase != NativeChatFrame.Phase.PAUSED) {
                    binding?.close()
                    binding = null
                }
                if (frame.running != active) {
                    active = frame.running
                    if (remote == null) NativeShellBackgroundService.setWorkActive(active)
                    device?.localTurn(active)
                }
                // A refused or child transcript can still report a running turn.
                val showLive = frame.running && frame.phase == NativeChatFrame.Phase.READY &&
                    model.selection === selected && model.owns(carrier)
                if (showLive != live) {
                    live = showLive
                    settings?.liveTurn(liveOwner, live, liveStrings)
                }
            }
        } finally {
            if (live) settings?.liveTurn(liveOwner, false, liveStrings)
            binding?.close()
            if (remote == null) NativeShellBackgroundService.setWorkActive(false)
            if (active) device?.localTurn(false)
        }
    }
    // A complete navigation graph belongs to exactly one login. In particular, a replaced
    // client's open editor must not be restored with a new host or a different service set.
    key(login) {
        val quick by quickPanel.state.collectAsStateWithLifecycle()
        val relay: @Composable (() -> Boolean, (() -> Unit)?) -> Unit = { owner, close ->
            RelayWebPage(carrier, strings, current = {
                model.owns(carrier) && model.relayHost && !model.agentOnly && !model.safeMode &&
                    model.status != ChatHomeStatus.SignInRequired && owner()
            }, onClose = close)
        }
        val voiceModel = model.voiceModel
        CompositionLocalProvider(
            LocalRelayWeb provides relay, LocalVoiceModel provides voiceModel,
            LocalWebPhoneLayout provides options.webPhoneLayout,
            LocalChatPreferences provides options.chat.copy(visualReplies = options.visualReplies, animations = options.animations),
        ) {
            val origin = model.localOrigin.takeIf { model.managedLocal && !model.safeMode && !model.agentOnly }
            WithHostBalance(carrier, origin, model.modelRevision, strings, current = {
                origin != null && model.owns(carrier) && origin == model.localOrigin &&
                    model.managedLocal && !model.safeMode && !model.agentOnly
            }) {
                WithHostHive(model, carrier) {
                    HostDestinations(strings, model, carrier, activityLifecycle, publisher, inbox, options, onVisualReplies,
                        onEngine, onSettings, onSettingsSearch, quick, onSetupPage, shell, menu, onCloseRemoteMenu)
                }
            }
            if (voiceModel != null) VoiceModelNotices(strings, voiceModel)
        }
    }
}

@Composable
private fun HostDestinations(
    strings: L10n, model: ChatHostModel, carrier: DshCarrier, activityLifecycle: Lifecycle,
    publisher: ShellNotificationPublisher,
    inbox: ShellInbox, options: ShellOptions, onVisualReplies: (Boolean) -> Unit,
    onEngine: () -> Unit, onSettings: () -> Unit, onSettingsSearch: () -> Unit, quick: QuickPanelState,
    onSetupPage: (ShellPage) -> Unit, shell: ShellModel, menu: SettingsVisit?,
    onCloseRemoteMenu: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val application = context as? StandaloneChatHost
    val agentHost = model.agentCarrier ?: return
    val hivePrivate = model.hivePrivate ?: return
    val profile = model.chatView?.hostId
    val agentDefaults = remember(agentHost, profile, model.loginIdentity, model.agentCommandInventory) {
        profile?.let { AgentModeDefaults(FlutterSharedPrefsStore(context), it.replaceFirst(':', '.'), model.agentCommandInventory) }
    }
    val availability = remember(carrier, profile) {
        profile?.let { AgentAvailability(FlutterSharedPrefsStore(context), it.substringBefore(':'), it.substringAfter(':')) }
    }
    val nav = rememberNavController()
    val botAlerts = rememberBotAlerts(carrier, model.loginIdentity, profile, !model.agentOnly && !model.safeMode,
        strings, options.alerts, publisher, activityLifecycle, current = { model.owns(carrier) }) {
        nav.navigate(BotsRoute) { launchSingleTop = true }
    }
    var preview by remember(carrier) { mutableStateOf<ChatFilePreview?>(null) }
    val back: () -> Unit = {
        if (menu != null && nav.previousBackStackEntry == null) menu.back() else nav.popBackStack()
    }
    fun returnToChat() {
        if (menu != null) menu.chat() else nav.popBackStack<ChatListRoute>(inclusive = false)
    }
    val active by nav.currentBackStackEntryAsState()
    if (active != null && nav.previousBackStackEntry?.destination?.hasRoute<RoomsRoute>() == true) {
        // The overlay and its room share one connection, including any in-memory attachment tray.
        io.github.kouzakiumi.dsh_pocket.hive.LocalHiveNetwork.current?.watch(full = true)
    }
    LaunchedEffect(carrier, active) { model.refreshKnownAgents(carrier) }
    val transfer = model.hiveTransfer
    LaunchedEffect(carrier, transfer, active) {
        if (transfer != null && active?.destination?.hasRoute<ChatListRoute>() == true && model.owns(carrier)) {
            nav.navigate(RoomsRoute()) { launchSingleTop = true }
        }
    }
    val delivery = inbox.current?.takeIf { it.routed }
    if (delivery != null && active != null && active?.destination?.hasRoute<ChatListRoute>() == false) {
        // Do not silently discard an open editor when another app brings the task forward.
        AlertDialog(
            onDismissRequest = { model.finishEntry(delivery) },
            title = { Text(strings.shellChatList) },
            confirmButton = { TextButton(onClick = {
                if (inbox.current === delivery && model.carrier === carrier) {
                    returnToChat()
                }
            }) { Text(strings.commonOpen) } },
            dismissButton = { TextButton(onClick = { model.finishEntry(delivery) }) { Text(strings.commonCancel) } },
        )
    }
    // A targeted workspace draft belongs to this login. The user's Web preference survives it.
    val useWeb = options.webHome && !model.workspaceInNative
    LaunchedEffect(carrier, options.webHome) {
        if (!options.webHome) model.resumeWebChoice(carrier)
    }
    val firstPage = remember(menu?.page) { menu?.page?.menuRoute() ?: ChatListRoute() }
    val motion = LocalPageMotion.current
    val destinations: NavGraphBuilder.() -> Unit = {
        composable<ChatListRoute> { pageEntry ->
            val member = remember(pageEntry) { pageEntry.toRoute<ChatListRoute>().hiveSession }
            val seatVisit = remember(pageEntry) { member?.let { hivePrivate.visitId } }
            fun privateSession() = when {
                seatVisit != hivePrivate.visitId -> null
                member == "" -> hivePrivate.activeKey?.takeIf { it.startsWith("dsh/") }?.removePrefix("dsh/")
                else -> member
            }
            val memberBack: (() -> Unit)? = if (member == null) null else ({
                if (nav.currentBackStackEntry === pageEntry) back()
            })
            val webHome = useWeb && member == null
            var routeLeaving by remember { mutableStateOf(false) }
            fun openDestination(route: Any) {
                if (model.carrier !== carrier || nav.currentDestination?.hasRoute<ChatListRoute>() != true) return
                val file = route as? ChatFilePreview
                if (file != null) {
                    val frame = file.chat.session.state.value
                    if (model.selection !== file.chat || !model.owns(carrier) || file.cwd != frame.cwd ||
                        (frame.phase != Phase.READY && frame.phase != Phase.PAUSED)) return
                }
                if (route is SelectedBackend) {
                    if (!model.owns(carrier) || model.agentCarrier !== agentHost ||
                        !agentHost.allowsEndpoint("agentBackends/call") || model.connecting) return
                    val id = route.row?.id
                    if (!route.needsPage) {
                        val view = model.chatView ?: return
                        // Only the empty editor's Change action carries a new-chat request.
                        if (route.newChat && id == null && !model.agentOnly && !webHome) {
                            if (nav.currentBackStackEntry === pageEntry) model.showNewChat(model.selection)
                            return
                        }
                        if (!view.engine.select(id, startFor = agentHost.takeIf { route.newChat && !webHome && !model.agentOnly }) {
                                model.owns(carrier) && model.chatView === view &&
                                model.agentCarrier === agentHost && nav.currentBackStackEntry === pageEntry }) return
                        if (id != null) inbox.choseAgent()
                        if (id == null || (!webHome && !model.agentOnly)) return
                    }
                }
                val terminal = if (route == DraftTerminalPage) model.captureDraftTerminal(carrier) ?: run {
                    if (model.owns(carrier) && model.selection == null) {
                        model.error = strings.remoteWorkspaceErrLoad
                        if (model.workspaceFailed) model.followWorkspace()
                    }
                    return
                } else null
                preview = file
                if (route == AgentRoutePage || route is SelectedBackend) model.setMemberChat(carrier, null)
                routeLeaving = true
                // Cordis consumes dynamic-package and request-run events from this same registration.
                // Workspace management reads the same live directory as the drawer. Retiring it
                // here would invalidate current edits and open a duplicate feed on the next page.
                if (route != WorkspacesPage) model.foreground(false, keepSession = route == CordisRoute)
                if (route is SelectedBackend) {
                    val backend = requireNotNull(route.row)
                    if (route.needsPage) nav.navigate(AgentSettingsPage) else nav.navigate(AgentRoutePage)
                    nav.currentBackStackEntry?.takeIf { it !== pageEntry }?.let {
                        AgentVisit.of(it).select(agentHost, backend.id, choose = route.chooseAfterLogin,
                            browseOnly = !route.needsPage && !route.newChat)
                    }
                } else {
                    nav.navigate(if (file == null) route else WorkspaceBrowserPage) { launchSingleTop = true }
                    if (terminal != null) nav.currentBackStackEntry?.takeIf { it !== pageEntry }?.let {
                        DraftTerminalVisit.of(it).target = terminal
                    }
                }
            }
            val request = inbox.current?.takeIf { it.routed }
            val page = (request?.entry as? ShellEntry.Page)?.page
            if (request != null && (request.entry.opensRemote() || page?.availableBeforeLogin == true)) LaunchedEffect(request) {
                if (inbox.current === request && model.carrier === carrier) {
                    if (page?.availableBeforeLogin == true) openDestination(HostSettingsPage(page)) else {
                        val remotePage = request.entry as? ShellEntry.Page
                        model.stagePairing(carrier, request.entry as? ShellEntry.Pairing)
                        openDestination(RemoteHostsPage(
                            focus = remotePage?.focus,
                            fromSettings = remotePage?.fromSettings == true,
                            reopenRelay = request.entry == ShellEntry.RelaySwitch,
                        ))
                    }
                    model.finishEntry(request)
                }
            }
            if (model.agentOnly) {
                AgentOnlyHome(strings, model, carrier, request, onSettings, ::openDestination)
                return@composable
            }
            LifecycleStartEffect(model, webHome) {
                routeLeaving = false
                val owner = Any()
                model.foreground(true, web = webHome, owner = owner)
                onStopOrDispose {
                    // Use the real Activity lifecycle (not NavBackStackEntry's) so route changes
                    // and pops pause the session, while an actual Activity stop keeps it alive.
                    // Reading older pages for an explicit share uses this same session.
                    val sharing = (inbox.current?.entry as? ShellEntry.Share)?.conversation
                    val keepSession = (sharing != null && sharing === model.selection) || shouldKeepSessionOnStop(
                        activityStarted = activityLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
                        routeLeaving = routeLeaving,
                    )
                    val finishing = privateSession()?.let { hivePrivate.waitingFor("dsh/$it") } == true
                    if (nav.currentDestination?.hasRoute<WorkspacesPage>() != true ||
                        !activityLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        model.foreground(false, keepSession = keepSession || finishing, owner = owner)
                    }
                }
            }
            if (member != null) {
                val chat = model.selection
                val target = member.takeIf { it.isNotEmpty() }
                if (target != null && chat?.id != target) {
                    // Do not expose a different chat while waiting for the directory baseline.
                    if (model.status == ChatHomeStatus.Loading) LinearProgressIndicator()
                    else EntryProblem(strings.stateLinkOpenFailed, strings, back)
                    return@composable
                }
                if (chat != null && chat.id == privateSession()) {
                    val frame by chat.session.state.collectAsStateWithLifecycle()
                    LaunchedEffect(chat, frame) {
                        if (frame.phase == Phase.READY && frame.session == chat.id && model.selection === chat &&
                            model.owns(carrier) && chat.id == privateSession()) {
                            hivePrivate.update("dsh/" + chat.id, frame.items, frame.running, frame.inbox.isNotEmpty())
                        }
                    }
                }
                DisposableEffect(pageEntry) {
                    onDispose {
                        privateSession()?.let { model.finishHiveChat(carrier, it) }
                        if (seatVisit == hivePrivate.visitId && hivePrivate.pendingAgent == "dsh") hivePrivate.leave()
                    }
                }
            }
            if (webHome && model.status != ChatHomeStatus.SignInRequired) {
                WebHomeRoute(strings, model, carrier, shell, options, request, ::openDestination,
                    onSettings = {
                        routeLeaving = true
                        model.foreground(false)
                        onSettings()
                    })
            } else {
            var backdropCovered by remember { mutableStateOf(false) }
            ChatPageBackdrop(!options.animations, options.lightweight, covered = backdropCovered) { wallpaper ->
                val catalogs = rememberHeaderCatalog(model)
                val catalog = catalogs?.state?.collectAsStateWithLifecycle()?.value?.catalog
                val selected = model.selection
                val grant = model.agentDirectory
                val setup = remember(selected, carrier, grant, catalogs) {
                    fun active() = !routeLeaving && model.owns(carrier) && model.selection === selected &&
                        model.agentDirectory === grant && model.chatCatalog === catalogs &&
                        nav.currentDestination?.hasRoute<ChatListRoute>() == true
                    ChatModelSetup(read = {
                        ProviderApi(carrier).setup(::active)
                    }, open = { entry ->
                        if (active()) openDestination(when (entry) {
                            ProviderEntry.List -> ProviderSettingsPage
                            ProviderEntry.EnterKey -> ProviderSetupPage(true)
                            ProviderEntry.Add -> ProviderSetupPage(false)
                        })
                    })
                }
                val credentials = model.modelRevision
                val safe = model.safeMode
                val extras = remember(selected, carrier, grant, credentials, model.managedLocal, safe) {
                    if (model.agentOnly) null else HostModelExtras(carrier, model.managedLocal && !safe,
                        active = { !routeLeaving && model.owns(carrier) && model.selection === selected &&
                            model.agentDirectory === grant && model.modelRevision == credentials && model.safeMode == safe &&
                            nav.currentDestination?.hasRoute<ChatListRoute>() == true },
                        root = { id -> selected != null && selected.id == id &&
                            selected.session.state.value.actions?.let(selected::owns) == true &&
                            model.sessions.any { it.sessionId == id && !it.isSubagent } })
                }
                CompositionLocalProvider(
                    LocalHeaderCatalog provides catalog,
                    LocalChatModelSetup provides setup,
                    LocalChatModelCatalog provides catalogs,
                    LocalChatModelExtras provides extras,
                    LocalChatPreferences provides options.chat.copy(
                        wallpaper = wallpaper, visualReplies = options.visualReplies, animations = options.animations,
                    ),
                ) {
                    ChatListContent(
                        pageCurrent = { nav.currentBackStackEntry === pageEntry && !routeLeaving },
                        visits = shell.visits, updates = shell.updates, botAlerts = botAlerts, memberBack = memberBack,
                        model = model, strings = strings, inbox = inbox, quick = quick, simple = options.simple,
                        webHome = useWeb,
                        onSwitchWeb = {
                            if (model.owns(carrier)) {
                                if (options.webHome && model.workspaceInNative) model.resumeWebChoice(carrier)
                                else shell.change { interfaceMode(!options.webHome) }
                            }
                        },
                        reducedMotion = !options.animations || options.lightweight,
                        onSetupPage = onSetupPage,
                        onSettings = {
                            routeLeaving = true
                            model.foreground(false, keepSession = false)
                            onSettings()
                        },
                        onEngine = {
                            routeLeaving = true
                            model.foreground(false, keepSession = false)
                            onEngine()
                        },
                        onSettingsSearch = {
                            routeLeaving = true
                            model.foreground(false, keepSession = false)
                            onSettingsSearch()
                        },
                        navigate = ::openDestination,
                        onCovered = { backdropCovered = it },
                    )
                }
            }
            }
        }
        composable<AddSshHostPage> {
            RemoteHostPicker(strings, model, carrier, null, addSsh = true) {
                if (model.carrier === carrier) nav.popBackStack()
            }
        }
        composable<RemoteHostsPage> { entry ->
            val route = entry.toRoute<RemoteHostsPage>()
            RemoteHostPicker(
                strings, model, carrier, model.pairing(carrier),
                reopenRelay = route.reopenRelay,
                focus = route.focus ?: menu?.focus,
            ) {
                model.stagePairing(carrier, null)
                if (route.fromSettings) {
                    if (nav.currentBackStackEntry === entry) nav.popBackStack()
                    onCloseRemoteMenu()
                } else {
                    back()
                }
            }
        }
        composable<AgentRoutePage> { entry ->
            fun current() = model.owns(carrier) && model.agentCarrier === agentHost && nav.currentBackStackEntry === entry
            val visit = remember(entry) { AgentVisit.of(entry) }.takeIf { it.ownedBy(agentHost) }
            val terminal = rememberAgentTerminal(model, carrier, ::current)
            val palette = rememberAgentCommandPalette(model, strings, terminal, ::current)
            val agentExtras = remember(model, carrier, strings) { shellAgentCallbacks(model, carrier, strings) }
            val disabled by produceState<Set<String>?>(model.disabledAgents, availability) {
                value = withContext(Dispatchers.IO) { availability?.disabledBackends().orEmpty() }
            }
            val hidden = disabled
            if (terminal.showing) terminal.Screen(strings)
            else ChatPageBackdrop(!options.animations, options.lightweight) { wallpaper ->
                if (hidden == null) Box(
                    Modifier.fillMaxSize()
                        .let { if (wallpaper) it else it.dshBackdrop() }
                        .safeDrawingPadding(),
                ) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else CompositionLocalProvider(
                    LocalChatPreferences provides options.chat.copy(
                        wallpaper = wallpaper, visualReplies = options.visualReplies, animations = options.animations,
                    ),
                ) {
                val member = remember(entry) { model.memberChat(carrier) }
                val overHive = remember(entry) { nav.previousBackStackEntry?.destination?.hasRoute<RoomsRoute>() == true }
                val privateVisit = remember(entry) { hivePrivate.visitId.takeIf { overHive } }
                val creating = remember(entry) {
                    overHive && member == null && visit?.live == null && visit?.backend != null &&
                        visit.backend == hivePrivate.pendingAgent
                }
                val hostBusyEnter = if (!model.agentOnly && !model.safeMode && carrier.allowsEndpoint("settings/describe"))
                    io.github.kouzakiumi.dsh_pocket.settings.rememberHostBusyEnter(carrier, strings, ::current) else null
                val busySteer = hostBusyEnter == "steer"
                val hostLabel = agentHostLabel(model.hostKind, strings)
                val quickDestinations = if (overHive) emptyList() else quick.items.filter { item ->
                    when (item) {
                        QuickPanelDestination.Features -> !model.agentOnly && !useWeb
                        QuickPanelDestination.Plugins -> !model.agentOnly && model.pluginEntryGrant != null
                        QuickPanelDestination.Web, QuickPanelDestination.Engine -> !model.agentOnly
                        else -> true
                    }
                }
                val standaloneSnapshots = model.agentDirectory?.sessionSnapshots
                val standaloneQuotaSnapshots = remember(model.loginIdentity, model.chatView?.hostId) {
                    model.chatView?.hostId?.let {
                        io.github.kouzakiumi.dsh_pocket.chat.AgentQuotaSnapshotStore(
                            FlutterSharedPrefsStore(context.applicationContext), it.replaceFirst(':', '.'),
                        )
                    }
                }
                AgentRoute(agentHost, strings, back, hidden, initialSessionKey = member?.key, drafts = model.agentDrafts,
                    directReturn = visit?.live != null || visit?.backend != null || member != null,
                    pluginPane = agentPluginPane(model, carrier, strings),
                    channelLabel = { channel, id -> io.github.kouzakiumi.dsh_pocket.settings.rememberAgentChannelLabel(channel, id, strings) },
                    modeDefaults = agentDefaults.takeUnless { overHive },
                    sessionSnapshots = standaloneSnapshots.takeUnless { overHive },
                    quotaSnapshots = standaloneQuotaSnapshots.takeUnless { overHive },
                    initialBackends = model.agentDirectory?.snapshot(strings.locale.tag)?.backends,
                    hostLabel = hostLabel,
                    initialRoomSession = member?.takeIf { overHive }?.let {
                        io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary(
                            it.key.substringAfter('/'), it.title.orEmpty(), it.cwd)
                    },
                    onLocalSend = { key, request, text ->
                        if (privateVisit == hivePrivate.visitId) hivePrivate.sent(key, request, text)
                    },
                    onLocalFrame = { key, items, running, queued ->
                        if (privateVisit == hivePrivate.visitId) hivePrivate.update(key, items, running, queued)
                    },
                    onLocalLeave = { if (privateVisit == hivePrivate.visitId) hivePrivate.leave() },
                    onLocalCreated = if (!creating) null else { key ->
                        current() && privateVisit == hivePrivate.visitId && hivePrivate.bindFresh(key)
                    },
                    overHive = overHive,
                    hiveEntry = {
                        val watch = io.github.kouzakiumi.dsh_pocket.hive.LocalHiveNetwork.current?.watch(full = true)
                        if (watch != null) {
                            val snapshot by watch.view.collectAsStateWithLifecycle()
                            io.github.kouzakiumi.dsh_pocket.hive.HiveEntryCard(snapshot, strings) {
                                if (current()) {
                                    if (overHive) back() else nav.navigate(RoomsRoute())
                                }
                            }
                        }
                    },
                    hive = { key ->
                        HiveHeaderButton(model, null, strings, agent = true, agentKey = key) { room ->
                            if (current()) {
                                if (overHive) back() else nav.navigate(RoomsRoute(room))
                            }
                        }
                    },
                    onLocalDismiss = { key ->
                        if (privateVisit != hivePrivate.visitId) null else hivePrivate.dismiss(key)?.let { tail ->
                            io.github.kouzakiumi.dsh_pocket.agent.AgentReplyTail(
                                { model.owns(carrier) && tail.active }, tail::take, tail::close)
                        }
                    },
                    onDetected = { if (current()) model.rememberAgents(carrier, agentHost, it) },
                    onTerminal = if (!terminal.available) null else ({ chat, valid -> terminal.open(chat.cwd, valid) }),
                    palette = palette, busySteer = busySteer, hostBusyEnter = hostBusyEnter,
                    current = ::current,
                    local = model.managedLocal,
                    onLoginTerminal = terminal.loginAction,
                    onChannels = { if (current()) nav.navigate(ChannelSettingsPage) },
                    channelEntry = { channel, open ->
                        io.github.kouzakiumi.dsh_pocket.settings.AgentChannelEntry(
                            channel, strings, open, inSection = false, leading = { ChatGlyph(0xe0a4) },
                        )
                    },
                    onProviders = if (model.agentOnly || model.safeMode) null else ({
                        if (current()) nav.navigate(ProviderSettingsPage)
                    }),
                    onBackendChannels = { if (current()) nav.navigate(AgentChannelsPage(it)) },
                    channelPicker = hostChannelPicker(agentHost, strings, ::current),
                    checklist = { rows, running ->
                        io.github.kouzakiumi.dsh_pocket.settings.SessionChecklist(strings, rows, running)
                    },
                    quickPanelEnabled = quick.canOpen(true),
                    quickLinks = quickDestinations.map { item ->
                        AgentQuickLink(item.id, item.label(strings), item.icon) {
                            if (current()) when (item) {
                                QuickPanelDestination.Web -> nav.navigate(SessionWebRoute)
                                QuickPanelDestination.Remote -> nav.navigate(RemoteHostsPage())
                                QuickPanelDestination.Plugins -> nav.navigate(PluginSettingsPage())
                                QuickPanelDestination.Engine -> if (model.managedLocal) onEngine() else nav.navigate(EngineSettingsPage())
                                QuickPanelDestination.Settings -> onSettings()
                                QuickPanelDestination.SettingsSearch -> onSettingsSearch()
                                QuickPanelDestination.Features -> {
                                    model.chatView?.featuresFor(model.selection?.id)?.show()
                                    returnToChat()
                                }
                            }
                        }
                    },
                    initialBackend = visit?.backend, initialLive = visit?.live,
                    takeNewChat = if (visit?.browseOnly == true) ({ false }) else null,
                    takeLoginChoice = { id -> visit?.takeLoginChoice(agentHost, id) == true },
                    onBackendSettings = { row ->
                        if (current()) {
                            nav.navigate(AgentSettingsPage)
                            nav.currentBackStackEntry?.takeIf { it !== entry }?.let {
                                AgentVisit.of(it).select(agentHost, row.id)
                            }
                        }
                    },
                    onInitialSessionHandled = {
                        if (model.memberChat(carrier) == member) model.setMemberChat(carrier, null)
                    },
                    newChatCwd = agentExtras.newChatCwd,
                    workspacePicker = agentExtras.workspacePicker,
                    shareReply = agentExtras.shareReply,
                    replyReader = agentExtras.replyReader)
                terminal.Notice(strings)
                }
            }
        }
        composable<PluginSettingsPage> { entry ->
            val route = entry.toRoute<PluginSettingsPage>()
            val grant = model.pluginEntryGrant
            if (grant == null) {
                LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
                return@composable
            }
            // PluginSettings remembers its gateway. Replace the gateway and its Web bridge together.
            key(grant) {
                fun current() = model.pluginEntryGrant === grant && model.owns(carrier)
                val web = rememberStablePluginWeb(model, carrier, grant)
                PluginSettings(carrier, strings, onBack = {
                    if (nav.currentBackStackEntry === entry && current()) back()
                }, current = ::current,
                    local = model.managedLocal, web = web, safeMode = model.safeMode,
                    relay = model.relayHost,
                    restart = pluginRestart(model.engine) {
                        nav.currentBackStackEntry === entry && current() && model.managedLocal && !model.safeMode
                    },
                    linked = route.plugin, initialBundle = route.initialBundle, preferenceHost = model.pluginPreferenceHost,
                    sessionId = model.selection?.id, localDirect = model.localDirect,
                    onConnectors = {
                        if (nav.currentBackStackEntry === entry && current()) nav.navigate(McpSettingsPage)
                    })
            }
        }
        composable<MediaSettingsPage> { entry ->
            MediaSettings(carrier, strings, back, current = { model.owns(carrier) }, onPlugins = {
                if (nav.currentBackStackEntry === entry && model.owns(carrier)) nav.navigate(PluginSettingsPage())
            })
        }
        composable<EngineSettingsPage> { entry ->
            val grant = model.agentDirectory
            fun current() = nav.currentBackStackEntry === entry && model.owns(carrier) && model.agentDirectory === grant
            fun show(route: Any) {
                if (current()) nav.navigate(route)
            }
            key(grant) {
                EngineSettings(
                    carrier, strings, back,
                    onProviders = { show(ProviderSettingsPage) }, onMcp = { show(McpSettingsPage) },
                    onPlugins = { show(PluginSettingsPage()) },
                    initialNamespace = entry.toRoute<EngineSettingsPage>().section,
                    current = ::current, local = model.managedLocal,
                )
            }
        }
        composable<McpSettingsPage> { entry ->
            McpSettings(carrier, strings, back, current = {
                model.owns(carrier) && nav.currentBackStackEntry === entry
            }, local = model.managedLocal, safeMode = model.safeMode)
        }
        composable<HostSettingsPage> { entry ->
            val destination = entry.toRoute<HostSettingsPage>().destination
            val selected = model.selection
            val local = model.managedLocal
            fun current() = model.owns(carrier) && selected === model.selection
            fun openSession(id: String) {
                if (current() && nav.currentBackStackEntry === entry) {
                    model.requestSession(carrier, id)
                    returnToChat()
                }
            }
            when (destination) {
                ShellPage.Voice, ShellPage.VoiceReading -> VoiceSettings(
                    strings, destination.voiceLink, carrier.takeIf { local },
                    remoteCarrier = carrier.takeIf { model.relayHost && !model.agentOnly },
                    account = remember(entry) { model.voiceAccount(carrier) }, current = ::current, onBack = back,
                )
                ShellPage.Account -> {
                    val origin = model.localOrigin
                    if (origin == null) EntryProblem(strings.phoneControlRemoteHost, strings, back)
                    else AccountSettings(carrier, origin, strings,
                        isCurrent = { current() && model.localOrigin == origin },
                        onProviders = { if (current()) nav.navigate(ProviderSettingsPage) },
                        onCredentialsChanged = { model.credentialsChanged(carrier) },
                        onAccountSetup = { signedIn ->
                            if (current() && model.managedLocal && !model.safeMode && model.localOrigin == origin) {
                                shell.rememberCompletedAccountLogin(signedIn)
                            }
                        },
                        onBack = back)
                }
                ShellPage.Permissions -> PermissionSettings(
                    carrier, selected?.id, strings, remember(entry, local) {
                        if (local) application?.localPermissions else null
                    }, ::current,
                    onPhoneControl = { if (current()) nav.navigate(HostSettingsPage(ShellPage.PhoneConfirm)) },
                    onEngine = onEngine, onBack = back,
                )
                ShellPage.Personalization, ShellPage.ReplyPrefs -> {
                    val normal = local && !model.safeMode
                    val profile = remember(entry, normal) { if (normal) application?.personalization() else null }
                    if (profile == null && destination == ShellPage.ReplyPrefs)
                        EntryProblem(strings.phoneControlRemoteHost, strings, back)
                    else PersonalizationSettings(
                        strings, profile, ::current, back,
                        onPresets = { if (current()) nav.navigate(HostSettingsPage(ShellPage.Presets)) },
                        visualReplies = options.visualReplies,
                        onVisualReplies = { if (current() && model.managedLocal && !model.safeMode) onVisualReplies(it) },
                        initialReply = destination == ShellPage.ReplyPrefs,
                    )
                }
                ShellPage.Presets -> PresetSettings(
                    carrier, strings, model.sessions.firstOrNull { it.sessionId == selected?.id }?.cwd ?: model.defaultCwd,
                    isCurrent = ::current, onSession = ::openSession, onBack = back,
                )
                else -> {
                    val service = remember(entry) { application?.phoneSettings() }
                    if (service == null || destination.phone == null) EntryProblem(strings.stateLinkOpenFailed, strings, back)
                    else PhoneSettings(strings, service, initialPage = destination.phone.link, isLocalHost = local,
                        onOpenEngine = onEngine,
                        onUsePhoneSkill = if (!local || selected == null) null else { name ->
                            if (current() && nav.currentBackStackEntry === entry && model.managedLocal && selected.insertSkill(name)) {
                                returnToChat()
                            }
                        },
                        onOpenPhoneSession = if (local) ::openSession else null,
                        onManageProviders = if (local) ({ if (current()) nav.navigate(ProviderSettingsPage) }) else null,
                        onBack = back)
                }
            }
        }
        composable<ScheduleSettingsPage> { entry ->
            LifecycleStartEffect(model) {
                model.schedules(true)
                onStopOrDispose { model.schedules(false) }
            }
            ScheduleSettings(carrier, strings, back, initialSession = model.selection?.id,
                initialTask = entry.toRoute<ScheduleSettingsPage>().task, queue = model::queueSchedule)
        }
        composable<CatalogWebRoute> { entry ->
            val host = remember(entry) { model.pluginWeb(carrier) }
            val voiceInput = entry.toRoute<CatalogWebRoute>().voiceInput
            io.github.kouzakiumi.dsh_pocket.settings.SessionWeb(
                host, null, model.managedLocal, model.relayHost, strings,
                current = { model.owns(carrier) && nav.currentBackStackEntry === entry },
                onClose = back, voiceInput = voiceInput)
        }
        composable<SessionWebRoute> { entry ->
            val selected = remember(entry) { model.selection }
            val host = remember(entry) { model.pluginWeb(carrier) }
            io.github.kouzakiumi.dsh_pocket.settings.SessionWeb(
                host, selected?.id, model.managedLocal, model.relayHost, strings,
                current = { model.owns(carrier) && model.selection === selected }, onClose = back)
        }
        composable<TeamRoute> { entry ->
            val selected = remember(entry) { model.selection }
            if (selected === model.selection && model.owns(carrier)) {
                fun active() = model.selection === selected && model.owns(carrier) && nav.currentBackStackEntry === entry
                val catalog = model.chatCatalog?.state?.collectAsStateWithLifecycle()?.value?.catalog
                CompositionLocalProvider(LocalHeaderCatalog provides catalog) {
                    io.github.kouzakiumi.dsh_pocket.agent.AgentTeamPage(carrier, selected?.id.orEmpty(), strings, back,
                        current = ::active, workOnly = model.workOnly, drafts = model.childDrafts,
                        unavailable = { failed, refresh ->
                            io.github.kouzakiumi.dsh_pocket.settings.TeamPlugin(
                                carrier, strings, model.managedLocal, model.safeMode, failed, ::active, refresh)
                        },
                        onOpenSubagent = { node ->
                            if (active() && selected != null) nav.navigate(subagentRouteOf(selected.id, node))
                        })
                }
            } else LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
        }
        composable<SubagentVisitRoute> { entry ->
            val route = entry.toRoute<SubagentVisitRoute>()
            val selected = remember(entry) { model.selection }
            if (selected != null && selected === model.selection && selected.id == route.rootId && model.owns(carrier)) {
                val frame by selected.session.state.collectAsStateWithLifecycle()
                val rows = model.hostSessions
                val nodes = remember(route.rootId, rows) {
                    io.github.kouzakiumi.dsh_pocket.agent.subagentLineage(route.rootId, rows)
                }
                fun current() = model.owns(carrier) && model.selection === selected && nav.currentBackStackEntry === entry
                ChatPageBackdrop(!options.animations, options.lightweight) { wallpaper ->
                    CompositionLocalProvider(
                        LocalHeaderCatalog provides model.chatCatalog?.state?.collectAsStateWithLifecycle()?.value?.catalog,
                        LocalChatPreferences provides options.chat.copy(
                            wallpaper = wallpaper, visualReplies = options.visualReplies, animations = options.animations,
                        ),
                    ) {
                        val hostLabel = agentHostLabel(model.hostKind, strings)
                        val address = route.subagentAddress()
                        val subagentShortcuts = remember(quick.items, model.agentOnly, model.pluginEntryGrant) {
                            quick.items.filter { item ->
                                when (item) {
                                    QuickPanelDestination.Features -> false
                                    QuickPanelDestination.Plugins -> !model.agentOnly && model.pluginEntryGrant != null
                                    QuickPanelDestination.Web, QuickPanelDestination.Engine -> !model.agentOnly
                                    else -> true
                                }
                            }
                        }
                        fun openSubagentShortcut(item: QuickPanelDestination) {
                            if (!model.owns(carrier) || model.selection !== selected || nav.currentBackStackEntry !== entry) return
                            when (item) {
                                QuickPanelDestination.Web -> nav.navigate(SessionWebRoute)
                                QuickPanelDestination.Remote -> nav.navigate(RemoteHostsPage())
                                QuickPanelDestination.Plugins -> nav.navigate(PluginSettingsPage())
                                QuickPanelDestination.Engine -> if (model.managedLocal) onEngine() else nav.navigate(EngineSettingsPage())
                                QuickPanelDestination.Settings -> onSettings()
                                QuickPanelDestination.SettingsSearch -> onSettingsSearch()
                                QuickPanelDestination.Features -> Unit
                            }
                        }
                        io.github.kouzakiumi.dsh_pocket.agent.SubagentVisit(
                            carrier, nodes, frame, address, strings,
                            current = ::current,
                            drafts = model.childDrafts, back = { nav.leaveSubagent(entry) },
                            quickPanelEnabled = quick.canOpen(true),
                            quickPanel = { slide ->
                                SubagentQuickPanel(
                                    slide = slide,
                                    selected = if (address.teamMember) address else nodes.singleOrNull {
                                        it.id == address.id && it.parent == address.parent && it.mode == address.mode
                                    } ?: address,
                                    parentTitle = route.parentTitle(nodes, rows, frame.title),
                                    workspace = route.childRow(rows)?.cwd,
                                    nodes = nodes,
                                    s = strings,
                                    host = hostLabel,
                                    shortcuts = subagentShortcuts,
                                    onBackToParent = {
                                        if (current() && rows === model.hostSessions)
                                            nav.openSubagentParent(entry, nodes, ::returnToChat)
                                    },
                                    onOpenSubagent = { node ->
                                        if (current() && rows === model.hostSessions && node in nodes && node.mode != "external") {
                                            nav.navigate(subagentRouteOf(selected.id, node))
                                        }
                                    },
                                    onTerminal = if (route.canOfferTerminal(carrier, rows)) ({
                                        if (current() && rows === model.hostSessions) nav.navigate(SubagentTerminalPage)
                                    }) else null,
                                    onOpenShortcut = ::openSubagentShortcut,
                                )
                            })
                    }
                }
            } else LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
        }
        composable<ArtifactsRoute> { entry ->
            val selected = remember(entry) { model.selection }
            if (selected != null && selected === model.selection && model.owns(carrier)) {
                val frame by selected.session.state.collectAsStateWithLifecycle()
                val cwd = remember(entry) { frame.cwd }
                io.github.kouzakiumi.dsh_pocket.settings.SessionArtifactsPage(
                    carrier, selected.id, strings, frame,
                    artifactHost = profile ?: model.loginIdentity,
                    local = remember(entry, model.managedLocal) { if (model.managedLocal) application?.localPermissions else null },
                    current = { model.selection === selected && model.owns(carrier) &&
                        selected.session.state.value.cwd == cwd && nav.currentBackStackEntry === entry },
                    onBack = { if (nav.currentBackStackEntry === entry) back() },
                    renderMarkdown = { text ->
                        ChatMarkdown(text, onLink = chatLinkHandler(model, selected, inbox, strings),
                            labels = ChatMarkdownLabels.fromL10n(strings))
                    })
            } else LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
        }
        composable<ProgressRoute> { entry ->
            val selected = remember(entry) { model.selection }
            if (selected != null && selected === model.selection && model.owns(carrier)) {
                val frame by selected.session.state.collectAsStateWithLifecycle()
                io.github.kouzakiumi.dsh_pocket.settings.SessionProgressPage(carrier, selected.id, strings, back, frame.running) {
                    model.selection === selected && model.owns(carrier) && nav.currentBackStackEntry === entry
                }
            } else LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
        }
        composable<CordisRoute> { entry ->
            val selected = remember(entry) { model.selection }
            val web = remember(entry) { model.pluginWeb(carrier) }
            io.github.kouzakiumi.dsh_pocket.settings.CordisPage(
                carrier, selected?.id, strings, onBack = { if (nav.currentBackStackEntry === entry) back() },
                current = { model.selection === selected && model.owns(carrier) && nav.currentBackStackEntry === entry },
                host = web, local = model.managedLocal, relay = model.relayHost,
                refreshKey = selected?.session?.state?.collectAsStateWithLifecycle()?.value?.cordisRevision ?: 0L)
        }
        composable<BotsRoute> { entry ->
            fun active() = model.owns(carrier) && nav.currentBackStackEntry === entry
            val credentials = model.modelRevision
            val safe = model.safeMode
            val extras = remember(entry, carrier, credentials, model.managedLocal, safe) {
                if (model.agentOnly) null else HostModelExtras(carrier, model.managedLocal && !safe,
                    active = { active() && model.modelRevision == credentials && model.safeMode == safe },
                    root = { false })
            }
            CompositionLocalProvider(LocalChatModelCatalog provides model.chatCatalog, LocalChatModelExtras provides extras) {
                BotPage(carrier, strings, back, ::active, directory = model.chatDirectory,
                    hostKind = model.hostKind, alerts = botAlerts,
                    web = remember(entry) { model.pluginWeb(carrier) }, local = model.managedLocal, relay = model.relayHost) {
                    if (active()) nav.navigate(PluginSettingsPage("ds-bot"))
                }
            }
        }
        composable<JobsRoute> { entry ->
            val selected = remember(entry) { model.selection }
            if (selected != null && selected === model.selection && model.owns(carrier)) {
                io.github.kouzakiumi.dsh_pocket.settings.JobsPage(carrier, selected.id, strings, back) {
                    model.selection === selected && model.owns(carrier) && nav.currentBackStackEntry === entry
                }
            } else LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
        }
        composable<ExportRoutePage> { entry ->
            val selected = remember(entry) { model.selection }
            fun current() = model.owns(carrier) && model.selection === selected && nav.currentBackStackEntry === entry
            if (selected != null && selected === model.selection && model.owns(carrier)) {
                SessionExportPage(carrier, selected.id, strings, back, ::current)
            } else LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
        }
        composable<SubagentTerminalPage> { entry ->
            val route = remember(entry) {
                nav.previousBackStackEntry?.takeIf { it.destination.hasRoute<SubagentVisitRoute>() }
                    ?.toRoute<SubagentVisitRoute>()
            }
            val selected = remember(entry) { model.selection }
            val login = remember(entry) { model.loginIdentity }
            val revision = remember(entry) { model.modelRevision }
            fun current() = model.loginIdentity == login && model.modelRevision == revision &&
                model.selection === selected && model.owns(carrier) && nav.currentBackStackEntry === entry
            fun leave() { if (nav.currentBackStackEntry === entry) back() }
            if (route != null && selected?.id == route.rootId && current()) {
                SubagentTerminal(route, carrier, model.hostSessions, strings, ::current, ::leave)
            } else LaunchedEffect(entry) { leave() }
        }
        composable<DraftTerminalPage> { entry ->
            DraftTerminal(model, carrier, DraftTerminalVisit.of(entry).target, strings,
                current = { nav.currentBackStackEntry === entry },
                back = { if (nav.currentBackStackEntry === entry) back() })
        }
        composable<TerminalRoutePage> { entry ->
            val selected = remember(entry) { model.selection }
            if (selected != null && model.selection === selected && model.owns(carrier)) {
                TerminalRoute(carrier, selected.id, strings) { if (nav.currentBackStackEntry === entry) back() }
            } else LaunchedEffect(entry) { if (nav.currentBackStackEntry === entry) back() }
        }
        composable<SkillSettingsPage> { entry ->
            val selected = remember(entry) { model.selection }
            val activity = androidx.activity.compose.LocalActivity.current
            val service = application?.phoneSkills as? PhoneRouteHost
            fun current() = model.owns(carrier) && model.selection === selected && nav.currentBackStackEntry === entry
            fun canReview() = current() && model.managedLocal && !model.safeMode && selected?.phoneRoute?.sending != true
            var review by remember(entry) { mutableStateOf<String?>(null) }
            review?.let { name ->
                if (selected != null && service != null && activity != null) key(name) {
                    PhoneRouteReviewDialog(strings, read = { service.inspectRoute(activity, selected.id, name) },
                        current = ::canReview, close = { review = null }, selected = { prepared ->
                            if (canReview()) {
                                selected.phoneRoute?.discard()
                                selected.phoneRoute = prepared
                                review = null
                                back()
                            } else prepared.discard()
                        })
                }
            }
            SkillSettings(carrier, strings, back, initialSessionId = selected?.id,
                onNewWithSkill = { name ->
                    val blank = model.newChat
                    if (current() && blank != null && !blank.busy &&
                        name.isNotBlank() && name.none { it.isWhitespace() || it.isISOControl() }) {
                        model.showNewChat(selected)
                        if (model.selection == null && model.newChat === blank) {
                            blank.field.setTextAndPlaceCursorAtEnd("/$name " + blank.field.text)
                            blank.generation = null
                            back()
                        }
                    }
                },
                onReviewRoute = if (service == null || activity == null || selected == null || !model.managedLocal ||
                    model.safeMode) null else { sid, name ->
                    if (canReview() && selected.id == sid && isPhoneRoute(name)) review = name
                },
                localGateway = if (model.managedLocal) application?.phoneSkills ?: UnavailableLocalSkillGateway
                    else UnavailableLocalSkillGateway,
                onUseHostSkill = { sessionId, skill ->
                    if (selected != null && selected === model.selection && sessionId == selected.id &&
                        model.owns(carrier) && selected.insertSkill(skill)
                    ) back()
                })
        }
        @Composable fun HostChannels(entry: androidx.navigation.NavBackStackEntry, backend: String?) {
            val engine = carrier.takeUnless { model.safeMode || model.agentOnly }
            val local = remember(model, engine) { engine?.let(model::providerStore) }
            fun owns() = nav.currentBackStackEntry === entry && model.owns(carrier) &&
                model.agentCarrier === agentHost && (engine == null || (!model.safeMode && !model.agentOnly)) &&
                (local == null || model.managedLocal)
            ChannelSettings(agentHost, strings, backend, back,
                engine = engine, localKeys = local, workOnly = model.workOnly, current = ::owns,
                piModelsChanged = { provider, offered, offOnly ->
                    agentDefaults?.reconcilePi(provider, offered, offOnly, ::owns)
                },
                onConfigurationChanged = {
                    if (owns()) {
                        if (local != null) model.credentialsChanged(carrier) else model.refresh()
                    }
                })
        }
        composable<ChannelSettingsPage> { entry -> HostChannels(entry, null) }
        composable<AgentChannelsPage> { entry ->
            HostChannels(entry, entry.toRoute<AgentChannelsPage>().backend)
        }
        @Composable fun Providers(entry: androidx.navigation.NavBackStackEntry, action: ProviderEntry) {
            val local = remember(model, carrier) { model.providerStore(carrier) }
            val origin = model.localOrigin
            val grant = model.agentDirectory
            fun ownsGrant() = nav.currentBackStackEntry === entry && model.owns(carrier) &&
                model.agentDirectory === grant && !model.safeMode
            fun ownsLocal() = nav.currentBackStackEntry === entry && model.owns(carrier) &&
                origin != null && model.localOrigin == origin && model.managedLocal && !model.safeMode
            ProviderSettings(carrier, strings, local, model.workOnly, action,
                onAccount = if (local != null && origin != null && !model.safeMode) ({
                    if (ownsLocal()) {
                        val previous = nav.previousBackStackEntry
                        if (previous?.destination?.hasRoute<HostSettingsPage>() == true &&
                            previous.toRoute<HostSettingsPage>().destination == ShellPage.Account
                        ) nav.popBackStack() else nav.navigate(HostSettingsPage(ShellPage.Account))
                    }
                }) else null,
                onConfigurationChanged = { if (ownsLocal()) model.credentialsChanged(carrier) }, onBack = back,
                localOrigin = origin, current = ::ownsLocal,
                currentHost = ::ownsGrant, auxiliaryGrant = grant,
                // An auxiliary route changes no login credentials or selected chat model.
                onAuxiliaryChanged = { if (ownsGrant()) model.chatCatalog?.refresh() })
        }
        composable<ProviderSettingsPage> { entry ->
            Providers(entry, ProviderEntry.List)
        }
        composable<ProviderSetupPage> { entry ->
            val action = if (entry.toRoute<ProviderSetupPage>().enterKey) ProviderEntry.EnterKey else ProviderEntry.Add
            Providers(entry, action)
        }
        composable<AgentSettingsPage> { entry ->
            fun current() = model.owns(carrier) && model.agentCarrier === agentHost && nav.currentBackStackEntry === entry
            val visit = remember(entry) { AgentVisit.of(entry) }.takeIf { it.ownedBy(agentHost) }
            val terminal = rememberAgentTerminal(model, carrier, ::current)
            fun open(id: String, session: io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession? = null,
                     fromLogin: Boolean = false) {
                if (!current() || terminal.showing) return
                nav.navigate(AgentRoutePage)
                nav.currentBackStackEntry?.takeIf { it !== entry }?.let {
                    AgentVisit.of(it).select(agentHost, id, session, fromLogin = fromLogin)
                }
            }
            fun use(id: String, fromLogin: Boolean) {
                val view = model.chatView
                val standalone = model.agentOnly || useWeb
                if (menu != null) {
                    if (current() && !terminal.showing && !model.connecting && agentHost.allowsEndpoint("agentBackends/call")) {
                        view?.engine?.select(id, startFor = null) {
                            current() && !terminal.showing && !model.connecting && model.chatView === view &&
                                agentHost.allowsEndpoint("agentBackends/call")
                        }
                        open(id, fromLogin = fromLogin)
                    }
                    return
                }
                if (view != null && view.engine.select(id, agentHost.takeIf { fromLogin && !standalone },
                        startFor = agentHost.takeUnless { standalone }) {
                        current() && !terminal.showing && !model.connecting && model.chatView === view &&
                            agentHost.allowsEndpoint("agentBackends/call")
                    }) {
                    // The Web and Agent-only homes do not host an embedded Agent surface.
                    inbox.choseAgent()
                    if (standalone) open(id, fromLogin = fromLogin) else returnToChat()
                }
            }
            fun channels(id: String) {
                if (current() && !terminal.showing) nav.navigate(AgentChannelsPage(id))
            }
            if (terminal.showing) terminal.Screen(strings) else AgentSettings(agentHost, strings, back,
                availability = availability, current = ::current, initialBackend = visit?.backend,
                initialChoose = visit?.choose == true,
                initialBackends = model.agentDirectory?.snapshot(strings.locale.tag)?.backends,
                onUse = { use(it, false) }, onLoginChoice = { use(it, true) },
                onLive = { open(it.backendId, it) }, onChannels = ::channels,
                onAllChannels = { if (current() && !terminal.showing) nav.navigate(ChannelSettingsPage) },
                onProviders = if (model.agentOnly || model.safeMode) null else ({
                    if (current() && !terminal.showing) nav.navigate(ProviderSettingsPage)
                }),
                hiveEntry = {
                    val watch = io.github.kouzakiumi.dsh_pocket.hive.LocalHiveNetwork.current?.watch(full = true)
                    if (watch != null) {
                        val snapshot by watch.view.collectAsStateWithLifecycle()
                        io.github.kouzakiumi.dsh_pocket.hive.HiveEntryCard(snapshot, strings) {
                            if (current() && !terminal.showing) nav.navigate(RoomsRoute())
                        }
                    }
                },
                authentication = { request ->
                    if (request.keys) {
                        io.github.kouzakiumi.dsh_pocket.agent.AgentKeyPage(request.channel, request.backend.id,
                            strings, request.current, agentDefaults, agentHostLabel(model.hostKind, strings), request.back)
                    } else {
                        io.github.kouzakiumi.dsh_pocket.agent.AgentSignInPage(agentHost, request.backend, strings,
                            hostLabel = agentHostLabel(model.hostKind, strings),
                            defaults = agentDefaults,
                            channelLabel = { channel, id -> io.github.kouzakiumi.dsh_pocket.settings.rememberAgentChannelLabel(channel, id, strings) },
                            local = model.managedLocal, current = request.current,
                            onTerminal = terminal.loginAction,
                            onChannels = request.onChannels, onChoose = request.onChoose, back = request.back)
                    }
                },
                onDetected = { if (current()) model.rememberAgents(carrier, agentHost, it) },
                customPage = { channel, visible, leave ->
                    io.github.kouzakiumi.dsh_pocket.agent.AgentCustomPage(channel, strings,
                        current = { current() && visible() }, back = { if (current() && visible()) leave() })
                })
            terminal.Notice(strings)
        }
        composable<WorkspacesPage> { entry ->
            fun current() = nav.currentBackStackEntry === entry && model.owns(carrier)
            val web = useWeb && nav.previousBackStackEntry?.let { previous ->
                previous.destination.hasRoute<ChatListRoute>() && previous.toRoute<ChatListRoute>().hiveSession != null
            } != true
            if (!model.agentOnly) LifecycleStartEffect(model, web) {
                val owner = Any()
                model.foreground(true, web = web, owner = owner)
                onStopOrDispose {
                    val background = !activityLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                    if (background || nav.currentDestination?.hasRoute<ChatListRoute>() != true) {
                        model.foreground(false, keepSession = background, owner = owner)
                    }
                }
            }
            WorkspaceManagement(model, carrier, strings, ::current,
                back = { if (current()) back() }, chat = { if (current()) returnToChat() })
        }
        composable<WorkspaceBrowserPage> {
            val selected = model.selection
            val file = preview
            DisposableEffect(file) {
                onDispose { if (preview === file) preview = null }
            }
            if (selected != null && (file == null || (file.chat === selected &&
                    file.cwd == selected.session.state.value.cwd))) WorkspaceBrowser(
                carrier, selected.id, strings, back,
                initialFile = file?.path,
                sessionFiles = { chatWorkspaceFiles(selected.session.state.value) },
                renderMarkdown = { text ->
                    ChatMarkdown(text, onLink = chatLinkHandler(model, selected, inbox, strings),
                        labels = ChatMarkdownLabels.fromL10n(strings))
                },
            )
            else LaunchedEffect(Unit) { back() }
        }
        composable<RoomsRoute> { source ->
            val mesh = LocalHostHiveAcross.current ?: io.github.kouzakiumi.dsh_pocket.hive.rememberHiveAcross()
            val initialRoom = remember(source) { source.toRoute<RoomsRoute>().room }
            LaunchedEffect(source) {
                withContext(Dispatchers.IO) {
                    runCatching { FlutterSharedPrefsStore(context.applicationContext).putBoolean("hive_seen", true) }
                }
            }
            val disabled by produceState<Set<String>?>(model.disabledAgents, availability) {
                value = withContext(Dispatchers.IO) { availability?.disabledBackends().orEmpty() }
            }
            val hidden = disabled
            ChatPageBackdrop(!options.animations, options.lightweight) { wallpaper ->
                if (hidden == null) Box(
                    Modifier.fillMaxSize()
                        .let { if (wallpaper) it else it.dshBackdrop() }
                        .safeDrawingPadding(),
                ) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else CompositionLocalProvider(
                    LocalChatPreferences provides options.chat.copy(
                        wallpaper = wallpaper, visualReplies = options.visualReplies, animations = options.animations,
                    ),
                    LocalHiveHostPreferenceKey provides profile?.replaceFirst(':', '.'),
                LocalHiveWorkspacePicker provides { cwd, select, dismiss ->
                    val registry = model.workspace
                    val prefs = model.chatView?.state?.prefs ?: WorkspacePrefs()
                    val items = registry?.workspaces.orEmpty()
                    ChatHomeWorkspaceSheet(items, ChatHomeLabels.from(strings), prefs,
                        items.firstOrNull { it.path == cwd }?.workspaceId, onDismiss = dismiss,
                        onSelected = { id ->
                            if (model.owns(carrier)) select(items.firstOrNull { it.workspaceId == id }?.path)
                            else dismiss()
                        },
                        sessions = model.sessions, archivedIds = registry?.archivedIds.orEmpty(),
                        local = model.managedLocal)
                },
            ) {
                HiveRoute(
                    agentHost, strings, {
                        model.clearHiveTransfer(carrier)
                        back()
                    }, disabledLocally = hidden, isLocalHost = model.managedLocal, initialRoom = initialRoom,
                    visit = viewModel<io.github.kouzakiumi.dsh_pocket.hive.HiveVisit>(source),
                    transfer = transfer, consumed = { model.clearHiveTransfer(carrier) },
                    switchHost = { target ->
                        nav.currentBackStackEntry === source && model.visitHiveHost(carrier, target)
                    },
                    defaultCwd = model.workspace?.workspaces?.firstOrNull {
                        it.workspaceId == model.drawer?.workspaceId
                    }?.path ?: model.defaultCwd,
                    across = mesh.enabled, mesh = mesh, privateLog = hivePrivate,
                    onOpenMemberChat = { member ->
                        if (nav.currentBackStackEntry === source && model.owns(carrier)) {
                            val id = member.key.substringAfter('/', "")
                            if (member.agent == "dsh" && member.key.startsWith("dsh/")) {
                                if (id.isNotBlank() && model.stageHiveChat(carrier, id)) nav.navigate(ChatListRoute(id))
                                else hivePrivate.leave()
                            } else if (model.setMemberChat(carrier, member)) {
                                nav.navigate(AgentRoutePage) { launchSingleTop = true }
                            }
                        }
                    },
                    onNewMemberChat = { agent ->
                        if (nav.currentBackStackEntry === source && model.owns(carrier)) {
                            if (agent == "dsh") {
                                if (model.stageHiveChat(carrier, "")) nav.navigate(ChatListRoute(""))
                                else hivePrivate.leave()
                            } else if (model.setMemberChat(carrier, null)) {
                                nav.navigate(AgentRoutePage) { launchSingleTop = true }
                                nav.currentBackStackEntry?.let { AgentVisit.of(it).select(agentHost, agent) }
                            } else hivePrivate.leave()
                        } else hivePrivate.leave()
                    },
                )
            }
            }
        }
        composable<LibraryRoute> { entry ->
            SessionLibrary(carrier, strings, back, { id ->
                if (model.owns(carrier) && nav.currentBackStackEntry === entry) {
                    model.requestSession(carrier, id)
                    back()
                }
            }, archivedOnly = entry.toRoute<LibraryRoute>().archivedOnly,
                cleanupCurrent = {
                    model.owns(carrier) && !model.agentOnly && !model.safeMode && nav.currentBackStackEntry === entry
                },
                onDeleteArchived = archiveDeletion(model, carrier, strings))
        }
    }
    WithWebHomeLaunch(model, carrier, useWeb, ::returnToChat) {
        NavHost(nav, startDestination = firstPage,
            enterTransition = { motion.enter(pop = false) },
            exitTransition = { motion.exit(pop = false) },
            popEnterTransition = { motion.enter(pop = true) },
            popExitTransition = { motion.exit(pop = true) },
            builder = destinations,
        )
    }
}

private fun Conversation.insertSkill(name: String): Boolean {
    if (name.isBlank() || name.any { it.isWhitespace() || it.isISOControl() }) return false
    draft = "/$name " + draft
    draftVersion++
    return true
}

internal fun ShellEntry.agentOnlyRoute(): Any? =
    if (this is ShellEntry.Page && (page == ShellPage.Agents || page == ShellPage.Channels)) hostRoute() else null

/** A desktop can supply Agent Host without a running DSH. Nothing here starts a DSH feed. */
@Composable
private fun AgentOnlyHome(
    strings: L10n, model: ChatHostModel, carrier: DshCarrier, request: ShellDelivery?,
    onSettings: () -> Unit, openDestination: (Any) -> Unit,
) {
    if (request != null && !request.entry.opensRemote() && (request.entry as? ShellEntry.Page)?.page?.availableBeforeLogin != true) {
        val destination = request.entry.agentOnlyRoute()
        if (destination != null) {
            LaunchedEffect(request) {
                if (model.carrier === carrier) {
                    openDestination(destination)
                    model.finishEntry(request)
                }
            }
        } else {
            EntryProblem(strings.computerNoDshTitle, strings) { model.finishEntry(request) }
        }
    }
    DshSettingsScaffold(title = strings.computerSectionTitle, modifier = Modifier.testTag("agent-only")) {
        item {
            DshSettingsSection(footer = strings.computerNoDshTitle) {
                DshSettingsRow(strings.desktopAgents, Modifier.testTag("open-agents"),
                    leading = { ChatGlyph(0xe0a3) }, onClick = { openDestination(AgentRoutePage) })
                DshSettingsDivider()
                DshSettingsRow(strings.hiveTitle, Modifier.testTag("open-hive"),
                    leading = { ChatGlyph(0xe09c) }, onClick = { openDestination(RoomsRoute()) })
            }
        }
        item {
            DshSettingsSection(title = strings.agentsManage) {
                DshSettingsRow(strings.modelChannelsTitle, Modifier.testTag("open-channels"),
                    leading = { ChatGlyph(0xe0a4) }, onClick = { openDestination(ChannelSettingsPage) })
                DshSettingsDivider()
                DshSettingsRow(strings.agentSettingsTitle, Modifier.testTag("open-agent-settings"),
                    leading = { ChatGlyph(0xe03c) }, onClick = { openDestination(AgentSettingsPage) })
            }
        }
        item {
            DshSettingsSection {
                DshSettingsRow(strings.remoteSwitchHost, Modifier.testTag("open-remote"),
                    leading = { ChatGlyph(0xe07b) }, onClick = { openDestination(RemoteHostsPage()) })
                DshSettingsDivider()
                DshSettingsRow(strings.commonSettings,
                    leading = { ChatGlyph(0xe03c) }, onClick = onSettings)
                DshSettingsDivider()
                DshSettingsRow(strings.commonClose, Modifier.testTag("disconnect"),
                    danger = true, onClick = {
                        if (model.carrier === carrier) model.disconnect()
                    })
            }
        }
    }
}

@Composable
private fun ChatBackgroundNotice(model: ChatHostModel, strings: L10n, inbox: ShellInbox) {
    // A rejection can arrive while STOPPED. Keep the row up to date before the first
    // foreground composition can count a lower-priority transport notice.
    val failure by NativeShellBackgroundService.failure.collectAsState()
    val attempt = failure
    val carrier = model.carrier ?: return
    val context = LocalContext.current
    // Keep the actionable service failure first. A model retry needs no service action.
    if (attempt != null) {
        BackgroundNoticeRow(
            strings.shellBackgroundStartFailed, "background-start-failed",
            strings.commonRetry, "background-start-retry", error = true,
        ) {
            if (model.carrier === carrier) NativeShellBackgroundService.retry(context, attempt)
        }
    } else {
        val notice = model.selection?.transportNotice ?: return
        if (notice.checking != null) return
        val blockedAt = notice.restrictedAt
        if (blockedAt != null && model.managedLocal) {
            BackgroundNoticeRow(
                strings.stateBackgroundRestricted, "background-transport-retry",
                strings.phoneBackgroundGotIt, "background-transport-dismiss", error = false,
                settings = {
                    TextButton(modifier = Modifier.testTag("background-transport-settings"), onClick = {
                        if (model.owns(carrier) && model.selection?.transportNotice === notice &&
                            notice.restrictedAt == blockedAt && inbox.current == null
                        ) {
                            notice.dismiss(blockedAt)
                            inbox.offer(ShellEntry.Page(ShellPage.Background))
                        }
                    }) { Text(strings.phoneBackgroundAllow) }
                },
            ) { notice.dismiss(blockedAt) }
            SideEffect { notice.presented(blockedAt) }
            return
        }
        val retry = notice.pending ?: return
        BackgroundNoticeRow(
            strings.shellBackgroundTransportRetry, "background-transport-retry",
            strings.phoneBackgroundGotIt, "background-transport-dismiss", error = false,
        ) { notice.dismiss(retry) }
        SideEffect { notice.presented(retry) }
    }
}

@Composable
private fun BackgroundNoticeRow(
    message: String, messageTag: String, action: String, actionTag: String, error: Boolean,
    settings: (@Composable () -> Unit)? = null, retry: (() -> Unit)? = null, retryLabel: String = "",
    retryTag: String = "entry-retry", onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(color = if (error) colors.errorContainer else colors.secondaryContainer) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (error) {
                ChatGlyph(0xe060, size = 18, color = colors.error)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                message,
                modifier = Modifier.weight(1f).testTag(messageTag)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
            settings?.invoke()
            if (retry != null) {
                TextButton(
                    onClick = retry,
                    modifier = Modifier.testTag(retryTag),
                    colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
                ) { Text(retryLabel) }
            }
            TextButton(
                onClick = onClick,
                modifier = Modifier.testTag(actionTag),
                colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
            ) { Text(action) }
        }
    }
}

// live() reads inline, so the directory and drawer share one HostRead budget.
// list() has its own shared async probe and must never get a second budget here.
internal suspend fun AgentBackendDirectory.initialDrawerLive(language: String, current: () -> Boolean) =
    readWhenReady(current) { live(language) }

@Composable
private fun ChatListContent(
    pageCurrent: () -> Boolean,
    visits: VisitJournal, updates: PocketUpdates, botAlerts: BotAlerts?, memberBack: (() -> Unit)?,
    model: ChatHostModel, strings: L10n, inbox: ShellInbox, onSettings: () -> Unit, navigate: (Any) -> Unit,
    onEngine: () -> Unit, onSettingsSearch: () -> Unit, quick: QuickPanelState,
    simple: Boolean, webHome: Boolean, onSwitchWeb: () -> Unit, reducedMotion: Boolean, onSetupPage: (ShellPage) -> Unit,
    onCovered: (Boolean) -> Unit = {},
) {
    Surface(Modifier.fillMaxSize(), color = if (LocalChatPreferences.current.wallpaper) Color.Transparent
        else MaterialTheme.colorScheme.surface) {
        if (model.status == ChatHomeStatus.SignInRequired) {
            // Replace the entire home, including any open drawer, menu or edit dialog.
            val expired = model.carrier ?: return@Surface
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    strings.stateEngineAuthFailed,
                    Modifier.testTag("directory-auth-failed").semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                )
                Button(
                    onClick = { model.signInToDirectoryAgain(expired) },
                    modifier = Modifier.testTag("directory-sign-in"),
                ) { Text(strings.remoteSignInAgain) }
            }
            return@Surface
        }
        val workspaceActions = model.workspaceActions
        val workspace = model.workspace.takeIf { workspaceActions != null }
        val chat = model.selection
        // The login owns the drawer. Saved navigation state must never select a different host's folder.
        val shell = model.drawer ?: return@Surface
        val view = model.chatView ?: return@Surface
        val drawerStatus = when {
            model.status == ChatHomeStatus.Failed -> ChatHomeStatus.Failed
            workspaceActions != null -> model.status
            model.workspaceFailed -> ChatHomeStatus.Failed
            else -> ChatHomeStatus.Loading
        }
        fun createChat(workspaceId: String?) {
            if (model.drawer === shell && model.chatView === view && view.engine.selected == null &&
                shell.workspaceId == workspaceId && workspaceActions != null &&
                model.workspaceActions === workspaceActions && model.status == ChatHomeStatus.Ready
            ) model.showNewChat(chat)
        }
        var editing by remember(workspaceActions) { mutableStateOf<SessionSummary?>(null) }
        var managing by remember(workspaceActions) { mutableStateOf(false) }
        var managingWorkspace by remember(workspaceActions) { mutableStateOf<Workspace?>(null) }
        var browseFirst by remember(workspaceActions) { mutableStateOf(false) }
        var chooseWorkspace by remember(workspaceActions) { mutableStateOf(false) }
        val timeline = key(chat) { rememberChatTimelineState() }
        val scope = rememberCoroutineScope()
        var selectedTurn by remember(chat) { mutableStateOf<Int?>(null) }
        var details by remember(chat) { mutableStateOf<DetailTab?>(null) }
        var resumeDetails by remember(chat) { mutableStateOf(false) }
        var expanded by remember(chat) { mutableStateOf(false) }
        val catalogVisit = remember(view, chat) { view.featuresFor(chat?.id) }
        var features by catalogVisit::visible
        val panelEnabled = (view.engine.selected == null || model.agentCarrier == null) &&
            quick.canOpen(chat != null) && !shell.sidebarPersistent && !shell.overlayVisible &&
            !expanded && !features && details == null && editing == null && !managing && !chooseWorkspace
        val slide = rememberChatPanelSlide(chat ?: view, panelEnabled, if (chat == null) 260.dp else 360.dp)
        val shortcuts = slide.visible
        LaunchedEffect(shell, shortcuts) { shell.rightPanelVisible = shortcuts }
        DisposableEffect(shell) { onDispose { shell.rightPanelVisible = false } }
        fun closePanels() {
            features = false; expanded = false; slide.dismiss()
            details = null; selectedTurn = null; resumeDetails = false
        }
        fun showFeatures() { closePanels(); catalogVisit.show() }
        fun showMore() { closePanels(); expanded = true }
        fun showDetails(tab: DetailTab) {
            if (chat != null && model.selection === chat) { closePanels(); details = tab }
        }
        fun resumePanel() {
            showDetails(DetailTab.Trajectory)
            resumeDetails = details != null
        }
        fun quickAction(item: QuickPanelDestination) {
            if (model.drawer !== shell || model.selection !== chat) return
            closePanels()
            when (item) {
                QuickPanelDestination.Web -> navigate(SessionWebRoute)
                QuickPanelDestination.Remote -> navigate(RemoteHostsPage())
                QuickPanelDestination.Plugins -> navigate(PluginSettingsPage())
                QuickPanelDestination.Engine -> if (model.managedLocal) onEngine() else navigate(EngineSettingsPage())
                QuickPanelDestination.Settings -> onSettings()
                QuickPanelDestination.SettingsSearch -> onSettingsSearch()
                QuickPanelDestination.Features -> showFeatures()
            }
        }
        val addWorkspace: (() -> Unit)? = workspaceActions?.let { actions ->
            { if (model.workspaceActions === actions) { browseFirst = true; managing = true } }
        }
        val manage: () -> Unit = {
            if (model.drawer === shell && model.selection === chat && !managing) {
                closePanels()
                navigate(WorkspacesPage)
            }
        }
        val workspaceMenu: ((Workspace) -> Unit)? = workspaceActions?.let { actions ->
            { row ->
                if (!managing && model.workspaceActions === actions && !model.workspaceFailed &&
                    row in model.workspace?.workspaces.orEmpty()) {
                    managingWorkspace = row
                    managing = true
                }
            }
        }
        fun openFeature(id: String) {
            if (model.drawer !== shell || model.selection !== chat) return
            closePanels()
            when (id) {
                "session-detail" -> resumePanel()
                "files" -> navigate(WorkspaceBrowserPage)
                "terminal" -> navigate(if (model.selection == null) DraftTerminalPage else TerminalRoutePage)
                "export" -> navigate(ExportRoutePage)
                "jobs" -> navigate(JobsRoute)
                "artifacts" -> navigate(ArtifactsRoute)
                "plan-goal" -> showDetails(DetailTab.Progress)
                "ds-bot" -> navigate(BotsRoute)
                "cordis" -> navigate(CordisRoute)
                "subagents" -> showDetails(DetailTab.Subagents)
                "agent-team" -> navigate(TeamRoute)
                "skills" -> navigate(SkillSettingsPage)
                "reference", "voice-input" -> Unit // Return to the editor as in feature_catalog.dart.
                "schedules" -> navigate(ScheduleSettingsPage())
                "agents" -> navigate(AgentRoutePage)
                "plugins" -> navigate(PluginSettingsPage())
                "hive" -> navigate(RoomsRoute())
                "cot-translation" -> navigate(PluginSettingsPage(initialBundle = "@deepseek-ai/dsh-experimental-cot-translation-bundle"))
                "forum" -> onSetupPage(ShellPage.Forum)
                "community" -> onSetupPage(ShellPage.Community)
                "share-profile" -> inbox.offer(ShellEntry.Share())
                "search" -> navigate(LibraryRoute())
                "workspaces" -> manage()
                "web" -> navigate(CatalogWebRoute(voiceInput = false))
                "voice-input-web" -> navigate(CatalogWebRoute(voiceInput = true))
                "models" -> navigate(ProviderSettingsPage)
                "permission" -> navigate(HostSettingsPage(ShellPage.Permissions))
                "phone" -> onSetupPage(ShellPage.Phone)
                "remote" -> navigate(RemoteHostsPage())
                "settings-search" -> onSettingsSearch()
                "settings" -> onSettings()
                "new-chat" -> createChat(shell.workspaceId)
                else -> ShellPage.parse("dshgo://open/$id")?.let { inbox.offer(ShellEntry.Page(it)) }
                    ?: run { model.error = strings.remoteUnavailable }
            }
        }
        var calendar by remember { mutableStateOf(false) }
        if (calendar) VisitCalendar(visits, strings, reducedMotion) { calendar = false }
        val visited = visits.value?.displayed?.size ?: 0
        val labels = remember(strings, visited) {
            val base = ChatHomeLabels.from(strings)
            if (visited == 0) base else base.copy(brand = strings.visitTopLine(visited.toLong()))
        }
        val delivery = inbox.current?.takeIf {
            it.routed && !it.entry.opensRemote() && (it.entry as? ShellEntry.Page)?.page?.availableBeforeLogin != true
        }
        if (delivery != null) key(delivery) {
            val entry = delivery.entry
            if (entry is ShellEntry.Compose) {
                EntryDraftDialog(model, delivery, entry, strings, drawerStatus, workspaceActions)
            } else LaunchedEffect(delivery, entry, workspaceActions, drawerStatus) {
                if (inbox.current !== delivery || model.drawer !== shell) return@LaunchedEffect
                when (entry) {
                    is ShellEntry.Repair -> {
                        val editor = model.newChat
                        if (editor != null && !editor.busy && editor.question == null &&
                            entry.accepts(model.loginIdentity, model.managedLocal, model.safeMode)) {
                            model.showNewChat(model.selection)
                            if (model.selection == null && model.newChat === editor) editor.repair = entry
                        } else model.error = strings.commonFailedTryAgain
                        model.finishEntry(delivery)
                    }
                    is ShellEntry.Guide -> {
                        val editor = model.newChat
                        if (editor != null && !editor.busy && !model.agentOnly) {
                            model.showNewChat(model.selection)
                            if (model.selection == null && editor === model.newChat) editor.question = entry
                        } else model.error = strings.commonFailedTryAgain
                        model.finishEntry(delivery)
                    }
                    is ShellEntry.Recent -> if (drawerStatus == ChatHomeStatus.Ready) {
                        model.openRecent(delivery, strings.shellChatGone)
                    }
                    is ShellEntry.Page -> {
                        entry.hostRoute()?.let(navigate)
                        model.finishEntry(delivery)
                    }
                    else -> Unit
                }
            }
        }
        val draft = model.newChat ?: return@Surface
        val images = rememberChatImageInput(
            chat?.inputKey ?: draft.key,
            view.attachmentDrafts,
            draftKey = if (chat == null) "new/" + draft.key else "session/" + chat.id,
            onFailure = {},
            onFailureDetail = { reason ->
                if (model.selection === chat && model.drawer === shell) {
                    model.error = when (reason) {
                        ChatAttachmentFailure.CountLimit -> strings.hiveFilesTooMany(MaxChatImages.toLong())
                        ChatAttachmentFailure.SizeLimit -> strings.agentImagesTooLarge
                        ChatAttachmentFailure.CameraPermission, ChatAttachmentFailure.ReadFailed -> strings.stateChatAttachmentInvalid
                    }
                }
            },
        )
        val voiceKey = chat?.inputKey ?: draft.key
        var call by remember(voiceKey) { mutableStateOf(false) }
        if (call) SessionVoiceCall(model, strings, voiceKey, images, reducedMotion) { call = false }
        var picker by remember(view, model.agentCarrier, model.agentDirectory, view.engine.selected, view.engine.visit) {
            mutableStateOf<EnginePickerRequest?>(null)
        }
        val pickingEngine = picker != null
        var switchingHost by remember(model.carrier) { mutableStateOf(false) }
        var networkDetails by remember(model.carrier) { mutableStateOf(false) }
        val hostLabel = agentHostLabel(model.hostKind, strings)
        val chatFrame = if (chat == null) null else key(chat) { chat.session.state.collectAsStateWithLifecycle().value }
        val pending = key(chat) {
            chatFrame?.actions?.pending?.collectAsStateWithLifecycle()?.value?.isNotEmpty() == true
        }
        PocketUpdateLaunch(updates, strings, mayOffer = drawerStatus == ChatHomeStatus.Ready &&
            inbox.current == null && !call && !pending && !shell.overlayVisible && !chooseWorkspace && !pickingEngine &&
            !managing && editing == null && managingWorkspace == null && !expanded && !shortcuts &&
            !features && details == null && !resumeDetails && chat?.busy != true && model.error == null,
            onPair = { onSetupPage(ShellPage.AndroidShell) })
        if (chooseWorkspace && workspace != null && workspaceActions != null) {
            ChatHomeWorkspaceSheet(workspace.workspaces, labels, view.state.prefs, shell.workspaceId,
                onDismiss = { chooseWorkspace = false },
                onSelected = { model.filterWorkspace(workspaceActions, it) },
                onAdd = addWorkspace, onManage = manage, sessions = model.sessions,
                onWorkspaceLongPress = workspaceMenu,
                archivedIds = workspace.archivedIds, local = model.managedLocal)
        }
        val botDrawer = botAlerts.drawer(model.sessions, workspace, shell.workspaceId, strings) { navigate(BotsRoute) }
        val unread = rememberDrawerUnread(model, shell, chat,
            covered = editing != null || managing || chooseWorkspace || pickingEngine || features || expanded || shortcuts ||
                call || details != null || selectedTurn != null)
        val catalogueOpen = features && details == null && !managing
        // Keep the video wallpaper still while the catalogue covers it, including
        // a cancelled back gesture or the exit animation back to the conversation.
        val catalogueVisibility = remember { androidx.compose.animation.core.MutableTransitionState(false) }
        catalogueVisibility.targetState = catalogueOpen
        val catalogueCovered = catalogueVisibility.currentState || catalogueVisibility.targetState
        LaunchedEffect(catalogueCovered) { onCovered(catalogueCovered) }
        DisposableEffect(Unit) { onDispose { onCovered(false) } }
        // A drawer tap is an explicit in-place switch. Cached sign-in hints may be stale.
        val carrier = model.carrier
        val agentSocket = model.agentCarrier
        val directory = model.agentDirectory
        val engineChoice = view.engine.selected.takeIf { agentSocket != null }
        val agentVisit = view.engine.visit
        val embeddedStore: EmbeddedAgentStore = viewModel { EmbeddedAgentStore() }
        val agentOwner = embeddedStore.owner(view.engine, agentSocket, directory)
        val appContext = LocalContext.current.applicationContext
        val embeddedDefaults = remember(agentSocket, view.hostId, model.loginIdentity, model.agentCommandInventory) {
            view.hostId?.let {
                AgentModeDefaults(FlutterSharedPrefsStore(appContext), it.replaceFirst(':', '.'), model.agentCommandInventory)
            }
        }
        val selectedCwd = model.agentWorkspacePath
        val agentDrawer = engineChoice?.let { id ->
            val snapshotStore = directory?.sessionSnapshots
            remember(agentOwner, shell.workspaceId, selectedCwd, snapshotStore) {
                AgentDrawerBinding(id, selectedCwd, snapshotStore)
            }
        }
        fun selectEngine(id: String?) {
            if (carrier == null || model.connecting || model.agentDirectory !== directory ||
                !model.owns(carrier) || model.chatView !== view || model.agentCarrier !== agentSocket) return
            if (id != null) {
                if (agentSocket == null) return
                val verified = directory?.snapshot(strings.locale.tag)?.backends?.singleOrNull { it.id == id }
                val disabled = model.disabledAgents
                val available = if (verified == null || verified.unchecked) model.knownAgents.any { it.id == id }
                    else verified.installed && !verified.stale
                if (!available || disabled == null || id in disabled) {
                    picker = EnginePickerRequest()
                    return
                }
            }
            if (view.engine.select(id) {
                    model.owns(carrier) && model.chatView === view && model.agentCarrier === agentSocket
                }) {
                if (id != null) inbox.choseAgent()
                closePanels()
            }
        }
        val engineDrawerShown = (shell.overlayVisible || shell.sidebarPersistent) && pageCurrent()
        val revision = agentDrawer?.catalogRevision
        var liveAgentSessions by remember(directory, strings.locale.tag, agentDrawer, agentDrawer?.catalogRevision) {
            mutableStateOf<List<io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession>?>(null)
        }
        LaunchedEffect(directory, engineDrawerShown, strings.locale.tag, model.connecting, agentDrawer, revision, carrier, agentSocket, agentVisit) {
            if (agentSocket == null || directory == null || !engineDrawerShown || carrier == null || model.connecting) {
                return@LaunchedEffect
            }
            fun current() = isActive && pageCurrent() && model.drawer === shell && model.chatView === view &&
                (shell.overlayVisible || shell.sidebarPersistent) && !model.connecting && model.owns(carrier) &&
                model.agentDirectory === directory && directory.active() && model.agentCarrier === agentSocket &&
                agentSocket.allowsEndpoint("agentBackends/call") && view.engine.selected == engineChoice &&
                view.engine.visit == agentVisit && agentDrawer?.catalogRevision == revision
            if (!current()) return@LaunchedEffect
            model.refreshKnownAgents(carrier)
            // A known roster is enough for browsing. The selected Agent performs
            // its own probe before creating or resuming a conversation.
            var initialLoaded = directory.snapshot(strings.locale.tag) != null || model.knownAgents.isNotEmpty()
            var first = true
            while (current()) {
                try {
                    if (!initialLoaded) {
                        val snapshot = directory.list(strings.locale.tag)
                        if (!current()) return@LaunchedEffect
                        model.rememberAgents(carrier, agentSocket, snapshot.backends)
                        liveAgentSessions = snapshot.live
                        initialLoaded = true
                    } else {
                        val live = if (first) directory.initialDrawerLive(strings.locale.tag, ::current)
                            else directory.live(strings.locale.tag)
                        if (!current()) return@LaunchedEffect
                        liveAgentSessions = live
                    }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Keep the last good indicators. Retry only while the drawer remains visible.
                    if (!current()) return@LaunchedEffect
                    kotlinx.coroutines.delay(4_000L)
                }
                first = false
                kotlinx.coroutines.delay(4_000L)
            }
        }
        val engineOptions = remember(model.knownAgents, labels.engine, model.agentOnly, agentSocket != null) {
            if (agentSocket == null) emptyList()
            else resolveChatEngineOptions(model.knownAgents, labels.engine, hasNativeDsh = !model.agentOnly)
        }
        val engineTones = remember(liveAgentSessions) { chatEngineTones(liveAgentSessions.orEmpty()) }
        ChatHomeShell(
            agentSessions = agentDrawer?.source(liveAgentSessions),
            unreadIds = unread,
            drawerActions = rememberDrawerActions(model, view, workspaceActions, strings,
                onArchived = { navigate(LibraryRoute(archivedOnly = true)) }),
            onShare = { row ->
                val owner = model.carrier
                if (owner != null && model.drawer === shell && model.owns(owner) &&
                    model.sessions.any { it.sessionId == row.sessionId && !it.isSubagent }) {
                    inbox.offer(ShellEntry.Share(conversation = chat?.takeIf { it.id == row.sessionId },
                        source = owner, sessionId = row.sessionId))
                }
            },
            leading = botDrawer.leading, collapseVersions = view.versions.index::collapse,
            hostLabel = hostLabel, hostKind = model.hostKind,
            hostStatus = if (drawerStatus == ChatHomeStatus.Ready) strings.remoteConnected else null,
            onSwitchHost = { switchingHost = true }, onOpenLibrary = { navigate(LibraryRoute()) },
            onCalendar = { calendar = true }, todayPending = visits.value?.lit == false,
            onSettingsSearch = onSettingsSearch,
            webMode = webHome,
            onSwitchWeb = onSwitchWeb,
            onHostDetails = when {
                model.managedLocal -> onEngine
                model.remoteHost -> ({ networkDetails = true })
                else -> null
            },
            onOpenFeatures = ::showFeatures, onAddWorkspace = addWorkspace, detailOpen = details != null,
            sessions = if (workspaceActions == null) emptyList() else botDrawer.sessions,
            labels = labels,
            state = shell,
            onOpenSession = { id ->
                if (view.engine.selected == null && workspaceActions != null && model.workspaceActions === workspaceActions) {
                    // Selecting a DSH conversation returns the chat surface to DSH (home_shell.dart ref.listen).
                    model.open(id)
                }
            },
            onNewSession = ::createChat,
            onOpenSettings = onSettings,
            currentSessionId = chat?.id,
            workspaces = workspace?.workspaces.orEmpty(),
            pinnedIds = workspace?.pinnedIds.orEmpty(),
            archivedIds = workspace?.archivedIds.orEmpty(),
            status = drawerStatus,
            onRetry = {
                if (model.drawer === shell) model.retryDirectory()
            },
            onSessionLongPress = { editing = it },
            onManageWorkspaces = manage,
            engineOptions = engineOptions,
            engineChosenId = engineChoice,
            engineTones = engineTones,
            engineChannelChip = run {
                val id = engineChoice
                val chosen = id?.let { key ->
                    directory?.snapshot(strings.locale.tag)?.backends?.singleOrNull { it.id == key }
                        ?: model.knownAgents.singleOrNull { it.id == key }
                }
                if (id != null && agentSocket != null && engineDrawerShown &&
                    chosen != null && chosen.hasSharedChannels
                ) {
                    {
                        val chipChannel = remember(agentSocket, id) {
                            io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel(agentSocket)
                        }
                        DisposableEffect(chipChannel) {
                            onDispose {
                                CoroutineScope(Dispatchers.Default).launch {
                                    chipChannel.close()
                                }
                            }
                        }
                        val label = io.github.kouzakiumi.dsh_pocket.settings.rememberAgentChannelLabel(chipChannel, id, strings)
                        if (label != null) {
                            Surface(
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .clickable {
                                        closePanels()
                                        if (carrier != null && model.owns(carrier)) navigate(AgentChannelsPage(id))
                                    }
                                    .testTag("home-engine-channel"),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    ChatGlyph(0xe0b9, size = 14, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                    ChatGlyph(0xe006, size = 14, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                        }
                    }
                } else null
            },
            onSelectEngine = { id -> selectEngine(id) },
            onManageEngines = {
                val source = model.carrier
                if (source != null && model.owns(source)) navigate(AgentSettingsPage)
            },
            onWorkspaceLongPress = workspaceMenu,
            prefs = view.state.prefs,
            onWorkspaceSelected = { id ->
                if (workspaceActions != null) model.filterWorkspace(workspaceActions, id)
            },
            modifier = Modifier.safeDrawingPadding().then(
                if (catalogueOpen) Modifier.clearAndSetSemantics { } else Modifier,
            ),
        ) { drawer ->
            if (expanded) ChatSidePanel(chat, strings, onClose = { expanded = false },
                row = model.sessions.firstOrNull { it.sessionId == chat?.id }) {
                DropdownMenuItem(text = { Text(strings.hubSettingsAllFeatures) },
                    onClick = ::showFeatures, modifier = Modifier.testTag("open-features"))
                DropdownMenuItem(text = { Text(strings.webRefresh) }, enabled = model.status != ChatHomeStatus.Loading,
                    modifier = Modifier.testTag("directory-refresh"), onClick = {
                        expanded = false
                        if (model.drawer === shell) model.refresh()
                    })
                DropdownMenuItem(text = { Text(strings.shellSearchChats) },
                    onClick = { expanded = false; navigate(LibraryRoute()) }, modifier = Modifier.testTag("open-library"))
                DropdownMenuItem(text = { Text(strings.remoteSwitchHost) },
                    onClick = { expanded = false; navigate(RemoteHostsPage()) }, modifier = Modifier.testTag("open-remote"))
                if (chat != null) DropdownMenuItem(text = { Text(strings.commonShare) }, onClick = {
                    expanded = false
                    if (model.selection === chat) inbox.offer(ShellEntry.Share(conversation = chat))
                })
                if (chat != null) DropdownMenuItem(text = { Text(strings.catalogAgentTeam) },
                    onClick = { expanded = false; navigate(TeamRoute) }, modifier = Modifier.testTag("open-team"))
                if (chat != null) DropdownMenuItem(text = { Text(strings.catalogArtifacts) },
                    onClick = { expanded = false; navigate(ArtifactsRoute) }, modifier = Modifier.testTag("open-artifacts"))
                if (chat != null) DropdownMenuItem(text = { Text(strings.catalogPlanGoal) },
                    onClick = { expanded = false; navigate(ProgressRoute) }, modifier = Modifier.testTag("open-progress"))
                if (chat != null) DropdownMenuItem(text = { Text(strings.catalogJobs) },
                    onClick = { expanded = false; navigate(JobsRoute) }, modifier = Modifier.testTag("open-jobs"))
                if (chat != null) DropdownMenuItem(text = { Text(strings.featuresExportTitle) },
                    onClick = { expanded = false; navigate(ExportRoutePage) }, modifier = Modifier.testTag("open-session-export"))
                DropdownMenuItem(text = { Text(strings.remoteWorkspaceManage) },
                    modifier = Modifier.testTag("open-workspaces"),
                    onClick = { expanded = false; manage() })
                DropdownMenuItem(text = { Text(strings.desktopAgents) },
                    onClick = { expanded = false; navigate(AgentRoutePage) }, modifier = Modifier.testTag("open-agents"))
                DropdownMenuItem(text = { Text(strings.catalogPlugins) },
                    onClick = { expanded = false; navigate(PluginSettingsPage()) }, modifier = Modifier.testTag("open-plugins"))
                DropdownMenuItem(text = { Text(strings.agentInventoryMcp) },
                    onClick = { expanded = false; navigate(McpSettingsPage) }, modifier = Modifier.testTag("open-mcp"))
                DropdownMenuItem(text = { Text(strings.viewScheduleTitle) },
                    onClick = { expanded = false; navigate(ScheduleSettingsPage()) }, modifier = Modifier.testTag("open-schedules"))
                if (chat != null) DropdownMenuItem(text = { Text(strings.catalogTerminal) },
                    onClick = { expanded = false; navigate(TerminalRoutePage) }, modifier = Modifier.testTag("open-terminal"))
                DropdownMenuItem(text = { Text(strings.catalogSkills) },
                    onClick = { expanded = false; navigate(SkillSettingsPage) }, modifier = Modifier.testTag("open-skills"))
                DropdownMenuItem(text = { Text(strings.modelChannelsTitle) },
                    onClick = { expanded = false; navigate(ChannelSettingsPage) }, modifier = Modifier.testTag("open-channels"))
                DropdownMenuItem(text = { Text(strings.agentSettingsTitle) },
                    onClick = { expanded = false; navigate(AgentSettingsPage) }, modifier = Modifier.testTag("open-agent-settings"))
                if (chat != null) DropdownMenuItem(text = { Text(strings.catalogFiles) },
                    onClick = { expanded = false; navigate(WorkspaceBrowserPage) }, modifier = Modifier.testTag("open-files"))
                DropdownMenuItem(text = { Text(strings.hiveTitle) },
                    onClick = { expanded = false; navigate(RoomsRoute()) }, modifier = Modifier.testTag("open-hive"))
                DropdownMenuItem(text = { Text(strings.hubSettingsProviders) },
                    onClick = { expanded = false; navigate(ProviderSettingsPage) }, modifier = Modifier.testTag("open-providers"))
                DropdownMenuItem(text = { Text(strings.engineSettingsTitle) },
                    onClick = { expanded = false; navigate(EngineSettingsPage()) }, modifier = Modifier.testTag("open-engine-settings"))
                if (model.managedLocal) DropdownMenuItem(text = { Text(strings.engineAccountTitle) },
                    onClick = { expanded = false; navigate(HostSettingsPage(ShellPage.Account)) })
                DropdownMenuItem(text = { Text(strings.featuresPermissions) },
                    onClick = { expanded = false; navigate(HostSettingsPage(ShellPage.Permissions)) })
                DropdownMenuItem(text = { Text(strings.featuresAgentPresets) },
                    onClick = { expanded = false; navigate(HostSettingsPage(ShellPage.Presets)) })
                if (model.managedLocal) DropdownMenuItem(text = { Text(strings.phoneControlTitle) },
                    onClick = { expanded = false; navigate(HostSettingsPage(ShellPage.Phone)) })
                DropdownMenuItem(text = { Text(strings.commonWeb) }, modifier = Modifier.testTag("open-web"),
                    onClick = { expanded = false; navigate(SessionWebRoute) })
                DropdownMenuItem(text = { Text(strings.commonSettings) }, onClick = { expanded = false; onSettings() })
                DropdownMenuItem(text = { Text(strings.commonSignOut) }, modifier = Modifier.testTag("disconnect"),
                    onClick = { expanded = false; if (model.drawer === shell) model.disconnect() })
            }
            val selectedHost = model.carrier ?: return@ChatHomeShell
            fun active() = (view.engine.selected == null || model.agentCarrier == null) &&
                chat === model.selection && model.owns(selectedHost)
            val registration = chatFrame?.actions
            val worktree = if (chat == null || engineChoice != null || registration == null ||
                registration.sessionId != chat.id || chatFrame?.phase != Phase.READY) null else key(chat, registration) {
                rememberWorktreeSession(selectedHost, chat.id, strings,
                    readOnly = model.sessions.firstOrNull { it.sessionId == chat.id }?.isSubagent == true) {
                    active() && !model.safeMode && !model.agentOnly && chat.owns(registration) &&
                        chat.session.state.value.phase == Phase.READY &&
                        model.sessions.firstOrNull { it.sessionId == chat.id }?.isSubagent != true
                }
            }
            val jobs = if (chat == null || engineChoice != null) null else key(chat) {
                rememberSessionJobs(selectedHost, chat.id, strings, ::active)
            }
            fun visit(page: Any) {
                if (active()) { closePanels(); navigate(page) }
            }
            WithChatExtensions(model, chat, strings, ::openFeature, ::closePanels) { extensionEditor ->
                val swipe = ChatPanelGesture(slide, panelEnabled)
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val presentation = detailPresentation(maxWidth.value, maxHeight.value)
                    val beside = details != null && presentation == DetailPresentation.Panel
                    val panel = if (shell.sidebarPersistent) minOf(panelWidth(maxWidth.value + 321f).dp,
                        (maxWidth - 600.dp).coerceAtLeast(320.dp)) else panelWidth(maxWidth.value).dp
                    val narrowChat = (if (beside) maxWidth - panel else maxWidth) < 600.dp
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxHeight().then(swipe)
                            .testTag(if (model.status == ChatHomeStatus.Ready) "directory-ready" else "directory-waiting")) {
                            if (model.status == ChatHomeStatus.Failed) {
                                BackgroundNoticeRow(
                                    strings.shellChatsLoadFailed, "directory-retry-message",
                                    strings.commonRetry, "directory-retry", error = true,
                                ) { if (model.drawer === shell) model.retryDirectory() }
                            } else if (model.workspaceFailed) {
                                BackgroundNoticeRow(
                                    strings.remoteWorkspaceErrLoad, "workspace-retry-message",
                                    strings.commonRetry, "workspace-retry", error = true,
                                ) { if (model.drawer === shell && model.workspaceFailed) model.followWorkspace() }
                            }
                            if (view.failed) {
                                BackgroundNoticeRow(
                                    strings.commonSaveFailed, "view-save-failed", strings.commonClose, "view-save-dismiss",
                                    error = true, onClick = view::dismissFailure,
                                )
                            }
                            ChatBackgroundNotice(model, strings, inbox)
                            val chosenEngine = engineChoice
                            val agentHostNow = model.agentCarrier
                            if (chosenEngine != null && agentHostNow != null && agentOwner != null) {
                                key(agentOwner) {
                                    fun ownsAgent() = model.owns(selectedHost) && model.chatView === view &&
                                        model.agentCarrier === agentHostNow && view.engine.selected == chosenEngine &&
                                        view.engine.visit == agentVisit
                                    EmbeddedAgentSurface(
                                        model = model, dshCarrier = selectedHost, agentHost = agentHostNow,
                                        backendId = chosenEngine, strings = strings, storeOwner = agentOwner, modeDefaults = embeddedDefaults,
                                        takeLoginChoice = { ownsAgent() && view.engine.takeLoginChoice(it, agentHostNow) },
                                        takeNewChat = { ownsAgent() && view.engine.takeNewChat(it, agentHostNow) },
                                        agentDrawer = agentDrawer, hostLabel = hostLabel,
                                        quickPanelEnabled = quick.canOpen(true) && !shell.sidebarPersistent && !shell.overlayVisible,
                                        quickLinks = quick.items.map { item ->
                                            AgentQuickLink(item.id, item.label(strings), item.icon) {
                                                if (ownsAgent()) quickAction(item)
                                            }
                                        },
                                        onPickEngine = { stillEmpty ->
                                            if (ownsAgent()) {
                                                picker = EnginePickerRequest { ownsAgent() && stillEmpty() }
                                            }
                                        },
                                        onLeaveAgents = {
                                            if (ownsAgent()) {
                                                if (shell.sidebarPersistent || model.agentOnly) picker = EnginePickerRequest()
                                                else drawer()
                                            }
                                        },
                                        current = ::ownsAgent,
                                        onOpenDrawer = if (shell.sidebarPersistent) null else drawer,
                                        openRoute = { route -> if (ownsAgent()) navigate(route) },
                                    )
                                }
                            } else if (chat == null) {
                                model.error?.let { message ->
                                    BackgroundNoticeRow(
                                        message, "entry-failed", strings.commonClose, "entry-dismiss", true,
                                        // This notice also reports attachment and navigation errors. Only
                                        // the composer's Send button may submit a new conversation.
                                        retry = if (model.status == ChatHomeStatus.Ready) null else ({
                                            if (model.drawer === shell) {
                                                model.error = null
                                                model.refresh()
                                            }
                                        }),
                                        retryLabel = strings.commonRetry,
                                    ) {
                                        model.error = null
                                    }
                                }
                                NewChatPage(model, draft, strings, drawerStatus == ChatHomeStatus.Ready, images, hostLabel = hostLabel,
                                    openCall = { call = true }, openTerminal = { navigate(DraftTerminalPage) },
                                    drawer = if (shell.sidebarPersistent) null else drawer, memberBack = memberBack,
                                    onFeatures = ::showFeatures,
                                    hive = { HiveHeaderButton(model, null, strings) { memberBack?.invoke() ?: visit(RoomsRoute(it)) } },
                                    onAgents = {
                                        if (model.chatView === view && !draft.busy) {
                                            picker = EnginePickerRequest(createNewChat = false) {
                                                model.newChat === draft && model.selection == null && !draft.busy
                                            }
                                        }
                                    },
                                    workspaceTitle = newChatWorkspace(shell.workspaceId, model.defaultCwd,
                                        workspace?.workspaces.orEmpty(), model.sessions)?.drawerTitle(strings.stateDefaultWorkspace)
                                        ?: strings.viewEmptyHostDefaultDirectory.takeIf {
                                            model.remoteHost && model.defaultCwd == null && workspace?.workspaces?.isEmpty() == true
                                        },
                                    onWorkspace = { if (workspaceActions != null) chooseWorkspace = true },
                                    onMediaSettings = { navigate(MediaSettingsPage) },
                                    onPhoneConfirmation = { visit(HostSettingsPage(ShellPage.PhoneConfirm)) },
                                )
                            } else {
                                ActiveChat(model, chat, strings, if (shell.sidebarPersistent) null else drawer, inbox, memberBack,
                                    images = images, timeline = timeline, reducedMotion = reducedMotion, worktree = worktree,
                                    presented = !expanded && !features && (details == null || beside),
                                    quickPanelVisible = shortcuts,
                                    liveJobs = jobs?.liveCount ?: 0, hostLabel = hostLabel, narrow = narrowChat,
                                    openCall = { call = true }, callOpen = call, editor = extensionEditor,
                                    onPhoneConfirmation = { visit(HostSettingsPage(ShellPage.PhoneConfirm)) },
                                    openPlugins = { showDetails(DetailTab.Plugins) },
                                    translationSettings = { visit(EngineSettingsPage("cot-translation")) },
                                    manageSchedule = { visit(ScheduleSettingsPage(it)) },
                                    openDetails = { if (beside) closePanels() else resumePanel() },
                                    headerActions = {
                                        SessionHeaderAgents(model, chat, strings,
                                            onTeam = { visit(TeamRoute) }, onChildren = { showDetails(DetailTab.Subagents) })
                                        HiveHeaderButton(model, chat, strings) { memberBack?.invoke() ?: visit(RoomsRoute(it)) }
                                    },
                                    onTrajectory = { turn ->
                                        if (model.selection === chat) {
                                            showDetails(DetailTab.Trajectory)
                                            selectedTurn = turn
                                        }
                                    },
                                    openFeatures = ::showFeatures, openTerminal = { navigate(TerminalRoutePage) },
                                    openExport = { navigate(ExportRoutePage) },
                                    openEngineDetails = onEngine.takeIf { model.managedLocal },
                                    previewFile = { cwd, path -> navigate(ChatFilePreview(chat, cwd, path)) },
                                    create = if (drawerStatus == ChatHomeStatus.Ready) {
                                        { if (model.selection === chat) createChat(shell.workspaceId) }
                                    } else null,
                                    openSubagent = { node -> visit(subagentRouteOf(chat.id, node)) },
                                )
                            }
                        }
                        val initial = details
                        if (initial != null && chat != null && active()) {
                            ConversationDetails(model, chat, selectedHost, strings, initial, presentation, panel, initialTurn = selectedTurn, sharedJobs = jobs, resume = resumeDetails,
                                current = { active() && details != null }, back = {
                                    details = null
                                    selectedTurn = null
                                    resumeDetails = false
                                }, more = ::showMore,
                                terminal = { visit(TerminalRoutePage) }, plugins = { visit(PluginSettingsPage()) },
                                renderMarkdown = { text ->
                                    ChatMarkdown(text, onLink = chatLinkHandler(model, chat, inbox, strings),
                                        labels = ChatMarkdownLabels.fromL10n(strings))
                                },
                                jump = { seq ->
                                    if (presentation != DetailPresentation.Panel) closePanels()
                                    scope.launch {
                                        if (!active()) return@launch
                                        val index = chat.session.state.value.items.indexOfFirst { it is UserChatItem && it.seq == seq }
                                        if (index >= 0) {
                                            timeline.onUserScroll()
                                            timeline.scrollToSourceItem(index)
                                            timeline.refreshPinned()
                                        } else model.error = strings.activityStepMissing
                                    }
                                },
                                onOpenSubagent = { node -> visit(subagentRouteOf(chat.id, node)) })
                        }
                    }
                    if (engineChoice == null && chat != null && !pending && !call && details == null && !features && !expanded && !shortcuts) {
                        io.github.kouzakiumi.dsh_pocket.settings.PluginOverlayLayer()
                    }
                    if (panelEnabled) {
                        ConversationQuickPanel(slide, chat, model, selectedHost, strings, hostLabel, quick.items,
                            current = { active() && slide.visible }, sharedJobs = jobs, worktree = worktree,
                            manageSchedule = { visit(ScheduleSettingsPage(it)) },
                            open = ::quickAction, details = ::showDetails, terminal = { visit(TerminalRoutePage) },
                            onAddSsh = if (model.managedLocal) ({ visit(AddSshHostPage) }) else null,
                            onOpenSubagent = { node -> chat?.id?.let { root -> visit(subagentRouteOf(root, node)) } },
                            rename = model.sessions.firstOrNull { it.sessionId == chat?.id }?.let { row ->
                                { closePanels(); editing = row }
                            })
                    }
                }
            }
        }
        // Keep the catalogue in this window. A dialog window stays above pushed
        // destinations during the transition and obscures their first frames.
        androidx.activity.compose.BackHandler(enabled = catalogueOpen) { features = false }
        val catalogueMotion = LocalPageMotion.current
        androidx.compose.animation.AnimatedVisibility(
            visibleState = catalogueVisibility,
            enter = catalogueMotion.enter(pop = false),
            exit = catalogueMotion.exit(pop = true),
        ) {
            Surface(Modifier.fillMaxSize()) {
                // The DSH selection can remain cached behind an embedded Agent.
                val featureChat = chat.takeIf { engineChoice == null }
                AllFeaturesPage(strings, featureChat != null, model.sessions.firstOrNull { it.sessionId == featureChat?.id }?.title,
                    simple, back = { features = false }, host = model, botUnread = botAlerts?.inbox?.total ?: 0,
                    connectionMenu = if (!model.managedLocal && !model.remoteHost) ::showMore else null,
                    scroll = catalogVisit.scroll) { id ->
                    if (model.drawer !== shell || model.selection !== chat || !features || details != null ||
                        model.chatView !== view || view.engine.visit != agentVisit ||
                        view.engine.selected.takeIf { model.agentCarrier != null } != engineChoice) return@AllFeaturesPage
                    if (id == "settings-search") {
                        // Flutter pushed the settings hub, then search above it.
                        onSettings()
                        onSettingsSearch()
                    } else {
                        openFeature(id)
                        // Only the two explicit _backToChat actions pop the catalogue.
                        if (id != "reference" && id != "voice-input") features = true
                    }
                }
            }
        }
        val request = picker
        if (request != null && carrier != null && agentSocket != null) {
            ChatEngineSheet(strings, model, carrier, agentSocket, open = { destination ->
                if (picker === request && pageCurrent() && model.owns(carrier) && model.agentCarrier === agentSocket &&
                    model.agentDirectory === directory && model.chatView === view) {
                    picker = null
                    request.resolve(destination)?.let(navigate)
                }
            }, dismiss = { if (picker === request) picker = null })
        }
        if (switchingHost) {
            val source = model.carrier ?: return@Surface
            val visit = LocalLifecycleOwner.current.lifecycle
            fun go(route: Any) {
                if (switchingHost && model.owns(source)) {
                    switchingHost = false
                    if (route is SelectedBackend && !route.details && (route.row == null || route.needsPage)) shell.dismissOverlay()
                    else if (route is RoomsRoute) shell.rememberDrawerReturn(visit)
                    navigate(route)
                }
            }
            RemoteHostPicker(strings, model, source, null,
                switcher = HostSwitcher(
                    hive = { go(RoomsRoute()) }, manage = { go(RemoteHostsPage()) },
                    agents = { go(AgentSettingsPage) }, selectAgent = ::go,
                ),
                onBack = { switchingHost = false })
        }
        if (networkDetails) {
            val source = model.carrier ?: return@Surface
            io.github.kouzakiumi.dsh_pocket.relay.DrawerNetworkDetails(
                source, strings, hostLabel, model.hostKind, current = { model.owns(source) },
                dismiss = { networkDetails = false })
        }
        // Only the pending import belongs to the login. A replacement baseline
        // always retires the old editor, including destructive confirmations.
        val importHost = model.carrier ?: return@Surface
        fun leaveWorkspacePicker() {
            chooseWorkspace = false
            shell.dismissOverlay()
            managing = false
            managingWorkspace = null
            browseFirst = false
            closePanels()
        }
        val importWorkspace = WorkspaceImportHost(
            importHost, strings, managing, workspace?.workspaces,
            current = { model.owns(importHost) },
            onAuthRequired = { model.workspaceActions?.authenticationFailed() },
            onImported = { model.refresh() },
            canOpen = { id -> model.sessions.any { it.sessionId == id } },
            onOpen = { row, id ->
                model.workspaceActions?.let { actions ->
                    model.filterWorkspace(actions, row.workspaceId)
                    selectEngine(null)
                    model.open(id)
                    leaveWorkspacePicker()
                }
            },
        )
        if (managing && workspace != null && workspaceActions != null) {
            key(workspaceActions, managingWorkspace) {
                WorkspaceDialogs(model, workspaceActions, workspace, strings, browseFirst, importWorkspace, managingWorkspace,
                    onNewConversation = { row ->
                        if (model.startWorkspaceChat(workspaceActions, row)) {
                            leaveWorkspacePicker()
                        }
                    }) {
                    managing = false
                    managingWorkspace = null
                    browseFirst = false
                }
            }
        }
        editing?.let { row ->
            key(workspaceActions, row) {
                SessionEditor(model, row, workspaceActions, strings, scope, ::openFeature) { if (editing === row) editing = null }
            }
        }
    }
}

@Composable
internal fun WorkspaceDialogs(
    model: ChatHostModel,
    actions: WorkspaceActions,
    snapshot: WorkspaceSnapshot,
    strings: L10n,
    browseFirst: Boolean,
    onImport: ((Workspace) -> Unit)?,
    initialWorkspace: Workspace?,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    onNewConversation: ((Workspace) -> Unit)? = null,
    dismiss: () -> Unit,
) {
    val carrier = model.carrier ?: return
    val prefs = model.chatView?.state?.prefs ?: return
    var browsing by remember(actions) { mutableStateOf(browseFirst) }
    suspend fun submit(edit: WorkspaceEdit) = model.editWorkspace(actions, snapshot, edit, strings)
    if (browsing) {
        val context = LocalContext.current.applicationContext
        val permissions = remember(context, model.managedLocal) {
            if (model.managedLocal) (context as? StandaloneChatHost)?.localPermissions else null
        }
        val storage by produceState(false, permissions) {
            if (permissions != null) value = withContext(Dispatchers.IO) {
                runCatching { permissions.read().let { it.phoneStorage && it.granted } }.getOrDefault(false)
            }
        }
        WorkspaceFolderPicker(
            carrier, strings,
            onDismiss = { if (browseFirst) dismiss() else browsing = false },
            onPick = { submit(WorkspaceEdit.Add(it)) },
            onAuthRequired = actions::authenticationFailed,
            recent = prefs.recent, managedLocal = model.managedLocal, phoneStorage = storage,
            workingDir = model.selection?.session?.state?.value?.cwd, locationsFirst = true,
        )
    } else {
        val counts = remember(snapshot.workspaces, model.sessions, snapshot.archivedIds) {
            workspaceChatCounts(snapshot, model.sessions)
        }
        WorkspaceManager(
            snapshot.workspaces, strings, enabled = !model.workspaceFailed,
            onRetry = if (!model.workspaceFailed && model.status != ChatHomeStatus.Failed) null else ({
                if (model.owns(carrier) && model.workspaceActions === actions) model.retryDirectory()
            }),
            environments = if (carrier.allowsEndpoint("workspace/updateEnvironment")) snapshot.environments else emptyMap(),
            initialWorkspace = initialWorkspace, initialChatCount = counts[initialWorkspace?.workspaceId] ?: 0,
            chatCounts = counts, listState = listState, local = model.managedLocal,
            onNewConversation = onNewConversation,
            onDismiss = dismiss, onBrowse = { browsing = true }, onEdit = ::submit,
            prefs = prefs,
            onImport = onImport,
            onPinWorkspace = { row, pinned -> model.pinWorkspace(actions, row, pinned) },
            onGroupWorkspace = { row, group -> model.groupWorkspace(actions, row, group) },
        )
    }
}

@Composable
private fun SessionEditor(
    model: ChatHostModel,
    row: SessionSummary,
    actions: WorkspaceActions?,
    strings: L10n, parent: kotlinx.coroutines.CoroutineScope, openPage: (String) -> Unit,
    dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val owner = model.carrier ?: return
    var title by remember { mutableStateOf(row.title.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val id = row.sessionId
    fun ownsEditor() = scope.isActive && !finished && model.owns(owner) && actions != null && model.workspaceActions === actions
    fun latest(): SessionSummary? {
        if (!ownsEditor() || model.workspaceFailed ||
            model.status != ChatHomeStatus.Ready || id in model.workspace?.archivedIds.orEmpty()
        ) return null
        return model.sessions.singleOrNull { it.sessionId == id && !it.isSubagent && !it.blank }
    }
    fun editable() = latest()?.takeUnless { saving }
    fun close() {
        if (!finished) {
            finished = true
            dismiss()
        }
    }
    fun save(write: suspend (WorkspaceActions, SessionSummary) -> String?) {
        if (actions == null || editable() == null) return
        saving = true
        error = null
        scope.launch {
            try {
                val target = latest()
                val failure = if (target == null) strings.shellChatGone else write(actions, target)
                if (ownsEditor()) {
                    if (failure == null) close() else error = failure
                }
            } finally {
                saving = false
            }
        }
    }
    val current = editable()
    val pinned = id in model.workspace?.pinnedIds.orEmpty()
    AlertDialog(
        onDismissRequest = { if (!saving) close() },
        title = { Text(strings.shellChatTitle) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(title, { title = it; error = null }, Modifier.testTag("session-title"),
                    singleLine = true, enabled = !saving)
                if (actions != null) key(pinned) {
                    TextButton(
                        modifier = Modifier.testTag(if (pinned) "session-unpin" else "session-pin"),
                        enabled = current != null,
                        onClick = { save { live, _ -> live.pin(id, !pinned, strings) } },
                    ) { Text(if (pinned) strings.shellUnpin else strings.commonPin) }
                }
                TextButton(
                    modifier = Modifier.testTag("session-archive"),
                    onClick = { save { live, target ->
                        if (target.running) strings.shellArchiveFailed else live.archive(id, strings, stopActivity = false)
                    } },
                    enabled = current?.running == false,
                ) { Text(strings.shellArchive) }
                SessionExtensionRows(model, id, strings, { editable() != null }, openPage, ::close, parent)
                if (saving) LinearProgressIndicator()
                error?.let { Text(it, Modifier.testTag("session-edit-error"), color = MaterialTheme.colorScheme.error) }
                if (!saving && (model.workspaceFailed || model.status == ChatHomeStatus.Failed)) {
                    TextButton(onClick = { if (ownsEditor()) model.retryDirectory() },
                        modifier = Modifier.testTag("session-edit-refresh")) {
                        Text((if (model.workspaceFailed) strings.remoteWorkspaceErrLoad else strings.shellChatsLoadFailed) +
                            " · " + strings.commonRetry)
                    }
                } else if (!saving && current == null && model.status == ChatHomeStatus.Ready && error == null) {
                    Text(strings.shellChatGone, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.testTag("session-rename"),
                onClick = {
                    val name = title.trim()
                    if (name.isNotEmpty()) save { live, target ->
                        live.rename(id, name, strings, onReadNeeded = { if (ownsEditor()) model.refresh() }) {
                            model.sessionRenamed(live, target, it)
                        }
                    }
                },
                enabled = title.isNotBlank() && current != null,
            ) { Text(strings.commonRename) }
        },
        dismissButton = {
            TextButton(onClick = { if (!saving) close() }, enabled = !saving, modifier = Modifier.testTag("session-cancel")) {
                Text(strings.commonCancel)
            }
        },
    )
}

@Composable
private fun LocalSignIn(model: ChatHostModel, strings: L10n, onRemote: () -> Unit) {
    val focus = LocalFocusManager.current
    // Deliberately not saveable. Neither Intent extras nor saved state may supply credentials.
    var port by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    val number = port.toIntOrNull() ?: 0
    Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(strings.catalogEngine, style = MaterialTheme.typography.headlineSmall)
        Text("127.0.0.1")
        OutlinedTextField(port, { port = it.filter { ch -> ch in '0'..'9' }.take(5) },
            Modifier.fillMaxWidth().testTag("engine-port"), label = { Text(strings.remotePort) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth().testTag("engine-token"),
            label = { Text(strings.engineFieldToken) }, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true)
        if (model.localLoginFailed) Text(strings.remoteErrSignIn, Modifier.testTag("login-error"),
            color = MaterialTheme.colorScheme.error)
        Button(onClick = {
            focus.clearFocus()
            model.connect(number, token)
            token = ""
        },
            enabled = !model.connecting && number in 1..65535 && token.isNotBlank(),
            modifier = Modifier.testTag("engine-login")) {
            Text(if (model.connecting) strings.chatConnecting else strings.commonSignIn)
        }
        OutlinedButton(onClick = onRemote, enabled = !model.connecting,
            modifier = Modifier.testTag("engine-remote")) { Text(strings.remoteManageHosts) }
    }
}

@Composable
private fun chatLinkHandler(
    model: ChatHostModel, chat: Conversation, inbox: ShellInbox, strings: L10n,
): (String) -> Unit {
    val handler = LocalUriHandler.current
    return { link ->
        if (model.selection === chat) runCatching {
            val uri = URI(link)
            if (uri.scheme.equals("dshgo", true) || isShareLink(link) || marketPluginLinkName(link) != null) {
                inbox.openPage(link)
            } else {
                require(uri.scheme in setOf("http", "https") && uri.host != null && uri.userInfo == null)
                handler.openUri(link)
            }
        }.onFailure { model.error = strings.remoteHostedCannotOpen }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private class ShellAgentCallbacks(
    val newChatCwd: () -> String?,
    val workspacePicker: io.github.kouzakiumi.dsh_pocket.agent.AgentWorkspacePicker,
    val shareReply: io.github.kouzakiumi.dsh_pocket.agent.AgentShareReply,
    val replyReader: (@Composable (Any, () -> Boolean) -> io.github.kouzakiumi.dsh_pocket.agent.AgentReplyReader),
)

private fun shellAgentCallbacks(model: ChatHostModel, carrier: DshCarrier, strings: L10n): ShellAgentCallbacks {
    val newChatCwd: () -> String? = {
        model.agentWorkspacePath ?: model.defaultCwd
    }
    val workspacePicker: io.github.kouzakiumi.dsh_pocket.agent.AgentWorkspacePicker = { cwd, select, dismiss ->
        val registry = model.workspace
        val prefs = model.chatView?.state?.prefs ?: WorkspacePrefs()
        val items = registry?.workspaces.orEmpty()
        ChatHomeWorkspaceSheet(items, ChatHomeLabels.from(strings), prefs,
            items.firstOrNull { it.path == cwd }?.workspaceId
                ?: items.firstOrNull { it.workspaceId == model.drawer?.workspaceId }?.workspaceId,
            onDismiss = dismiss,
            onSelected = { id ->
                val row = items.firstOrNull { it.workspaceId == id }
                if (!model.owns(carrier)) dismiss() else {
                    model.workspaceActions?.let { actions -> model.filterWorkspace(actions, row?.workspaceId) }
                    select(row?.path ?: model.defaultCwd)
                }
            },
            sessions = model.sessions, archivedIds = registry?.archivedIds.orEmpty(), local = model.managedLocal)
    }
    val shareReply: io.github.kouzakiumi.dsh_pocket.agent.AgentShareReply = { items, title, replyKey, valid, close ->
        strings.ShareScreen(onBack = close, items = items, title = title, replyKey = replyKey, current = valid)
    }
    val replyReader: (@Composable (Any, () -> Boolean) -> io.github.kouzakiumi.dsh_pocket.agent.AgentReplyReader) = { owner, valid ->
        val voice = rememberVoiceSession(
            strings, owner, localCarrier = carrier.takeIf { model.managedLocal },
            remoteCarrier = carrier.takeIf { model.relayHost && !model.agentOnly },
            account = model.voiceAccount(carrier), current = valid, onDraft = {}, onError = {},
        )
        io.github.kouzakiumi.dsh_pocket.agent.AgentReplyReader(voice.reading, voice::read, voice::stop)
    }
    return ShellAgentCallbacks(newChatCwd, workspacePicker, shareReply, replyReader)
}

/** Browsing another engine hides this editor. A renewed login or workspace grant
 * retires every controller, while a backend login replaces just that editor. */
internal class EmbeddedAgentStore : androidx.lifecycle.ViewModel() {
    private var engine: ChatEngineChoice? = null
    private var host: Any? = null
    private var grant: Any? = null
    private val owners = mutableMapOf<String, androidx.lifecycle.ViewModelStoreOwner>()
    private var visit = 0

    fun owner(choice: ChatEngineChoice, carrier: Any?, directory: Any? = null): androidx.lifecycle.ViewModelStoreOwner? {
        if (engine !== choice || host !== carrier || grant !== directory) {
            clearOwners()
            engine = choice
            host = carrier
            grant = directory
            visit = choice.visit
        }
        val backend = choice.selected ?: return null
        if (carrier == null) return null
        if (visit != choice.visit) {
            visit = choice.visit
            if (choice.requiresNewEditor(backend, carrier)) owners.remove(backend)?.viewModelStore?.clear()
        }
        return owners.getOrPut(backend) {
            object : androidx.lifecycle.ViewModelStoreOwner {
                override val viewModelStore = androidx.lifecycle.ViewModelStore()
            }
        }
    }

    private fun clearOwners() {
        owners.values.forEach { it.viewModelStore.clear() }
        owners.clear()
    }

    override fun onCleared() {
        clearOwners()
        host = null
        grant = null
        engine = null
    }
}

private fun agentHostLabel(kind: String?, strings: L10n) = when (kind) {
    "computer" -> strings.remotePairComputer
    "relay" -> strings.remotePathRelay
    "ssh" -> "SSH"
    else -> strings.commonThisPhone
}

private fun hostChannelPicker(host: DshCarrier, strings: L10n, current: () -> Boolean): AgentChannelPicker = { route ->
    io.github.kouzakiumi.dsh_pocket.settings.AgentChannelSheet(host, strings, route.backend,
        current = { current() && route.current() }, onSwitched = route.switched,
        onDismiss = route.dismiss, onRestart = route.restart, onLogin = route.login, onManage = route.manage)
}

@Composable
private fun EmbeddedAgentSurface(
    model: ChatHostModel, dshCarrier: DshCarrier, agentHost: DshCarrier, backendId: String,
    storeOwner: androidx.lifecycle.ViewModelStoreOwner, modeDefaults: AgentModeDefaults?,
    strings: L10n, current: () -> Boolean, onOpenDrawer: (() -> Unit)? = null, openRoute: (Any) -> Unit,
    takeLoginChoice: (String) -> Boolean, takeNewChat: (String) -> Boolean,
    onPickEngine: (stillEmpty: () -> Boolean) -> Unit, onLeaveAgents: () -> Unit,
    agentDrawer: AgentDrawerBinding?, quickPanelEnabled: Boolean, quickLinks: List<AgentQuickLink>, hostLabel: String,
) {
    val context = LocalContext.current
    val availability = remember(agentHost, model.chatView?.hostId) {
        val profile = model.chatView?.hostId
        profile?.let {
            AgentAvailability(FlutterSharedPrefsStore(context.applicationContext), it.substringBefore(':'), it.substringAfter(':'))
        }
    }
    val disabled by produceState<Set<String>?>(model.disabledAgents, availability) {
        value = withContext(Dispatchers.IO) { availability?.disabledBackends().orEmpty() }
    }
    val extras = remember(model, dshCarrier, strings) { shellAgentCallbacks(model, dshCarrier, strings) }
    val hidden = disabled
    if (hidden == null) {
        Box(Modifier.fillMaxSize().chatBackdrop().safeDrawingPadding()) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        return
    }
    val terminal = rememberAgentTerminal(model, dshCarrier, current)
    if (terminal.showing) {
        terminal.Screen(strings)
        return
    }
    val hostBusyEnter = if (!model.agentOnly && !model.safeMode && dshCarrier.allowsEndpoint("settings/describe"))
        io.github.kouzakiumi.dsh_pocket.settings.rememberHostBusyEnter(dshCarrier, strings, current) else null
    val busySteer = hostBusyEnter == "steer"
    CompositionLocalProvider(androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides storeOwner) {
        AgentRoute(
            carrier = agentHost, strings = strings,
            pluginPane = agentPluginPane(model, dshCarrier, strings),
            palette = rememberAgentCommandPalette(model, strings, terminal, current),
            onBack = onLeaveAgents,
            interceptEmptyBack = false,
            onOpenDrawer = onOpenDrawer,
            disabled = hidden, initialBackend = backendId, drafts = model.agentDrafts,
            engineVisit = model.chatView?.engine?.visit ?: 0,
            modeDefaults = modeDefaults,
            sessionSnapshots = model.agentDirectory?.sessionSnapshots,
            quotaSnapshots = remember(model.loginIdentity, model.chatView?.hostId) {
                model.chatView?.hostId?.let {
                    io.github.kouzakiumi.dsh_pocket.chat.AgentQuotaSnapshotStore(
                        FlutterSharedPrefsStore(context.applicationContext), it.replaceFirst(':', '.'),
                    )
                }
            },
            initialBackends = model.agentDirectory?.snapshot(strings.locale.tag)?.backends,
            takeLoginChoice = takeLoginChoice, takeNewChat = takeNewChat, onPickEngine = onPickEngine,
            agentDrawer = agentDrawer, quickPanelEnabled = quickPanelEnabled, quickLinks = quickLinks, hostLabel = hostLabel,
            busySteer = busySteer, hostBusyEnter = hostBusyEnter,
            hiveEntry = {
                val watch = io.github.kouzakiumi.dsh_pocket.hive.LocalHiveNetwork.current?.watch(full = true)
                if (watch != null) {
                    val snapshot by watch.view.collectAsStateWithLifecycle()
                    io.github.kouzakiumi.dsh_pocket.hive.HiveEntryCard(snapshot, strings) {
                        if (current()) openRoute(RoomsRoute())
                    }
                }
            },
            hive = { key ->
                HiveHeaderButton(model, null, strings, agent = true, agentKey = key) { room ->
                    if (current()) openRoute(RoomsRoute(room))
                }
            },
            checklist = { rows, running -> io.github.kouzakiumi.dsh_pocket.settings.SessionChecklist(strings, rows, running) },
            channelLabel = { channel, id -> io.github.kouzakiumi.dsh_pocket.settings.rememberAgentChannelLabel(channel, id, strings) },
            onDetected = { if (current()) model.rememberAgents(dshCarrier, agentHost, it) },
            onTerminal = if (!terminal.available) null else ({ chat, valid -> terminal.open(chat.cwd, valid) }),
            current = current, local = model.managedLocal,
            onLoginTerminal = terminal.loginAction,
            onChannels = { if (current()) openRoute(ChannelSettingsPage) },
            channelEntry = { channel, open ->
                io.github.kouzakiumi.dsh_pocket.settings.AgentChannelEntry(
                    channel, strings, open, inSection = false, leading = { ChatGlyph(0xe0a4) },
                )
            },
            onBackendChannels = { if (current()) openRoute(AgentChannelsPage(it)) },
            channelPicker = hostChannelPicker(agentHost, strings, current),
            onBackendSettings = { row -> if (current()) openRoute(SelectedBackend(row, details = true)) },
            onProviders = if (model.agentOnly || model.safeMode) null else ({ if (current()) openRoute(ProviderSettingsPage) }),
            newChatCwd = extras.newChatCwd, workspacePicker = extras.workspacePicker,
            shareReply = extras.shareReply, replyReader = extras.replyReader,
        )
        terminal.Notice(strings)
    }
}

@Composable
private fun ActiveChat(model: ChatHostModel, chat: Conversation, strings: L10n,
                       drawer: (() -> Unit)?, inbox: ShellInbox, memberBack: (() -> Unit)?, previewFile: (String?, String) -> Unit,
                       images: ChatImageInput, timeline: ChatTimelineState, reducedMotion: Boolean,
                       worktree: WorktreeSession?, liveJobs: Int, hostLabel: String, narrow: Boolean, presented: Boolean, quickPanelVisible: Boolean,
                       openCall: () -> Unit, callOpen: Boolean, editor: ExtensionEditor, openPlugins: () -> Unit,
                       onPhoneConfirmation: () -> Unit,
                       manageSchedule: (String) -> Unit, translationSettings: () -> Unit,
                       openDetails: () -> Unit, headerActions: @Composable () -> Unit, onTrajectory: (Int?) -> Unit,
                       openFeatures: () -> Unit, openTerminal: () -> Unit, openExport: () -> Unit, create: (() -> Unit)?,
    openSubagent: (io.github.kouzakiumi.dsh_pocket.agent.SubagentNode) -> Unit = {},
    openEngineDetails: (() -> Unit)? = null,
) {
    // A sliding panel covers a still-visible timeline. Dropping trailing buttons or
    // whole cards here rewraps older messages and moves the user's reading anchor.
    val front = presented && !quickPanelVisible
    val frame by key(chat) { chat.session.state.collectAsStateWithLifecycle() }
    val actions = frame.actions
    ConfirmRestoredPermission(strings, chat, front && !callOpen && actions != null && frame.phase == Phase.READY)
    LaunchedEffect(chat, actions, frame.directoryRevision) {
        if (actions != null && frame.directoryRevision > 0) {
            kotlinx.coroutines.delay(400)
            model.refreshSessionRows(chat, actions)
        }
    }
    val requests = if (actions == null) emptyList() else key(actions) {
        actions.pending.collectAsStateWithLifecycle().value
    }
    val continued = if (actions == null) emptyList() else key(actions) {
        actions.continuedQuestions.collectAsStateWithLifecycle().value
    }
    val host = model.carrier ?: return
    val voice = rememberVoiceSession(
        strings, owner = chat, localCarrier = host.takeIf { model.managedLocal },
        remoteCarrier = host.takeIf { model.relayHost && !model.agentOnly },
        account = remember(chat) { model.voiceAccount(host) },
        current = { chat === model.selection && model.owns(host) },
        onDraft = { text ->
            if (chat === model.selection && model.owns(host) && text.isNotBlank()) {
                chat.draft = if (chat.draft.isBlank()) text else chat.draft.trimEnd() + " " + text
                chat.draftVersion++
            }
        },
        onError = { if (chat === model.selection && model.owns(host)) model.error = it },
    )
    var reading by remember(voice) { mutableStateOf<String?>(null) }
    val dictation = ChatComposerVoice(
        ComposerVoiceState.valueOf(voice.phase.name), voice::start, voice::release, voice::stop, voice::cancel, partial = voice.partial,
    )
    val row = model.sessions.firstOrNull { it.sessionId == chat.id }
    var picking by remember(chat, actions) { mutableStateOf(false) }
    var showUsage by remember(chat, actions) { mutableStateOf(false) }
    var chooseMedia by remember(chat, actions) { mutableStateOf(false) }
    val generation = chat.generation
    val manualRequests = remember(chat, actions, requests, chat.grant) {
        model.manualRequests(chat, requests)
    }
    fun stillCurrent() = chat === model.selection && model.owns(host) && chat.session.state.value.actions === actions
    fun writable() = stillCurrent() && actions != null && chat.owns(actions) && !chat.busy &&
        !chat.stopping && !callOpen && manualRequests.isEmpty() && chat.session.state.value.phase == Phase.READY
    fun beginCall() {
        if (!writable() || actions == null || model.manualRequests(chat, actions.pending.value).isNotEmpty()) return
        voice.cancel()
        voice.stopReading()
        openCall()
    }
    if (picking) ChatAttachmentSheet(strings, images, includeFiles = host.acceptsGuide(), onDismiss = { picking = false },
        onGenerate = if (actions != null && host.allowsEndpoint("settings/describe")) ({ chooseMedia = true }) else null,
        onCall = if (actions != null && manualRequests.isEmpty()) ::beginCall else null,
        pluginTools = composerTools { chat.draft },
        tools = {
            val local = LocalContext.current.applicationContext as? StandaloneChatHost
            fun available() = picking && writable()
            DshSettingsSection(Modifier.padding(horizontal = 16.dp), title = strings.nearbyThisChat) {
                SessionUsageChoice(frame, strings) {
                    if (available()) {
                        picking = false
                        showUsage = true
                    }
                }
                io.github.kouzakiumi.dsh_pocket.settings.SessionModeRows(host, frame, strings,
                    row?.projections?.permissionPreset, under = false, readOnly = row?.isSubagent == true,
                    local = local?.localPermissions.takeIf { model.managedLocal && !model.safeMode }, current = ::available)
            }
            ComposerPhoneConfirmation(model, strings, ::available) {
                picking = false
                onPhoneConfirmation()
            }
        },
        current = { picking && writable() })
    if (chooseMedia && actions != null) {
        fun active() = chooseMedia && model.selection === chat && chat.owns(actions) && !chat.busy
        MediaGenerationSheet(host, strings, initial = generation, current = ::active, onClose = { chooseMedia = false },
            onSettings = {
                if (active()) inbox.offer(ShellEntry.Page(ShellPage.Media))
                chooseMedia = false
            },
            onChoose = { if (active()) chat.generation = it })
    }
    var chooseModel by remember(actions, model.modelRevision) { mutableStateOf(false) }
    val modelDisplay = chat.observeModelDisplay(actions, row)
    val currentModel = modelDisplay.current
    if (showUsage && actions != null) SessionUsageSheet(frame, strings, currentModel, { showUsage = false }) {
        ChatUsageFooter(host, strings, currentModel?.provider, model.workOnly || model.safeMode) {
            showUsage && model.owns(host) && model.selection === chat && chat.owns(actions)
        }
    }
    val execution = rememberExecHostSubtitle(model, host, chat.id, strings) {
        chat === model.selection && model.owns(host) && chat.session.state.value.actions === actions
    }
    val folder = (row?.cwd ?: frame.cwd)?.trimEnd('/', '\\')?.substringAfterLast('/')?.substringAfterLast('\\')
        ?.takeIf { row?.isSubagent != true && it.isNotBlank() }
    val editScope = rememberCoroutineScope()
    LaunchedEffect(voice, manualRequests.isNotEmpty()) {
        if (manualRequests.isNotEmpty()) {
            voice.cancel()
            voice.stopReading()
        }
    }
    ChatReplyFeedback(frame, manualRequests, local = model.managedLocal,
        visible = front && !chooseMedia && !chooseModel && !picking)
    val feedback = io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback.current
    LaunchedEffect(chat, feedback) {
        chat.acceptedPrompts.collect {
            if (chat === model.selection && model.owns(host)) {
                feedback.emit(io.github.kouzakiumi.dsh_pocket.core.design.DshBeat.Send, haptic = false)
            }
        }
    }
    LaunchedEffect(chat, actions, requests, chat.grant) {
        if (actions != null) model.approveGranted(chat, actions, requests, strings.stateChatAutoApproveFailed)
    }
    if (actions != null) {
        if (chooseModel) ChatModelSheet(actions, strings, initialSelection = currentModel, onDismiss = { chooseModel = false },
            onAccepted = { owner, read -> model.modelReceipt(chat, owner, strings, accepted = read) },
            onReadSelection = { owner, read -> model.readSelection(chat, owner, read) },
            onSelected = { selected -> model.modelReceipt(chat, actions, strings, selected) })
    }
    val status = when {
        frame.phase == Phase.SIGN_IN_REQUIRED -> strings.remoteSignInAgain
        frame.phase == Phase.RECONNECTING -> strings.chatReconnecting
        frame.phase != Phase.READY -> strings.viewEmptyConnecting
        actions == null -> strings.stateChatSynchronizing
        chat.stopping -> strings.commonStopping
        manualRequests.any { it.event is ApprovalRequestedEvent } -> strings.commonWaitingApproval
        manualRequests.isNotEmpty() -> strings.commonWaitingAnswer
        frame.running -> strings.chatGenerating
        else -> null
    }
    val header = buildList {
        if (model.remoteHost && frame.phase == Phase.READY) {
            add(strings.remoteConnected)
            if (status != null) {
                add(status)
                return@buildList
            }
            add(hostLabel)
        } else add(status ?: hostLabel)
        if (liveJobs > 0) add(strings.chatHeaderJobs(liveJobs.toLong()))
        if (execution != null) add(execution)
        else if (narrow && folder != null) add(folder)
    }
    val initialPermissions = model.initialPermissionCommands(chat)
    LifecycleStartEffect(chat, actions) {
        val compaction = chat.compaction
        compaction?.foreground(actions != null && chat.owns(actions))
        onStopOrDispose { compaction?.foreground(false) }
    }
    val disconnected = if (actions == null) strings.chatCommandCompactionUnconfirmed else null
    val items = remember(frame.items, frame.commands, chat.commandResults, initialPermissions, disconnected) {
        commandTimeline(frame.items, frame.commands, chat.commandResults, initialPermissions, disconnected)
    }
    val replyUnavailable = model.replyPromptLocked(chat, frame) || !presented || callOpen || frame.inbox.isNotEmpty() ||
        requests.isNotEmpty() || chat.regenerating
    val replyLocked by rememberUpdatedState(replyUnavailable || !front)
    val issue = model.issue
    val rejection = issue?.rejected
    val retryInFront by rememberUpdatedState(front && !callOpen)
    val retryDraft = if (rejection != null && actions != null && retryInFront && writable()) {
        model.rejectedDraft(chat, actions, rejection, images, editor)
    } else null
    fun sameIssue() = model.issue === issue && stillCurrent() && retryInFront
    val reconnect: () -> Unit = { if (sameIssue() && !chat.busy) model.retry(chat) }
    val statusRetry: (() -> Unit)? = when {
        frame.phase != Phase.READY || actions == null -> reconnect
        rejection != null -> if (retryDraft == null) null else ({
            if (sameIssue() && writable() &&
                model.rejectedDraft(chat, actions, rejection, images, editor) == retryDraft) {
                voice.cancel()
                voice.stopReading()
                model.send(chat, actions, retryDraft, images.images, images.files, strings, generation = generation,
                    tray = images, editor = editor, retryOf = issue)
            }
        })
        issue?.message == strings.chatTimelineReceiptUnknown -> ({
            if (sameIssue()) model.reconcileReceipt(chat, actions, images, strings,
                editor.field?.text?.toString() ?: chat.draft)
        })
        else -> reconnect
    }
    val state = ChatScreenState(
        sessionKey = chat.key,
        visualReplyBlocked = replyUnavailable,
        quote = chat.restoredQuote,
        draftRevision = chat.draftVersion,
        title = chatTitleShown(frame.title ?: row?.title.orEmpty(), strings),
        subtitle = header.joinToString(" · "),
        items = items,
        pendingRequests = manualRequests,
        backgroundTasks = if (actions != null && stillCurrent() && chat.owns(actions)) frame.backgroundTasks else emptyList(),
        continuedQuestions = continued,
        questionDrafts = chat.questionDrafts,
        generatingMedia = generation != null,
        connection = when (frame.phase) {
            Phase.READY -> ChatConnectionState.Connected
            Phase.LOADING -> ChatConnectionState.Connecting
            Phase.RECONNECTING, Phase.PAUSED -> ChatConnectionState.Reconnecting
            Phase.SIGN_IN_REQUIRED -> ChatConnectionState.SignInRequired
            else -> ChatConnectionState.Disconnected
        },
        sessionReady = actions != null,
        running = frame.running,
        busy = chat.busy,
        stopping = chat.stopping,
        statusError = issue?.message?.takeUnless { rejection != null && frame.phase != Phase.READY } ?: when (frame.phase) {
            Phase.REFUSED, Phase.CHILD -> strings.stateChatSyncRequired
            else -> null
        },
        modelSelectionFailed = chat.modelSelectionFailed,
        history = ChatHistoryState(frame.hasMore, chat.loading,
            oldestSeq = frame.oldestSeq.takeIf { chat.revealReply == null }),
        sendAllowed = !images.busy,
        attachments = images.attachments,
        initialDraft = chat.draft,
        draftClearToken = chat.clearToken,
    )
    var slash by remember(chat) { mutableStateOf<String?>(null) }
    val candidates = remember(chat) { ComposerPicker() }
    var catalog by remember(chat, actions, strings) { mutableStateOf(model.lastCommands(strings)) }
    LaunchedEffect(chat, host, actions, slash != null, strings, front) {
        if (actions != null && slash != null && front && stillCurrent()) {
            // commandCatalog merges optional replies with local defaults and handles errors internally.
            val next = host.commandCatalog(chat.id, strings)
            if (isActive && slash != null && stillCurrent() && chat.owns(actions)) {
                model.cacheCommands(chat, strings, next)
                catalog = next
            }
        }
    }
    val query = slash.takeIf { generation == null }

    val entry = chat.pendingEntry
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(chat, entry, lifecycle) {
        if (entry == null) return@LaunchedEffect
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        if (chat !== model.selection || chat.pendingEntry !== entry) return@LaunchedEffect
        chat.pendingEntry = null
        entry.share?.let { share -> images.receiveFiles(share.images + share.files) }
        entry.replay?.let { images.receiveReplay(it) }
        if (entry.voice && chat.draft.isBlank()) dictation.onStart(false)
    }
    val imageLoader = remember(actions) {
        actions?.let { owner -> chatImageLoader({ chat.owns(owner) }, owner.commands::image) }
    }
    // Keep this callback across streaming frames, but retire it with its registration.
    val hostBusyEnter = if (!model.agentOnly && !model.safeMode && host.allowsEndpoint("settings/describe"))
        io.github.kouzakiumi.dsh_pocket.settings.rememberHostBusyEnter(host, strings, ::stillCurrent) else null
    val defaultBusyMode = if (hostBusyEnter == "queue") PromptMode.QUEUE else PromptMode.STEER
    val turnStarted = frame.progress.turnStartedAt
    val dispatch: (ChatDraftSubmission, PromptMode?, Boolean) -> Unit = remember(
        chat, actions, images, voice, strings, generation, turnStarted, editor, defaultBusyMode,
    ) {
        { draft: ChatDraftSubmission, mode: PromptMode?, interrupt: Boolean ->
            if (actions != null && chat.owns(actions) && !images.busy && images.attachments == draft.attachments &&
                (!interrupt || chat.session.state.value.progress.turnStartedAt == turnStarted)) {
                voice.cancel()
                voice.stopReading()
                model.send(chat, actions, draft, images.images, images.files, strings, mode, generation, tray = images,
                    interrupt = interrupt, editor = editor, defaultBusyMode = defaultBusyMode)
            }
        }
    }
    val sendPrompt = remember(dispatch) { { draft: ChatDraftSubmission, mode: PromptMode? -> dispatch(draft, mode, false) } }
    val interruptPrompt = remember(dispatch) { { draft: ChatDraftSubmission -> dispatch(draft, null, true) } }
    fun execute(command: String, draft: ChatDraftSubmission) {
        if (actions == null || !chat.owns(actions) || chat.busy || images.busy || model.selection !== chat) return
        voice.cancel()
        voice.stopReading()
        when (command.substringBefore(' ').substringBefore('\n').substringBefore('\t')) {
            "/" -> Unit
            "/model" -> { chat.accept(draft.text); chooseModel = true }
            "/export" -> { chat.accept(draft.text); openExport() }
            "/terminal" -> { chat.accept(draft.text); openTerminal() }
            "/features" -> { chat.accept(draft.text); openFeatures() }
            "/new" -> if (create != null) { chat.accept(draft.text); create() } else model.error = strings.chatCommandFailed
            else -> model.command(chat, actions, draft, strings.chatCommandFailed,
                resolved = command, tray = images, editor = editor)
        }
    }
    val workspaceCwd = frame.cwd
    val sourceTurns = rememberChatTurnLayout(frame, LocalChatPreferences.current.foldCompletedTurns)
    val turns = remember(sourceTurns, items) { sourceTurns.withCommandNotices(items) }
    val recovery = sourceTurns.recovery(requests.isNotEmpty() || continued.isNotEmpty() || frame.inbox.isNotEmpty() ||
        chat.queuedRecovery.isNotEmpty(),
        row?.projections?.conversationContinuation, model.managedLocal)
    val recoveryTarget = remember(frame, recovery) {
        recovery?.takeIf { it.action in setOf(TurnRecovery.Rerun, TurnRecovery.Continue, TurnRecovery.RepeatText) }?.target(frame)
    }
    val receipt = if (recovery != null && recoveryTarget != null) model.recoveryState(chat, recoveryTarget, recovery.action) else null
    LaunchedEffect(chat, actions, frame.running) {
        if (frame.running && actions != null) model.markTurnRunning(chat, actions)
    }
    val openTranslation by rememberUpdatedState(translationSettings)
    val translator = remember(chat, actions, strings.locale.tag) {
        if (actions == null) null else ReasoningTranslator(host, chat.id, strings.locale.tag,
            { stillCurrent() && chat.owns(actions) }, { if (stillCurrent()) openTranslation() })
    }
    val timer = rememberChatTimer(chat, model.chatView?.hostId, strings)
    fun ownsReply(reply: AssistantChatItem) = stillCurrent() && !reply.streaming &&
        chat.session.state.value.items.any { it === reply }
    val known = model.knownAgents
    val reviewers = remember(known) { secondLookAgents("dsh", known) }
    var review by remember(chat, actions, reviewers, front, callOpen, frame.running, frame.inbox.isEmpty(), requests.isEmpty()) {
        mutableStateOf<AssistantChatItem?>(null)
    }
    val secondLook = if (reviewers.isEmpty() || replyLocked || !writable()) null
        else ChatSecondLook { reply -> if (writable() && ownsReply(reply)) review = reply }
    val target = review
    if (secondLook != null && target != null && actions != null && ownsReply(target)) {
        SecondLookSheet(reviewers, strings, { review = null }) { prompt ->
            if (review === target && writable() && ownsReply(target)) {
                review = null
                model.submitReplyPrompt(chat, actions, target, prompt, strings, reviewers)
            }
        }
    }
    val cards = remember(chat, actions) {
        if (actions == null || !host.allowsEndpoint("session/projections")) null
        else HostActionCards(host, chat.id, model.relayHost) { stillCurrent() && chat.owns(actions) }
    }
    val replyMenu = ChatReplyMenu(
        hostCard = if (cards == null || !presented) null else { reply ->
            HostActionCard(strings, cards, reply, frame.progress.actionCardSeq, interactive = front) { ownsReply(reply) }
        },
        reading = reading.takeIf { voice.reading },
        onReadSelection = { text ->
            if (stillCurrent()) {
                val key = "selection:$text"
                if (voice.reading && reading == key) voice.stopReading() else {
                    reading = key
                    voice.read(text)
                }
            }
        },
        onShare = { reply ->
            if (ownsReply(reply) && reply.settledReply) {
                inbox.offer(ShellEntry.Share(conversation = chat, replyKey = reply.key))
            }
        },
        onRead = { reply, text ->
            if (ownsReply(reply)) {
                if (voice.reading && reading == reply.id) voice.stopReading() else {
                    reading = reply.id
                    voice.read(text)
                }
            }
        },
    )
    val pictures = rememberWorkspaceReplyImages(host, chat.id, model.chatView?.hostId ?: model.loginIdentity,
        workspaceCwd, actions) { reply ->
        val shown = chat.session.state.value
        actions != null && stillCurrent() && chat.owns(actions) && shown.cwd == workspaceCwd &&
            shown.items.any { it === reply }
    }
    val application = LocalContext.current.applicationContext as? StandaloneChatHost
    val localFiles = remember(host, model.managedLocal, model.safeMode) {
        if (model.managedLocal && !model.safeMode) application?.localPermissions else null
    }
    val readOnly = row?.isSubagent == true
    val viewport = currentChatViewport(narrow)
    var openPermissions by remember(chat, actions) { mutableStateOf(false) }
    var confirmedPermission by remember(chat, actions, frame.progress.permissionPreset) { mutableStateOf<String?>(null) }
    val activePreset = confirmedPermission ?: frame.progress.permissionPreset ?: row?.projections?.permissionPreset
    val riskyPreset = activePreset?.takeIf(::isRiskyPermissionPreset)
    val canOpenPermissions = actions != null && frame.phase == Phase.READY && !readOnly &&
        host.allowsEndpoint("permissionPresets/catalog")
    val hasRiskPill = actions != null && (chat.grant != null || riskyPreset != null)
    val riskBesideStrip = actions != null && actions.sessionId == frame.session &&
        frame.phase == Phase.READY && frame.running && !viewport.hideHeader && hasRiskPill &&
        "activityStrip" !in LocalHostUiConfig.current.hide
    val modePill: (@Composable () -> Unit)? = if (readOnly || generation == null) null else ({
        ChatGenerateCapsule(
            summary = generation.summary(strings),
            video = generation.video,
            strings = strings,
            enabled = !chat.busy,
            onOpen = { chooseMedia = true },
            onExit = { chat.generation = null },
        )
    })
    val riskPill: (@Composable () -> Unit)? = if (riskBesideStrip || !hasRiskPill) null else when {
        chat.grant != null -> ({
            ChatAutoApprovePill(strings, onDisable = { chat.grant = null })
        })
        riskyPreset != null -> ({
            ChatPermissionPill(
                preset = riskyPreset,
                strings = strings,
                compact = modePill != null,
                enabled = canOpenPermissions,
                onClick = { if (stillCurrent() && canOpenPermissions) openPermissions = true },
            )
        })
        else -> null
    }
    val composerLeading: (@Composable () -> Unit)? = if (riskPill == null && modePill == null) null else ({
        Row(
            Modifier.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            riskPill?.invoke()
            modePill?.invoke()
        }
    })
    if (openPermissions && actions != null && canOpenPermissions) {
        io.github.kouzakiumi.dsh_pocket.settings.SessionPermissionModal(
            carrier = host,
            sessionId = chat.id,
            local = localFiles,
            strings = strings,
            current = { openPermissions && stillCurrent() && canOpenPermissions },
            onSelected = { confirmedPermission = it },
            onDismiss = { openPermissions = false },
        )
    }
    val artifactCards = io.github.kouzakiumi.dsh_pocket.settings.rememberTurnArtifactCards(
        host, frame, chat.id, strings, model.chatView?.hostId ?: model.loginIdentity, localFiles,
        active = front && actions != null && frame.inbox.isEmpty(), current = {
            front && actions != null && stillCurrent() && chat.owns(actions) &&
                chat.session.state.value.cwd == workspaceCwd && chat.session.state.value.inbox.isEmpty()
        },
    ) { text ->
        ChatMarkdown(text, onLink = chatLinkHandler(model, chat, inbox, strings),
            labels = ChatMarkdownLabels.fromL10n(strings))
    }
    val childOpener = rememberComposerChildren(model, chat, frame, strings, front && !callOpen,
        onOpenSubagent = openSubagent)
    val toolCard = remember(strings) { { raw: Any -> pluginToolCard(raw, strings) } }
    CompositionLocalProvider(LocalTurnArtifactCards provides artifactCards, LocalChatSecondLook provides secondLook,
        LocalChatPluginToolCard provides toolCard,
        LocalChatChildren provides childOpener,
        LocalChatTurnLayout provides turns, LocalReasoningTranslator provides translator,
        LocalVisualTimerAlarm provides timer, LocalChatWorkspacePictures provides pictures) {
    WithGeneratedMedia(host, chat.id, strings, images, ::stillCurrent, ::writable,
        openFile = { path -> previewFile(workspaceCwd, path) },
        revise = { text, mode ->
            if (writable()) {
                chat.draft = text
                chat.draftVersion++
                chat.generation = mode
                if (mode == null && host.allowsEndpoint("settings/describe")) chooseMedia = true
            }
        },
        regenerate = { text ->
            if (writable() && actions != null) {
                val id = java.util.UUID.randomUUID().toString()
                model.updateQueue(chat, actions, strings.chatRegenerateFailed) {
                    check(stillCurrent())
                    actions.commands.prompt(text, requestId = id, timeZone = java.util.TimeZone.getDefault().id)
                }
            }
        },
        reuse = { mode -> if (writable()) chat.generation = mode }) {
    WithReplyVersions(model, chat, frame, strings, timeline, images, imageLoader, editor) {
        ChatScreen(state, strings, ChatScreenCallbacks(
            balanceBanner = { LowBalanceBanner(strings, frame.running) },
            composerBanners = {
                ChatSessionComposerBanners(
                    model, strings,
                    onRepairDraft = { inbox.offer(it) },
                    onEngineDetails = openEngineDetails,
                )
            },
            showRequests = !callOpen, editorOwner = chat, onEditor = { editor.field = it },
            placeholder = generation?.hint(strings, images.images.isNotEmpty()),
            onPreviewKey = candidates::key, onExpand = { candidates.expanded = it }, onPickMention = candidates::pick,
            loadImage = imageLoader,
            workspaceCwd = workspaceCwd,
            onWorkspaceFile = { path -> previewFile(workspaceCwd, path) },
            voice = dictation,
            onOpenDetails = openDetails, headerActions = headerActions,
            onNewChat = create.takeUnless { row?.isSubagent == true },
            schedule = {
                io.github.kouzakiumi.dsh_pocket.settings.HeaderSchedule(
                    host, chat.id, frame.scheduleRevision, actions != null && frame.phase == Phase.READY, strings,
                    current = { chat === model.selection && model.owns(host) },
                    queue = { id, text, zone ->
                        check(chat.id == id && chat === model.selection && model.owns(host) &&
                            actions != null && chat.owns(actions) && !model.hasPendingSetup(chat))
                        actions.commands.prompt(text, timeZone = zone)
                    }, manage = manageSchedule)
            },
            turnFootnotes = if (LocalHostUiConfig.current.hides("turnFooter")) null
            else rememberChatTurnFootnotes(frame, showTokens = !LocalHostUiConfig.current.hides("tokenCount"),
                notes = { turn -> io.github.kouzakiumi.dsh_pocket.settings.LocalConversationExtensions.current
                    ?.turnNotes(turn).orEmpty() },
                onOpen = { turn -> onTrajectory(turn) }),
            onCall = if (voice.showCallButton && manualRequests.isEmpty() && actions != null) ::beginCall else null,
            modelPicker = {
                ModelPickerButton(currentModel, strings, actions != null && !chat.busy, pending = modelDisplay.pending) {
                    chooseModel = true
                }
            },
            progressDock = {
                if (actions != null) io.github.kouzakiumi.dsh_pocket.settings.SessionProgressDock(
                    host, frame, strings, worktree = worktree, onOpenTrajectory = { onTrajectory(null) }, reducedMotion = reducedMotion,
                    current = { chat === model.selection && model.owns(host) && chat.owns(actions) },
                    stopping = chat.stopping, pending = manualRequests, sameClock = model.managedLocal,
                    hide = LocalHostUiConfig.current.hide,
                    accessory = if (!riskBesideStrip) null else ({
                        if (chat.grant != null) {
                            ChatStripAutoApproveChip(strings, onDisable = { chat.grant = null })
                        } else if (riskyPreset != null) {
                            ChatStripPermissionChip(
                                preset = riskyPreset,
                                strings = strings,
                                enabled = canOpenPermissions,
                                onClick = { if (stillCurrent() && canOpenPermissions) openPermissions = true },
                            )
                        }
                    }))
            },
            queuedPrompts = {
                chat.phoneRoute?.let { route ->
                    PreparedPhoneRouteCard(route, strings, actions != null && !chat.busy && manualRequests.isEmpty() && !callOpen,
                        close = {
                            if (chat.phoneRoute === route && !route.sending) {
                                chat.phoneRoute = null
                                route.discard()
                            }
                        }, send = { if (actions != null) model.queuePhoneRoute(chat, actions, route, strings) })
                }
                val draftAvailable = front && !callOpen &&
                    voice.phase == io.github.kouzakiumi.dsh_pocket.settings.VoicePhase.Idle
                // Pending receipts must stay visible even if the quick actions are scrolled away.
                val compactShelf = actions != null && !frame.running && frame.inbox.isEmpty() &&
                    chat.queuedRecovery.isEmpty() && chat.visibleHeldPrompts.none { it.uncertain }
                if (actions != null && !frame.running) ComposerExtensions(chat, strings, openPlugins,
                    leading = if (compactShelf) composerLeading else null,
                    draftActions = if (!compactShelf) null else ({
                        ChatDraftShelfBar(model, chat, frame, editor, images, strings,
                            available = draftAvailable, canRefresh = false)
                    }))
                ComposerCandidates(candidates, model, chat, editor.field, strings, query, catalog,
                    actions != null && generation == null && !chat.busy && manualRequests.isEmpty() && !callOpen) { name ->
                    execute("/$name", ChatDraftSubmission(chat.draft))
                }
                if (!compactShelf) ChatComposerActions(leading = { composerLeading?.invoke() }) {
                    ChatDraftShelfBar(model, chat, frame, editor, images, strings,
                        available = draftAvailable, canRefresh = requests.isEmpty() && continued.isEmpty() &&
                            frame.phase != Phase.SIGN_IN_REQUIRED && frame.phase != Phase.LOADING)
                    if (actions != null && (frame.inbox.isNotEmpty() || chat.queuedRecovery.isNotEmpty())) key(chat, actions) {
                        ChatQueue(model, chat, frame, actions, strings, images = images, canRestore = {
                            draftAvailable && editor.field?.text?.isEmpty() == true &&
                                !images.busy && images.attachments.isEmpty() && chat.generation == null
                        })
                    }
                }
            },
            reader = if (actions == null || !front || callOpen) null else ChatReaderSource(
                owner = actions, running = frame.running,
                waiting = when {
                    requests.any { it.event is ApprovalRequestedEvent } -> strings.activityWaitingApproval
                    requests.isNotEmpty() -> strings.activityWaitingAnswer
                    else -> null
                },
                current = { stillCurrent() && chat.owns(actions) && actions.pending.value.isEmpty() },
            ),
            replyMenu = replyMenu,
            onVisualReply = { reply, text ->
                if (!replyLocked && actions != null && writable() && ownsReply(reply)) {
                    model.submitReplyPrompt(chat, actions, reply, text, strings)
                }
            },
            replyActions = { reply ->
                if (reply.text.isNotBlank() && reply.settledReply) IconButton(onClick = {
                    replyMenu.onShare(reply)
                }, modifier = Modifier.size(36.dp).testTag("chat-reply-share")) {
                    ChatGlyph(0xe020, strings.commonShare, 20, DshThemeTokens.colors.textTertiary)
                }
                ChatReplyVoiceButton(replyMenu.reading == reply.id, strings) {
                    replyMenu.onRead(reply, chatReplyPlainText(reply.text, strings))
                }
            },
            onSlashQuery = { slash = if (chat.importedText == chat.draft) null else it },
            onSendOptions = sendPrompt,
            onInterruptAndSend = interruptPrompt,
            onSend = { draft ->
                val line = draft.text.trim()
                if (generation == null && draft.attachments.isEmpty() && draft.quote == null && line.startsWith("/") &&
                    draft.text != chat.importedText && chat.pendingPrompt(draft, generation) == null
                ) {
                    val command = resolveCommand(catalog, line.drop(1))
                    when {
                        line == "/" -> Unit
                        command?.skill == true -> sendPrompt(draft, null)
                        command != null -> execute("/" + command.name + line.dropWhile { !it.isWhitespace() }, draft)
                        actions != null && !images.busy && images.attachments.isEmpty() ->
                            model.command(chat, actions, draft, strings.chatCommandFailed, tray = images, editor = editor,
                                defaultBusyMode = defaultBusyMode)
                    }
                } else sendPrompt(draft, null)
            },
            onDraftChanged = {
                if (chat === model.selection && chat.updateEditorDraft(state.draftRevision, it)) {
                    model.scheduleDraft(chat)
                }
            },
            onStop = { model.stop(chat, frame, strings.stateChatStopFailed) },
            onDraftAnswer = { ticket, draft ->
                if (actions != null && chat.owns(actions) && !images.busy && images.attachments.isEmpty() &&
                    state.composerQuestion(draft.quote) === ticket
                ) {
                    voice.cancel()
                    voice.stopReading()
                    model.answerDraft(chat, actions, ticket, draft, strings.stateChatAnswerFailed)
                }
            },
            onQuestionEdit = { ticket ->
                if (actions != null) editScope.launch {
                    model.holdQuestion(chat, actions, ticket)
                }
            },
            onHoldQuestion = actions?.let { current ->
                { ticket -> model.holdQuestion(chat, current, ticket) }
            },
            onWatchQuestionTimeout = actions?.let { current ->
                { ticket, listener -> model.watchQuestionTimeout(chat, current, ticket, listener) }
            },
            onClaimQuestionWait = actions?.let { current ->
                { ticket, listener -> model.claimQuestionWait(chat, current, ticket, listener) }
            },
            onAnswerContinued = { question, answers ->
                if (actions != null) model.replyContinued(chat, actions, question, answers, strings.stateChatAnswerFailed)
            },
            onAllowForChat = if (actions != null && chat.grant == null) ({ ticket ->
                if (stillCurrent()) model.allowForChat(chat, actions, ticket)
            }) else null,
            turnAction = { notice ->
                recovery?.takeIf { it.notice === notice && actions != null && receipt != ComposerReceipt.Accepted }?.let { result ->
                    val label = when (result.action) {
                        TurnRecovery.Settings -> strings.chatGoToSettings
                        TurnRecovery.Update -> strings.updateCheck
                        TurnRecovery.Model -> strings.chatSwitchModel
                        TurnRecovery.RepeatText -> strings.commonRetry
                        TurnRecovery.Continue -> strings.commonContinue
                        TurnRecovery.Rerun -> if (notice.kind == "error") strings.commonRetry else strings.commonContinue
                    }
                    val sending = receipt == ComposerReceipt.Sending
                    val title = if (!sending) label else if (label == strings.commonRetry) strings.chatRetrying else strings.chatContinuing
                    TurnAction(title, !sending && !chat.busy && !chat.stopping && !callOpen && front) {
                        if (front && stillCurrent() && chat.session.state.value === frame && !sending &&
                            !chat.busy && !chat.stopping && !callOpen) {
                            when (result.action) {
                                TurnRecovery.Settings -> inbox.offer(ShellEntry.Page(ShellPage.Providers))
                                TurnRecovery.Update -> inbox.offer(ShellEntry.Page(ShellPage.About, checkUpdates = true))
                                TurnRecovery.Model -> chooseModel = true
                                else -> model.recoverTurn(chat, frame, result, strings)
                            }
                        }
                    }
                }
            },
            onRespond = { ticket, outcome ->
                if (actions != null) model.reply(chat, actions, ticket, outcome,
                    if (ticket.event is ApprovalRequestedEvent) strings.stateChatApprovalFailed else strings.stateChatAnswerFailed)
            },
            statusActionKey = issue,
            retryDraft = retryDraft,
            onRetry = statusRetry,
            onReconnect = reconnect,
            onSignInAgain = { model.signInAgain(chat) },
            onSelectModel = {
                if (model.selection === chat && actions != null && chat.owns(actions) && !chat.busy) chooseModel = true
            },
            onDismissError = {
                if (sameIssue()) {
                    if (issue != null) model.error = null else chat.modelSelectionFailed = false
                }
            },
            onLoadHistory = { model.history(chat, frame, strings.stateChatHistoryFailed) },
            onOpenDrawer = drawer, onNavigateBack = memberBack,
            onAddAttachment = { if (model.selection === chat && !chat.busy) picking = true },
            onRemoveAttachment = { id -> chat.detachPending(); images.remove(id) }, onReceiveImages = images::receive,
            onFork = actions?.let { available -> { item ->
                item.seq?.let { model.fork(chat, available, it, null, strings.stateChatForkUnavailable) }
            } },
            onQuote = { chat.detachPending(); chat.restoredQuote = it },
            onRemoveQuote = { chat.detachPending(); chat.restoredQuote = null },
            onEdit = actions?.let { available -> { item -> model.editPrompt(chat, available, item, strings) } },
            onLink = chatLinkHandler(model, chat, inbox, strings),
        ), Modifier.imePadding(), timeline = timeline)
    }
    }
    }
}
