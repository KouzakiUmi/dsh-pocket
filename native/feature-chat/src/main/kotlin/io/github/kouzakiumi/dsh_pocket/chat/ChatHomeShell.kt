package io.github.kouzakiumi.dsh_pocket.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.drop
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

    /** True while the list stands beside the chat, so a menu button has nothing to open. */
    var sidebarPersistent: Boolean by mutableStateOf(false)
        internal set

    companion object {
        val Saver: Saver<ChatHomeShellState, Any> = listSaver(
            save = { listOf(it.search.text.toString(), it.workspaceId.orEmpty()) },
            restore = { ChatHomeShellState(it[0], it[1].ifEmpty { null }) },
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
    fun session(id: String) = "home-session-$id"
}

private val SidebarWidth = 320.dp

/**
 * The home frame: the conversation list beside [content] on wide windows, else in a modal
 * drawer that [content] opens with `openDrawer`. [content] keeps its state across the two.
 *
 * The shell only filters and reports choices. The caller loads data, switches sessions and
 * navigates. Apply `imePadding()` inside [content], not around the shell, so the keyboard does
 * not change the layout.
 */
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
    unreadIds: Set<String> = emptySet(),
    status: ChatHomeStatus = ChatHomeStatus.Ready,
    onRetry: () -> Unit = {},
    onSessionLongPress: ((SessionSummary) -> Unit)? = null,
    onManageWorkspaces: (() -> Unit)? = null,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    prefs: WorkspacePrefs = WorkspacePrefs(),
    /** When supplied, the caller validates the login and updates [ChatHomeShellState.workspaceId]. */
    onWorkspaceSelected: ((String?) -> Unit)? = null,
    content: @Composable (openDrawer: () -> Unit) -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    val openDrawer: () -> Unit = remember(state, drawer, scope, focus) {
        {
            if (!state.sidebarPersistent) {
                focus.clearFocus()
                scope.launch { drawer.open() }
            }
        }
    }
    val closeDrawer: () -> Unit = {
        if (!state.sidebarPersistent) {
            focus.clearFocus()
            scope.launch { drawer.close() }
        }
    }
    // A new search or scope starts at the top; restoring keeps the old position.
    LaunchedEffect(state, list) {
        snapshotFlow { state.search.text.toString() to state.workspaceId }
            .drop(1)
            .collect { list.scrollToItem(0) }
    }

    val groups = chatHomeGroups(
        sessions = sessions,
        untitled = labels.untitled,
        now = now,
        zone = zone,
        query = state.search.text.toString(),
        workspaces = workspaces,
        workspaceId = state.workspaceId,
        pinnedIds = pinnedIds,
        archivedIds = archivedIds,
    )
    val sidebar: @Composable () -> Unit = {
        Sidebar(
            groups = groups,
            labels = labels,
            state = state,
            list = list,
            workspaces = workspaces,
            prefs = prefs,
            onWorkspaceSelected = onWorkspaceSelected,
            currentSessionId = currentSessionId,
            pendingIds = pendingIds,
            unreadIds = unreadIds,
            status = status,
            onRetry = onRetry,
            onOpenSession = {
                closeDrawer()
                onOpenSession(it)
            },
            onSessionLongPress = onSessionLongPress,
            onManageWorkspaces = onManageWorkspaces,
            onNewSession = {
                closeDrawer()
                onNewSession(state.workspaceId)
            },
            onOpenSettings = {
                closeDrawer()
                onOpenSettings()
            },
        )
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val persistent = chatHomeSidebarFits(maxWidth.value, maxHeight.value)
        val drawerWidth = min(SidebarWidth, maxWidth - 56.dp)
        SideEffect { state.sidebarPersistent = persistent }
        val density = LocalDensity.current
        var previousLayout by remember { mutableStateOf(persistent to density.density) }
        LaunchedEffect(persistent, density.density) {
            val layout = persistent to density.density
            if (previousLayout != layout) drawer.snapTo(DrawerValue.Closed)
            previousLayout = layout
        }
        // Keep the editor at the same composition position on both sides of the
        // breakpoint. Moving it between subcompositions can invalidate the slot table.
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = !persistent,
            drawerContent = {
                // Keep a measured drawer width while wide. A zero-width drawer loses
                // its closed anchor and can reappear open when shrinking the window.
                ModalDrawerSheet(Modifier.width(drawerWidth)) {
                    if (!persistent && (drawer.isOpen || drawer.targetValue == DrawerValue.Open ||
                        drawer.isAnimationRunning)
                    ) sidebar()
                }
            },
        ) {
            Row(Modifier.fillMaxSize()) {
                if (persistent) {
                    Surface(
                        Modifier.width(SidebarWidth).fillMaxHeight(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Box(Modifier.windowInsetsPadding(
                            WindowInsets.systemBars.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
                        )) { sidebar() }
                    }
                    VerticalDivider()
                }
                Box(Modifier.weight(1f).fillMaxHeight()) { content(openDrawer) }
            }
        }
        BackHandler(enabled = !persistent && drawer.isOpen) { closeDrawer() }
    }
}

