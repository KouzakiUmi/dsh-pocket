package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Application
import android.widget.Toast
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.worktreeCleanupFailed
import io.github.kouzakiumi.dsh_pocket.settings.trackWorktreeCleanup
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.kouzakiumi.dsh_pocket.agent.AgentCommandInventory
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.automaticDiagnosticsReportTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillReplayQueued
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillReplaySourceChanged
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.phoneSkillReplaySendUncertain
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteWorkspaceErrLoad
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommandCompactionPrevious
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatConnectToSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatImageModelRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatTextOnlyModel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatTurnEnded
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatStopSteered
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonUntitledChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateAttachmentUploadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatContinuedInNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatOpenedInNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatOpenedInNewChatReattach
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatReadOriginalImageFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatRegenerateFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatRegeneratedInNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatRegenerateQueueUnknown
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTimelineReceiptUnknown
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatHoldFull
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatForkUnavailable
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.terminal.HOST_TERMINAL_OWNER
import io.github.kouzakiumi.dsh_pocket.relay.RelayCompaction
import io.github.kouzakiumi.dsh_pocket.relay.relayCompaction
import io.github.kouzakiumi.dsh_pocket.relay.tracksCompaction
import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneSettingsHost
import io.github.kouzakiumi.dsh_pocket.core.platform.phone.LocalSkillGateway
import io.github.kouzakiumi.dsh_pocket.settings.PermissionLocalHost
import io.github.kouzakiumi.dsh_pocket.settings.VoiceEngineModel
import io.github.kouzakiumi.dsh_pocket.settings.VoicePlatform
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCreateFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonContinue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateSendFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommandFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateCommandMissing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateCommandFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatSyncRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewNewChatModesFailed
import io.github.kouzakiumi.dsh_pocket.settings.applyNewChatPermission
import io.github.kouzakiumi.dsh_pocket.settings.NewChatChoice
import io.github.kouzakiumi.dsh_pocket.settings.newChatPermissions
import io.github.kouzakiumi.dsh_pocket.settings.restoreNewChatPreset
import io.github.kouzakiumi.dsh_pocket.settings.MediaGeneration
import io.github.kouzakiumi.dsh_pocket.settings.restoreGeneration
import io.github.kouzakiumi.dsh_pocket.ssh.savedExecHosts
import java.io.Closeable
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive

/** Only the standalone application owns writes. The Flutter application's debug preview does not. */
interface StandaloneChatHost : io.github.kouzakiumi.dsh_pocket.settings.LegacyDownloadHost {
    val managedEngine: ManagedEngineHost? get() = null
    fun visualTimer(id: String, at: Long?, channel: String, title: String, text: String,
                    publicText: String, sessionId: String, host: String?) {}
    val localGit: io.github.kouzakiumi.dsh_pocket.settings.PocketGitBinding? get() = null
    val setupAccess: SetupAccessHost? get() = null
    val deviceSettings: DeviceSettingsHost? get() = null
    val launcherIcons: LauncherIconHost? get() = null
    fun phoneSettings(): PhoneSettingsHost? = null
    val phoneSkills: LocalSkillGateway? get() = null
    val localPermissions: PermissionLocalHost? get() = null
    fun personalization(): io.github.kouzakiumi.dsh_pocket.settings.PersonalizationHost? = null
    val workOnly: Boolean get() = false
    val launcher: Class<out NativeMainActivity> get() = NativeMainActivity::class.java
}

/** Check the acquired run, even if the displayed report described a different process. */
internal fun ManagedEngineRun.acceptsLogin(automatic: Boolean, expectedSafe: Boolean): Boolean =
    safeMode == expectedSafe && (!automatic || !safeMode)

internal class ChatHostModel(app: Application) : AndroidViewModel(app) {
    val engine = (app as? StandaloneChatHost)?.managedEngine
    val workOnly = (app as? StandaloneChatHost)?.workOnly == true
    private var stopObserving: (() -> Unit)? = null
    private val prefs = FlutterSharedPrefsStore(app)
    private fun countTurn() {
        val day = java.time.LocalDate.now()
        viewModelScope.launch { prefs.recordTurn(day) }
    }
    private val bindings = SessionBindings()
    private val notifications = ShellNotificationAdapter()
    private var sessionAlerts: ShellSessionAlerts? = null
    private var onNotificationEffects: ((List<ShellNotificationEffect>) -> Unit)? = null

    fun attachNotifications(strings: L10n, publish: (List<ShellNotificationEffect>) -> Unit): Closeable {
        shortcutStrings = strings
        sessionAlerts?.stop()
        val alerts = ShellSessionAlerts(notifications, strings, publish)
        sessionAlerts = alerts
        onNotificationEffects = publish
        return Closeable {
            if (sessionAlerts === alerts) {
                alerts.stop()
                sessionAlerts = null
                onNotificationEffects = null
            }
        }
    }

    fun refreshNotificationRequests() {
        sessionAlerts?.refreshPending()
    }

    fun setNotificationPrefs(value: ShellNotificationPrefs) {
        emitNotifications(notifications.onPrefsChanged(value))
    }

    private fun emitNotifications(effects: List<ShellNotificationEffect>) {
        if (effects.isNotEmpty()) onNotificationEffects?.invoke(effects)
    }

    private fun syncViewedNotificationTarget() {
        val target = selection?.let { ShellSessionTarget(it.hostKey, it.id) }
            ?: host?.let { source -> source.home.visit?.session?.let { ShellSessionTarget(source.key, it) } }
        emitNotifications(notifications.onViewedSessionChanged(target))
    }

    private inner class Host(
        val connection: ChatConnection,
        val view: ChatViewPersistence,
    ) {
        val carrier get() = connection.carrier
        val run get() = connection.run
        fun current(): Boolean = connection.current()
        val directory by lazy {
            check(connection.hasDsh)
            SessionDirectory.from(carrier) { check(current()) }
        }
        private fun newCatalog() = ChatModelCatalog(viewModelScope, current = {
            host === this && connection.hasDsh && current() && status != ChatHomeStatus.SignInRequired
        }) {
            check(carrier.allowsEndpoint("models/catalog"))
            readWhenReady({
                host === this && connection.hasDsh && current() && status != ChatHomeStatus.SignInRequired
            }) { directory.listModels() }
        }
        var catalog by mutableStateOf(newCatalog())
            private set
        fun replaceCatalog() {
            catalog.retire()
            newChat.model = null
            catalog = newCatalog()
        }
        val key = UUID.randomUUID().toString()
        val pluginEntries = PluginEntrySession()
        val binding: Int = connection.binding(bindings)
        val approvalAttempts = ApprovalAttempts()
        val replyPrompts = ComposerReplyPrompts()
        val recoveries = ComposerPromptLedger<RecoveryTarget>()
        var detected by mutableStateOf<List<AgentBackendInfo>?>(null)
        private var agentChannel: AgentSocketChannel? = null
        private fun sharedAgentChannel(): AgentSocketChannel =
            agentChannel ?: AgentSocketChannel(connection.agentCarrier).also { agentChannel = it }
        fun closeAgentChannel() {
            // The login/settings pages have their own wrappers, even when this Host never opened one.
            io.github.kouzakiumi.dsh_pocket.settings.retireAgentChannels(connection.agentCarrier)
            val old = agentChannel ?: return
            agentChannel = null
            CoroutineScope(Dispatchers.Default).launch { runCatching { old.close() } }
        }
        private fun newAgentDirectory() = AgentBackendDirectory(
            viewModelScope,
            current = {
                host === this && current() && !connecting && status != ChatHomeStatus.SignInRequired &&
                    connection.agentCarrier.allowsEndpoint("agentBackends/call")
            },
            readLive = { language ->
                AgentOperations(sharedAgentChannel()).list(language, only = emptyList())
            },
            sessionSnapshots = view.hostId?.let { AgentSessionCatalog(prefs, it.replaceFirst(':', '.')) },
        ) { language, refresh ->
            AgentOperations(sharedAgentChannel()).list(language, refresh)
        }
        var agentDirectory by mutableStateOf(newAgentDirectory())
            private set
        var agentCommands by mutableStateOf(AgentCommandInventory())
            private set
        val terminalLock = Mutex()
        var legacyTerminalOwner: String? = null
        fun renewAgentDirectory() {
            legacyTerminalOwner = null
            agentDirectory.retire()
            closeAgentChannel()
            // A workspace grant or login credential change can keep this Host and backend IDs.
            agentCommands = AgentCommandInventory()
            agentDirectory = newAgentDirectory()
        }
        var disabled by mutableStateOf<Set<String>?>(null)
        var detectionRevision = 0L
        var commandList: Pair<String, List<ComposerCommand>>? = null
        val initialPermissions = mutableStateMapOf<String, Set<String>>()
        val childDrafts = io.github.kouzakiumi.dsh_pocket.agent.ChildDrafts(
            read = { view.drafts.take(it)?.text }, write = { id, text -> view.drafts.save(id, text, null) })
        var hiveTransfer by mutableStateOf<io.github.kouzakiumi.dsh_pocket.hive.HiveTransfer?>(null)
        val hivePrivate = io.github.kouzakiumi.dsh_pocket.hive.HivePrivateLog()
        val agentDrafts = io.github.kouzakiumi.dsh_pocket.agent.AgentDrafts(
            read = { view.drafts.take(it)?.text }, write = { id, text -> view.drafts.save(id, text, null) })
        val drawer = ChatHomeShellState()
        val home = WebHomeTransfer()
        val voiceModel = connection.localExecCarrier()?.takeIf { run?.safeMode == false }?.let { local ->
            val app = getApplication<Application>()
            (app as? VoicePlatform)?.voiceRoot(app)?.let { root ->
                VoiceEngineModel(local, prefs, root, viewModelScope) {
                    host === this && status != ChatHomeStatus.SignInRequired && run?.safeMode == false &&
                        connection.localExecCarrier() === local
                }
            }
        }
        val gist = io.github.kouzakiumi.dsh_pocket.settings.share.GistSession()
        var newChat by mutableStateOf(NewConversation(view.drafts.take(NEW_DRAFT)?.text.orEmpty()))
        var firstSend: Job? = null
        // Private to this login. Never serialize a member key as a route or an Intent.
        var memberChat: io.github.kouzakiumi.dsh_pocket.hive.HiveHostSession? = null
        var pairing: ShellEntry.Pairing? = null
    }

    private var host by mutableStateOf<Host?>(null)
    private var login: Job? = null
    private var monitor: Job? = null
    private var directoryTask: Job? = null
    private var directoryReadOnly = false
    private var refreshQueued = false
    private var workspaceTask: Job? = null
    private var workspaceDeadline: Job? = null
    private var visible = false
    // During a page transition the incoming destination may start before the old one stops.
    // A retired page must never stop a directory now owned by a different visible destination.
    private var foregroundOwner: Any? = null
    private val loginIntent = HomeLoginIntent()
    val firstLogin get() = loginIntent.first
    val maySignInLocally get() = loginIntent.local
    fun stayOnLogin() {
        loginIntent.consume()
        if (loginIssue == LoginIssue.Remote) loginIssue = null
    }
    val carrier: DshCarrier? get() = host?.carrier
    val loginIdentity get() = host?.key
    internal val pluginEntryGrant get() = host?.pluginEntries?.grant(status)
    val voiceModel get() = host?.voiceModel
    fun owns(source: DshCarrier) = host?.let { it.carrier === source && it.current() } == true
    val agentCarrier get() = host?.connection?.agentCarrier
    val agentDirectory get() = host?.agentDirectory
    val agentCommandInventory get() = host?.agentCommands
    private val knownAgentIo = Mutex()
    val disabledAgents get() = host?.disabled
    val knownAgents: List<AgentBackendInfo> get() {
        val owner = host ?: return emptyList()
        val disabled = owner.disabled ?: return emptyList()
        return owner.detected.orEmpty().filterNot { it.id in disabled }
    }

    suspend fun refreshKnownAgents(carrier: DshCarrier) {
        val source = host?.takeIf { owns(carrier) } ?: return
        val profile = source.view.hostId
        if (profile == null) {
            source.disabled = emptySet()
            return
        }
        val readCache = source.detected == null
        val (stored, disabled) = knownAgentIo.withLock {
            withContext(Dispatchers.IO) {
                val rows = if (!readCache) null else decodeKnownAgents(runCatching {
                    prefs.string(knownAgentKey(profile))
                }.getOrNull())
                val availability = io.github.kouzakiumi.dsh_pocket.settings.AgentAvailability(
                    prefs, profile.substringBefore(':'), profile.substringAfter(':'))
                rows to availability.disabledBackends()
            }
        }
        if (host === source && owns(carrier)) {
            if (source.detected == null) source.detected = stored
            source.disabled = disabled
            source.view.engine.reconcile(disabled)
        }
    }

    fun rememberAgents(carrier: DshCarrier, agentHost: DshCarrier, rows: List<AgentBackendInfo>) {
        val source = host?.takeIf { owns(carrier) && agentCarrier === agentHost } ?: return
        val agents = detectedAgents(rows, source.detected.orEmpty())
        if (source.detected == agents) return
        source.detected = agents
        val revision = ++source.detectionRevision
        val profile = source.view.hostId ?: return
        viewModelScope.launch {
            knownAgentIo.withLock {
                if (host === source && owns(carrier) && source.detectionRevision == revision) {
                    withContext(Dispatchers.IO) {
                        runCatching { prefs.putString(knownAgentKey(profile), encodeKnownAgents(agents)) }
                    }
                }
            }
        }
    }
    val agentOnly get() = host?.connection?.hasDsh == false
    val managedLocal get() = host?.run?.current() == true
    var execHostCount by mutableIntStateOf(0)
        private set
    var execHostRevision by mutableLongStateOf(0L)
        private set
    var execHostPhases by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private var execHostsJob: Job? = null

