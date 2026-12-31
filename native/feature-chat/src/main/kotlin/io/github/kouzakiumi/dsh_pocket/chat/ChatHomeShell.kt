package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetHeader
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellFolders
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellNewChatsHint
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Existing rows survive transient failures. The host replaces the list when sign-in is required. */
enum class ChatHomeStatus { Loading, Ready, Failed, SignInRequired }

/** The shell's saved state. Read [workspaceId] to know where the list is scoped. */
@Stable
class ChatHomeShellState(query: String = "", workspaceId: String? = null) {
    val search = TextFieldState(query)

    /** The chosen workspace; null shows all conversations. */
    var workspaceId: String? by mutableStateOf(workspaceId)

    var filter: ChatHomeFilter by mutableStateOf(ChatHomeFilter.All)
    internal val seen = ChatHomeSeen()

    /** True while the list stands beside the chat, so a menu button has nothing to open. */
    var sidebarPersistent: Boolean by mutableStateOf(false)
        internal set

    // A Hive member opens a second ChatListRoute on the same login. Each back-stack
    // entry must consume only its own drawer return, even after its UI was disposed.
    // Don't retain a popped navigation entry or persist this across a login change.
    internal class DrawerVisit {
        var restore = false
        var closeRequested by mutableStateOf(false)
    }
    private val drawerVisits = java.util.WeakHashMap<Lifecycle, DrawerVisit>()
    private var activeVisit: DrawerVisit? = null

    internal fun drawerVisit(visit: Lifecycle) = drawerVisits.getOrPut(visit) { DrawerVisit() }

    fun rememberDrawerReturn(visit: Lifecycle) {
        val entry = drawerVisits[visit] ?: return
        if (activeVisit === entry && overlayVisible && !sidebarPersistent && !entry.closeRequested) {
            entry.restore = true
        }
    }

    internal fun resumeDrawer(entry: DrawerVisit): Boolean {
        activeVisit = entry
        return entry.restore.also { entry.restore = false }
    }

    internal var pickingWorkspace by mutableStateOf(false)
    fun dismissOverlay() {
        activeVisit?.let {
            it.restore = false
            if (overlayVisible) it.closeRequested = true
        }
        pickingWorkspace = false
    }

    var overlayVisible: Boolean by mutableStateOf(false)
        internal set

    var rightPanelVisible: Boolean by mutableStateOf(false)

    companion object {
        val Saver: Saver<ChatHomeShellState, Any> = listSaver(
            save = { listOf(it.search.text.toString(), it.workspaceId.orEmpty(), it.filter.name) },
            restore = { saved ->
                ChatHomeShellState(saved[0], saved[1].ifEmpty { null }).apply {
                    filter = ChatHomeFilter.entries.firstOrNull { it.name == saved.getOrNull(2) } ?: ChatHomeFilter.All
                }
            },
        )
    }
}

@Composable
fun rememberChatHomeShellState(): ChatHomeShellState =
    rememberSaveable(saver = ChatHomeShellState.Saver) { ChatHomeShellState() }

object ChatHomeTags {
    const val SessionList = "home-list"
    const val Sidebar = "home-sidebar"
    const val Search = "home-search"
    const val Workspace = "home-workspace"
    const val ManageWorkspaces = "home-manage-workspaces"
    const val NewChat = "home-new-chat"
    const val Settings = "home-settings"
    const val Library = "home-library"
    const val Host = "home-host"
    const val WebSwitch = "home-web-switch"
    const val HostDetails = "home-host-details"
    const val Features = "home-features"
    const val AddWorkspace = "home-add-workspace"
    const val EmptyContent = "home-empty-content"
    const val EngineBar = "home-engine-bar"
    const val EngineManage = "home-engine-manage"
    fun engine(backendId: String?) = "home-engine-" + (backendId ?: "dsh")
    fun engineTone(backendId: String) = "home-engine-tone-$backendId"
    fun filter(filter: ChatHomeFilter) = "home-filter-${filter.name}"
    fun session(id: String) = "home-session-$id"
}

internal val SidebarWidth = 320.dp