@Composable
private fun Sidebar(
    groups: List<ChatHomeGroup>,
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
) {
    Column(Modifier.fillMaxSize().imePadding().testTag(ChatHomeTags.Sidebar)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                labels.chatList,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onNewSession, Modifier.testTag(ChatHomeTags.NewChat), enabled = status == ChatHomeStatus.Ready) {
                Icon(ChatComposerIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(labels.newChat, Modifier.padding(start = 4.dp), maxLines = 1)
            }
        }
        SearchField(state.search, labels)
        if (workspaces.isNotEmpty() || state.workspaceId != null || onManageWorkspaces != null) {
            WorkspaceFilter(state, workspaces, labels, prefs, onWorkspaceSelected, onManageWorkspaces)
        }

        if (status == ChatHomeStatus.Failed) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    labels.loadFailed,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onRetry) { Text(labels.retry) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                groups.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize().testTag(ChatHomeTags.SessionList), state = list) {
                    for (group in groups) {
                        sectionTitle(group.section, labels)?.let { title ->
                            item(key = "section-${group.section.name}") { SectionTitle(title) }
                        }
                        items(group.sessions, key = { "session-${it.sessionId}" }) { session ->
                            SessionRow(
                                session = session,
                                labels = labels,
                                current = session.sessionId == currentSessionId,
                                pending = session.sessionId in pendingIds,
                                unread = session.sessionId in unreadIds,
                                onClick = { onOpenSession(session.sessionId) },
                                onLongClick = onSessionLongPress?.let { action -> { action(session) } },
                            )
                        }
                    }
                }
                status == ChatHomeStatus.Loading -> Column(
                    Modifier.fillMaxWidth().padding(top = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Text(labels.loading, style = MaterialTheme.typography.bodySmall)
                }
                status == ChatHomeStatus.Ready -> when {
                    state.search.text.isNotBlank() -> EmptyList(labels.noMatches, labels.noMatchesHint)
                    state.workspaceId != null -> EmptyList(labels.workspaceEmpty, labels.workspaceEmptyHint)
                    else -> EmptyList(labels.noChats, null)
                }
            }
        }
        HorizontalDivider()
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clickable(role = Role.Button, onClick = onOpenSettings)
                .testTag(ChatHomeTags.Settings)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(labels.settings, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon(DshIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

private fun sectionTitle(section: ChatHomeSection, labels: ChatHomeLabels): String? = when (section) {
    ChatHomeSection.Pinned -> labels.pinned
    ChatHomeSection.Today -> labels.today
    ChatHomeSection.Yesterday -> labels.yesterday
    ChatHomeSection.ThisWeek -> labels.thisWeek
    ChatHomeSection.Earlier -> labels.earlier
    ChatHomeSection.Results -> null
}

@Composable
private fun SearchField(search: TextFieldState, labels: ChatHomeLabels) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .heightIn(min = 48.dp)
            .background(colors.surfaceContainerHigh, DshShapeTokens.radiusMd)
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface)
        BasicTextField(
            state = search,
            modifier = Modifier
                .weight(1f)
                .testTag(ChatHomeTags.Search)
                .semantics { contentDescription = labels.search },
            textStyle = textStyle,
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.primary),
            decorator = TextFieldDecorator { inner ->
                Box {
                    if (search.text.isEmpty()) {
                        Text(
                            labels.search,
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
                Icon(DshIcons.Close, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun WorkspaceFilter(
    state: ChatHomeShellState,
    workspaces: List<Workspace>,
    labels: ChatHomeLabels,
    prefs: WorkspacePrefs,
    onSelected: ((String?) -> Unit)?,
    onManage: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf<Any?>(null) }
    val selected = workspaces.firstOrNull { it.workspaceId == state.workspaceId }
    val current = when {
        state.workspaceId == null -> labels.allChats
        selected == null -> labels.workspace
        else -> selected.title.ifBlank { selected.path }
    }
    val description = labels.switchWorkspace(current)
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        TextButton(
            onClick = { menu = Any() },
            modifier = Modifier.testTag(ChatHomeTags.Workspace).semantics { contentDescription = description },
        ) {
            Text(current, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(DshIcons.ChevronRight, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(16.dp))
        }
        val shown = menu
        DropdownMenu(expanded = shown != null, onDismissRequest = { menu = null }) {
            // A click from the previous registry must not select a reused ID.
            val scope = key(workspaces) { rememberCoroutineScope() }
            fun pick(id: String?) {
                if (!scope.isActive || shown == null || menu !== shown) return
                menu = null
                if (onSelected == null) state.workspaceId = id else onSelected(id)
            }
            DropdownMenuItem(
                text = { Text(labels.allChats) },
                onClick = { pick(null) },
                modifier = Modifier.testTag("home-workspace-all").semantics { this.selected = state.workspaceId == null },
            )
            if (onManage != null) {
                DropdownMenuItem(
                    text = { Text(labels.manageWorkspaces) },
                    modifier = Modifier.testTag(ChatHomeTags.ManageWorkspaces),
                    onClick = {
                        if (scope.isActive && shown != null && menu === shown) {
                            menu = null
                            onManage()
                        }
                    },
                )
                HorizontalDivider()
            }
            val sections = remember(workspaces, prefs, labels) {
                workspaceSections(workspaces, prefs, labels.pinned, labels.other)
            }
            for ((index, section) in sections.withIndex()) {
                section.title?.let { title ->
                    Text(
                        title,
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("home-workspace-section-$index").semantics { heading() },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                for (workspace in section.rows) key(workspace.workspaceId) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                workspace.title.ifBlank { workspace.path },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = { pick(workspace.workspaceId) },
                        modifier = Modifier.testTag("home-workspace-${workspace.workspaceId}").semantics {
                            this.selected = state.workspaceId == workspace.workspaceId
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    session: SessionSummary,
    labels: ChatHomeLabels,
    current: Boolean,
    pending: Boolean,
    unread: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val fill = colors.primary.copy(alpha = if (DshThemeTokens.isDark) 0.18f else 0.09f)
    var row = Modifier
        .fillMaxWidth()
        .padding(horizontal = 10.dp)
        .heightIn(min = 48.dp)
    if (current) row = row.background(fill, DshShapeTokens.radiusSm)
    row = row
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .testTag(ChatHomeTags.session(session.sessionId))
        .semantics { selected = current }
        .padding(horizontal = 10.dp, vertical = 8.dp)
    Row(row, verticalAlignment = Alignment.CenterVertically) {
        Text(
            chatHomeTitle(session, labels.untitled),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // One mark: something to confirm outranks a running turn, which outranks unread.
        val mark = when {
            pending -> labels.pending
            session.running -> labels.running
            unread -> labels.unread
            else -> null
        }
        if (mark != null) {
            Text(
                mark,
                modifier = Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.labelSmall,
                color = if (pending) colors.error else colors.primary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EmptyList(title: String, hint: String?) {
    Column(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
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
