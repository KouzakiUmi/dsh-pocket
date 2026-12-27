package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.agent.SubagentNode
import io.github.kouzakiumi.dsh_pocket.agent.SubagentRow
import io.github.kouzakiumi.dsh_pocket.agent.SubagentVisit
import io.github.kouzakiumi.dsh_pocket.agent.subagentLineage
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshHoldToConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AutoAllowGrant
import kotlin.math.abs
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelSheet
import io.github.kouzakiumi.dsh_pocket.chat.LocalSessionClockSkew
import io.github.kouzakiumi.dsh_pocket.chat.SessionOverviewFigures
import io.github.kouzakiumi.dsh_pocket.chat.resolveEffortLabel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.settings.ConversationPluginsPane
import io.github.kouzakiumi.dsh_pocket.settings.ExecHostRow
import io.github.kouzakiumi.dsh_pocket.settings.HeaderSchedule
import io.github.kouzakiumi.dsh_pocket.settings.LocalConversationExtensions
import io.github.kouzakiumi.dsh_pocket.settings.PullRequestRow
import io.github.kouzakiumi.dsh_pocket.settings.QuickPanelDestination
import io.github.kouzakiumi.dsh_pocket.settings.SessionJobs
import io.github.kouzakiumi.dsh_pocket.settings.SessionJobsOverview
import io.github.kouzakiumi.dsh_pocket.settings.SessionModeRows
import io.github.kouzakiumi.dsh_pocket.settings.SessionOverviewCard
import io.github.kouzakiumi.dsh_pocket.settings.SessionOverviewPreset
import io.github.kouzakiumi.dsh_pocket.settings.SessionOverviewSetting
import io.github.kouzakiumi.dsh_pocket.settings.SessionOverviewVersion
import io.github.kouzakiumi.dsh_pocket.settings.SessionProgressOverview
import io.github.kouzakiumi.dsh_pocket.settings.rememberSessionJobs
import io.github.kouzakiumi.dsh_pocket.settings.selectedExecHostLabel

@Composable
internal fun rememberExecHostSubtitle(
    model: ChatHostModel, carrier: DshCarrier, sessionId: String, strings: L10n, current: () -> Boolean,
): String? {
    if (!model.managedLocal || model.execHostCount == 0) return null
    return selectedExecHostLabel(carrier, sessionId, strings, model.execHostRevision, current)
}

/** Leave vertical scrolling, text selection, multi-touch and horizontal child scrollers alone. */
@Composable
internal fun Modifier.openChatPanel(close: Boolean = false, action: () -> Unit): Modifier {
    val latest by rememberUpdatedState(action)
    return this.chatSwipe(close) { latest() }
}

private fun Modifier.chatSwipe(close: Boolean, action: () -> Unit) = pointerInput(close) {
    val threshold = 56.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.singleOrNull() ?: break
            if (change.id != down.id || !change.pressed || change.isConsumed) break
            val delta = change.position - down.position
            if (abs(delta.y) > maxOf(viewConfiguration.touchSlop, abs(delta.x) * .6f)) break
            if (abs(delta.x) >= threshold) {
                if ((delta.x > 0) == close) {
                    change.consume()
                    action()
                }
                break
            }
        }
    }
}