/**
 * The home frame: the conversation list beside [content] on wide windows, else in a modal
 * drawer that [content] opens with `openDrawer`. [content] keeps its state across the two.
 *
 * The shell only filters and reports choices. The caller loads data, switches sessions and
 * navigates. Apply `imePadding()` inside [content], not around the shell, so the keyboard does
 * not change the layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatHomeShell(
    sessions: List<SessionSummary>,
    labels: ChatHomeLabels,
    onOpenSession: (String) -> Unit,
    /** Gets the workspace the list is scoped to, if any. */
    onNewSession: (workspaceId: String?) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    state: ChatHomeShellState = rememberChatHomeShellState(),
    currentSessionId: String? = null,
    workspaces: List<Workspace> = emptyList(),
    pinnedIds: List<String> = emptyList(),
    archivedIds: Set<String> = emptySet(),
    pendingIds: Set<String> = emptySet(),
    /** A host reading board, if available, takes precedence over this login's local baseline. */
    unreadIds: Set<String>? = null,
    status: ChatHomeStatus = ChatHomeStatus.Ready,
    onRetry: () -> Unit = {},
    onSessionLongPress: ((SessionSummary) -> Unit)? = null,
    onManageWorkspaces: (() -> Unit)? = null,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    prefs: WorkspacePrefs = WorkspacePrefs(),
    /** When supplied, the caller validates the login and updates [ChatHomeShellState.workspaceId]. */
    onWorkspaceSelected: ((String?) -> Unit)? = null,
    hostLabel: String? = null,
    onSwitchHost: (() -> Unit)? = null,
    onOpenLibrary: (() -> Unit)? = null,
    webMode: Boolean = false,
    onSwitchWeb: (() -> Unit)? = null,
    onCalendar: (() -> Unit)? = null,
    todayPending: Boolean = false,
    onHostDetails: (() -> Unit)? = null,
    hostKind: String = "local",
    hostStatus: String? = null,
    onSettingsSearch: (() -> Unit)? = null,
    onOpenFeatures: (() -> Unit)? = null,
    onAddWorkspace: (() -> Unit)? = null,
    detailOpen: Boolean = false,
    collapseVersions: ((List<SessionSummary>) -> List<SessionSummary>)? = null,
    leading: (@Composable (closeDrawer: () -> Unit) -> Unit)? = null,
    drawerActions: ChatDrawerActions? = null,
    onShare: ((SessionSummary) -> Unit)? = null,
    onWorkspaceLongPress: ((Workspace) -> Unit)? = null,
    engineOptions: List<ChatEngineOption> = emptyList(),
    engineChosenId: String? = null,
    engineTones: Map<String, ChatEngineTone> = emptyMap(),
    engineChannelChip: (@Composable () -> Unit)? = null,
    onSelectEngine: ((String?) -> Unit)? = null,
    onManageEngines: (() -> Unit)? = null,
    agentSessions: ChatAgentDrawerSource? = null,
    content: @Composable (openDrawer: () -> Unit) -> Unit,
) {
    val drawer = rememberChatPanelSlide(state, true, SidebarWidth, fromStart = true)
    val visit = LocalLifecycleOwner.current.lifecycle
    val entry = remember(state, visit) { state.drawerVisit(visit) }
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    // Switching engines hides DSH controls. The login still owns pending archive writes and undo.
    val drawerOwner = key(state, drawerActions) {
        val lifetime = rememberCoroutineScope()
        remember { drawerActions?.let { DrawerSelection(it, lifetime) } }
    }
    val selection = drawerOwner.takeIf { engineChosenId == null }
    LaunchedEffect(drawerOwner, engineChosenId) {
        if (engineChosenId != null) {
            drawerOwner?.selected = null
            drawerOwner?.sheet = null
        }
    }
    // The compact drawer unmounts on close. Keep its history and scroll position in this
    // visit only, separate from the ordinary DSH list, and never load a hidden drawer.
    val agentList = agentSessions?.takeIf { it.backendId == engineChosenId }?.let { source ->
        key(state, source.owner, source.backendId, source.workspace) {
            rememberAgentDrawer(source, state.sidebarPersistent || state.overlayVisible)
        }
    }
    val ui = LocalHostUiConfig.current
    LaunchedEffect(state, ui.drawerFilter) {
        ChatHomeFilter.entries.firstOrNull { it.name.equals(ui.drawerFilter, true) }?.let { state.filter = it }
    }

    val openDrawer: () -> Unit = remember(state, drawer, focus) {
        {
            if (!state.sidebarPersistent) {
                focus.clearFocus()
                drawer.open()
            }
        }
    }
    val closeDrawer: () -> Unit = {
        entry.restore = false
        if (!state.sidebarPersistent) {
            focus.clearFocus()
            drawer.close()
        }
    }
    LaunchedEffect(entry, entry.closeRequested) {
        if (entry.closeRequested) {
            entry.closeRequested = false
            closeDrawer()
        }
    }
    // Track changes even when the compact panel isn't mounted. The shell state belongs
    // to this login; neither the baseline nor session IDs go through saved instance state.
    var localUnread by remember(state) { mutableStateOf(emptySet<String>()) }
    val seen = drawerActions?.seen ?: state.seen
    LaunchedEffect(seen, sessions, currentSessionId, status) {
        if (status == ChatHomeStatus.Ready) localUnread = seen.update(sessions, currentSessionId)
    }
    // A new search or scope starts at the top; restoring keeps the old position.
    LaunchedEffect(state, list) {
        snapshotFlow { Triple(state.search.text.toString(), state.workspaceId, state.filter) }
            .drop(1)
            .collect { list.scrollToItem(0) }
    }

    fun leave(action: (() -> Unit)?): (() -> Unit)? = action?.let {
        {
            closeDrawer()
            it()
        }
    }
    val sidebar: @Composable () -> Unit = {
        val hidden = selection?.hidden.orEmpty()
        val scoped = if (engineChosenId != null) emptyList() else remember(sessions, workspaces, state.workspaceId, archivedIds, hidden) {
            chatHomeRows(sessions, workspaces, state.workspaceId, archivedIds + hidden)
        }
        val saved = selection?.layout ?: ChatFolderLayout()
        val layout = when (ui.drawerSort) {
            "created" -> saved.copy(created = true)
            "activity" -> saved.copy(created = false)
            else -> saved
        }
        val index = remember(layout, pinnedIds, collapseVersions, drawerActions) {
            ChatFolderIndex(layout, pinnedIds) { drawerActions?.group(it) ?: it }
        }
        val created = drawerActions?.folders?.timestamps.orEmpty()
        LaunchedEffect(selection, scoped, layout.created, status) {
            if (layout.created && status == ChatHomeStatus.Ready) selection?.ensureCreated(scoped)
        }
        val unread = unreadIds ?: localUnread
        val attention = drawerActions?.attention.orEmpty()
        val waiting = remember(pendingIds, attention) { pendingIds + attention.keys }
        val query = if (onOpenLibrary == null) state.search.text.toString() else ""
        val groups = if (engineChosenId != null) emptyList() else remember(scoped, labels, now.atZone(zone).toLocalDate(), zone, query, index, layout,
            state.filter, waiting, unread, created, ui.drawerGroups, state.workspaceId) {
            scoped.sections(labels.untitled, now, zone, query, pinnedIds, state.filter, waiting, unread,
                layout, index, collapseVersions, state.workspaceId != null, created, ui.drawerGroups)
        }
        Sidebar(
            sessions = sessions,
            archivedIds = archivedIds,
            rows = scoped,
            selection = selection, receiptOwner = drawerOwner, index = index, pinnedIds = pinnedIds, onShare = onShare,
            groups = groups,
            labels = labels,
            state = state,
            list = list,
            workspaces = workspaces,
            prefs = prefs,
            onWorkspaceSelected = onWorkspaceSelected,
            currentSessionId = currentSessionId,
            pendingIds = waiting,
            unreadIds = unread,
            status = status,
            onRetry = onRetry,
            onOpenSession = {
                closeDrawer()
                onOpenSession(it)
            },
            onSessionLongPress = onSessionLongPress,
            onManageWorkspaces = leave(onManageWorkspaces),
            onNewSession = {
                if (engineChosenId == null) {
                    closeDrawer()
                    onNewSession(state.workspaceId)
                } else if (agentList?.startNew() == true) closeDrawer()
            },
            onOpenSettings = {
                closeDrawer()
                onOpenSettings()
            },
            hostLabel = hostLabel,
            // Picking the current host or dismissing its sheet leaves the drawer in place.
            onSwitchHost = onSwitchHost,
            // Search is a picker. Only a confirmed result dismisses the drawer.
            onOpenLibrary = onOpenLibrary?.let { open -> ({
                state.rememberDrawerReturn(visit)
                open()
            }) },
            webMode = webMode,
            onSwitchWeb = leave(onSwitchWeb),
            onCalendar = onCalendar, todayPending = todayPending,
            onHostDetails = leave(onHostDetails),
            hostKind = hostKind,
            hostStatus = hostStatus,
            onSettingsSearch = leave(onSettingsSearch),
            onOpenFeatures = leave(onOpenFeatures),
            onAddWorkspace = onAddWorkspace,
            onWorkspaceLongPress = onWorkspaceLongPress,
            engineOptions = engineOptions,
            engineChosenId = engineChosenId,
            agentList = agentList,
            engineTones = engineTones,
            engineChannelChip = engineChannelChip,
            onSelectEngine = onSelectEngine,
            onManageEngines = leave(onManageEngines),
            leading = leading.takeIf { state.filter == ChatHomeFilter.All && query.isBlank() },
            closeDrawer = closeDrawer,
        )
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val persistent = chatHomeSidebarFits(maxWidth.value, maxHeight.value, detailOpen)
        val density = LocalDensity.current
        LifecycleResumeEffect(state, drawer, entry) {
            if (state.resumeDrawer(entry)) {
                if (!persistent && !entry.closeRequested && !drawer.visible) drawer.open()
            }
            onPauseOrDispose {}
        }
        val drawerVisible = drawer.visible
        SideEffect {
            state.sidebarPersistent = persistent
            state.overlayVisible = !persistent && drawerVisible
        }
        var previousLayout by remember { mutableStateOf(persistent to density.density) }
        LaunchedEffect(persistent, density.density) {
            val layout = persistent to density.density
            if (previousLayout != layout) drawer.dismiss()
            previousLayout = layout
        }
        // Keep the editor at the same composition position on both sides of the
        // breakpoint. Moving it between subcompositions can invalidate the slot table.
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize().then(ChatPanelGesture(drawer, !persistent && !state.rightPanelVisible))) {
                if (persistent) {
                    Surface(
                        Modifier.width(SidebarWidth).fillMaxHeight(),
                        color = DshThemeTokens.surfaces.sheet.fallbackFill,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Box(Modifier.windowInsetsPadding(
                            WindowInsets.systemBars.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
                        )) { sidebar() }
                    }
                    VerticalDivider()
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    content(openDrawer)
                    if (!persistent && !drawerVisible) drawerOwner?.notice?.let { receipt ->
                        DrawerReceipt(receipt, drawerOwner, Modifier.align(Alignment.BottomCenter).imePadding().padding(16.dp))
                    }
                }
            }
            if (!persistent) ChatPanelLayer(drawer, labels.close, "session-drawer-layer", "session-drawer-panel") {
                Box(Modifier.windowInsetsPadding(
                    WindowInsets.systemBars.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
                )) { sidebar() }
            }
        }
        BackHandler(enabled = selection?.selected != null) { selection?.selected = null }
    }
}

