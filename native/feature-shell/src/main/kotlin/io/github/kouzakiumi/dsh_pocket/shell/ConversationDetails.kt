package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.agent.subagentLineage
import io.github.kouzakiumi.dsh_pocket.agent.SubagentsTab
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.settings.*
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class DetailPresentation { Page, Sheet, Panel }

// adaptive_layout.dart. The containing row has already reserved the sidebar and system insets.
internal fun detailPresentation(width: Float, height: Float): DetailPresentation = when {
    height < 480 || width < 600 -> DetailPresentation.Page
    width < 840 -> DetailPresentation.Sheet
    else -> DetailPresentation.Panel
}

internal fun panelWidth(width: Float) = ((width * .3f / 4).roundToInt() * 4).coerceIn(360, 420)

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
) {
    // Keep the editor, request cards and the single session reader mounted behind the detail.
    val frame by chat.session.state.collectAsStateWithLifecycle()
    val jobs = sharedJobs?.takeIf { it.belongsTo(carrier, chat.id) }
        ?: rememberSessionJobs(carrier, chat.id, strings, current)
    val web = remember(carrier) { model.pluginWeb(carrier) }
    val pluginTabs = hasSessionPlugins(carrier, chat.id, current, model.managedLocal, web,
        model.safeMode, model.pluginPreferenceHost, strings)
    val lineage = remember(chat, model.hostSessions) { subagentLineage(chat.id, model.hostSessions) }
    val calls = remember(frame.items) {
        frame.items.filterIsInstance<ToolChatItem>().filter { it.name in agentTools }.asReversed()
    }
    val view = model.chatView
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
    val pager = key(visit, tabs) { rememberPagerState(initialPage = visit.index(tabs)) { tabs.size } }
    val feedback = LocalHapticFeedback.current
    LaunchedEffect(pager) {
        // A temporary fallback while jobs/plugins load is not a selection.
        snapshotFlow { pager.settledPage }.drop(1).collect { index ->
            val tab = tabs.getOrNull(index) ?: return@collect
            visit.selected = tab
            view?.lastDetailTab = tab
            feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage, tabs) {
        val index = pager.currentPage.coerceIn(tabs.indices)
        if (scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) scroll.scrollToItem(index)
    }
    val details = @Composable {
        Surface(Modifier.fillMaxSize().testTag("session-detail")) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(back, Modifier.testTag("detail-back")) {
                        ChatGlyph(if (presentation == DetailPresentation.Panel) 0xe002 else 0xe000, strings.commonBack)
                    }
                    Text(strings.hubSessionDetails, Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    IconButton(terminal, Modifier.testTag("detail-terminal")) { ChatGlyph(0xe04d, strings.hubTerminal) }
                    IconButton(more, Modifier.testTag("chat-more")) { ChatGlyph(0xe004, strings.commonMore) }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    Column {
                        if (this@BoxWithConstraints.maxHeight >= 420.dp) SessionHero(frame, strings, title, jobs.count)
                        LazyRow(Modifier.fillMaxWidth().testTag("detail-tabs"), state = scroll,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(tabs, key = { it.name }) { tab ->
                                val i = tabs.indexOf(tab)
                                val selected = pager.currentPage == i
                                Surface(selected = selected, onClick = { scope.launch { pager.animateScrollToPage(i) } },
                                    modifier = Modifier.testTag("detail-" + tab.name), shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Text(tab.label(strings), Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                        style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                        HorizontalPager(pager, Modifier.weight(1f), key = { tabs[it].name }) { index ->
                            val tab = tabs[index]
                            // A dragged preview must not start a writer, browser or plugin request.
                            if (pager.settledPage == index) key(tab) {
                                fun active() = current() && pager.settledPage == index &&
                                    !pager.isScrollInProgress && tabs.getOrNull(index) == tab
                                when (tab) {
                                    DetailTab.Trajectory -> TrajectoryTab(frame, strings, chat.loading,
                                        { if (active()) model.history(chat, frame, strings.stateChatHistoryFailed) },
                                        { if (active()) jump(it) }, initialTurn = initialTurn)
                                    DetailTab.Changes -> ChangesTab(frame, strings)
                                    DetailTab.Files -> WorkspaceBrowser(carrier, chat.id, strings, back, renderMarkdown,
                                        sessionFiles = { chatWorkspaceFiles(chat.session.state.value) })
                                    DetailTab.Progress -> SessionProgressPage(carrier, chat.id, strings, back, frame.running) {
                                        current() && pager.settledPage == index
                                    }
                                    DetailTab.Context -> SessionContextTab(frame, strings,
                                        chat.chosenModel ?: model.sessions.firstOrNull { it.sessionId == chat.id }?.projections?.nextModel)
                                    DetailTab.Subagents -> {
                                        val registration = frame.actions
                                        SubagentsTab(carrier, lineage, frame, calls, strings, drafts = model.childDrafts, current = {
                                            active() && registration != null &&
                                                chat.session.state.value.actions === registration
                                        })
                                    }
                                    DetailTab.Jobs -> SessionJobsTab(jobs, strings, back)
                                    DetailTab.Plugins -> ConversationPluginsPane(carrier, chat.id, strings,
                                        current = { current() && pager.settledPage == index }, onPlugins = plugins,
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
        DetailPresentation.Page -> Dialog(onDismissRequest = back,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { content() }
        DetailPresentation.Sheet -> ModalBottomSheet(onDismissRequest = back,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) { content() }
        DetailPresentation.Panel -> {
            BackHandler(onBack = back)
            Box(Modifier.width(width).fillMaxHeight()) { content() }
        }
    }
}