    private fun watchExecHosts(source: Host?) {
        execHostsJob?.cancel()
        execHostsJob = null
        execHostCount = 0
        execHostPhases = emptyMap()
        execHostRevision++
        if (!visible || source == null) return
        val local = source.connection.localExecCarrier() ?: return
        val port = source.run?.port ?: return
        execHostsJob = viewModelScope.launch {
            val lifetime = coroutineContext.job
            savedExecHosts(getApplication<Application>(), local, port) {
                lifetime.isActive && source.connection.localExecCarrier() === local
            }.collect { update ->
                if (isActive && visible && host === source && source.connection.localExecCarrier() === local) {
                    execHostCount = update.count
                    execHostPhases = update.phases
                    if (update.rosterChanged) execHostRevision++
                }
            }
        }
    }
    val safeMode get() = host?.run?.safeMode == true
    fun pluginWeb(source: DshCarrier) = host?.takeIf {
        it.carrier === source && it.pluginEntries.grant(status) != null
    }?.connection?.pluginWeb()
    fun gistSession(source: DshCarrier) = host?.takeIf { it.carrier === source && it.current() }?.gist
    fun voiceAccount(source: DshCarrier) = host?.takeIf { it.carrier === source }?.connection?.voiceAccount()
    var modelRevision by mutableIntStateOf(0)
        private set
    fun credentialsChanged(source: DshCarrier) {
        if (owns(source) && managedLocal) {
            host?.replaceCatalog()
            host?.renewAgentDirectory()
            host?.pluginEntries?.renew()
            modelRevision++
            selection?.chosenModel = null
            refresh()
        }
    }
    // The workspace feed can outlive its action binding during a refresh.
    // Keep the all-folders filter separate from the host's creation default.
    val agentWorkspacePath get() = agentWorkspacePath(drawer?.workspaceId, workspace?.workspaces.orEmpty())
    val defaultCwd get() = host?.connection?.defaultCwd
    val localDirect get() = host?.run?.takeIf { it.current() }?.direct
    val localOrigin get() = host?.run?.takeIf { it.current() }?.let { "http://127.0.0.1:${it.port}" }
    val remoteProfile get() = host?.connection?.remote
    val remoteHost get() = remoteProfile != null
    val relayHost get() = host?.connection?.remote?.kind == "relay"
    fun reopenRelay(source: DshCarrier) {
        if (carrier !== source || !relayHost || connecting) return
        // A second control socket for the same phone can revoke the previous login.
        // Retire it first, only after the user accepts the host-switch warning.
        closeHost(signOut = false)
        inbox?.offer(ShellEntry.RelaySwitch)?.routed = true
    }
    fun stagePairing(source: DshCarrier, offer: ShellEntry.Pairing?) {
        host?.takeIf { it.carrier === source }?.pairing = offer
    }
    fun pairing(source: DshCarrier) = host?.takeIf { it.carrier === source }?.pairing
    fun providerStore(source: DshCarrier): ManagedProviderStore? {
        val owner = host?.takeIf { it.carrier === source && it.run?.current() == true } ?: return null
        return ManagedProviderStore(FlutterSecureSecretStore(getApplication<Application>())) {
            host === owner && owner.current()
        }
    }
    val drawer get() = host?.drawer
    val newChat get() = host?.newChat
    private val autosave = DraftAutosave()

    fun scheduleDraft(draft: NewConversation) {
        val source = host ?: return
        autosave.schedule(viewModelScope, {
            host === source && source.current() && source.newChat === draft && selection == null
        }) {
            source.view.drafts.save(NEW_DRAFT, draft.field.text.toString(), null)
        }
    }

    fun scheduleDraft(chat: Conversation) {
        autosave.schedule(viewModelScope, { current(chat) && host?.current() == true }) { chat.saveDraft() }
    }

    val hostKind get() = host?.connection?.remote?.kind ?: "local"
    val pluginPreferenceHost: String? get() = host?.connection?.let { connection ->
        connection.remote?.let { it.kind + ":" + it.viewId } ?: "local:local".takeIf { managedLocal }
    }
    val chatDirectory get() = host?.takeIf { it.connection.hasDsh }?.directory
    val chatCatalog get() = host?.takeIf { it.connection.hasDsh }?.catalog
    val chatView get() = host?.view
    val childDrafts get() = host?.childDrafts
    val hivePrivate get() = host?.hivePrivate
    val agentDrafts get() = host?.agentDrafts
    fun lastCommands(strings: L10n) = host?.commandList?.takeIf { it.first == strings.locale.tag }?.second ?: appCommands(strings)
    fun cacheCommands(chat: Conversation, strings: L10n, rows: List<ComposerCommand>) {
        if (current(chat)) host?.commandList = strings.locale.tag to rows.filterNot { it.skill }
    }
    fun setMemberChat(source: DshCarrier, member: io.github.kouzakiumi.dsh_pocket.hive.HiveHostSession?): Boolean {
        val owner = host?.takeIf { it.carrier === source } ?: return false
        if (member != null && (member.key.substringBefore('/') != member.agent ||
            member.key.substringAfter('/', "").isBlank())) return false
        owner.memberChat = member
        return true
    }

    fun memberChat(source: DshCarrier) = host?.takeIf { it.carrier === source }?.memberChat

    private var requestedSession: String? = null
    private var inbox: ShellInbox? = null
    private var shortcutStrings: L10n? = null

    suspend fun publishRecents(strings: L10n, rows: List<SessionSummary>, archived: Set<String>) {
        val source = directoryHost ?: return
        shortcutStrings = strings
        val owner = source.view.hostId
        val recent = if (owner == null) emptyList() else rows.asSequence()
            .filterNot { it.blank || it.isSubagent || it.sessionId in archived }
            .distinctBy { it.sessionId }
            .take(3)
            .map { ShellRecent(owner, it.sessionId, chatTitleShown(chatHomeTitle(it, strings.commonUntitledChat), strings)) }
            .toList()
        ShellShortcuts.publish(getApplication<Application>(), strings, recent)
    }

    fun bindInbox(value: ShellInbox) {
        inbox = value
    }

    fun resumeAfterEntry() {
        host?.let(::restoreIfReady)
    }

    fun finishEntry(delivery: ShellDelivery) {
        if (inbox?.finish(delivery) == true) host?.let(::restoreIfReady)
    }

    fun requestSession(previous: DshCarrier, id: String) {
        val source = host?.takeIf { it.carrier === previous && it.current() } ?: return
        source.drawer.dismissOverlay()
        source.view.dismissFeatures()
        source.view.engine.select(null)
        source.view.state.cancelRestore()
        requestedSession = id
    }

    val connected get() = host != null
    var connecting by mutableStateOf(false)
        private set
    private enum class LoginIssue { Local, Remote, RemoteLost }
    private var loginIssue by mutableStateOf<LoginIssue?>(null)
    val loginFailed get() = loginIssue == LoginIssue.Local || loginIssue == LoginIssue.Remote
    val localLoginFailed get() = loginIssue == LoginIssue.Local
    val remoteLost get() = loginIssue == LoginIssue.RemoteLost
    var status by mutableStateOf(ChatHomeStatus.Loading)
        private set
    // Keep the original directory for lineage only. The main drawer, restoration and search
    // must never turn a child address into a main session.
    var hostSessions by mutableStateOf(emptyList<SessionSummary>())
        private set
    var sessions by mutableStateOf(emptyList<SessionSummary>())
        private set
    var workspace by mutableStateOf<WorkspaceSnapshot?>(null)
        private set
    var workspaceActions by mutableStateOf<WorkspaceActions?>(null)
        private set
    var workspaceFailed by mutableStateOf(false)
        private set
    var selection by mutableStateOf<Conversation?>(null)
        private set
    var issue by mutableStateOf<ChatIssue?>(null)
        private set
    var error: String?
        get() = issue?.message
        set(value) { issue = value?.let { ChatIssue(it) } }

    /** Activity foreground is separate from chat visibility: settings pause the chat directory. */
    fun diagnosticLogin(): DshCarrier? {
        if (connecting || status == ChatHomeStatus.SignInRequired ||
            selection?.session?.state?.value?.phase == NativeChatFrame.Phase.SIGN_IN_REQUIRED
        ) return null
        return host?.connection?.localExecCarrier()
    }

    val automaticDiagnostics = ((app as? StandaloneChatHost)?.deviceSettings as? AutomaticDiagnosticHost)?.let { device ->
        AutomaticDiagnostics(
            viewModelScope, device, DiagnosticStorage(prefs), ::diagnosticLogin,
            DiagnosticSessionSender { (shortcutStrings ?: L10n.forTag(java.util.Locale.getDefault().toLanguageTag())).automaticDiagnosticsReportTitle },
        )
    }

    fun connect(port: Int, token: String) = signIn(port, token, null)

    /** Called on the install worker only after the user confirms a local runtime. */
    fun beginSetup(firstInstall: Boolean) {
        val setup = OnboardingPrefs(prefs)
        check(setup.declineLocal(false))
        if (firstInstall && setup.read().step == null) {
            check(setup.saveStep(if (workOnly) SetupStep.Appearance else SetupStep.Slim))
        }
    }

    val setupRuntime by lazy { SetupRuntime(checkNotNull(engine), viewModelScope) }
    var askRemoteSlim by mutableStateOf(false)
    fun connectManaged(configure: Boolean = false, account: Boolean = false, automatic: Boolean = false,
                       expectedSafe: Boolean = false) =
        signIn(0, "", checkNotNull(engine), configure, account, automatic, expectedSafe)

    private fun signIn(manualPort: Int, token: String, owner: ManagedEngineHost?, configure: Boolean = false,
                       account: Boolean = false, automatic: Boolean = false, expectedSafe: Boolean = false) {
        beginLogin(owner, configure = configure, account = account, automatic = automatic, localLogin = true) {
            val run = if (owner == null) null else withContext(Dispatchers.IO) { checkNotNull(owner.currentRun()) }
            if (run != null) check(run.acceptsLogin(automatic, expectedSafe))
            val port = run?.port ?: manualPort
            val cookie = withContext(Dispatchers.IO) { run?.signIn() ?: loginLocalEngine(port, token) }
            currentCoroutineContext().ensureActive()
            ChatConnection.local(port, cookie, run)
        }
    }

    /** Invoked on main. A rejected transfer leaves the remote login with the initiating screen. */
    fun connectRemote(source: DshCarrier?, acquire: () -> ChatConnection): Boolean {
        val previous = host
        if (source !== previous?.carrier || previous?.current() == false) return false
        if ((previous == null && !visible) || connecting || !viewModelScope.isActive) return false
        val ready = try { acquire() } catch (_: Exception) {
            loginIssue = LoginIssue.Remote
            return false
        }
        if (ready.remote == null) {
            viewModelScope.launch(NonCancellable + Dispatchers.IO) { runCatching { ready.close() } }
            return false
        }
        return beginLogin(null, previous) { ready }
    }

    val hiveTransfer get() = host?.hiveTransfer

    fun clearHiveTransfer(source: DshCarrier) {
        if (owns(source)) host?.hiveTransfer = null
    }

    fun visitHiveHost(source: DshCarrier, target: io.github.kouzakiumi.dsh_pocket.hive.HiveTransfer): Boolean {
        val previous = host?.takeIf { owns(source) } ?: return false
        val profile = target.profile
        val local = if (profile == "local.local") engine ?: return false else null
        if (local == null && !profile.startsWith("computer.")) return false
        if (previous.view.hostId?.replaceFirst(':', '.') == profile) return false
        return beginLogin(local, previous, hiveTransfer = target) {
            if (local != null) {
                val run = withContext(Dispatchers.IO) { checkNotNull(local.currentRun()) }
                check(run.current() && !run.safeMode)
                ChatConnection.local(run.port, run.signIn(), run)
            } else {
                openHiveComputer(getApplication(), profile.removePrefix("computer."), target.agent == "dsh") {
                    owns(source)
                }
            }
        }
    }

    fun cancelSwitch(source: DshCarrier) {
        if (carrier === source && connecting) login?.cancel()
    }