@Composable
private fun Sidebar(
    sessions: List<SessionSummary>,
    archivedIds: Set<String>,
    rows: List<SessionSummary>,
    groups: List<ChatHomeGroup>,
    selection: DrawerSelection?,
    receiptOwner: DrawerSelection?,
    index: ChatFolderIndex,
    pinnedIds: List<String>,
    onShare: ((SessionSummary) -> Unit)?,
    labels: ChatHomeLabels,
    state: ChatHomeShellState,
    list: LazyListState,
    workspaces: List<Workspace>,
    prefs: WorkspacePrefs,
    onWorkspaceSelected: ((String?) -> Unit)?,
    currentSessionId: String?,
    pendingIds: Set<String>,
    unreadIds: Set<String>,
    status: ChatHomeStatus,
    onRetry: () -> Unit,
    onOpenSession: (String) -> Unit,
    onSessionLongPress: ((SessionSummary) -> Unit)?,
    onManageWorkspaces: (() -> Unit)?,
    onNewSession: () -> Unit,
    onOpenSettings: () -> Unit,
    hostLabel: String?,
    onSwitchHost: (() -> Unit)?,
    onOpenLibrary: (() -> Unit)?,
    webMode: Boolean,
    onSwitchWeb: (() -> Unit)?,
    onCalendar: (() -> Unit)?, todayPending: Boolean,
    onHostDetails: (() -> Unit)?,
    hostKind: String,
    hostStatus: String?,
    onSettingsSearch: (() -> Unit)?,
    onOpenFeatures: (() -> Unit)?,
    onAddWorkspace: (() -> Unit)?,
    onWorkspaceLongPress: ((Workspace) -> Unit)?,
    engineOptions: List<ChatEngineOption>,
    engineChosenId: String?,
    agentList: AgentDrawerList?,
    engineTones: Map<String, ChatEngineTone>,
    engineChannelChip: (@Composable () -> Unit)?,
    onSelectEngine: ((String?) -> Unit)?,
    onManageEngines: (() -> Unit)?,
    leading: (@Composable (closeDrawer: () -> Unit) -> Unit)?,
    closeDrawer: () -> Unit,
) {
    var pickingWorkspace by state::pickingWorkspace
    val agentSearch = remember(engineChosenId, state.workspaceId, agentList?.source?.owner) { TextFieldState() }
    val selecting = selection?.selected != null
    val visibleIds = remember(groups) { groups.selectableIds() }
    val workspaceBar = workspaces.isNotEmpty() || state.workspaceId != null || onManageWorkspaces != null || onAddWorkspace != null
    val s = selection?.s
    val recovery = if (engineChosenId == null && selection != null && !selecting && status == ChatHomeStatus.Ready) {
        val source = selection.actions.autoResume
        if (source == null) null else key(source) {
            rememberAutoResumeBanner(source, selection.s, selection.actions::current, onOpenSession)
        }
    } else null
    if (selection != null) DrawerSheets(selection, index, rows, pinnedIds,
        onSessionLongPress, onShare, onOpenLibrary, closeDrawer)
    if (pickingWorkspace) {
        ChatHomeWorkspaceSheet(
            workspaces, labels, prefs, state.workspaceId, onDismiss = { pickingWorkspace = false },
            onSelected = { id ->
                if (onWorkspaceSelected == null) state.workspaceId = id else onWorkspaceSelected(id)
            },
            onAdd = onAddWorkspace, onManage = onManageWorkspaces, sessions = sessions, archivedIds = archivedIds,
            local = hostKind == "local", onWorkspaceLongPress = onWorkspaceLongPress,
        )
    }
    val header: @Composable () -> Unit = {
        if (selecting && selection != null) DrawerSelectionTop(selection, visibleIds)
        else DrawerBrand(labels, if (engineChosenId == null) status == ChatHomeStatus.Ready else agentList?.canCreate == true,
            onNewSession,
            webMode, onSwitchWeb, onCalendar, todayPending)
        recovery?.invoke()
        if (engineChosenId != null) {
            SearchField(agentSearch, labels)
        } else if (onOpenLibrary != null) {
            Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 40.dp).drawerPill(40f)
                    .clickable(role = Role.Button, onClick = onOpenLibrary).testTag(ChatHomeTags.Library)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatGlyph(0xe03a, size = 20, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(labels.search, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
                if (!workspaceBar && selection != null) DrawerOptionsKey(selection)
            }
        } else SearchField(state.search, labels)
        if (engineOptions.isNotEmpty()) {
            AgentEngineBar(
                options = engineOptions, chosenId = engineChosenId, tones = engineTones, labels = labels,
                channelChip = engineChannelChip,
                onSelect = { id -> if (onSelectEngine != null) onSelectEngine(id) },
                onManage = onManageEngines,
            )
        }
        if (workspaceBar) {
            val workspace = workspaces.firstOrNull { it.workspaceId == state.workspaceId }
            val title = if (state.workspaceId == null) labels.allChats
                else workspace?.drawerTitle(labels.defaultWorkspace) ?: labels.workspace
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f, fill = false).height(36.dp).clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button) { pickingWorkspace = true }.testTag(ChatHomeTags.Workspace)
                    .semantics { contentDescription = labels.switchWorkspace(title) }.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChatGlyph(if (state.workspaceId == null) 0xe0c5 else 0xe089, size = 18,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(title, Modifier.weight(1f, fill = false).padding(start = 8.dp, end = 2.dp),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ChatGlyph(0xe007, size = 18, color = DshThemeTokens.colors.textTertiary)
            }
                if (selection != null) DrawerOptionsKey(selection)
            }
        }
        if (engineChosenId == null && (rows.isNotEmpty() || state.filter != ChatHomeFilter.All)) {
            val pending = remember(rows, pendingIds) { rows.count { it.sessionId in pendingIds } }
            val unread = remember(rows, unreadIds) { rows.count { it.sessionId in unreadIds } }
            Row(
                Modifier.fillMaxWidth().preferHorizontalChild().horizontalScroll(rememberScrollState())
                    .padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                for (filter in ChatHomeFilter.entries) {
                    val label = when (filter) {
                        ChatHomeFilter.All -> labels.all
                        ChatHomeFilter.Running -> labels.running
                        ChatHomeFilter.Pending -> if (pending == 0) labels.pending else "${labels.pending} $pending"
                        ChatHomeFilter.Unread -> if (unread == 0) labels.unread else "${labels.unread} $unread"
                    }
                    DrawerCapsule(label, filter == state.filter, Modifier.testTag(ChatHomeTags.filter(filter))
                        .semantics { contentDescription = labels.filterLabel(label) }) { state.filter = filter }
                }
            }
        }
        if (engineChosenId == null && status == ChatHomeStatus.Failed) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(labels.loadFailed, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                TextButton(onRetry) { Text(labels.retry) }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().imePadding().testTag(ChatHomeTags.Sidebar)) {
        // The identity bar stays reachable. In landscape and split screen the header
        // scrolls with the rows, so a large font can't squeeze the list to zero.
        val compact = maxHeight < 480.dp || recovery != null &&
            (maxHeight < 660.dp || LocalDensity.current.fontScale > 1.2f)
        var footerHeight by remember { mutableStateOf(0) }
        Column(Modifier.fillMaxSize()) {
            if (!compact) header()
            val listArea = Modifier.fillMaxWidth().weight(1f)
            if (engineChosenId != null) {
                key(agentList?.cache, engineChosenId) {
                    AgentSessionList(agentList, engineOptions.firstOrNull { it.backendId == engineChosenId }?.label ?: engineChosenId,
                        labels, listArea, if (compact) header else null, closeDrawer, agentSearch.text.toString().trim())
                }
            } else LazyColumn(listArea.testTag(ChatHomeTags.SessionList), state = list) {
                if (compact) item(key = "home-controls") { Column { header() } }
                if (leading != null && !selecting) item(key = "home-leading") { leading(closeDrawer) }
                var foldersShown = false
                for (group in groups) {
                    val folder = group.folder
                    if (folder != null && selection != null) {
                        if (!foldersShown) item(key = "section-folders") { SectionTitle(selection.s.shellFolders) }
                        foldersShown = true
                        item(key = "folder-${folder.id}") { DrawerFolderRow(folder, group.sessions.size, selection) }
                        if (folder.collapsed) continue
                    } else sectionTitle(group.section, labels)?.let { title ->
                        item(key = "section-${group.section.name}") { SectionTitle(title) }
                    }
                    items(group.sessions, key = { "session-${it.sessionId}" }) { session ->
                        SessionRow(
                            session = session,
                            labels = labels,
                            current = currentSessionId != null && index.group(session.sessionId) == index.group(currentSessionId),
                            indented = folder != null,
                            pinned = folder != null && index.group(session.sessionId) in index.pinned,
                            checked = selection?.selected?.contains(session.sessionId),
                            pending = if (session.sessionId in pendingIds)
                                selection?.actions?.attention?.get(session.sessionId) ?: labels.pending else null,
                            unread = session.sessionId in unreadIds,
                            onClick = {
                                if (selecting) selection?.choose(session.sessionId) else onOpenSession(session.sessionId)
                            },
                            onLongClick = if (selection == null) onSessionLongPress?.let { action -> { action(session) } }
                            else ({
                                if (selecting) selection.choose(session.sessionId)
                                else if (selection.live() && !selection.busy) selection.sheet = DrawerSheet.Session(session)
                            }),
                        )
                    }
                }
                if (groups.isEmpty() && leading == null) item(key = "home-empty") {
                    val area = if (compact) Modifier.fillMaxWidth() else Modifier.fillParentMaxSize()
                    val spec = drawerEmptySpec(state.filter)
                    val generalAlignment = BiasAlignment(0f, spec.centerBiasY)
                    Box(
                        area,
                        contentAlignment = when {
                            status != ChatHomeStatus.Ready -> Alignment.Center
                            spec.topPaddingDp != null -> Alignment.TopCenter
                            else -> generalAlignment
                        },
                    ) {
                        val placement = Modifier.let { base ->
                            val top = spec.topPaddingDp
                            if (status == ChatHomeStatus.Ready && top != null) base.padding(top = top.dp) else base
                        }.testTag(ChatHomeTags.EmptyContent)
                        when (status) {
                            ChatHomeStatus.Loading -> Column(
                                Modifier.padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                Text(labels.loading, style = MaterialTheme.typography.bodySmall)
                            }
                            ChatHomeStatus.Ready -> when {
                                state.search.text.isNotBlank() ->
                                    EmptyList(labels.noMatches, labels.noMatchesHint, 0xe06f, placement)
                                state.filter == ChatHomeFilter.Running -> EmptyList(labels.noRunning, null, 0xe06b, placement)
                                state.filter == ChatHomeFilter.Pending -> EmptyList(labels.noPending, null, 0xe042, placement)
                                state.filter == ChatHomeFilter.Unread -> EmptyList(labels.noUnread, null, 0xe050, placement)
                                state.workspaceId != null ->
                                    EmptyList(labels.workspaceEmpty, labels.workspaceEmptyHint, 0xe089, placement)
                                else -> EmptyList(labels.noChats, s?.shellNewChatsHint, 0xe0ca, placement)
                            }
                            else -> Unit
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().onSizeChanged { footerHeight = it.height }) {
                if (selection != null && selecting) DrawerSelectionBottom(selection, index, rows, pinnedIds)
                else DrawerIdentityBar(labels, hostLabel, hostKind, hostStatus, onHostDetails, onSwitchHost,
                    onOpenFeatures, onOpenSettings, onSettingsSearch)
            }
        }
        receiptOwner?.notice?.let { item ->
            val bottom = with(LocalDensity.current) { footerHeight.toDp() } + 8.dp
            DrawerReceipt(item, receiptOwner, Modifier.align(Alignment.BottomCenter)
                .padding(start = 10.dp, end = 10.dp, bottom = bottom))
        }
    }
}

@Composable
private fun Modifier.drawerPill(height: Float): Modifier {
    val style = DshThemeTokens.style
    val shape = DshShapeTokens.cornerShape(style.scaleRadius(height / 2f), style = style.shapes.cornerStyle)
    val pill = DshThemeTokens.surfaces.pill
    return clip(shape).background(pill.fill).border(style.borderWidth, pill.hairline, shape)
}

@Composable
private fun DrawerBrand(labels: ChatHomeLabels, enabled: Boolean, onNewSession: () -> Unit,
                        webMode: Boolean, onSwitchWeb: (() -> Unit)?, onCalendar: (() -> Unit)?, todayPending: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 4.dp)) {
        val style = MaterialTheme.typography.labelLarge
        val measurer = rememberTextMeasurer()
        val width = measurer.measure(labels.newChat, style, maxLines = 1).size.width
        val compact = with(LocalDensity.current) { width.toDp() } + 51.dp +
            (if (onSwitchWeb == null) 0.dp else 44.dp) > maxWidth
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).padding(end = 8.dp).semantics { heading() }
                    .then(if (onCalendar == null) Modifier else Modifier.testTag("home-calendar")
                        .clickable(role = Role.Button, onClick = onCalendar).heightIn(min = 40.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage("file:///android_asset/pocket/umi.png", null, Modifier.size(23.dp))
                Text(labels.brand, Modifier.weight(1f, fill = false).padding(start = 6.dp),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (todayPending) Box(Modifier.padding(start = 4.dp).size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape))
            }
            val skin = DshThemeTokens.style
            if (onSwitchWeb != null) {
                Box(Modifier.size(36.dp).drawerPill(36f).clickable(role = Role.Button, onClick = onSwitchWeb)
                    .testTag(ChatHomeTags.WebSwitch), contentAlignment = Alignment.Center) {
                    ChatGlyph(0xe07c, if (webMode) labels.switchToNative else labels.switchToWeb, 22)
                }
                Spacer(Modifier.width(8.dp))
            }
            Button(
                onNewSession, Modifier.testTag(ChatHomeTags.NewChat).heightIn(min = 36.dp),
                enabled = enabled,
                shape = DshShapeTokens.cornerShape(skin.scaleRadius(18f), style = skin.shapes.cornerStyle),
                contentPadding = if (compact) PaddingValues(8.dp) else PaddingValues(start = 12.dp, end = 15.dp),
            ) {
                ChatGlyph(0xe03f, if (compact) labels.newChat else null, 20, androidx.compose.material3.LocalContentColor.current)
                if (!compact) Text(labels.newChat, Modifier.padding(start = 4.dp), style = style, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Modifier.drawerChoice(active: Boolean, height: Float, animate: Boolean = false): Modifier {
    val colors = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val shape = style.pillShape(height)
    val pill = DshThemeTokens.surfaces.pill
    val fill = if (active) colors.primaryContainer else pill.fill
    val rim = if (active) colors.primary.copy(alpha = .55f) else pill.hairline
    val background = if (animate) animateColorAsState(
        fill, tween(160, easing = DrawerStandardEasing), label = "engine-capsule",
    ) else null
    return clip(shape).drawBehind { drawRect(background?.value ?: fill) }
        .border(style.borderWidth, rim, shape)
}

@Composable
internal fun DrawerCapsule(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.heightIn(min = 28.dp).drawerChoice(active, 28f)
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .semantics { selected = active }.padding(horizontal = 14.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 20.sp),
            color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant, maxLines = 1)
    }
}

internal val DrawerStandardEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)

/** agent_engine_bar.dart: the cached signInMissing flag must never redirect a drawer tap to login. */
@Composable
private fun AgentEngineBar(
    options: List<ChatEngineOption>, chosenId: String?, tones: Map<String, ChatEngineTone>, labels: ChatHomeLabels,
    channelChip: (@Composable () -> Unit)?, onSelect: (String?) -> Unit, onManage: (() -> Unit)?,
) {
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, bottom = 6.dp)
            .testTag(ChatHomeTags.EngineBar),
    ) {
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            // Keep the route back to the DSH draft reachable when a long CLI label,
            // a status dot or larger type makes the rest of the strip scroll.
            options.firstOrNull { it.backendId == null }?.let { dsh ->
                EngineCapsule(option = dsh, selected = chosenId == null, modifier = Modifier,
                    tone = null, onClick = { onSelect(null) })
                Spacer(Modifier.width(6.dp))
            }
            Row(
                Modifier.weight(1f).preferHorizontalChild().horizontalScroll(scroll),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (option in options) if (option.backendId != null) key(option.backendId) {
                    val id = option.backendId
                    val selected = chosenId == id
                    // Reveal a restored or newly selected engine once. A live status update must
                    // not pull the strip back while the user is browsing the other engines.
                    val reveal = if (selected) {
                        val requester = remember { BringIntoViewRequester() }
                        LaunchedEffect(requester) {
                            withFrameNanos { }
                            if (!scroll.isScrollInProgress) requester.bringIntoView()
                        }
                        Modifier.bringIntoViewRequester(requester)
                    } else Modifier
                    EngineCapsule(
                        option = option, selected = selected, modifier = reveal,
                        tone = tones[id],
                        onClick = { onSelect(id) },
                    )
                }
            }
            if (onManage != null) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onManage)
                        .testTag(ChatHomeTags.EngineManage)
                        .semantics { contentDescription = labels.manageAgents },
                    contentAlignment = Alignment.Center,
                ) {
                    ChatGlyph(0xe03b, size = 18, color = DshThemeTokens.colors.textTertiary)
                }
            }
        }
        if (channelChip != null) {
            Box(Modifier.padding(top = 6.dp)) { channelChip() }
        }
    }
}

