package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.agent.subagentLineage
import io.github.kouzakiumi.dsh_pocket.agent.SubagentsTab
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.settings.*
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

internal enum class DetailTab {
    Trajectory, Changes, Files, Progress, Context, Subagents, Jobs, Plugins;

    fun label(s: L10n) = when (this) {
        Trajectory -> s.hubTabTrajectory
        Changes -> s.hubTabChanges
        Files -> s.hubTabFiles
        Progress -> s.hubTabProgress
        Context -> s.hubTabContext
        Subagents -> s.hubTabSubagents
        Jobs -> s.hubTabJobs
        Plugins -> s.hubPlugins
    }
}

private val agentTools = setOf("subagent", "subagent_fork", "list_agents", "wait_agent",
    "send_message", "interrupt_agent", "workflow", "ralph")

internal fun detailTabs(initial: DetailTab?, delegated: Boolean, jobs: Int, plugins: Boolean) =
    DetailTab.entries.filter { tab ->
        when (tab) {
            DetailTab.Subagents -> delegated || tab == initial
            DetailTab.Jobs -> jobs > 0 || tab == initial
            DetailTab.Plugins -> plugins || tab == initial
            else -> true
        }
    }

/** A tab's position can move when the first job or the plugin plan arrives. Keep its identity. */
internal class DetailVisit(
    private val explicit: DetailTab?, shared: DetailTab, delegated: Boolean,
) {
    var selected = explicit ?: shared
    private val children = delegated || selected == DetailTab.Subagents
    private var seenJobs by mutableStateOf(false)

    fun tabs(jobs: Int, plugins: Boolean) =
        detailTabs(explicit, children, if (seenJobs) 1 else jobs, plugins)

    fun jobsArrived() { seenJobs = true }

    fun index(tabs: List<DetailTab>) = tabs.indexOf(selected).coerceAtLeast(0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationDetails(
    model: ChatHostModel, chat: Conversation, carrier: DshCarrier, strings: L10n, initial: DetailTab,
    presentation: DetailPresentation, width: Dp, initialTurn: Int? = null, current: () -> Boolean, back: () -> Unit, more: () -> Unit,
    terminal: () -> Unit, plugins: () -> Unit, renderMarkdown: @Composable (String) -> Unit, jump: (Int) -> Unit,
    sharedJobs: SessionJobs? = null, resume: Boolean = false,
    onOpenSubagent: ((io.github.kouzakiumi.dsh_pocket.agent.SubagentNode) -> Unit)? = null,
) {
    // Keep the editor, request cards and the single session reader mounted behind the detail.
    val frame by key(chat) { chat.session.state.collectAsStateWithLifecycle() }
    val jobs = sharedJobs?.takeIf { it.belongsTo(carrier, chat.id) }
        ?: rememberSessionJobs(carrier, chat.id, strings, current)
    val grant = model.pluginEntryGrant
    fun pluginCurrent() = grant != null && model.pluginEntryGrant === grant && current() && model.owns(carrier)
    val web = rememberStablePluginWeb(model, carrier, grant)
    val pluginTabs = hasSessionPlugins(carrier, chat.id, ::pluginCurrent, model.managedLocal, web,
        model.safeMode, model.pluginPreferenceHost, strings)
    val lineage = remember(chat, model.hostSessions) { subagentLineage(chat.id, model.hostSessions) }
    val calls = remember(frame.items) {
        frame.items.filterIsInstance<ToolChatItem>().filter { it.name in agentTools }.asReversed()
    }
    val view = model.chatView?.state
    val visit = remember(chat, view, initial, initialTurn, resume) {
        DetailVisit(initial.takeUnless { resume },
            view?.lastDetailTab?.takeUnless { presentation == DetailPresentation.Page } ?: DetailTab.Trajectory,
            lineage.isNotEmpty() || calls.isNotEmpty())
    }
    val tabs = visit.tabs(jobs.count, pluginTabs)
    if (jobs.count > 0) SideEffect { visit.jobsArrived() }
    LaunchedEffect(visit) {
        if (!resume) view?.lastDetailTab = initial
    }
    val title = frame.title?.takeIf { it.isNotBlank() }
        ?: model.sessions.firstOrNull { it.sessionId == chat.id }?.title ?: strings.commonUntitledChat
    val currentTabs by rememberUpdatedState(tabs)
    val pager = key(visit) { rememberPagerState(initialPage = visit.index(tabs)) { currentTabs.size } }
    val visited = remember(visit) { mutableStateListOf<DetailTab>().apply { add(visit.selected) } }
    LaunchedEffect(visit, tabs) {
        val target = visit.index(tabs)
        if (pager.currentPage != target) pager.scrollToPage(target)
        tabs.getOrNull(target)?.let { if (it !in visited) visited.add(it) }
    }
    val feedback = LocalHapticFeedback.current
    LaunchedEffect(pager) {
        // A temporary fallback while jobs/plugins load is not a selection.
        snapshotFlow { pager.settledPage }.drop(1).collect { index ->
            val tab = currentTabs.getOrNull(index) ?: return@collect
            if (tab !in visited) visited.add(tab)
            if (tab != visit.selected) {
                visit.selected = tab
                view?.lastDetailTab = tab
                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }
    val page = presentation == DetailPresentation.Page
    val sheet = presentation == DetailPresentation.Sheet
    val scroll = remember(chat) { DetailHeaderScroll() }
    val files = remember(visit) { WorkspaceBrowserNavigation() }
    val up = { files.back(back) }
    val scope = rememberCoroutineScope()
    val details = @Composable {
        Surface(Modifier.fillMaxSize().testTag("session-detail")) {
            BoxWithConstraints(Modifier.safeDrawingPadding()) {
                val hero = maxHeight >= 320.dp
                Column(Modifier.fillMaxSize().then(if (hero) Modifier.nestedScroll(scroll) else Modifier)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = if (page) 56.dp else 48.dp)
                        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (presentation != DetailPresentation.Panel) IconButton(up, Modifier.testTag("detail-back")) {
                            ChatGlyph(0xe000, strings.commonBack)
                        }
                        Text(if (page) title else strings.hubSessionDetails,
                            Modifier.weight(1f).then(if (page && hero) Modifier.collapsedTitle(scroll) else Modifier),
                            textAlign = if (page) TextAlign.Center else TextAlign.Start, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        IconButton(terminal, Modifier.testTag("detail-terminal")) { ChatGlyph(0xe04d, strings.hubTerminal) }
                        IconButton(more, Modifier.testTag("chat-more")) { ChatGlyph(0xe004, strings.commonMore) }
                        if (presentation == DetailPresentation.Panel) IconButton(back, Modifier.testTag("detail-back")) {
                            ChatGlyph(0xe002, strings.commonClose)
                        }
                    }
                    Column(Modifier.weight(1f).align(Alignment.CenterHorizontally)
                        .then(if (page) Modifier.widthIn(max = DshSpace.readingWidth) else Modifier)) {
                        if (hero) SessionHero(frame, strings, title.takeIf { page }, jobs.liveCount,
                            Modifier.collapsingFigures(scroll), gutter = if (sheet) 20.dp else 24.dp)
                        DetailSegments(tabs, pager, strings, if (sheet) 20.dp else 16.dp) {
                            scope.launch { pager.animateScrollToPage(it) }
                        }
                        HorizontalPager(pager, Modifier.weight(1f).padding(horizontal = if (sheet) 4.dp else 0.dp),
                            key = { tabs.getOrNull(it)?.name ?: it }) { index ->
                            val tab = tabs.getOrNull(index) ?: return@HorizontalPager
                            // A dragged preview must not start a writer, browser or plugin request.
                            // Already-visited tabs stay mounted to avoid blank swipe previews and lost scroll.
                            if (pager.settledPage == index || tab in visited) key(tab) {
                                fun active() = current() && pager.settledPage == index &&
                                    !pager.isScrollInProgress && tabs.getOrNull(index) == tab
                                when (tab) {
                                    DetailTab.Trajectory -> TrajectoryTab(frame, strings, chat.loading,
                                        { if (active()) model.history(chat, frame, strings.stateChatHistoryFailed) },
                                        { if (active()) jump(it) }, initialTurn = initialTurn)
                                    DetailTab.Changes -> ChangesTab(frame, strings)
                                    DetailTab.Files -> WorkspaceBrowser(carrier, chat.id, strings, back, renderMarkdown,
                                        sessionFiles = { chatWorkspaceFiles(chat.session.state.value) },
                                        navigation = files, current = { current() && pager.settledPage == index })
                                    DetailTab.Progress -> key(frame.actions) {
                                        val registration = frame.actions
                                        SessionProgressPage(carrier, chat.id, strings, back, frame.running,
                                            embedded = frame.progress, activation = frame.goalActivation) {
                                            current() && pager.settledPage == index &&
                                                chat.session.state.value.actions === registration
                                        }
                                    }
                                    DetailTab.Context -> SessionContextTab(frame, strings,
                                        chat.observeModel(frame.actions, model.sessions.firstOrNull { it.sessionId == chat.id }))
                                    DetailTab.Subagents -> {
                                        val registration = frame.actions
                                        SubagentsTab(carrier, lineage, frame, calls, strings, drafts = model.childDrafts, current = {
                                            active() && registration != null &&
                                                chat.session.state.value.actions === registration
                                        }, onOpenSubagent = onOpenSubagent)
                                    }
                                    DetailTab.Jobs -> SessionJobsTab(jobs, strings, back, embedded = true)
                                    DetailTab.Plugins -> ConversationPluginsPane(carrier, chat.id, strings,
                                        current = { pluginCurrent() && pager.settledPage == index },
                                        onPlugins = { if (pluginCurrent()) plugins() },
                                        local = model.managedLocal, web = web, safeMode = model.safeMode,
                                        preferenceHost = model.pluginPreferenceHost, detail = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val content = @Composable {
        val skew = if (model.managedLocal) 0L else frame.progress.clockSkewMs
        CompositionLocalProvider(LocalSessionClockSkew provides skew) { details() }
    }
    when (presentation) {
        DetailPresentation.Page -> Dialog(onDismissRequest = up,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { content() }
        DetailPresentation.Sheet -> {
            val currentFiles by rememberUpdatedState(files)
            val currentUp by rememberUpdatedState(up)
            val sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = false,
                confirmValueChange = { next ->
                    if (next == SheetValue.Hidden && currentFiles.hasInnerBack) {
                        currentUp()
                        false
                    } else true
                },
            )
            DshBottomSheet(
                onDismissRequest = {
                    if (currentFiles.hasInnerBack) {
                        currentUp()
                        scope.launch { sheetState.show() }
                    } else back()
                },
                skipPartiallyExpanded = false,
                sheetState = sheetState,
            ) { content() }
        }
        DetailPresentation.Panel -> {
            BackHandler(onBack = up)
            Box(Modifier.width(width).fillMaxHeight()) { content() }
        }
    }
}