    private fun beginLogin(
        owner: ManagedEngineHost?, previous: Host? = null, configure: Boolean = false, account: Boolean = false,
        automatic: Boolean = false, localLogin: Boolean = false,
        hiveTransfer: io.github.kouzakiumi.dsh_pocket.hive.HiveTransfer? = null,
        acquire: suspend () -> ChatConnection,
    ): Boolean {
        if (host !== previous || (previous == null && !visible) || connecting || !viewModelScope.isActive) return false
        loginIntent.consume()
        connecting = true
        loginIssue = null
        login = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val connection = acquire()
                val connectedHost = try {
                    val view = connection.loadView(prefs, viewModelScope)
                    ensureActive()
                    check(host === previous && previous?.current() != false && connection.current())
                    val result = Host(connection, view)
                    if (hiveTransfer != null) {
                        check(view.hostId?.replaceFirst(':', '.') == hiveTransfer.profile)
                        result.hiveTransfer = hiveTransfer
                    }
                    if (owner != null) {
                        if (previous == null) stopObserving = owner.observe {
                            if (host === result && !result.current()) retireRun(result)
                        }
                        connection.restoreProviderKeys(saved = {
                            val vault = FlutterSecureSecretStore(getApplication<Application>())
                            if (vault.hasModelCredential()) vault else null
                        }) { host === previous && result.current() }
                        ensureActive()
                        check(host === previous)
                    }
                    check(result.current())
                    result
                } catch (failure: Exception) {
                    if (owner != null) {
                        stopObserving?.invoke()
                        stopObserving = null
                    }
                    withContext(NonCancellable + Dispatchers.IO) { runCatching { connection.close() } }
                    throw failure
                }
                // No suspension between retiring the old login and publishing its replacement.
                // The old host and its drafts stay alive on a failed or cancelled acquisition.
                if (previous != null) closeHost(signOut = false, switching = true)
                // Publishing the host replaces the login route. The chat list starts both
                // readers in foreground(true) once the login lifecycle has been disposed.
                host = connectedHost
                if (previous != null && owner != null) stopObserving = owner.observe {
                    if (host === connectedHost && !connectedHost.current()) retireRun(connectedHost)
                }
                connectedHost.voiceModel?.refresh()
                watchExecHosts(connectedHost)
                if (engine != null && (owner != null || connection.remote != null)) {
                    viewModelScope.launch(Dispatchers.IO) {
                        if (host === connectedHost && connectedHost.current()) runCatching {
                            OnboardingPrefs(prefs).rememberLogin(connection.remote, automatic)
                        }
                    }
                }
                if ((configure || account) && owner != null && inbox?.current == null)
                    inbox?.offer(ShellEntry.Page(if (account) ShellPage.Account else ShellPage.Providers))
                emitNotifications(notifications.onHostChanged(connectedHost.key))
                connection.lost?.let { lost ->
                    monitor = viewModelScope.launch {
                        lost.first { it }
                        if (host === connectedHost) {
                            closeHost(signOut = false)
                            loginIssue = LoginIssue.RemoteLost
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                loginIssue = if (localLogin) LoginIssue.Local else LoginIssue.Remote
            } finally {
                connecting = false
            }
        }
        return true
    }

    val webVisit get() = host?.home?.visit
    val workspaceInNative get() = host?.home?.workspaceInNative == true
    fun resumeWebChoice(carrier: DshCarrier) {
        host?.takeIf { owns(carrier) }?.home?.resumeWebChoice()
    }

    fun webSession(source: DshCarrier, page: WebVisit, id: String?) {
        val owner = directoryHost ?: return
        if (owner.carrier !== source || safeMode || owner.connection.pluginWeb() == null) return
        val ready = workspaceActions != null && status == ChatHomeStatus.Ready
        if (owner.home.report(page, id, owner.view.state, sessions, workspace.takeIf { ready }) && ready) refresh()
        syncViewedNotificationTarget()
    }

    /** Keep a selected native session subscribed while its Activity is backgrounded. Web mode
     * owns its own main session, sharing only the host directory and workspace feeds. */
    fun foreground(started: Boolean, keepSession: Boolean = false, web: Boolean = false, owner: Any? = null) {
        if (!started && owner != null && owner !== foregroundOwner) return
        foregroundOwner = if (started) owner else null
        if (started) schedules(false)
        host?.let { source ->
            if (!started) source.home.pause()
            else source.home.start(web, selection?.id, retireNative = {
                selection?.close()
                selection = null
            }, resumeNative = source.view.state::resumeFromWeb)
        }
        if (visible == started) return
        visible = started
        watchExecHosts(host)
        val chat = selection
        val run = host?.run?.takeIf { it.current() }
        chat?.foreground(started, keepSession, run)
        if (started && chat != null && run != null) {
            chat.transportNotice.checking?.let { window ->
                viewModelScope.launch {
                    val blockedAt = withContext(Dispatchers.IO) { run.networkBlockedAt() }
                    if (current(chat) && host?.run === run && run.current()) {
                        val ready = chat.session.state.value.phase == NativeChatFrame.Phase.READY
                        chat.transportNotice.checked(window, blockedAt.takeIf { ready })
                    }
                }
            }
        }
        emitNotifications(notifications.onForegroundChanged(started))
        if (!started && keepSession && chat != null) {
            // A refused or redelivered decision stays manual even if this session has a grant.
            val preset = sessions.firstOrNull { it.sessionId == chat.id }?.projections?.agentPreset
            sessionAlerts?.watch(viewModelScope, chat, preset) { pending -> manualRequests(chat, pending) }
        } else {
            sessionAlerts?.stop()
        }
        if (started) {
            syncViewedNotificationTarget()
            refresh()
            followWorkspace()
        } else {
            login?.cancel()
            stopDirectory()
        }
    }

    fun disconnect() {
        loginIntent.consume()
        closeHost(signOut = true)
    }

    /** Only the owner of the published connection can request a new local sign-in.
     * Never reuse its cookie or let this path reselect a saved remote on startup. */
    private fun retireRun(previous: Host) {
        if (host !== previous) return
        val run = previous.run
        if (run != null && engine != null) {
            loginIntent.retired(run, switching = connecting)
            setupRuntime.retireReport()
        }
        closeHost(signOut = false)
    }

    private var hiveReply: Job? = null

    // Use only the existing session reader. No second subscription and no room RPC.
    fun finishHiveChat(source: DshCarrier, member: String) {
        val own = host?.takeIf { owns(source) } ?: return
        val tail = own.hivePrivate.dismiss("dsh/$member") ?: return
        val chat = selection?.takeIf { it.id == member } ?: return tail.close()
        hiveReply?.cancel()
        hiveReply = viewModelScope.launch {
            try {
                if (!visible && tail.active) chat.session.foreground(true)
                withTimeoutOrNull(30 * 60_000L) {
                    chat.session.state.first { frame ->
                        if (!tail.active || host !== own || selection !== chat || !own.current() ||
                            frame.session != member) return@first true
                        when (frame.phase) {
                            NativeChatFrame.Phase.READY -> !tail.take(frame.items, frame.running, frame.inbox.isNotEmpty())
                            NativeChatFrame.Phase.RECONNECTING, NativeChatFrame.Phase.LOADING -> false
                            else -> true
                        }
                    }
                }
            } finally {
                tail.close()
                if (host === own && selection === chat && !visible && !own.hivePrivate.waitingFor(tail.key)) {
                    chat.foreground(false)
                }
            }
        }
    }

    private fun closeHost(signOut: Boolean, switching: Boolean = false) {
        hiveReply?.cancel()
        hiveReply = null
        host?.hivePrivate?.clear()
        watchExecHosts(null)
        monitor?.cancel()
        monitor = null
        stopObserving?.invoke()
        stopObserving = null
        inbox?.clear()
        // An agent-only desktop has no session directory to replace the previous shortcuts.
        if (signOut || switching || (remoteHost && viewModelScope.isActive)) shortcutStrings?.let { strings ->
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                ShellShortcuts.publish(getApplication<Application>(), strings, emptyList())
            }
        }
        shortcutStrings = null
        host?.childDrafts?.close()
        host?.agentDirectory?.retire()
        host?.closeAgentChannel()
        host?.pluginEntries?.retire()
        host?.agentDrafts?.close()
        host?.gist?.clear()
        if (signOut) host?.view?.state?.signOut()
        sessionAlerts?.stop()
        schedules(false)
        if (!switching) login?.cancel()
        stopDirectory()
        selection?.close()
        selection = null
        emitNotifications(notifications.onHostChanged(null))
        val previous = host
        host = null
        previous?.view?.attachmentDrafts?.close()
        previous?.catalog?.retire()
        previous?.voiceModel?.close()
        if (!switching) bindings.clear()
        requestedSession = null
        status = ChatHomeStatus.Loading
        workspace = null
        workspaceFailed = false
        hostSessions = emptyList()
        sessions = emptyList()
        error = null
        loginIssue = null
        // onCleared also calls here after the ViewModel scope has been cancelled.
        if (previous != null) viewModelScope.launch(NonCancellable + Dispatchers.IO) {
            runCatching { previous.connection.close() }
        }
    }

    override fun onCleared() = closeHost(signOut = false)

    // A rejected login stays paused across Activity stops. Only an explicit sign-in starts
    // a new directory. An already selected chat owns its own authentication and draft.
    private val directoryHost: Host?
        get() = host?.takeIf { visible && it.current() && it.connection.hasDsh && status != ChatHomeStatus.SignInRequired }

    private fun stopDirectory() {
        host?.let { it.view.drafts.save(NEW_DRAFT, it.newChat.field.text.toString(), null) }
        host?.firstSend?.cancel()
        retireWorkspace()
        refreshQueued = false
        directoryTask?.cancel()
        workspaceTask?.cancel()
    }

    private fun retireWorkspace() {
        workspaceDeadline?.cancel()
        workspaceDeadline = null
        workspaceActions?.retire()
        workspaceActions = null
        host?.drawer?.workspaceId = null
    }

    private fun awaitWorkspace(source: Host) {
        retireWorkspace()
        workspaceFailed = false
        // The feed can keep reconnecting without a baseline. Offer a read-only retry while
        // leaving the subscription alive so a late baseline still unlocks the drawer.
        workspaceDeadline = viewModelScope.launch {
            delay(10_000)
            if (source === directoryHost && workspaceActions == null) workspaceFailed = true
        }
    }

    private fun syncFilter(source: Host) {
        val id = source.view.state.prefs.selected
        source.drawer.workspaceId = id?.takeIf {
            workspaceActions != null && workspace?.workspaces?.any { row -> row.workspaceId == id } == true
        }
    }

    private fun restoreIfReady(source: Host) {
        if (source !== directoryHost || selection != null || requestedSession != null || inbox?.awaitingSelection == true ||
            status != ChatHomeStatus.Ready || workspaceActions == null
        ) return
        if (source.home.web) {
            source.home.resolve(source.view.state, sessions, workspace ?: return)
            syncViewedNotificationTarget()
        } else source.view.takeChatRestore(sessions, workspace)?.let { select(it, restoring = true) }
    }

    fun filterWorkspace(actions: WorkspaceActions, id: String?) {
        val source = directoryHost ?: return
        if (actions !== workspaceActions) return
        if (id != null && workspace?.workspaces?.any { it.workspaceId == id } != true) return
        source.view.state.filter(id)
        syncFilter(source)
    }

    /** Select a verified workspace now. The first message still owns session creation. */
    fun startWorkspaceChat(actions: WorkspaceActions, row: Workspace): Boolean {
        val source = directoryHost ?: return false
        if (actions !== workspaceActions || workspaceFailed ||
            source.newChat.busy || row !in workspace?.workspaces.orEmpty()) return false
        filterWorkspace(actions, row.workspaceId)
        // The Web newSession message has no workspace field, and relay cannot consume it.
        // Use the actual DSH draft without changing the interface preference or starting a reader.
        source.view.engine.select(null)
        source.home.workspaceDraft(source.view.state)
        showNewChat(selection)
        syncViewedNotificationTarget()
        return true
    }

    fun pinWorkspace(actions: WorkspaceActions, row: Workspace, pinned: Boolean) {
        val source = directoryHost ?: return
        if (actions !== workspaceActions || row !in workspace?.workspaces.orEmpty()) return
        source.view.state.pin(row.workspaceId, pinned)
    }

    fun groupWorkspace(actions: WorkspaceActions, row: Workspace, name: String?) {
        val source = directoryHost ?: return
        if (actions !== workspaceActions || row !in workspace?.workspaces.orEmpty()) return
        source.view.state.group(row.workspaceId, name)
    }

    suspend fun editWorkspace(
        actions: WorkspaceActions,
        snapshot: WorkspaceSnapshot,
        edit: WorkspaceEdit,
        strings: L10n,
    ): String? {
        val source = directoryHost ?: throw RetiredSessionOperation()
        if (workspaceActions !== actions) throw RetiredSessionOperation()
        if (workspaceFailed) return strings.remoteWorkspaceErrLoad
        val previous = source.drawer.workspaceId
        val failure = actions.edit(snapshot, edit, strings) { id ->
            if (edit is WorkspaceEdit.Add && source === directoryHost && workspaceActions === actions &&
                source.drawer.workspaceId == previous
            ) {
                source.view.state.added(id, edit.path)
                syncFilter(source)
            }
        }
        if (failure == null && edit is WorkspaceEdit.Remove && source === directoryHost && workspaceActions === actions) {
            source.view.state.forget(edit.workspace.workspaceId)
            syncFilter(source)
        }
        return failure
    }

    private fun requireDirectorySignIn() {
        if (selection != null) {
            // An attached chat has its own reader and draft. Revoke the refused
            // directory only, including outstanding callbacks captured by its dialogs.
            stopDirectory()
            workspace = null
            sessions = emptyList()
            hostSessions = emptyList()
            workspaceFailed = true
            status = ChatHomeStatus.Failed
            return
        }
        status = ChatHomeStatus.SignInRequired
        host?.agentDirectory?.retire()
        host?.closeAgentChannel()
        host?.pluginEntries?.retire()
        host?.catalog?.retire()
        host?.voiceModel?.close()
        stopDirectory()
    }

    private fun launchDirectoryTask(
        source: Host,
        onFailure: () -> Unit,
        work: suspend CoroutineScope.() -> Unit,
    ): Job = viewModelScope.launch {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (failure: Exception) {
            ensureActive()
            if (source !== directoryHost) return@launch
            if (failure is DshHttpException && failure.requiresSignIn) {
                // The other reader must not publish a late baseline or select a requested chat.
                requireDirectorySignIn()
            } else {
                onFailure()
            }
        }
    }

    fun signInToDirectoryAgain(previous: DshCarrier) {
        if (visible && carrier === previous && selection == null && status == ChatHomeStatus.SignInRequired) {
            disconnect()
        }
    }