@Composable
private fun EngineCapsule(
    option: ChatEngineOption, selected: Boolean, modifier: Modifier, tone: ChatEngineTone?, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val prefs = LocalChatPreferences.current
    val animate = prefs.animations && systemMotionAllowed()
    val feedback = LocalDshFeedback.current
    val interactions = remember { MutableInteractionSource() }
    val ink = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    val press = if (animate) enginePressScale(interactions, prefs.motion.fluid) else null
    Row(
        modifier.heightIn(min = 32.dp).graphicsLayer {
            scaleX = press?.value ?: 1f
            scaleY = scaleX
        }.drawerChoice(selected, 32f, animate)
            .selectable(selected, interactionSource = interactions, indication = null, role = Role.Button) {
                if (!selected) {
                    feedback.emit(DshBeat.Tick)
                    onClick()
                }
            }.testTag(ChatHomeTags.engine(option.backendId))
            .padding(horizontal = 11.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAgentMark(option.iconId, option.label, size = 15, tint = ink)
        Spacer(Modifier.width(6.dp))
        Text(
            option.label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 20.sp),
            color = ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (tone != null && option.backendId != null) {
            val busy = tone == ChatEngineTone.Busy
            val dot = if (busy) colors.primary else DshThemeTokens.colors.warning
            val tint = if (animate) animateColorAsState(
                dot, tween(240, easing = DrawerStandardEasing), label = "engine-dot",
            ) else null
            ChatStatusDot(
                busy, tint?.value ?: dot,
                Modifier.padding(start = 6.dp).size(6.dp).testTag(ChatHomeTags.engineTone(option.backendId)),
            )
        }
    }
}

@Composable
private fun enginePressScale(interactions: MutableInteractionSource, fluid: Boolean): State<Float> {
    var pressed by remember(interactions) { mutableStateOf(false) }
    // Scrollable selectable delays the press until scrolling loses. A quick tap can emit
    // Press and Release together, so keep the visible feedback for Flutter's 90 ms minimum.
    LaunchedEffect(interactions) {
        var shownAt = 0L
        interactions.interactions.filterIsInstance<PressInteraction>().collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> {
                    shownAt = android.os.SystemClock.uptimeMillis()
                    pressed = true
                }
                is PressInteraction.Release -> {
                    delay((shownAt + 90L - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
                    pressed = false
                }
                is PressInteraction.Cancel -> pressed = false
                else -> Unit
            }
        }
    }
    // Stiffness is (2π / duration)², with Flutter's 150 ms press and 320 ms fluid release.
    return animateFloatAsState(
        targetValue = if (pressed) .97f else 1f,
        animationSpec = if (fluid && !pressed) spring(dampingRatio = .55f, stiffness = 386f)
            else spring(dampingRatio = 1f, stiffness = 1755f),
        visibilityThreshold = .0001f,
        label = "engine-press",
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerIdentityBar(
    labels: ChatHomeLabels, hostLabel: String?, hostKind: String, hostStatus: String?,
    onHostDetails: (() -> Unit)?, onSwitchHost: (() -> Unit)?, onOpenFeatures: (() -> Unit)?,
    onOpenSettings: () -> Unit, onSettingsSearch: (() -> Unit)?,
) {
    val colors = DshThemeTokens.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onSwitchHost != null) {
            val (glyph, tint) = when (hostKind) {
                "local" -> 0xe07a to 0
                "ssh" -> 0xe04d to 6
                else -> 0xe079 to 1
            }
            val details = if (hostKind == "local") labels.hostDetails else labels.networkDetails
            val action = if (onHostDetails == null) Modifier else Modifier
                .clickable(role = Role.Button, onClick = onHostDetails).testTag(ChatHomeTags.HostDetails)
            Box(Modifier.padding(start = 6.dp).size(44.dp).clip(CircleShape).then(action),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).background(colors.identity[tint], CircleShape), contentAlignment = Alignment.Center) {
                    ChatGlyph(glyph, if (onHostDetails == null) null else details, 19, colors.onIdentity[tint])
                }
            }
            Row(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button, onClickLabel = labels.switchHost, onClick = onSwitchHost)
                    .testTag(ChatHomeTags.Host).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(hostLabel?.takeIf { it.isNotBlank() } ?: labels.switchHost,
                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!hostStatus.isNullOrBlank()) Row(
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(6.dp).background(colors.success, CircleShape))
                        Text(hostStatus, color = colors.textTertiary, style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                ChatGlyph(0xe009, size = 18, color = colors.textTertiary)
            }
        } else Spacer(Modifier.weight(1f))
        if (onOpenFeatures != null) {
            Box(Modifier.size(44.dp).drawerPill(44f).clickable(role = Role.Button, onClick = onOpenFeatures)
                .testTag(ChatHomeTags.Features), contentAlignment = Alignment.Center) {
                ChatGlyph(0xe00c, labels.features)
            }
            Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.size(44.dp).drawerPill(44f)
            .combinedClickable(role = Role.Button, onClick = onOpenSettings, onLongClick = onSettingsSearch)
            .testTag(ChatHomeTags.Settings), contentAlignment = Alignment.Center) {
            ChatGlyph(0xe03c, labels.settings)
        }
    }
}