@Composable
internal fun ChatSidePanel(
    chat: Conversation?, strings: L10n, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().openChatPanel(close = true, action = onClose)) {
            Box(Modifier.fillMaxSize().clickable(onClick = onClose, onClickLabel = strings.commonClose))
            val panelWidth = minOf((maxWidth - 56.dp).coerceAtLeast(0.dp), if (chat == null) 260.dp else 360.dp)
            Surface(Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight().testTag("chat-side-panel"),
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)) {
                Column(Modifier.safeDrawingPadding().padding(horizontal = 10.dp)) {
                    Row(Modifier.padding(start = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(strings.commonMore,
                            Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = onClose, modifier = Modifier.testTag("close-chat-panel")) {
                            ChatGlyph(0xe002, strings.commonClose)
                        }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        if (chat != null) ConversationSummary(chat, strings)
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationSummary(chat: Conversation, strings: L10n) {
    val frame by chat.session.state.collectAsStateWithLifecycle()
    val actions = frame.actions
    var confirm by remember(actions) { mutableStateOf(false) }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        frame.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        listOfNotNull(chat.chosenModel?.model, frame.cwd).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actions != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.chatAllowSessionBypass, Modifier.weight(1f))
                Switch(checked = chat.grant != null, modifier = Modifier.testTag("chat-auto-approve"),
                    onCheckedChange = { if (it) confirm = true else chat.grant = null })
            }
            if (confirm) DshHoldToConfirmDialog(
                strings.riskAllowForChatTitle, strings.riskAllowForChatBody,
                strings.riskAllowForChatAction, strings.riskAllowForChatAction, strings.commonCancel,
                onConfirm = {
                    if (chat.owns(actions)) chat.grant = AutoAllowGrant(chat.hostKey, chat.id)
                    confirm = false
                }, onDismiss = { confirm = false },
            )
        }
    }
    HorizontalDivider()
}

private val QuickPanelDestination.icon: Int get() = when (this) {
    QuickPanelDestination.Web -> 0xe07c
    QuickPanelDestination.Remote -> 0xe07b
    QuickPanelDestination.Plugins -> 0xe0a0
    QuickPanelDestination.Engine -> 0xe077
    QuickPanelDestination.Settings -> 0xe03c
    QuickPanelDestination.SettingsSearch -> 0xe03a
    QuickPanelDestination.Features -> 0xe00c
}

/** A swipe from a new draft shows only the configured destinations. In a chat the same
 * gesture opens ConversationPanel, with the shortcuts at the foot of either pane. */
