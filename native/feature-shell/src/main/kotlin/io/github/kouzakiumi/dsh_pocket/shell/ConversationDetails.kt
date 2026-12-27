package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.settings.*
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

internal fun detailTabs(initial: DetailTab, delegated: Boolean, jobs: Int, plugins: Boolean) =
    DetailTab.entries.filter { tab ->
        when (tab) {
            DetailTab.Subagents -> delegated || tab == initial
            DetailTab.Jobs -> jobs > 0 || tab == initial
            DetailTab.Plugins -> plugins || tab == initial
            else -> true
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationDetails(
    model: ChatHostModel, chat: Conversation, carrier: DshCarrier, strings: L10n, initial: DetailTab,
    presentation: DetailPresentation, width: Dp, current: () -> Boolean, back: () -> Unit, more: () -> Unit,
    terminal: () -> Unit, plugins: () -> Unit, renderMarkdown: @Composable (String) -> Unit, jump: (Int) -> Unit,
) {
    // Keep the editor, request cards and the single session reader mounted behind the detail.
    val frame by chat.session.state.collectAsStateWithLifecycle()
    val jobs = rememberSessionJobs(carrier, chat.id, strings, current)
    val web = remember(carrier) { model.pluginWeb(carrier) }
    val pluginTabs = hasSessionPlugins(carrier, chat.id, current, model.managedLocal, web,
        model.safeMode, model.pluginPreferenceHost, strings)
    val lineage = remember(chat, model.hostSessions) { subagentLineage(chat.id, model.hostSessions) }
    val calls = remember(frame.items) {
        frame.items.filterIsInstance<ToolChatItem>().filter { it.name in agentTools }.asReversed()
    }
    val delegated = lineage.isNotEmpty() || calls.isNotEmpty()
    val tabs = remember(initial, delegated, jobs.count > 0, pluginTabs) {
        detailTabs(initial, delegated, jobs.count, pluginTabs)
    }
    val title = frame.title?.takeIf { it.isNotBlank() }
        ?: model.sessions.firstOrNull { it.sessionId == chat.id }?.title ?: strings.commonUntitledChat
    val pager = key(chat, initial) { rememberPagerState(initialPage = tabs.indexOf(initial)) { tabs.size } }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage, tabs) {
        val index = pager.currentPage.coerceIn(tabs.indices)
        if (scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) scroll.scrollToItem(index)
    }
    val content = @Composable {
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
                                        { if (active()) jump(it) })
                                    DetailTab.Changes -> ChangesTab(frame, strings)
                                    DetailTab.Files -> WorkspaceBrowser(carrier, chat.id, strings, back, renderMarkdown,
                                        sessionFiles = { chatWorkspaceFiles(chat.session.state.value) })
                                    DetailTab.Progress -> SessionProgressPage(carrier, chat.id, strings, back, frame.running) {
                                        current() && pager.settledPage == index
                                    }
                                    DetailTab.Context -> ContextTab(frame, strings)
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

/** Same usage accounting and newest twelve non-empty rounds as session_detail_page.dart. */
@Composable
private fun ContextTab(frame: NativeChatFrame, s: L10n) {
    val turns = remember(frame.artifactLog) { sessionTurns(frame.artifactLog) }
    val recent = remember(turns) { turns.asReversed().filterNot { it.usage.isEmpty }.take(12) }
    val peak = recent.maxOfOrNull { it.usage.total }?.coerceAtLeast(1L) ?: 1L
    val usage = remember(turns) { turns.fold(SessionTurnUsage()) { total, turn -> total + turn.usage } }
    LazyColumn(Modifier.fillMaxSize().testTag("context-usage"), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(s.activityUsageChat, style = MaterialTheme.typography.titleMedium)
            if (usage.isEmpty) Text(s.activityUsageAfterMessage, Modifier.padding(vertical = 12.dp))
            else Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((label, tokens) in listOf(s.activityInput to usage.input, s.activityStepCacheHit to usage.cacheRead,
                        s.activityStepCacheMiss to usage.uncachedInput, s.activityStepCacheWrite to usage.cacheWrite,
                        s.activityOutput to usage.output, s.activityStepReasoning to usage.reasoning)) {
                        Row {
                            Text(label, Modifier.weight(1f))
                            Text(sessionTokenLabel(tokens))
                        }
                    }
                    usage.cacheHitRate?.let { Text(s.hubSessionCacheHit((it * 100).roundToInt().toString() + "%")) }
                    sessionSpeedLabel(sessionSpeed(turns))?.let { Text(s.activityStepTokenSpeed(it)) }
                }
            }
        }
        if (recent.isNotEmpty()) item { Text(s.hubSessionTurnUsage, style = MaterialTheme.typography.titleMedium) }
        items(recent) { turn ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(s.hubSessionTurn(turn.turn.toLong()), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { turn.usage.total.toFloat() / peak }, modifier = Modifier.weight(1f))
                Text(sessionTokenLabel(turn.usage.total), style = MaterialTheme.typography.bodySmall)
            }
            val meta = listOfNotNull(turn.durationMs?.let { sessionSpanLabel(it, s) },
                sessionSpeedLabel(turn.speed)?.let { s.activityStepTokenSpeed(it) })
            if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
        }
    }
}