private fun sectionTitle(section: ChatHomeSection, labels: ChatHomeLabels): String? = when (section) {
    ChatHomeSection.Pinned -> labels.pinned
    ChatHomeSection.Today -> labels.today
    ChatHomeSection.Yesterday -> labels.yesterday
    ChatHomeSection.ThisWeek -> labels.thisWeek
    ChatHomeSection.Earlier -> labels.earlier
    ChatHomeSection.Results, ChatHomeSection.Folders -> null
}

@Composable
private fun SearchField(
    search: TextFieldState, labels: ChatHomeLabels, tag: String = ChatHomeTags.Search, hint: String = labels.search,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .heightIn(min = 48.dp)
            .background(colors.surfaceContainerHigh, DshThemeTokens.style.cardShape())
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface)
        BasicTextField(
            state = search,
            modifier = Modifier
                .weight(1f)
                .testTag(tag)
                .semantics { contentDescription = hint },
            textStyle = textStyle,
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.primary),
            decorator = TextFieldDecorator { inner ->
                Box {
                    if (search.text.isEmpty()) {
                        Text(
                            hint,
                            style = textStyle.copy(color = DshThemeTokens.colors.textTertiary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        if (search.text.isNotEmpty()) {
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button) { search.clearText() }
                    .semantics { contentDescription = labels.clearSearch },
                contentAlignment = Alignment.Center,
            ) {
                ChatGlyph(0xe002, size = 16)
            }
        }
    }
}

/** Present above the drawer, Agent and Hive. Only the list owns vertical drags. */
@Composable
private fun WorkspacePickerPage(
    labels: ChatHomeLabels, close: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize().testTag("home-workspace-picker")) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = DshSpace.floatingWidth).fillMaxSize()) {
                    DshSheetHeader(labels.workspace, closeContentDescription = labels.close, onClose = close)
                    content()
                }
            }
        }
    }
}