@Composable
internal fun ConversationQuickPanel(
    chat: Conversation?, model: ChatHostModel, carrier: DshCarrier, s: L10n, host: String,
    shortcuts: List<QuickPanelDestination>, current: () -> Boolean, close: () -> Unit,
    open: (QuickPanelDestination) -> Unit, details: (DetailTab) -> Unit, terminal: () -> Unit,
    rename: (() -> Unit)?, onAddSsh: (() -> Unit)? = null,
    sharedJobs: SessionJobs? = null, manageSchedule: ((String) -> Unit)? = null,
) {
    val view = model.chatView?.state
    var plugins by remember(view) { mutableStateOf(view?.overviewPlugins == true) }
    val feedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().openChatPanel(close = true, action = close)) {
            Box(Modifier.fillMaxSize().clickable(onClick = close, onClickLabel = s.commonClose))
            val width = minOf((maxWidth - 56.dp).coerceAtLeast(0.dp), if (chat == null) 260.dp else 360.dp)
            Surface(Modifier.align(Alignment.CenterEnd).width(width).fillMaxHeight().testTag("quick-panel"),
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)) {
                Column(Modifier.safeDrawingPadding().padding(horizontal = 8.dp)) {
                    if (chat == null) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 16.dp)) {
                            Text(s.shellQuickPanel, Modifier.padding(12.dp), style = MaterialTheme.typography.titleLarge)
                            for (item in shortcuts) DropdownMenuItem(
                                text = { Text(item.label(s)) },
                                leadingIcon = { ChatGlyph(item.icon) },
                                onClick = { open(item) }, modifier = Modifier.testTag("quick-" + item.id))
                            Text(s.shellQuickPanelHint(s.commonSettings + " › " + s.hubSettingsInterface),
                                Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        return@Column
                    }
                    Row(Modifier.padding(top = 12.dp, bottom = 8.dp, start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Surface(Modifier.weight(1f), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer) {
                            Row(Modifier.padding(3.dp)) {
                                for (section in listOf(false, true)) {
                                    Surface(onClick = {
                                        if (plugins != section) {
                                            feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                            plugins = section
                                            view?.overviewPlugins = section
                                        }
                                    }, selected = plugins == section,
                                        modifier = Modifier.weight(1f).testTag(if (section) "panel-plugins" else "panel-overview"),
                                        shape = CircleShape,
                                        color = if (section == plugins) MaterialTheme.colorScheme.surface
                                            else MaterialTheme.colorScheme.surfaceContainer) {
                                        Box(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                                            Text(if (section) s.hubPlugins else s.shellPanelOverview, maxLines = 1,
                                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }
                        }
                        IconButton(terminal, Modifier.testTag("panel-terminal")) { ChatGlyph(0xe04d, s.hubTerminal) }
                        IconButton({ details(DetailTab.Trajectory) }, Modifier.testTag("panel-full")) {
                            ChatGlyph(0xe00a, s.shellPanelOpenFull)
                        }
                    }
                    val web = remember(carrier) { model.pluginWeb(carrier) }
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        if (plugins) {
                            ConversationPluginsPane(carrier, chat.id, s, current,
                                onPlugins = { open(QuickPanelDestination.Plugins) }, local = model.managedLocal,
                                web = web, safeMode = model.safeMode, preferenceHost = model.pluginPreferenceHost)
                        } else {
                            val frame by chat.session.state.collectAsStateWithLifecycle()
                            val row = model.sessions.firstOrNull { it.sessionId == chat.id }
                            val selectedModel = chat.chosenModel ?: row?.projections?.nextModel
                            val registration = frame.actions
                            val workspace = frame.cwd ?: row?.cwd
                            val readOnly = registration == null || row?.isSubagent == true
                            val under = width - 32.dp < 250.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
                            fun mounted() = current() && !plugins && chat.session.state.value.actions === registration
                            val jobs = sharedJobs?.takeIf { it.belongsTo(carrier, chat.id) }
                                ?: rememberSessionJobs(carrier, chat.id, s, current)
                            var pick by remember(registration, model.modelRevision) { mutableStateOf(false) }
                            val choose: (() -> Unit)? = if (readOnly) null else ({
                                if (mounted() && !chat.busy) pick = true
                            })
                            if (pick && registration != null && !readOnly) ChatModelSheet(registration, s,
                                onDismiss = { pick = false }, onSelected = {
                                    if (mounted() && chat.owns(registration)) model.confirmedModel(chat, it, s)
                                    pick = false
                                })
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                val skew = if (model.managedLocal) 0L else frame.progress.clockSkewMs
                                CompositionLocalProvider(LocalSessionClockSkew provides skew) {
                                    SessionOverviewFigures(frame, s, frame.title?.takeIf(String::isNotBlank) ?: row?.title,
                                        rename, trajectory = { details(DetailTab.Trajectory) },
                                        changes = { details(DetailTab.Changes) }, context = { details(DetailTab.Context) })
                                }
                                DshSettingsSection {
                                    key(registration) {
                                        if (!workspace.isNullOrBlank()) {
                                            val folder = workspace.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
                                                .ifEmpty { workspace }
                                            DshSettingsRow(
                                                s.shellPanelWorkspace, Modifier.testTag("overview-workspace"),
                                                subtitle = folder.takeIf { under }, value = folder.takeUnless { under },
                                                leading = { ChatGlyph(0xe089) }, onClick = { details(DetailTab.Files) })
                                            if (registration != null) key(registration) {
                                                PullRequestRow(carrier, chat.id, workspace, frame.running, s, under) {
                                                    mounted() && (chat.session.state.value.cwd ?:
                                                        model.sessions.firstOrNull { it.sessionId == chat.id }?.cwd) == workspace
                                                }
                                            }
                                        }
                                        SessionOverviewSetting(s.shellPanelModel, selectedModel?.model ?: s.activityModel, under,
                                            0xe077, "overview-model", enabled = !chat.busy, open = choose)
                                        selectedModel?.reasoningEffort?.let {
                                            SessionOverviewSetting(s.engineFieldReasoningEffort,
                                                resolveEffortLabel(ReasoningEffort(it, it), s), under,
                                                0xe0b5, "overview-effort", enabled = !chat.busy, open = choose)
                                        }
                                        val app = LocalContext.current.applicationContext as? StandaloneChatHost
                                        SessionModeRows(carrier, frame, s, row?.projections?.permissionPreset, under, readOnly,
                                            local = if (model.managedLocal && !model.safeMode) app?.localPermissions else null,
                                            current = ::mounted)
                                        SessionOverviewPreset(s, frame.progress.agentPreset ?: row?.projections?.agentPreset, under)
                                        SessionOverviewSetting(s.shellPanelHost, host.ifBlank { s.commonThisPhone }, under,
                                            0xe07b, "overview-host")
                                        if (mounted()) {
                                            val revision = model.execHostRevision
                                            ExecHostRow(carrier, chat.id, s, model.managedLocal, revision,
                                                { mounted() && revision == model.execHostRevision },
                                                readOnly = readOnly, under = under, onAddSsh = onAddSsh)
                                            SessionOverviewVersion(carrier, s, under, ::mounted)
                                            if (registration != null && manageSchedule != null) {
                                                HeaderSchedule(carrier, chat.id, frame.scheduleRevision,
                                                    frame.phase == NativeChatFrame.Phase.READY,
                                                    s, ::mounted, queue = { id, text, zone ->
                                                        check(mounted() && id == chat.id && chat.owns(registration) &&
                                                            !model.hasPendingSetup(chat))
                                                        registration.commands.prompt(text, timeZone = zone)
                                                    }, manage = manageSchedule, overviewUnder = under)
                                            }
                                            LocalConversationExtensions.current?.sessionActions?.forEach { action ->
                                                SessionOverviewSetting(action.label, action.source, under, 0xe0a0,
                                                    "overview-action|" + action.key.removePrefix("session.actions|"),
                                                    enabled = !action.busy) { if (mounted()) action.invoke() }
                                            }
                                        }
                                    }
                                }
                                SessionProgressOverview(frame.progress, frame.running, s) { details(DetailTab.Progress) }
                                SessionJobsOverview(jobs, s) { details(DetailTab.Jobs) }
                                OverviewSubagents(model, frame, carrier, s, { registration != null && mounted() }) {
                                    details(DetailTab.Subagents)
                                }
                            }
                        }
                    }
                    FlowRow(Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly) {
                        for (item in shortcuts) IconButton({ open(item) }, Modifier.testTag("quick-" + item.id)) {
                            ChatGlyph(item.icon, item.label(s))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewSubagents(
    model: ChatHostModel, frame: NativeChatFrame, carrier: DshCarrier, s: L10n,
    current: () -> Boolean, openList: () -> Unit,
) {
    val nodes = remember(frame.session, model.hostSessions) { subagentLineage(frame.session, model.hostSessions) }
    val direct = nodes.filter { it.depth == 0 }
    if (direct.isEmpty()) return
    val running = nodes.count { it.running }
    val nested = nodes.size - direct.size
    val summary = listOfNotNull(
        running.takeIf { it > 0 }?.let { s.botsRunningCount(it.toLong()) },
        nested.takeIf { it > 0 }?.let { s.botsNestedCount(it.toLong()) },
    ).joinToString(" · ").ifEmpty { s.botsSubagentCount(direct.size.toLong()) }
    var selection by remember(frame.session, frame.actions) { mutableStateOf<SubagentNode?>(null) }
    SessionOverviewCard(s.hubTabSubagents, summary, openList, "overview-subagents") {
        for (node in direct.take(3)) {
            SubagentRow(node, s, Modifier.testTag("overview-subagent|" + node.id), enabled = current()) {
                if (current()) selection = node
            }
        }
        if (direct.size > 3) DshSettingsRow(s.shellPanelMore((direct.size - 3).toLong()), onClick = openList)
    }
    val selected = selection
    if (selected != null && current()) {
        fun close() { if (selection === selected) selection = null }
        Dialog(onDismissRequest = ::close,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize()) {
                SubagentVisit(carrier, nodes, frame, selected, s, current = { current() && selection === selected },
                    drafts = model.childDrafts, back = ::close)
            }
        }
    }
}