    fun followWorkspace() {
        val source = directoryHost ?: return
        workspaceTask?.cancel()
        awaitWorkspace(source)
        workspaceTask = launchDirectoryTask(source, onFailure = { workspaceFailed = true }) {
            var refreshDraftModels = false
            workspaceFeed(source.carrier, onReset = {
                if (isActive && source === directoryHost) {
                    // A replacement grant can keep the same carrier and backend IDs.
                    // Retire captured picker actions and any outstanding list probe together.
                    source.renewAgentDirectory()
                    source.pluginEntries.renew()
                    // A model chosen under the old access grant must not be applied to a new session.
                    source.newChat.model = null
                    // A draft has no session ready event. Retire its rows until the replacement baseline.
                    if (selection == null) {
                        source.catalog.invalidate()
                        refreshDraftModels = true
                    } else {
                        // Retire even an in-flight selection/readback when a new grant reuses this carrier.
                        // The active chat observes the replacement catalog and starts its own read.
                        source.replaceCatalog()
                    }
                    awaitWorkspace(source)
                }
            }).collect {
                ensureActive()
                if (source !== directoryHost) return@collect
                if (refreshDraftModels) {
                    source.catalog.start()
                    refreshDraftModels = false
                }
                workspace = it
                val actions = workspaceActions
                if (actions == null) {
                    workspaceDeadline?.cancel()
                    workspaceDeadline = null
                    workspaceFailed = false
                    workspaceActions = WorkspaceActions(
                        source.directory, it,
                        onAuthRequired = { if (source === directoryHost) requireDirectorySignIn() },
                        onRefreshNeeded = { if (source === directoryHost) workspaceFailed = true },
                        onArchived = { ids, labels, live ->
                            viewModelScope.launch {
                                fun owned() = source === directoryHost && owns(source.carrier) &&
                                    !safeMode && !agentOnly && live()
                                if (trackWorktreeCleanup(source.carrier, ids, ::owned) && owned()) {
                                    Toast.makeText(getApplication<Application>(), labels.worktreeCleanupFailed, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    )
                } else actions.update(it)
                syncFilter(source)
                val current = selection
                if (current != null && current.id in it.archivedIds) {
                    current.close()
                    selection = null
                    source.view.state.select(null)
                    syncViewedNotificationTarget()
                }
                restoreIfReady(source)
            }
            ensureActive()
            if (source === directoryHost) workspaceFailed = true
        }
    }

    /** The + key returns to the unsent draft. It is not a session/create request. */
    fun showNewChat(expected: Conversation?, folderId: String? = null) {
        val source = directoryHost ?: return
        if (expected !== selection || (expected == null && source.newChat.busy)) return
        if (folderId != null && source.view.folders.layout.folders.none { it.id == folderId }) return
        source.view.dismissFeatures()
        source.view.pendingFolder = folderId
        source.view.state.cancelRestore()
        source.view.engine.select(null)
        requestedSession = null
        if (expected == null) return
        source.firstSend?.cancel()
        expected.close()
        selection = null
        error = null
        source.view.state.select(null)
        syncViewedNotificationTarget()
    }

    fun chooseDraftFolder(draft: NewConversation, folderId: String?) {
        val source = directoryHost ?: return
        if (selection != null || source.newChat !== draft || draft.busy || status != ChatHomeStatus.Ready) return
        if (folderId != null && source.view.folders.layout.folders.none { it.id == folderId }) return
        source.view.pendingFolder = folderId
    }

    fun submitFirst(draft: NewConversation, images: ChatImageInput, strings: L10n) {
        val source = directoryHost ?: return
        if (draft.busy || source.firstSend?.isActive == true) return
        source.firstSend = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            firstConversation(draft, images, strings, voiceOnly = false)
        }
    }

    // Voice waits for an actual utterance. Preserve keyboard text and files for after the call.
    suspend fun prepareVoice(draft: NewConversation, images: ChatImageInput, strings: L10n) =
        firstConversation(draft, images, strings, voiceOnly = true)

    fun hasPendingSetup(chat: Conversation): Boolean =
        host?.takeIf { it.key == chat.hostKey }?.view?.pendingSetup?.contains(chat.id) == true

    suspend fun prepareExistingVoice(chat: Conversation, strings: L10n): NativeChatSession? {
        if (!hasPendingSetup(chat)) return chat.session
        val actions = chat.session.state.value.actions ?: return null
        if (!current(chat, actions) || chat.busy) return null
        chat.busy = true
        return try {
            if (settlePicks(chat, actions, strings, interactive = false)) chat.session else null
        } finally { chat.busy = false }
    }

    /** A passive projection must never change a pending first-send choice. */
    fun readSelection(chat: Conversation, actions: SessionActions, reading: ChatModelReading) {
        if (host?.current() == true && current(chat, actions)) {
            chat.models.observe(actions.currentModel, actions.currentModel.value, reading, pending = false)
        }
    }

    /** A reported write supersedes the first-send choice even if verification times out.
     * Only the confirmed value may override the live model in the UI. */
    fun modelReceipt(
        chat: Conversation, actions: SessionActions, strings: L10n,
        confirmed: ModelSelection? = null, accepted: ChatModelReading? = null,
    ) {
        val source = host ?: return
        fun owns() = host === source && source.current() && current(chat, actions)
        if (!owns()) return
        chat.chosenModel = confirmed
        chat.modelSelectionFailed = false
        if (accepted != null) chat.models.observe(actions.currentModel, actions.currentModel.value, accepted, pending = true)
        val pending = source.view.pendingSetup
        if (!pending.contains(chat.id)) return
        // Even a delayed or failed preferences write cannot authorize the old choice
        // on the next send from this conversation.
        chat.firstModelSuperseded = true
        if (chat.busy) return
        chat.busy = true
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                pending.retireModel(chat.id, ::owns)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (current(chat)) error = strings.viewNewChatModesFailed
            } finally { chat.busy = false }
        }
    }

    /** Runs only for an explicit user action. No restore, reconnect or incoming snapshot
     * may submit a command, an attachment, or a draft on its own. */
    private suspend fun settlePicks(
        chat: Conversation, actions: SessionActions, strings: L10n?,
        confirmed: NewChatChoice? = null, interactive: Boolean = true,
    ): Boolean {
        val source = host ?: return false
        if (!current(chat, actions)) return false
        val pending = source.view.pendingSetup
        if (!pending.contains(chat.id)) return true
        val labels = checkNotNull(strings)
        val draft = chat.draft
        fun live() = source === host && current(chat, actions) && chat.draft == draft && actions.pending.value.isEmpty() &&
            chat.session.state.value.let { it.phase == NativeChatFrame.Phase.READY && !it.running } &&
            chat.id !in workspace?.archivedIds.orEmpty() && sessions.none { it.sessionId == chat.id && it.isSubagent }
        var selectingModel = false
        return try {
            pending.settle(chat.id, ::live,
                preset = { restoreNewChatPreset(source.carrier, chat.id, it, ::live) },
                permission = { id ->
                    val wanted = confirmed?.also { check(it.id == id) } ?: newChatPermissions(
                        source.carrier, labels, ::live).single { it.id == id && it.enabled }
                    applyNewChatPermission(source.carrier, chat.id, wanted, ::live, onCommand = { commandId ->
                        if (source.connection.remote == null && current(chat, actions)) {
                            source.initialPermissions[chat.id] = source.initialPermissions[chat.id].orEmpty() + commandId
                        }
                    }) reconfirm@{
                        if (confirmed != null) return@reconfirm true
                        // A saved id alone cannot authorize an elevated or custom permission.
                        check(interactive && live() && chat.permissionRequest == null)
                        val request = PendingPermission(wanted, actions)
                        chat.permissionRequest = request
                        try { request.accepted.await() && live() }
                        finally { if (chat.permissionRequest === request) chat.permissionRequest = null }
                    }
                },
                model = applyModel@{ requested ->
                    // settle() will still persist removal before allowing a prompt.
                    if (chat.firstModelSuperseded) return@applyModel
                    selectingModel = true
                    val target = chat.chosenModel ?: requested
                    if (!matchesFirstModel(target, source.directory.readModelSelection(chat.id))) {
                        source.directory.applyFirstModel(chat.id, target, ::live)
                    }
                    check(live())
                    chat.chosenModel = target
                    chat.modelSelectionFailed = false
                    selectingModel = false
                })
            live()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (current(chat, actions)) {
                if (selectingModel) chat.modelSelectionFailed = true else error = labels.viewNewChatModesFailed
            }
            false
        }
    }

    private suspend fun firstConversation(
        draft: NewConversation, images: ChatImageInput, strings: L10n, voiceOnly: Boolean,
    ): Conversation? {
        val source = directoryHost ?: return null
        val actions = workspaceActions ?: return null
        if (source.newChat !== draft || selection != null || draft.busy || images.busy ||
            status != ChatHomeStatus.Ready || (voiceOnly && source.firstSend?.isActive == true)) return null
        val seatVisit = source.hivePrivate.run { visitId.takeIf { pendingAgent == "dsh" } }
        val submission = ChatDraftSubmission(draft.field.text.toString(), attachments = images.attachments)
        if (!voiceOnly && submission.text.isBlank() && submission.attachments.isEmpty()) return null
        val generation = draft.generation
        if (!voiceOnly) generation?.problem(submission.text, images.images.size, strings)?.let { error = it; return null }
        var selectedWorkspace = source.drawer.workspaceId
        var workspaceId = selectedWorkspace ?: newChatWorkspace(null, source.connection.defaultCwd,
            workspace?.workspaces.orEmpty(), sessions)?.workspaceId
        val preset = draft.effectivePreset()
        val permission = draft.permission
        val model = draft.model
        val targetFolder = source.view.pendingFolder
        source.view.state.cancelRestore()
        requestedSession = null
        fun ownsDraft() = source === directoryHost && selection == null && source.newChat === draft &&
            (seatVisit == null || seatVisit == source.hivePrivate.visitId) &&
            actions === workspaceActions && source.drawer.workspaceId == selectedWorkspace && draft.model == model &&
            source.view.pendingFolder == targetFolder &&
            draft.permission === permission && draft.generation === generation && draft.effectivePreset() == preset &&
            draft.field.text.toString() == submission.text && !images.busy && images.attachments == submission.attachments
        error = null
        draft.busy = true
        var created: Conversation? = null
        var failure = strings.chatCreateFailed
        try {
            val id = draft.allocate(workspaceId, preset, resolvedWorkspace = { workspaceId }) {
                check(ownsDraft())
                createInWorkspace(workspaceId, onMissing = { missing ->
                    if (selectedWorkspace == missing) {
                        source.view.state.forget(missing)
                        syncFilter(source)
                        selectedWorkspace = null
                    }
                    workspaceId = null
                }, stillSelected = ::ownsDraft, defaultCwd = source.connection.defaultCwd) { folder, cwd ->
                    check(ownsDraft())
                    source.directory.createSession(cwd = cwd, workspaceId = folder, agentPreset = preset)
                }.sessionId
            }
            currentCoroutineContext().ensureActive()
            if (!ownsDraft()) return null
            check(id !in workspace?.archivedIds.orEmpty() && sessions.none { it.sessionId == id && !it.blank })
            // The preset went with create. Keep the remaining picks with the allocated
            // session before the draft moves, including if a later RPC or the app stops.
            val setup = PendingChatSetup(permission = permission?.id, model = model)
            failure = strings.viewNewChatModesFailed
            if (!setup.empty || source.view.pendingSetup.contains(id)) source.view.pendingSetup.put(id, setup)
            currentCoroutineContext().ensureActive()
            if (!ownsDraft()) return null
            failure = strings.stateChatSyncRequired
            select(id, submission.text, seatVisit = seatVisit)
            val chat = selection?.takeIf { it.id == id && it.hostKey == source.key } ?: return null
            // Only this draft's successful allocation may take ownership of an empty Hive seat.
            if (seatVisit == source.hivePrivate.visitId) source.hivePrivate.bindFresh("dsh/$id")
            if (targetFolder != null) source.view.folders.let { it.update(it.layout.move(setOf(id), targetFolder)) }
            created = chat
            chat.inputKey = draft.key
            chat.generation = generation
            source.view.drafts.save(chat.id, submission.text, null)
            source.view.drafts.save(NEW_DRAFT, "", null)
            source.newChat = NewConversation()
            refresh()
            chat.busy = true
            val frame = try {
                val ready = withTimeoutOrNull(25_000) {
                    chat.session.state.first {
                        it.phase != NativeChatFrame.Phase.LOADING && it.phase != NativeChatFrame.Phase.RECONNECTING
                    }
                }
                if (ready?.actions != null && current(chat) && chat.draft == submission.text &&
                    !images.busy && images.attachments == submission.attachments &&
                    !settlePicks(chat, checkNotNull(ready.actions), strings, permission)) return null
                ready
            } finally {
                chat.busy = false
            }
            currentCoroutineContext().ensureActive()
            if (!current(chat) || source !== directoryHost || chat.draft != submission.text ||
                images.busy || images.attachments != submission.attachments) return null
            val live = checkNotNull(frame?.actions)
            check(current(chat, live) && frame.phase == NativeChatFrame.Phase.READY && live.pending.value.isEmpty())
            if (voiceOnly) return chat
            // No automatic dispatch from recomposition, restored drafts or later reconnects.
            if (generation == null && submission.attachments.isEmpty() && submission.text.trimStart().startsWith("/")) {
                command(chat, live, submission, strings.chatCommandFailed, tray = images)
            } else {
                send(chat, live, submission, images.images, images.files, strings, generation = generation, tray = images) {
                    if (source === directoryHost && current(chat)) refresh()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (source === directoryHost && selection === created) {
                if (e is DshHttpException && e.requiresSignIn && created == null) requireDirectorySignIn()
                else error = failure
            }
        } finally {
            draft.busy = false
        }
        return null
    }

    fun refresh() {
        if (directoryTask?.isActive == true) {
            if (directoryHost != null) refreshQueued = true
            return
        }
        directory(readOnly = true) { null }
    }

    fun retryDirectory() {
        if (status == ChatHomeStatus.Failed) refresh()
        if (workspaceFailed) followWorkspace()
    }

    /** Coalesce the host feed without putting the open editor back into its loading state. */
    suspend fun refreshSessionRows(chat: Conversation, registration: SessionActions) {
        val source = directoryHost ?: return
        val grant = workspaceActions ?: return
        val before = directoryTask
        if (!current(chat, registration)) return
        if (before?.isActive == true) {
            refreshQueued = true
            return
        }
        // A late refusal is just as stale as a late list after a retry or a grant change.
        fun ownsRead() = directoryHost === source && workspaceActions === grant &&
            directoryTask === before && current(chat, registration)
        val rows = try {
            source.directory.listSessions()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            if (failure is DshHttpException && failure.requiresSignIn && ownsRead()) requireDirectorySignIn()
            return
        }
        currentCoroutineContext().ensureActive()
        if (ownsRead()) {
            hostSessions = rows
            sessions = rows.filterNot { it.isSubagent }
        }
    }

    // A live notification binds the route to a specific login. It never supplies a host
    // credential, a prompt or an approval. Recheck the login again after navigating home.
    fun openNotification(target: ShellSessionTarget) {
        val source = directoryHost ?: return
        if (target.hostKey != source.key || !source.current() || target.sessionId.isBlank()) return
        inbox?.offer(ShellEntry.Recent(source.view.hostId.orEmpty(), target.sessionId))?.owner = source.key
    }

    fun openRecent(delivery: ShellDelivery, missing: String) {
        val source = directoryHost ?: return
        val registry = workspace ?: return
        val recent = delivery.entry as? ShellEntry.Recent ?: return
        if (inbox?.current !== delivery || status != ChatHomeStatus.Ready || workspaceActions == null) return
        val owner = delivery.owner
        if (owner != null && (source.key != owner || !source.current())) {
            finishEntry(delivery)
            return
        }
        source.view.state.cancelRestore()
        val matches = if (owner == null) recent.host == source.view.hostId else recent.host == source.view.hostId.orEmpty()
        if (matches && canOpenSavedChat(recent.sessionId, sessions, registry)) {
            this.open(recent.sessionId)
        } else error = missing
        finishEntry(delivery)
    }

    /** A trusted shortcut or shared content can prepare an editor, never send a prompt. */
    fun composeEntry(delivery: ShellDelivery, actions: WorkspaceActions) {
        val source = directoryHost ?: return
        val retryList = status == ChatHomeStatus.Failed && delivery.createdId != null
        if (inbox?.current !== delivery || delivery.entry !is ShellEntry.Compose ||
            actions !== workspaceActions || (status != ChatHomeStatus.Ready && !retryList) || delivery.creating ||
            (delivery.owner != null && delivery.owner != source.key)
        ) return
        delivery.owner = source.key
        create(source.drawer.workspaceId, delivery)
    }

    /** Older Hosts require a DSH owner for an Agent's terminal. Never change the main reader. */
    internal suspend fun terminalSession(source: DshCarrier, expected: Conversation?, current: () -> Boolean): String? {
        val owner = host?.takeIf { it.connection.hasDsh } ?: return null
        val grant = owner.agentDirectory
        fun valid() = host === owner && owns(source) && owner.agentDirectory === grant && current() &&
            (expected == null || selection === expected) && status != ChatHomeStatus.SignInRequired &&
            source.allowsEndpoint("session/list") && source.allowsEndpoint("workspace/follow")
        return owner.terminalLock.withLock {
            currentCoroutineContext().ensureActive()
            if (!valid()) return null
            // Agent settings, standalone chats, and embedded Agent sessions while the DSH
            // directory is still starting read a fresh workspace baseline instead of failing.
            val registry = workspace.takeIf {
                visible && workspaceActions != null && !workspaceFailed && status == ChatHomeStatus.Ready
            } ?: source.readTerminalWorkspace(::valid) ?: return null
            currentCoroutineContext().ensureActive()
            if (!valid()) return null
            val directory = SessionDirectory.from(source) { check(valid()) }
            if (expected != null) {
                val rows = readWhenReady(::valid) { directory.listSessions() }
                currentCoroutineContext().ensureActive()
                if (!valid()) return null
                val row = rows.singleOrNull { it.sessionId == expected.id }
                if (expected.id.isNotBlank() && expected.id != HOST_TERMINAL_OWNER &&
                    row != null && !row.isSubagent && expected.id !in registry.archivedIds
                ) return expected.id
            }
            val existing = owner.legacyTerminalOwner
            val id = existing ?: run {
                val pending = directoryTask
                if (pending?.isActive == true && directoryReadOnly) pending.join()
                currentCoroutineContext().ensureActive()
                if (!valid() || !source.allowsEndpoint("session/create") || directoryTask?.isActive == true) return null
                val created = directory.createSession(cwd = owner.connection.defaultCwd)
                currentCoroutineContext().ensureActive()
                if (!valid() || created.sessionId == HOST_TERMINAL_OWNER) return null
                owner.legacyTerminalOwner = created.sessionId
                created.sessionId
            }
            val rows = readWhenReady(::valid) { directory.listSessions() }
            currentCoroutineContext().ensureActive()
            if (!valid() || id == HOST_TERMINAL_OWNER) return null
            // Reuse only the blank owner allocated for this login's terminal. Never adopt a
            // different chat or attach to an owner that has since become a real conversation.
            val row = rows.singleOrNull { it.sessionId == id }
            if (row == null || row.isSubagent || row.parentSessionId != null || row.running ||
                id in registry.archivedIds || !row.blank && (existing != null || "blank" in row.raw)) {
                owner.legacyTerminalOwner = null
                return null
            }
            if (!row.blank) owner.legacyTerminalOwner = null
            if (visible && existing == null) refresh()
            id
        }
    }

    fun create(workspaceId: String?, delivery: ShellDelivery? = null) = directory(delivery) {
        val source = checkNotNull(host)
        source.view.state.cancelRestore()
        // A list failure after a successful create can only retry the read.
        delivery?.createdId?.let { return@directory it }
        val original = selection
        val destination = workspaceId ?: newChatWorkspace(null, source.connection.defaultCwd,
            workspace?.workspaces.orEmpty(), sessions)?.workspaceId
        createInWorkspace(destination, onMissing = { missing ->
            source.view.state.forget(missing)
            syncFilter(source)
        }, stillSelected = { source.drawer.workspaceId == workspaceId }, defaultCwd = source.connection.defaultCwd) { id, cwd ->
            check(visible && source.current() && host?.directory === this && original === selection)
            createSession(workspaceId = id, cwd = cwd)
        }.sessionId
    }

    /** Acknowledged writes survive a failed reconciliation. Only the read may be retried. */
    fun sessionRenamed(actions: WorkspaceActions, row: SessionSummary, title: String) {
        if (workspaceActions !== actions || directoryHost == null) return
        hostSessions = hostSessions.map { current ->
            if (current.sessionId != row.sessionId || current.title != row.title || current.isSubagent || current.blank) current
            else current.copy(projections = current.projections.withValue("title", JsonPrimitive(title), current.projections.asOfSeq))
        }
        sessions = hostSessions.filterNot { it.isSubagent }
        // Do not let an older list erase a title we just received from the Host.
        if (directoryReadOnly && directoryTask?.isActive == true) {
            directoryTask?.cancel()
            directoryTask = null
        }
        refresh()
    }

    private fun directory(
        delivery: ShellDelivery? = null,
        readOnly: Boolean = false,
        operation: suspend SessionDirectory.() -> String?,
    ) {
        val source = directoryHost ?: return
        if (directoryTask?.isActive == true) {
            if (!readOnly && directoryReadOnly) {
                directoryTask?.cancel()
                directoryTask = null
            } else return
        }
        directoryReadOnly = readOnly
        refreshQueued = false
        delivery?.creating = true
        delivery?.failure = false
        // A same-grant background read must not disable every existing row or editor.
        if (!readOnly || workspaceActions == null || status != ChatHomeStatus.Ready) status = ChatHomeStatus.Loading
        val original = selection
        directoryTask = launchDirectoryTask(source, onFailure = {
            refreshQueued = false
            status = ChatHomeStatus.Failed
        }) {
            val created = source.directory.operation()
            ensureActive()
            if (delivery != null) {
                if (source !== directoryHost || inbox?.current !== delivery) return@launchDirectoryTask
                delivery.createdId = checkNotNull(created)
            }
            var all = readWhenReady({ source === directoryHost && source.current() }) { source.directory.listSessions() }
            var rows = all.filterNot { it.isSubagent }
            ensureActive()
            if (source !== directoryHost) return@launchDirectoryTask
            hostSessions = all
            sessions = rows
            while (refreshQueued && source === directoryHost) {
                refreshQueued = false
                all = readWhenReady({ source === directoryHost && source.current() }) { source.directory.listSessions() }
                rows = all.filterNot { it.isSubagent }
                ensureActive()
                if (source !== directoryHost) return@launchDirectoryTask
                hostSessions = all
                sessions = rows
            }
            status = ChatHomeStatus.Ready
            if (delivery != null) {
                val entry = delivery.entry as? ShellEntry.Compose ?: return@launchDirectoryTask
                if (inbox?.current === delivery && original === selection && workspaceActions != null &&
                    created != null && rows.singleOrNull { it.sessionId == created } != null &&
                    created !in workspace?.archivedIds.orEmpty()
                ) {
                    select(created, entry.share?.text.orEmpty())
                    selection?.importedText = entry.share?.text
                    selection?.pendingEntry = entry
                    finishEntry(delivery)
                }
                return@launchDirectoryTask
            }
            val target = created ?: requestedSession
            requestedSession = null
            if (target != null && original === selection && rows.any { it.sessionId == target }) {
                // A library restore may precede the next workspace baseline.
                if (target != selection?.id) select(target)
            }
            restoreIfReady(source)
        }
        if (delivery != null) directoryTask?.invokeOnCompletion {
            viewModelScope.launch {
                delivery.creating = false
                if (inbox?.current === delivery) delivery.failure = true
            }
        }
    }

    /** Called only for a direct DSH member validated by the same host's current Hive snapshot. */
    fun stageHiveChat(source: DshCarrier, id: String): Boolean {
        val owner = host?.takeIf { it.carrier === source && it.connection.hasDsh && it.current() } ?: return false
        if (id.isNotEmpty() && (id.isBlank() || id in workspace?.archivedIds.orEmpty())) return false
        owner.view.dismissFeatures()
        owner.view.engine.select(null)
        owner.view.state.cancelRestore()
        if (selection?.id != id) {
            owner.firstSend?.cancel()
            selection?.close()
            selection = null
            owner.view.state.select(null)
        }
        requestedSession = id.takeIf { it.isNotEmpty() }
        return true
    }

    fun open(id: String) {
        val source = directoryHost ?: return
        if (sessions.none { it.sessionId == id } || id in workspace?.archivedIds.orEmpty()) return
        source.view.dismissFeatures()
        source.view.engine.select(null)
        if (selection?.id != id) {
            host?.firstSend?.cancel()
            select(id)
        }
    }

    fun retry(previous: Conversation) {
        if (current(previous) && previous.session.state.value.phase != NativeChatFrame.Phase.SIGN_IN_REQUIRED) {
            val recovery = previous.retryDraft()
            select(previous.id)
            selection?.takeIf { it !== previous && current(it) }?.let(recovery::restore)
        }
    }

    fun signInAgain(previous: Conversation) {
        // Only the expired chat may end its host. A delayed click must not log out a new login.
        if (current(previous) && previous.session.state.value.phase == NativeChatFrame.Phase.SIGN_IN_REQUIRED) {
            disconnect()
        }
    }

    private fun select(id: String, draft: String? = null, restoring: Boolean = false, seatVisit: Long? = null) {
        val source = host ?: return
        if (!visible || id.isBlank() || !source.current()) return
        val log = source.hivePrivate
        if (log.pendingAgent == "dsh" && seatVisit != log.visitId) log.leave()
        if (source.home.web) {
            val registry = workspace ?: return
            if (draft == null && workspaceActions != null && canOpenSavedChat(id, sessions, registry)) {
                source.home.navigate(id)
                source.view.state.select(id)
                syncViewedNotificationTarget()
            }
            return
        }
        source.view.pendingFolder = null
        selection?.close()
        selection = null
        error = null
        if (id != NEW_DRAFT) source.view.drafts.save(NEW_DRAFT, source.newChat.field.text.toString(), null)
        val saved = source.view.drafts.take(id)
        val next = try {
            Conversation(id, source.connection, source.key,
                draft ?: saved?.text.orEmpty(), if (draft == null) saved?.retry else null, binding = source.binding,
                currentRun = source::current, drafts = source.view.drafts)
        } catch (failure: IllegalArgumentException) {
            // The service can retire the owner between selecting the row and starting the reader.
            if (source.current()) throw failure
            if (host === source) retireRun(source)
            return
        }
        if (draft == null && saved != null) {
            if (saved.imported) next.importedText = saved.text
            next.restoredQuote = saved.quote
            next.generation = saved.generation
        }
        selection = next
        if (source.connection.remote?.kind == "relay") {
            next.compaction = source.carrier.relayCompaction(
                id, FlutterSecureSecretStore(getApplication<Application>()), viewModelScope,
                labels = { shortcutStrings ?: L10n.forTag("en") },
                current = {
                    host === source && current(next) && source.current() && next.session.state.value.let {
                        it.phase == NativeChatFrame.Phase.READY && it.actions != null
                    }
                },
                publish = next::commandResult,
            )
        }
        source.view.versions.select(id)
        if (!restoring) source.view.state.select(id)
        syncViewedNotificationTarget()
    }

    private var scheduledOwner: NativeChatSession? = null
    @Volatile private var scheduleVisible = false

    fun schedules(started: Boolean) {
        scheduleVisible = started
        if (!started) {
            scheduledOwner?.close()
            scheduledOwner = null
        }
    }

    /** A legacy schedule request is a prompt. Verify the main-session snapshot before dispatch. */
    suspend fun queueSchedule(id: String, text: String, zone: String?) {
        val source = checkNotNull(host)
        check(!source.view.pendingSetup.contains(id))
        check(scheduleVisible && !visible && scheduledOwner == null)
        check(sessions.any { it.sessionId == id && !it.isSubagent } && id !in workspace?.archivedIds.orEmpty())
        val reader = source.connection.reader(id, source.binding) {
            it == id && scheduleVisible && host === source && source.current()
        }
        scheduledOwner = reader
        try {
            val frame = withTimeoutOrNull(15_000) {
                reader.state.first { it.phase != NativeChatFrame.Phase.LOADING && it.phase != NativeChatFrame.Phase.RECONNECTING }
            }
            check(scheduleVisible && source === host && reader === scheduledOwner)
            checkNotNull(frame?.actions).commands.prompt(text, timeZone = zone)
        } finally {
            reader.close()
            if (reader === scheduledOwner) scheduledOwner = null
        }
    }

    fun initialPermissionCommands(chat: Conversation): Set<String> =
        if (current(chat)) host?.initialPermissions?.get(chat.id).orEmpty() else emptySet()

    private suspend fun executeHostCommand(
        chat: Conversation, actions: SessionActions, line: String, failure: String, draft: ChatDraftSubmission? = null,
    ) {
        checkCurrent(chat, actions)
        val tracked = if (relayHost && carrier?.tracksCompaction(line) == true) {
            chat.compaction ?: run {
                error = shortcutStrings?.chatConnectToSend ?: failure
                return
            }
        } else null
        if (draft != null) {
            if (chat.draft != draft.text || draft.attachments.isNotEmpty() || draft.quote != null) return
            // A Host command consumes its own editor once. Its result can arrive after the user
            // starts another draft and must never clear or resubmit that new text.
            chat.retry = null
            chat.accept(draft.text)
        }
        error = null
        if (tracked != null) {
            tracked.submit()
            return
        }
        val result = try {
            actions.commands.executeCommandResult(line)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            SessionCommandResult(null, false, shortcutStrings?.stateCommandFailed ?: failure)
        }
        checkCurrent(chat, actions)
        val row = commandNotice(line, result, shortcutStrings?.stateCommandMissing ?: failure)
        chat.commandResult(row)
    }

    // A plugin's explicit slash command must never fall back to sending an ordinary prompt,
    // or consume a matching unsent draft in the keyboard.
    fun extensionCommand(chat: Conversation, line: String, failure: String, authorized: () -> Boolean) {
        if (!authorized()) return
        val actions = chat.session.state.value.actions
        if (actions == null || chat.busy || !current(chat, actions)) {
            if (current(chat)) error = failure
            return
        }
        chat.busy = true
        chat.runOperation(actions, failure, { chat.busy = false }) {
            if (!authorized() || !settlePicks(chat, actions, shortcutStrings) || !authorized()) return@runOperation
            executeHostCommand(chat, actions, line, failure)
        }
    }

    fun command(chat: Conversation, actions: SessionActions, draft: ChatDraftSubmission, failure: String,
                resolved: String? = null, tray: ChatImageInput? = null, editor: ExtensionEditor? = null,
                defaultBusyMode: PromptMode = PromptMode.STEER) {
        if (chat.busy || !current(chat, actions)) return
        // A path or skill may already be on the wire, even if the command catalog has changed.
        if (chat.pendingPrompt(draft, null)?.attempt?.dispatched != null) {
            val strings = shortcutStrings
            if (tray != null && strings != null) {
                reconcileReceipt(chat, actions, tray, strings, editor?.field?.text?.toString() ?: chat.draft)
            }
            return
        }
        val revision = chat.editorRevision
        chat.busy = true
        chat.runOperation(actions, failure, { chat.sendingPrompt = null; chat.busy = false }) {
            if (!settlePicks(chat, actions, shortcutStrings)) return@runOperation
            val line = resolved ?: draft.text.trim()
            val token = line.drop(1).takeWhile { !it.isWhitespace() }
            val catalog = actions.commands.commandNames()
            checkCurrent(chat, actions)
            if (chat.editorRevision != revision) return@runOperation
            if (token !in catalog) {
                check(resolved == null)
                // Paths and skills are ordinary prompts. Preserve the original send guard.
                val attempt = chat.pendingPrompt(draft, null)?.attempt ?: chat.retry.forSubmission(line, emptyList())
                if (attempt.dispatched != null) return@runOperation
                if (!chat.trackPrompt(draft, null, null, attempt)) {
                    error = shortcutStrings?.chatHoldFull ?: failure
                    return@runOperation
                }
                chat.retry = attempt
                chat.sendingPrompt = attempt
                attempt.started(draft)
                val frame = chat.session.state.value
                try {
                    if (!attempt.observed(frame.items, frame.inbox)) {
                        actions.commands.prompt(line, requestId = attempt.requestId,
                            mode = checkNotNull(attempt.modeForDispatch(null, frame.running, defaultBusyMode)),
                            timeZone = java.util.TimeZone.getDefault().id)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    checkCurrent(chat, actions)
                    if (chat.sendingPrompt !== attempt || chat.acceptSendingEcho(tray,
                            editor?.field?.text?.toString() ?: chat.draft)) return@runOperation
                    if (uncertainDelivery(e, false)) {
                        // The shelf offers an exact receipt check. A generic retry only restarts the reader.
                        if (chat.heldPrompts.none { it.attempt === attempt }) {
                            error = shortcutStrings?.chatTimelineReceiptUnknown ?: failure
                        }
                        return@runOperation
                    }
                    chat.settlePrompt(attempt)
                    attempt.rejected()
                    throw e
                }
                checkCurrent(chat, actions)
                chat.acceptReceipt(attempt, tray, editor?.field?.text?.toString() ?: chat.draft)
                countTurn()
                return@runOperation
            }
            executeHostCommand(chat, actions, line, failure, draft)
        }
    }

    fun rejectedDraft(chat: Conversation, actions: SessionActions, rejected: RejectedPrompt,
                      tray: ChatImageInput, editor: ExtensionEditor): ChatDraftSubmission? {
        val frame = chat.session.state.value
        if (chat.retry !== rejected.attempt || !current(chat, actions) ||
            frame.phase != NativeChatFrame.Phase.READY || chat.stopping || chat.regenerating || chat.movingQueue || chat.modelSelectionFailed || tray.busy ||
            actions.pending.value.isNotEmpty() || actions.continuedQuestions.value.isNotEmpty() ||
            rejected.attempt.hasReceipt(frame.items, frame.inbox)) return null
        return rejected.draft(chat.retry, promptDestination(chat, actions), chat.draft,
            editor.field?.text?.toString(), chat.restoredQuote, tray.attachments)
    }

    fun send(chat: Conversation, actions: SessionActions, submission: ChatDraftSubmission,
             images: List<PromptImage>, files: List<ChatFileDraft>, strings: L10n,
             choice: PromptMode? = null, generation: MediaGeneration? = null, original: String? = null, tray: ChatImageInput? = null,
             interrupt: Boolean = false, editor: ExtensionEditor? = null,
             defaultBusyMode: PromptMode = PromptMode.STEER, retryOf: ChatIssue? = null, accepted: () -> Unit = {}) {
        if (!current(chat, actions) || chat.busy || images.size + files.size != submission.attachments.size) return
        val rejected = retryOf?.rejected
        fun stillMatches() = rejected == null || tray != null && editor != null &&
            rejectedDraft(chat, actions, rejected, tray, editor) == submission
        if (retryOf != null && (issue !== retryOf || rejected == null || !stillMatches())) return
        val initial = chat.session.state.value
        if ((choice != null || interrupt) && (chat.stopping || !initial.running || chat.draft != submission.text)) return
        val prompt = original ?: withQuote(submission.quote, submission.text)
        val text = if (generation == null) prompt else {
            generation.problem(prompt, images.size, strings)?.let { error = it; return }
            generation.header + "\n" + prompt
        }
        val ids = submission.attachments.map { it.id }
        if (files.map { it.id }.distinct().size != files.size || files.any { it.id !in ids }) return
        val payload = tray?.completedDraft()
        if (submission.attachments != payload?.attachments.orEmpty()) return
        val attempt = chat.pendingPrompt(submission, generation)?.attempt
            ?: chat.retry?.takeIf { previous -> previous.original && generation == null &&
                previous.submittedText == submission.text && previous.submittedQuote == submission.quote &&
                previous.attachments == ids } ?: chat.retry.forSubmission(text, ids)
        if (rejected != null && (attempt !== rejected.attempt || interrupt || original != null ||
                generation !== rejected.destination.media)) return
        // A second tap on an unconfirmed prompt is a receipt check, including after reconnect.
        if (attempt.dispatched != null || attempt.hasReceipt(initial.items, initial.inbox)) {
            if (tray != null) reconcileReceipt(chat, actions, tray, strings, editor?.field?.text?.toString() ?: chat.draft)
            return
        }
        if (chat.heldPrompts.none { it.attempt === attempt } && !chat.shelf.hasRoom(payload)) {
            error = strings.chatHoldFull
            return
        }
        val revision = chat.editorRevision
        chat.retry = attempt
        chat.sendingPrompt = attempt
        chat.busy = true
        chat.runOperation(actions, strings.stateSendFailed, { chat.sendingPrompt = null; chat.busy = false }) {
            if (!settlePicks(chat, actions, strings)) return@runOperation
            fun observed() = chat.sendingPrompt !== attempt ||
                chat.session.state.value.let { attempt.hasReceipt(it.items, it.inbox) }
            if (observed() || !stillMatches()) return@runOperation
            val delivery = ChatPromptDelivery(checkNotNull(carrier), actions, attempt, files, images, strings,
                { current(chat, actions) }, ::observed)
            try {
                delivery.prepare()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current(chat, actions)) error = strings.stateAttachmentUploadFailed
                return@runOperation
            }
            checkCurrent(chat, actions)
            if (observed() || !stillMatches() || rejected != null && issue != null) return@runOperation
            val frame = chat.session.state.value
            if (choice != null || interrupt) {
                check(!chat.stopping && frame.running && frame.progress.turnStartedAt == initial.progress.turnStartedAt)
            }
            val stopped = if (interrupt) chat.stopForDelivery(actions) { current(chat, actions) } else null
            checkCurrent(chat, actions)
            val destination = if (!interrupt && original == null && revision == chat.editorRevision &&
                generation === chat.generation) promptDestination(chat, actions) else null
            // A normal tap joins the running turn. An accepted interrupt waits for its ending
            // (or the original ten-second deadline) before submitting a new turn.
            val intent = when (stopped) {
                ChatStopResult.Refused -> PromptMode.STEER
                ChatStopResult.Idle, ChatStopResult.TimedOut -> PromptMode.QUEUE
                null -> rejected?.mode ?: choice
            }
            val mode = attempt.modeForDispatch(intent, initial.running, defaultBusyMode) ?: run {
                error = strings.chatCommandCompactionPrevious
                return@runOperation
            }
            if (!chat.trackPrompt(submission, payload, generation, attempt)) {
                attempt.rejected()
                error = strings.chatHoldFull
                return@runOperation
            }
            attempt.started(submission, original != null)
            if (current(chat, actions)) host?.hivePrivate?.sent("dsh/" + chat.id, attempt.requestId, submission.text)
            if (payload != null) tray?.retainQueued(attempt.requestId, payload)
            host?.view?.versions?.dispatch(chat.id, attempt.requestId)
            val asFiles = try {
                // A retry may write exactly this payload once. Do not silently convert images and send again.
                delivery.deliver(mode, retrying = rejected != null) { rendered, parts ->
                    chat.shelf.rememberUpload(chat.id, attempt, submission, generation, rendered, parts)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                checkCurrent(chat, actions)
                val uncertain = uncertainDelivery(e, ids.isNotEmpty())
                if (chat.sendingPrompt !== attempt || chat.acceptSendingEcho(tray,
                        editor?.field?.text?.toString() ?: chat.draft)) return@runOperation
                if (!uncertain) {
                    chat.settlePrompt(attempt)
                    attempt.rejected()
                    tray?.discardQueued(attempt.requestId)
                    chat.shelf.discardUpload(chat.id, attempt.requestId)
                    host?.view?.versions?.reject(chat.id, attempt.requestId)
                }
                if (e is DshRemoteException && e.code == "session/steer-unavailable") {
                    if (chat.retry === attempt) chat.retry = null
                    error = strings.stateChatTurnEnded
                } else if (uncertain) {
                    if (chat.heldPrompts.none { it.attempt === attempt }) error = strings.chatTimelineReceiptUnknown
                } else if (e is PromptStageFailure) error = strings.stateAttachmentUploadFailed
                else if (e.imagesRefused()) error = strings.stateChatImageModelRequired
                else if (destination != null && e.promptRefused() && issue == null) {
                    issue = ChatIssue(strings.stateSendFailed, RejectedPrompt(attempt, mode, destination,
                        submission.text, submission.quote))
                } else if (issue == null) throw e
                return@runOperation
            }
            checkCurrent(chat, actions)
            chat.acceptReceipt(attempt, tray, editor?.field?.text?.toString() ?: chat.draft)
            countTurn()
            if (asFiles) error = strings.stateChatTextOnlyModel
            else if (stopped == ChatStopResult.Refused) error = strings.stateChatStopSteered
            accepted()
        }
    }

    /** A lost reply can still be proven by its exact request id in this registration. Never re-issue it. */
    fun reconcileReceipt(chat: Conversation, actions: SessionActions, images: ChatImageInput, strings: L10n,
                         editorText: String = chat.draft) {
        if (!current(chat, actions)) return
        if (chat.busy) {
            chat.acceptSendingEcho(images, editorText)
            return
        }
        val frame = chat.session.state.value
        chat.queuedRecovery = chat.queuedRecovery.filterNot { it.delivered(frame.items, frame.inbox) }
        if (host?.replyPrompts?.observed(chat.id, frame.items, frame.inbox) == true &&
            error == strings.chatTimelineReceiptUnknown && chat.retry == null) error = null
        if (host?.recoveries?.observed(chat.id, frame.items, frame.inbox) == true &&
            error == strings.chatTimelineReceiptUnknown && chat.retry == null) error = null
        images.reconcileQueued(frame.inbox.mapNotNullTo(mutableSetOf()) { it.requestId }, frame.items)
        val active = chat.retry
        if (chat.resolveHeld(frame.items, frame.inbox, images, editorText) &&
            (error == strings.chatTimelineReceiptUnknown && chat.heldPrompts.none { it.uncertain } ||
                error == strings.stateSendFailed && active != null && chat.retry == null)) error = null
    }

    fun stop(chat: Conversation, frame: NativeChatFrame, failure: String) {
        val actions = frame.actions ?: return
        if (!current(chat, actions) || chat.stopping || !frame.running || chat.session.state.value !== frame) return
        chat.stopping = true
        chat.runOperation(actions, failure, { chat.stopping = false }) { actions.commands.cancel() }
    }

    fun allowForChat(chat: Conversation, actions: SessionActions, ticket: PendingHostRequest) {
        val request = (ticket.event as? ApprovalRequestedEvent)?.request ?: return
        if (!current(chat, actions) || chat.grant != null || ticket in chat.replying ||
            ticket.sessionId != chat.id || request.sessionId != chat.id || request.eventId != ticket.eventId ||
            actions.pending.value.none { it === ticket } || request.eventId.isBlank()) return
        chat.grant = AutoAllowGrant(chat.hostKey, chat.id)
        // The existing grant collector answers all current tickets once. Redeliveries stay manual.
    }

    fun recoveryState(chat: Conversation, target: RecoveryTarget, action: TurnRecovery) =
        host?.takeIf { it.key == chat.hostKey }?.recoveries?.state(chat.id, target, action)

    fun markTurnRunning(chat: Conversation, actions: SessionActions) {
        // A fresh run can fail again on the same turn number and even the same ending sequence.
        if (current(chat, actions) && chat.session.state.value.running) host?.recoveries?.advanced(chat.id)
    }

    fun recoverTurn(chat: Conversation, frame: NativeChatFrame, action: RecoverableTurn, strings: L10n) {
        val actions = frame.actions ?: return
        val ledger = host?.recoveries ?: return
        if (action.action !in setOf(TurnRecovery.Rerun, TurnRecovery.RepeatText, TurnRecovery.Continue)) return
        val target = action.target(frame)
        fun valid(): Boolean {
            if (!current(chat, actions) || chat.session.state.value !== frame || frame.running ||
                frame.phase != NativeChatFrame.Phase.READY || frame.inbox.isNotEmpty() ||
                actions.pending.value.isNotEmpty() || actions.continuedQuestions.value.isNotEmpty() ||
                chat.stopping || chat.regenerating || chat.queuedRecovery.isNotEmpty() ||
                ledger.state(chat.id, target, action.action) in setOf(ComposerReceipt.Sending, ComposerReceipt.Accepted)) return false
            val continuation = sessions.firstOrNull { it.sessionId == chat.id }?.projections?.conversationContinuation
            val turn = sessionTurns(frame.artifactLog).lastOrNull()
            if (action.action != TurnRecovery.Rerun && turn?.endSeq != action.notice.seq) return false
            return action == recoverableTurn(frame.items, false, false, continuation, turn?.startSeq, managedLocal)
        }
        if (chat.busy || !valid()) return
        updateQueue(chat, actions, strings.stateSendFailed) {
            if (!valid()) return@updateQueue
            try {
                ledger.submit(chat.id, target, action.action) { request ->
                    when (action.action) {
                        TurnRecovery.Rerun -> actions.commands.continueConversation(request)
                        TurnRecovery.RepeatText, TurnRecovery.Continue -> {
                            val text = if (action.action == TurnRecovery.Continue) strings.commonContinue else checkNotNull(action.prompt)
                            actions.commands.prompt(text, requestId = request, timeZone = java.util.TimeZone.getDefault().id)
                        }
                        else -> Unit
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException || ledger.state(chat.id, target, action.action) != ComposerReceipt.Unknown)
                    throw failure
                if (current(chat, actions)) error = strings.chatTimelineReceiptUnknown
            }
        }
    }

    fun replyPromptLocked(chat: Conversation, frame: NativeChatFrame): Boolean {
        val latest = frame.items.lastOrNull { it is AssistantChatItem || it is UserChatItem } as? AssistantChatItem
        return host?.replyPrompts?.locked(chat.id, latest?.seq) == true
    }

    fun submitReplyPrompt(chat: Conversation, actions: SessionActions, reply: AssistantChatItem,
                          prompt: String, strings: L10n, agents: List<SecondLookAgent>? = null) {
        val ledger = host?.replyPrompts ?: return
        val seq = reply.seq ?: return
        fun valid(): Boolean {
            if (!current(chat, actions) || chat.stopping || chat.regenerating || actions.pending.value.isNotEmpty() ||
                actions.continuedQuestions.value.isNotEmpty() || ledger.locked(chat.id, seq)) return false
            val frame = chat.session.state.value
            if (!reply.settledReply || frame.phase != NativeChatFrame.Phase.READY || frame.running ||
                frame.inbox.isNotEmpty() || frame.items.lastOrNull { it is AssistantChatItem || it is UserChatItem } !== reply) return false
            if (agents == null) return true
            if (agents.isEmpty() || agents != secondLookAgents("dsh", knownAgents)) return false
            val last = regenerableReply(frame.items, frame.artifactLog?.replyPoints()?.regenerable.orEmpty(),
                frame.running, frame.inbox.isNotEmpty()) ?: return false
            return last.replySeq == reply.seq
        }
        if (!valid() || chat.busy || prompt.isBlank()) return
        // This is an explicit button press, independent of unsent text, quote, generation mode and files.
        updateQueue(chat, actions, strings.stateSendFailed) {
            check(valid())
            try {
                val sent = ledger.submit(chat.id, seq) { request ->
                    actions.commands.prompt(prompt, requestId = request, timeZone = java.util.TimeZone.getDefault().id)
                }
                if (sent) countTurn()
                if (sent && current(chat, actions)) chat.acceptedPrompts.tryEmit(Unit)
            } catch (failure: Exception) {
                if (failure !is DshProtocolException && !uncertainDelivery(failure, false)) throw failure
                if (current(chat, actions)) error = strings.chatTimelineReceiptUnknown
            }
        }
    }

    fun updateQueue(chat: Conversation, actions: SessionActions, failure: String, work: suspend () -> Unit) {
        if (chat.busy || chat.stopping || !current(chat, actions)) return
        chat.busy = true
        chat.runOperation(actions, failure, { chat.busy = false }, work)
    }

    fun reply(chat: Conversation, actions: SessionActions, request: PendingHostRequest,
              outcome: HostOutcome, failure: String): Boolean {
        if (!current(chat, actions) || request !in actions.pending.value || !chat.replying.add(request)) return false
        emitNotifications(notifications.onWithdraw(ShellSessionTarget(chat.hostKey, chat.id).group, request.eventId))
        // A restored or redelivered decision must always remain manual, including a previous
        // Reject or Pass. A lost response does not prove that the Host missed the decision.
        (request.event as? ApprovalRequestedEvent)?.let { host?.approvalAttempts?.record(it.request) }
        chat.runOperation(actions, failure, { chat.replying.remove(request) }) {
            actions.respond(request, outcome)
        }
        return true
    }

    /** Never turn an expired answer into a queued prompt or address a replacement ticket. */
    fun answerDraft(chat: Conversation, actions: SessionActions, ticket: PendingHostRequest,
                    draft: ChatDraftSubmission, failure: String) {
        if (!current(chat, actions) || chat.busy || draft.text.isBlank() || draft.quote != null ||
            draft.attachments.isNotEmpty() || chat.generation != null ||
            manualRequests(chat, actions.pending.value).singleOrNull() !== ticket) return
        val request = (ticket.event as? UserQuestionRequestedEvent)?.request ?: return
        val question = request.questions.singleOrNull() ?: return
        if (ChatRequestLogic.isScheduleAuthorization(request, question) || !chat.replying.add(ticket)) return
        chat.busy = true
        emitNotifications(notifications.onWithdraw(ShellSessionTarget(chat.hostKey, chat.id).group, ticket.eventId))
        chat.runOperation(actions, failure, { chat.replying.remove(ticket); chat.busy = false }) {
            val answer = QuestionAnswer(question.id, custom = draft.text.trim())
            actions.respond(ticket, HostOutcome.Answers.of(request, listOf(answer)))
            if (current(chat, actions)) chat.accept(draft.text, prompt = true)
        }
    }

    suspend fun holdQuestion(chat: Conversation, actions: SessionActions, ticket: PendingHostRequest): Boolean {
        if (!current(chat, actions) || ticket !in actions.pending.value) return false
        return try {
            actions.holdQuestion(ticket) && current(chat, actions)
        } catch (_: RetiredSessionOperation) {
            false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: DshException) {
            false
        }
    }

    fun watchQuestionTimeout(chat: Conversation, actions: SessionActions, ticket: PendingHostRequest,
                             listener: QuestionTimeoutListener): Closeable? {
        if (!current(chat, actions)) return null
        return actions.watchQuestionTimeout(ticket, listener)
    }

    fun claimQuestionWait(chat: Conversation, actions: SessionActions, ticket: PendingHostRequest,
                          listener: QuestionTimeoutListener): Closeable? {
        if (!current(chat, actions)) return null
        return actions.claimQuestionWait(ticket, listener)
    }

    fun replyContinued(chat: Conversation, actions: SessionActions, question: ContinuedQuestion,
                       answers: List<QuestionAnswer>, failure: String): Boolean {
        if (!current(chat, actions)) return false
        if (question !in actions.continuedQuestions.value) return false
        val reply = actions to question.callId
        if (!chat.replyingContinued.add(reply)) return false
        chat.runOperation(actions, failure, { chat.replyingContinued.remove(reply) }) {
            try {
                check(actions.answerContinued(question, answers))
            } finally {
                checkCurrent(chat, actions)
            }
        }
        return true
    }

    fun manualRequests(chat: Conversation, pending: List<PendingHostRequest>): List<PendingHostRequest> {
        val source = host ?: return pending
        return source.approvalAttempts.manualRequests(chat.id, chat.grant, source.key, pending)
    }

    fun approveGranted(chat: Conversation, actions: SessionActions, pending: List<PendingHostRequest>, failure: String) {
        val source = host ?: return
        if (!current(chat, actions)) return
        val attempts = source.approvalAttempts
        val byEvent = LinkedHashMap<String, Pair<PendingHostRequest, ApprovalRequest>>()
        for (ticket in pending) {
            val request = (ticket.event as? ApprovalRequestedEvent)?.request ?: continue
            byEvent.getOrPut(request.eventId) { ticket to request }
        }
        val claimed = attempts.claimAutoAllow(chat.id, chat.grant, source.key, byEvent.values.map { it.second })
        for ((request, outcome) in claimed) {
            val ticket = byEvent[request.eventId]?.first ?: continue
            if (!reply(chat, actions, ticket, outcome, failure)) {
                attempts.releaseUnsent(chat.id, request.eventId)
            }
        }
    }

    fun history(chat: Conversation, frame: NativeChatFrame, failure: String) {
        val actions = frame.actions ?: return
        val before = frame.oldestSeq ?: return
        if (!current(chat, actions) || !frame.hasMore || chat.loading) return
        chat.loading = true
        chat.runOperation(actions, failure, { chat.loading = false }) {
            check(chat.session.loadEarlier(actions, before))
        }
    }

    fun fork(chat: Conversation, actions: SessionActions, seq: Int, draft: String?, failure: String) {
        if (!current(chat, actions) || chat.busy) return
        chat.busy = true
        chat.runOperation(actions, failure, { chat.busy = false }) {
            val result = checkNotNull(chat.session.forkFrom(actions, seq))
            checkCurrent(chat, actions)
            openFork(chat, result, draft.orEmpty(), shortcutStrings?.chatContinuedInNewChat)
        }
    }

    fun editPrompt(chat: Conversation, actions: SessionActions, item: UserChatItem, strings: L10n) {
        if (!current(chat, actions) || chat.busy || item.sourceKind != "user") return
        if (chat.session.state.value.items.none { it is UserChatItem && it.seq == item.seq && it.messageId == item.messageId }) return
        chat.busy = true
        chat.runOperation(actions, strings.stateChatForkUnavailable, { chat.busy = false }) {
            val text = withoutAppNotes(item.text)
            val request = GenerateHeader.parse(text)
            val mode = if (request == null) null else restoreGeneration(checkNotNull(carrier), request.first) {
                current(chat, actions)
            }
            checkCurrent(chat, actions)
            val result = checkNotNull(chat.session.forkFrom(actions, item.seq))
            checkCurrent(chat, actions)
            val message = if (item.images.isNotEmpty() || item.files.isNotEmpty()) strings.chatOpenedInNewChatReattach
                else strings.chatOpenedInNewChat
            val body = if (mode == null) text else checkNotNull(request).second
            openFork(chat, result, body, message, item.seq, edited = true)?.generation = mode
        }
    }

    private fun openFork(
        parent: Conversation, result: ForkOutcome, text: String, message: String?,
        promptSeq: Int? = null, edited: Boolean = false,
    ): Conversation? {
        val source = host ?: return null
        val id = result.sessionId
        check(current(parent) && id.isNotBlank() && id != parent.id && id !in workspace?.archivedIds.orEmpty())
        val draft = restoreChatDraft(text)
        if (promptSeq != null) {
            check(!source.view.versions.index.contains(id))
            source.view.versions.record(parent.id, promptSeq, id, edited)
        }
        select(id, draft.text)
        val next = selection?.takeIf { it.id == id && current(it) } ?: return null
        next.restoredQuote = draft.quote
        // A slash in a historical prompt is literal text, never an instruction to invoke the current app.
        if (draft.text.trimStart().startsWith("/")) next.importedText = draft.text
        if (message != null) next.forkNotice = ForkNotice(parent.id, message, result.leftQueued)
        refresh()
        return next
    }

    fun regenerate(chat: Conversation, actions: SessionActions, reply: RegenerableReply,
                   loadImage: (suspend (ImageAttachment) -> ByteArray)?, strings: L10n) {
        val prompt = reply.prompt
        fun eligible(): Boolean {
            if (!current(chat, actions) || chat.stopping || actions.pending.value.isNotEmpty()) return false
            val frame = chat.session.state.value
            val candidate = regenerableReply(frame.items, frame.artifactLog?.replyPoints()?.regenerable.orEmpty(),
                frame.running, frame.inbox.isNotEmpty()) ?: return false
            return candidate.replySeq == reply.replySeq && candidate.prompt.seq == prompt.seq &&
                candidate.prompt.messageId == prompt.messageId && candidate.prompt.text == prompt.text &&
                candidate.prompt.images == prompt.images
        }
        if (chat.busy || !eligible()) return
        chat.busy = true
        chat.regenerating = true
        chat.runOperation(actions, strings.chatRegenerateFailed, { chat.busy = false; chat.regenerating = false }) {
            val images = try {
                readReplyImages(prompt.images, loadImage)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current(chat, actions)) error = strings.chatReadOriginalImageFailed
                return@runOperation
            }
            check(eligible())
            val result = checkNotNull(chat.session.forkFrom(actions, prompt.seq))
            checkCurrent(chat, actions)
            val sendNow = !result.queueStateUnknown && result.leftQueued == 0 && eligible()
            val message = if (sendNow) strings.chatRegeneratedInNewChat else strings.chatRegenerateQueueUnknown
            val child = openFork(chat, result, withoutAppNotes(prompt.text), message, prompt.seq) ?: return@runOperation
            val prepared = ReplyTray(images)
            child.replyTray = prepared
            if (!sendNow) return@runOperation

            // One explicit click, one send. Never resume this operation on a later foreground or connection.
            val draft = ChatDraftSubmission(child.draft, child.restoredQuote, images.attachments)
            child.busy = true
            val ready = try {
                withTimeoutOrNull(15_000) {
                    val frame = child.session.state.first { it.phase != NativeChatFrame.Phase.LOADING }
                    if (frame.phase != NativeChatFrame.Phase.READY) return@withTimeoutOrNull null
                    frame.actions?.let { it to prepared.ready.await() }
                }
            } finally {
                child.busy = false
            }
            if (!current(child)) return@runOperation
            val now = child.session.state.value
            val owner = ready?.first
            val tray = ready?.second
            if (owner == null || tray == null || !current(child, owner) || now.running || now.inbox.isNotEmpty() ||
                owner.pending.value.isNotEmpty() || child.draft != draft.text || child.restoredQuote != draft.quote ||
                tray.busy || tray.attachments != draft.attachments) {
                error = strings.chatRegenerateFailed
                return@runOperation
            }
            send(child, owner, draft, tray.images, emptyList(), strings, original = prompt.text, tray = tray) {
                refresh()
            }
        }
    }

    private fun current(chat: Conversation) =
        visible && selection === chat && host?.key == chat.hostKey

    private fun current(chat: Conversation, actions: SessionActions) = current(chat) && chat.owns(actions)

    private fun checkCurrent(chat: Conversation, actions: SessionActions) {
        if (!current(chat, actions)) throw RetiredSessionOperation()
    }

    fun queuePhoneRoute(chat: Conversation, actions: SessionActions, route: PreparedPhoneRoute, s: L10n) {
        fun owns() = current(chat, actions) && managedLocal && !safeMode && chat.phoneRoute === route
        if (!owns() || route.sending || chat.busy || actions.pending.value.isNotEmpty()) return
        viewModelScope.launch {
            var submitted = false
            val message = try {
                val accepted = route.queue({ owns() && actions.pending.value.isEmpty() }) {
                    submitted = true
                    actions.commands.prompt(route.text(s), mode = PromptMode.QUEUE,
                        timeZone = java.util.TimeZone.getDefault().id)
                }
                if (accepted) s.phoneSkillReplayQueued else s.phoneSkillReplaySourceChanged
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (submitted) s.phoneSkillReplaySendUncertain else s.phoneSkillReplaySourceChanged
            } finally {
                if (chat.phoneRoute === route) {
                    chat.phoneRoute = null
                    route.discard()
                }
            }
            if (current(chat, actions)) android.widget.Toast.makeText(getApplication<Application>(),
                message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun Conversation.runOperation(actions: SessionActions, failure: String, finish: () -> Unit,
                                    work: suspend () -> Unit) {
        error = null
        viewModelScope.launch {
            try {
                checkCurrent(this@runOperation, actions)
                work()
            } catch (e: Exception) {
                if (e is CancellationException && e !is RetiredSessionOperation) throw e
                // A foreground restore reuses this Conversation but replaces its actions.
                if (current(this@runOperation, actions)) error = failure
            } finally {
                finish()
            }
        }
    }
}

// Android guest path shared with LocalPaths.workspace in the production app.
internal const val LOCAL_WORKSPACE = "/root/workspace"

internal fun agentWorkspacePath(selected: String?, rows: List<Workspace>): String? =
    selected?.let { id -> rows.singleOrNull { it.workspaceId == id }?.path?.takeIf { it.isNotBlank() } }

/** workspaces_state.dart recentWorkspace: last activity wins, including empty workspace creation time.
 * A host with its own working directory never inherits the drawer's most recent folder. */
internal fun newChatWorkspace(selected: String?, defaultCwd: String?, rows: List<Workspace>,
                              sessions: List<SessionSummary>): Workspace? {
    if (selected != null) return rows.firstOrNull { it.workspaceId == selected }
    if (defaultCwd != null || rows.isEmpty()) return null
    val updated = sessions.associate { it.sessionId to it.updatedAt }
    return rows.maxByOrNull { row ->
        row.sessionIds.mapNotNull { updated[it] }.maxOrNull() ?: row.createdAt ?: java.time.Instant.EPOCH
    }
}

/** Only an explicit missing workspace permits another create in the current host's default folder. */
internal suspend fun createInWorkspace(
    workspaceId: String?,
    onMissing: (String) -> Unit,
    stillSelected: () -> Boolean = { true },
    defaultCwd: String? = LOCAL_WORKSPACE,
    create: suspend (workspaceId: String?, cwd: String?) -> SessionCreated,
): SessionCreated {
    currentCoroutineContext().ensureActive()
    if (workspaceId == null) return create(null, defaultCwd)
    try {
        return create(workspaceId, null)
    } catch (failure: DshRemoteException) {
        if (failure.code != "workspace/not-found") throw failure
        currentCoroutineContext().ensureActive()
        // The user picked another workspace while this create was in flight: do not open a default chat.
        if (!stillSelected()) throw failure
        val created = create(null, defaultCwd)
        currentCoroutineContext().ensureActive()
        if (stillSelected()) onMissing(workspaceId)
        return created
    }
}

internal class Attempt(val text: String, val attachments: List<String>, val requestId: String = UUID.randomUUID().toString()) {
    private val confirmed = mutableMapOf<String, StagedPromptFile>()
    var imagesAsFiles = false
    var workspaceHint: String? = null
    var dispatched: PromptMode? = null
        private set
    var submittedText: String? = null
        private set
    var submittedQuote: String? = null
        private set

    var original = false
        private set

    fun started(draft: ChatDraftSubmission, original: Boolean = false) {
        this.original = this.original || original
        submittedText = draft.text
        submittedQuote = draft.quote
    }

    fun rejected() {
        submittedText = null
        submittedQuote = null
        dispatched = null
    }

    fun observed(items: List<ChatItem>, queue: List<QueuedPrompt>): Boolean =
        submittedText != null && hasReceipt(items, queue)

    fun hasReceipt(items: List<ChatItem>, queue: List<QueuedPrompt>): Boolean =
        queue.any { it.message.source.isHuman && it.requestId == requestId } ||
            items.any { it is UserChatItem && it.sourceKind == "user" && it.requestId == requestId }

    // Bind only when the prompt can actually leave. A failed upload has no prompt outcome.
    fun modeForDispatch(
        choice: PromptMode?, running: Boolean = false, defaultBusyMode: PromptMode = PromptMode.STEER,
    ): PromptMode? {
        val previous = dispatched
        if (choice != null && previous != null && choice != previous) return null
        return (previous ?: choice ?: if (running) defaultBusyMode else PromptMode.QUEUE).also { dispatched = it }
    }

    // Manual retries of the same submission keep its request ID and already staged receipts.
    // Never retain the actual draft bytes in a previous session's retry state.
    suspend fun stage(files: List<ChatFileDraft>, upload: suspend (ChatFileDraft) -> StagedPromptFile): List<StagedPromptFile> =
        files.map { file -> stage(file.id) { upload(file) } }

    suspend fun stage(id: String, upload: suspend () -> StagedPromptFile): StagedPromptFile {
        require(id in attachments)
        return confirmed[id] ?: upload().also { confirmed[id] = it }
    }
}
internal fun Attempt?.forSubmission(text: String, ids: List<String>): Attempt =
    this?.takeIf { it.text == text && it.attachments == ids } ?: Attempt(text, ids)

/** Read from the active editor at flush time. Never replay captured text after a send. */
internal class DraftAutosave {
    private var pending: Job? = null

    fun schedule(scope: CoroutineScope, current: () -> Boolean, save: () -> Unit) {
        if (!current()) return
        pending?.cancel()
        pending = scope.launch {
            delay(400)
            if (current()) save()
        }
    }
}

/** Retry identity and unedited share text stay in this login. Only ordinary draft text can survive a restart. */
internal class SessionDrafts(
    initial: Map<String, String> = emptyMap(),
    private val write: (String, String) -> Unit = { _, _ -> },
) {
    val shelf = ChatDraftShelf()
    class Saved(val text: String, val retry: Attempt?, val imported: Boolean = false,
                val quote: String? = null, val generation: MediaGeneration? = null)
    private val bySession = initial.mapValuesTo(mutableMapOf()) { Saved(it.value, null) }
    private val persisted = initial.toMutableMap()

    fun save(id: String, text: String, retry: Attempt?, imported: Boolean = false,
             quote: String? = null, generation: MediaGeneration? = null) {
        if (text.isEmpty() && retry == null && quote == null && generation == null) bySession.remove(id)
        else bySession[id] = Saved(text, retry, imported, quote, generation)
        if (imported || persisted[id].orEmpty() == text) return
        if (text.isEmpty()) persisted.remove(id) else persisted[id] = text
        write(id, text)
    }

    fun take(id: String): Saved? = bySession.remove(id)
    fun hasText(id: String) =
        !bySession[id]?.text.isNullOrBlank() || shelf[id].isNotEmpty() || shelf.recovery(id).isNotEmpty()
}

/**
 * One authenticated Host owns this ledger. Only a claim that never started can be released.
 * Once a decision starts, explicit refusals and same-host redeliveries need a manual answer.
 */
internal class ApprovalAttempts {
    private val bySession = mutableMapOf<String, MutableSet<String>>()

    fun attempted(sessionId: String): Set<String> = bySession[sessionId]?.toSet().orEmpty()

    fun outcome(sessionId: String, grant: AutoAllowGrant?, hostKey: String, request: ApprovalRequest): HostOutcome? {
        if (request.sessionId != sessionId) return null
        return autoAllowOutcome(grant, hostKey, request, bySession[sessionId].orEmpty())
    }

    fun manualRequests(
        sessionId: String, grant: AutoAllowGrant?, hostKey: String, pending: List<PendingHostRequest>,
    ): List<PendingHostRequest> {
        if (grant == null) return pending
        return pending.filterNot { ticket ->
            val request = (ticket.event as? ApprovalRequestedEvent)?.request ?: return@filterNot false
            outcome(sessionId, grant, hostKey, request) != null
        }
    }

    fun record(request: ApprovalRequest) {
        bySession.getOrPut(request.sessionId) { mutableSetOf() }.add(request.eventId)
    }

    fun claimAutoAllow(
        sessionId: String,
        grant: AutoAllowGrant?,
        hostKey: String,
        pending: List<ApprovalRequest>,
    ): List<Pair<ApprovalRequest, HostOutcome>> {
        val claimed = mutableListOf<Pair<ApprovalRequest, HostOutcome>>()
        for (request in pending) {
            val decision = outcome(sessionId, grant, hostKey, request) ?: continue
            record(request)
            claimed.add(request to decision)
        }
        return claimed
    }

    fun releaseUnsent(sessionId: String, eventId: String) {
        val claimed = bySession[sessionId] ?: return
        claimed.remove(eventId)
        if (claimed.isEmpty()) bySession.remove(sessionId)
    }
}

/** An explicit retry recreates the reader. Never transfer live requests, grants or a pending send. */
internal class RetryDraft(private val chat: Conversation) {
    private val rows = chat.queuedRecovery
    private val images = chat.replyTray?.images

    fun restore(next: Conversation) {
        if (chat.hostKey != next.hostKey || chat.id != next.id || chat.binding != next.binding) return
        next.inputKey = chat.inputKey
        next.restoredQuote = chat.restoredQuote
        next.generation = chat.generation
        next.queuedRecovery = rows
        next.replyTray = images?.let(::ReplyTray)
    }
}

internal class Conversation private constructor(
    val id: String, val hostKey: String, var draft: String, var retry: Attempt?, val binding: Int,
    private val currentRun: () -> Boolean,
    private val drafts: SessionDrafts?,
    reader: ((String) -> Boolean) -> NativeChatSession,
) {
    constructor(
        id: String, connection: ChatConnection, hostKey: String, draft: String, retry: Attempt?, binding: Int,
        currentRun: () -> Boolean, drafts: SessionDrafts,
    ) : this(id, hostKey, draft, retry, binding, currentRun, drafts, { connection.reader(id, binding, it) })

    constructor(
        id: String, url: String, cookie: String, hostKey: String, draft: String = "",
        retry: Attempt? = null, binding: Int = 1,
    ) : this(id, hostKey, draft, retry, binding, { true }, null, { NativeChatSession(id, url, cookie, binding = binding, eligible = it) })

    @Volatile private var active = true
    val session = reader { active && it == id && currentRun() }
    val transportNotice = BackgroundTransportNotice()
    val key = "$hostKey/$id"
    val shelf = drafts?.shelf ?: ChatDraftShelf()
    var inputKey = key
    var firstModelSuperseded = false
    var modelSelectionFailed by mutableStateOf(false)
    val models = ConversationModels()
    var chosenModel: ModelSelection?
        get() = models.chosen
        set(value) { models.choose(value, session.state.value.actions?.currentModel?.value) }

    var permissionRequest by mutableStateOf<PendingPermission?>(null)
    var generation by mutableStateOf<MediaGeneration?>(null)
    val questionDrafts = QuestionDraftStore()
    val replyingContinued = mutableSetOf<Pair<SessionActions, String>>()
    var commandResults by mutableStateOf(emptyList<SessionCommandNotice>())
        private set
    var compaction: RelayCompaction? = null
    fun commandResult(row: SessionCommandNotice) {
        val at = commandResults.indexOfFirst { it.id == row.id && it.tracked == row.tracked }
        commandResults = if (at < 0) commandResults + row else commandResults.toMutableList().also { it[at] = row }
    }
    var phoneRoute by mutableStateOf<PreparedPhoneRoute?>(null)
    var pendingEntry by mutableStateOf<ShellEntry.Compose?>(null)
    var importedText: String? = null
    var restoredQuote by mutableStateOf<String?>(null)
    var regenerating by mutableStateOf(false)
    var replyTray by mutableStateOf<ReplyTray?>(null)
    var queuedRecovery: List<QueueDelivery>
        get() = shelf.recovery(id)
        set(value) { if (active) shelf.recover(id, value) }
    var movingQueue by mutableStateOf(false)
    var forkNotice by mutableStateOf<ForkNotice?>(null)
    var revealReply by mutableStateOf<ReplyReveal?>(null)
    var editorRevision = 0
    var draftVersion by mutableIntStateOf(0)
    var clearToken by mutableIntStateOf(0)
    val acceptedPrompts = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    var sendingPrompt by mutableStateOf<Attempt?>(null)
    var withdrawingPrompt by mutableStateOf<HeldPrompt?>(null)
    var busy by mutableStateOf(false)
    var stopping by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var grant by mutableStateOf<AutoAllowGrant?>(null)
    val replying = mutableSetOf<PendingHostRequest>()

    fun retryDraft() = RetryDraft(this)

    // The new reader's first snapshot can settle the submission before the freshly mounted
    // editor reports its initial text. That old revision must not restore an accepted draft.
    fun updateEditorDraft(revision: Int, text: String): Boolean {
        if (!active || revision != draftVersion) return false
        if (draft != text && retry?.submittedText != text) detachPending()
        if (text != importedText) importedText = null
        draft = text
        return true
    }

    fun accept(submitted: String, prompt: Boolean = false) {
        if (prompt) acceptedPrompts.tryEmit(Unit)
        if (draft == submitted) {
            draft = ""
            // A first send crosses from the new-chat editor into the selected chat.
            if (inputKey != key && clearToken == 0) draftVersion++
            saveDraft()
        }
        clearToken++
    }

    fun saveDraft() {
        if (active) drafts?.save(id, draft, retry, imported = draft.isNotEmpty() && draft == importedText,
            quote = restoredQuote, generation = generation)
    }

    fun owns(actions: SessionActions): Boolean = active && currentRun() && session.state.value.actions === actions

    fun foreground(visible: Boolean, keepSession: Boolean = false, run: ManagedEngineRun? = null) {
        if (!visible) {
            compaction?.foreground(false)
            permissionRequest?.accepted?.complete(false)
            saveDraft()
        }
        val frame = session.state.value
        val now = System.currentTimeMillis()
        val ready = frame.phase == NativeChatFrame.Phase.READY
        if (visible) {
            transportNotice.resume(frame.transportRetry.takeIf { ready }, now, run.takeIf { ready })
        } else {
            transportNotice.hide(keepSession, frame.transportRetry, now, run.takeIf { ready })
        }
        session.foreground(visible || keepSession)
        if (!visible && !keepSession) {
            // The next snapshot issues fresh tickets. Keep the text draft and the user's grant.
            questionDrafts.clearAll()
        }
    }

    fun close() {
        phoneRoute?.discard()
        phoneRoute = null
        saveDraft()
        compaction?.foreground(false)
        compaction = null
        commandResults = emptyList()
        permissionRequest?.accepted?.complete(false)
        active = false
        replyTray?.ready?.complete(null)
        replyTray = null
        pendingEntry = null
        importedText = null
        grant = null
        questionDrafts.clearAll()
        replyingContinued.clear()
        session.close()
    }
}

/**
 * Port of Dart `NativeSessionBindings`: allocates one increasing positive `binding` Int per
 * host identity and credential pair. Re-logins, new engine instances on the same URL, or a new
 * cookie always receive a fresh binding rather than sharing a hardcoded `1`.
 */
internal class SessionBindings {
    private var nextId = 0
    private var identity: Any? = null
    private var cookie: String? = null

    @Synchronized
    fun clear() {
        // Release the credential but never reuse a generation after signing out.
        identity = null
        cookie = null
    }

    @Synchronized
    fun of(hostIdentity: Any, hostCookie: String?): Int {
        if (nextId == 0 || hostIdentity !== identity || hostCookie != cookie) {
            // Fail closed at Int.MAX_VALUE: wrapping to 1 would reuse an already-issued binding ID.
            check(nextId < Int.MAX_VALUE) { "Native binding id space exhausted" }
            nextId++
            identity = hostIdentity
            cookie = hostCookie
        }
        return nextId
    }
}

internal fun withQuote(quote: String?, draft: String) = withChatQuote(quote, draft)