/** Shared by the drawer and new-chat workspace button. Selection belongs to the caller's login. */
@Composable
fun ChatHomeWorkspaceSheet(
    workspaces: List<Workspace>,
    labels: ChatHomeLabels,
    prefs: WorkspacePrefs,
    selectedId: String?,
    onDismiss: () -> Unit,
    onSelected: (String?) -> Unit,
    onAdd: (() -> Unit)? = null,
    onManage: (() -> Unit)? = null,
    sessions: List<SessionSummary> = emptyList(),
    archivedIds: Set<String> = emptySet(),
    local: Boolean = false,
    onWorkspaceLongPress: ((Workspace) -> Unit)? = null,
) {
    val search = remember { TextFieldState() }
    val query = search.text.toString().trim()
    val searchable = workspaces.size >= 5 || search.text.isNotEmpty()
    fun displayPath(path: String) = drawerPath(path, local, labels.phoneStorage, labels.phonePath)
    val sections = remember(workspaces, prefs, labels, query, local) {
        workspaceSections(workspaces, prefs, labels.pinned, labels.other, query,
            titleOf = { it.drawerTitle(labels.defaultWorkspace) }, pathOf = ::displayPath)
    }
    val listed = remember(sessions, archivedIds) {
        sessions.asSequence().filterNot { it.isSubagent || it.blank || it.sessionId in archivedIds }
            .map { it.sessionId }.toHashSet()
    }
    // Ignore events from a previous workspace snapshot, including a row whose ID got reused.
    val scope = key(workspaces) { rememberCoroutineScope() }
    var dismissed by remember { mutableStateOf(false) }
    fun finish(action: () -> Unit = {}) {
        if (dismissed || !scope.isActive) return
        dismissed = true
        action()
        onDismiss()
    }
    val list = rememberLazyListState()
    LaunchedEffect(list, query) { list.scrollToItem(0) }
    WorkspacePickerPage(labels, close = { finish() }) {
        if (searchable) SearchField(search, labels, "home-workspace-search", labels.workspace)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).testTag("home-workspace-options"),
            state = list, contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            if (query.isEmpty()) {
                item(key = "all") {
                    DshSheetGroup(Modifier.padding(bottom = 12.dp)) {
                        WorkspaceChoice(labels.allChats, 0xe0c5, "home-workspace-all", selectedId == null,
                            count = listed.size) { finish { onSelected(null) } }
                    }
                }
            } else if (sections.isEmpty()) item(key = "no-matches") {
                EmptyList(labels.noResults, null, 0xe06f)
            }
            for ((index, section) in sections.withIndex()) {
                section.title?.let { title ->
                    item(key = "section-$index") {
                        Text(
                            title, Modifier.padding(start = DshSheetGutter + 8.dp, end = DshSheetGutter, bottom = 8.dp)
                                .testTag("home-workspace-section-$index").semantics { heading() },
                            style = MaterialTheme.typography.titleSmall, color = DshThemeTokens.colors.textTertiary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                itemsIndexed(section.rows, key = { _, row -> "workspace-${row.workspaceId}" }) { position, workspace ->
                    val count = remember(workspace.sessionIds, listed) { workspace.sessionIds.toSet().count { it in listed } }
                    val path = displayPath(workspace.path)
                    val style = DshThemeTokens.style
                    val top = if (position == 0) style.groupRadius else 0f
                    val last = position == section.rows.lastIndex
                    val bottom = if (last) style.groupRadius else 0f
                    val surfaces = DshThemeTokens.surfaces
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter).padding(bottom = if (last) 12.dp else 0.dp),
                        shape = DshShapeTokens.cornerShape(top, top, bottom, bottom, style.shapes.cornerStyle),
                        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
                    ) {
                        WorkspaceChoice(
                            workspace.drawerTitle(labels.defaultWorkspace), 0xe089, "home-workspace-${workspace.workspaceId}",
                            selectedId == workspace.workspaceId, path, count,
                            onLongPress = onWorkspaceLongPress?.let { open ->
                                { if (!dismissed && scope.isActive) open(workspace) }
                            },
                        ) { finish { onSelected(workspace.workspaceId) } }
                    }
                }
            }
            if (onAdd != null || onManage != null) item(key = "actions") {
                DshSheetGroup {
                    if (onAdd != null) {
                        WorkspaceChoice(labels.addWorkspace, 0xe040, ChatHomeTags.AddWorkspace) { finish(onAdd) }
                    }
                    if (onManage != null && (workspaces.isNotEmpty() || onAdd == null)) {
                        WorkspaceChoice(labels.manageWorkspaces, 0xe03b, ChatHomeTags.ManageWorkspaces,
                            chevron = true) { finish(onManage) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceChoice(
    title: String, glyph: Int, tag: String, current: Boolean = false, hint: String? = null,
    count: Int? = null, chevron: Boolean = false, onLongPress: (() -> Unit)? = null, pick: () -> Unit,
) {
    val muted = DshThemeTokens.colors.textTertiary
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (hint == null) 56.dp else 72.dp)
            .combinedClickable(role = Role.Button, onClick = pick, onLongClick = onLongPress)
            .testTag(tag).semantics { selected = current }.padding(start = 20.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatGlyph(glyph, size = 22, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!hint.isNullOrBlank()) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (count != null && count > 0) Text(count.toString(), Modifier.padding(end = 14.dp),
            style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1)
        when {
            current -> ChatGlyph(0xe02f, size = 20, color = MaterialTheme.colorScheme.primary)
            chevron -> ChatGlyph(0xe006, size = 20, color = muted)
            count != null -> Spacer(Modifier.width(20.dp))
        }
    }
}

@Composable
internal fun SectionTitle(title: String) {
    Text(
        title,
        modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = DshThemeTokens.colors.textTertiary,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    session: SessionSummary,
    labels: ChatHomeLabels,
    current: Boolean,
    indented: Boolean,
    pinned: Boolean,
    checked: Boolean?,
    pending: String?,
    unread: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val fill = colors.primary.copy(alpha = if (DshThemeTokens.isDark) 0.18f else 0.09f)
    var row = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp)
        .heightIn(min = 44.dp).clip(MaterialTheme.shapes.medium)
    if (checked ?: current) row = row.background(fill)
    row = row
        .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
        .testTag(ChatHomeTags.session(session.sessionId))
        .semantics {
            selected = checked ?: current
            if (checked != null) toggleableState = ToggleableState(checked)
        }
        .padding(horizontal = 10.dp, vertical = 8.dp)
    Row(row, verticalAlignment = Alignment.CenterVertically) {
        if (indented) Spacer(Modifier.width(30.dp))
        if (checked != null) {
            Box(Modifier.size(20.dp).then(if (checked) Modifier.background(colors.onSurface, CircleShape)
                else Modifier.border(1.5.dp, colors.onSurface.copy(alpha = .4f), CircleShape)),
                contentAlignment = Alignment.Center) {
                if (checked) ChatGlyph(0xe02f, size = 14, color = colors.surface)
            }
            Spacer(Modifier.width(10.dp))
        }
        Text(
            labels.showTitle(chatHomeTitle(session, labels.untitled)),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp,
                fontWeight = if (current && checked == null) FontWeight.SemiBold else FontWeight.Normal),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (pinned) {
            Spacer(Modifier.width(8.dp))
            ChatGlyph(0xe046, labels.pinned, size = 14, color = DshThemeTokens.colors.textTertiary)
        }
        // One mark: something to confirm outranks a running turn, which outranks unread.
        if (pending != null) {
            Text(pending, modifier = Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium,
                color = DshThemeTokens.colors.warning, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else if (session.running || unread) {
            ChatStatusDot(session.running, if (session.running) colors.primary else colors.onSurfaceVariant,
                Modifier.padding(start = 10.dp).size(7.dp)
                    .semantics { contentDescription = if (session.running) labels.running else labels.unread })
        }
    }
}

@Composable
fun ChatStatusDot(busy: Boolean, color: Color, modifier: Modifier) {
    val pulse = if (busy && LocalChatPreferences.current.animations && systemMotionAllowed()) {
        rememberInfiniteTransition(label = "running").animateFloat(
            initialValue = 1f, targetValue = .35f,
            animationSpec = infiniteRepeatable(tween(1200, easing = DrawerStandardEasing), RepeatMode.Reverse),
            label = "running-dot",
        )
    } else null
    Box(modifier.graphicsLayer { alpha = pulse?.value ?: 1f }.background(color, CircleShape))
}

@Composable
private fun EmptyList(title: String, hint: String?, glyph: Int, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(48.dp).drawerPill(48f), contentAlignment = Alignment.Center) {
            ChatGlyph(glyph, size = 24, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        if (hint != null) {
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
