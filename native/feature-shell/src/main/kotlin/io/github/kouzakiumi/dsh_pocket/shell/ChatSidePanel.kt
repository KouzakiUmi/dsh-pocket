package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.agent.SubagentNode
import io.github.kouzakiumi.dsh_pocket.agent.LocalChildPanelModel
import io.github.kouzakiumi.dsh_pocket.agent.SubagentRow
import io.github.kouzakiumi.dsh_pocket.agent.subagentLineage
import io.github.kouzakiumi.dsh_pocket.chat.ChatDetailTab
import io.github.kouzakiumi.dsh_pocket.chat.ChatDetailTabs
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshHoldToConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AutoAllowGrant
import kotlin.math.abs
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelLayer
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelSlide
import io.github.kouzakiumi.dsh_pocket.chat.chatPanelShape
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelSheet
import io.github.kouzakiumi.dsh_pocket.chat.LocalHeaderCatalog
import io.github.kouzakiumi.dsh_pocket.chat.modelRouteLabel
import io.github.kouzakiumi.dsh_pocket.chat.LocalSessionClockSkew
import io.github.kouzakiumi.dsh_pocket.chat.SessionOverviewFigures
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.settings.ConversationPluginsPane
import io.github.kouzakiumi.dsh_pocket.settings.ExecHostRow
import io.github.kouzakiumi.dsh_pocket.settings.HeaderSchedule
import io.github.kouzakiumi.dsh_pocket.settings.LocalConversationExtensions
import io.github.kouzakiumi.dsh_pocket.settings.PullRequestRow
import io.github.kouzakiumi.dsh_pocket.settings.SessionWorktreeRow
import io.github.kouzakiumi.dsh_pocket.settings.WorktreeSession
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
    chat: Conversation?, strings: L10n, onClose: () -> Unit, row: SessionSummary? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().openChatPanel(close = true, action = onClose)) {
            Box(Modifier.fillMaxSize().clickable(onClick = onClose, onClickLabel = strings.commonClose))
            val panelWidth = minOf((maxWidth - 56.dp).coerceAtLeast(0.dp), if (chat == null) 260.dp else 360.dp)
            val style = DshThemeTokens.style
            val surfaces = DshThemeTokens.surfaces
            Surface(Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight().testTag("chat-side-panel"),
                shape = style.chatPanelShape(fromStart = false),
                border = BorderStroke(style.borderWidth, surfaces.sheet.hairline),
                color = surfaces.sheet.fallbackFill) {
                Column(Modifier.safeDrawingPadding().padding(horizontal = 10.dp)) {
                    Row(Modifier.padding(start = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(strings.commonMore,
                            Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = onClose, modifier = Modifier.testTag("close-chat-panel")) {
                            ChatGlyph(0xe002, strings.commonClose)
                        }
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        if (chat != null) ConversationSummary(chat, strings, row)
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationSummary(chat: Conversation, strings: L10n, row: SessionSummary?) {
    val frame by key(chat) { chat.session.state.collectAsStateWithLifecycle() }
    val actions = frame.actions
    var confirm by remember(actions) { mutableStateOf(false) }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        frame.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        val observed = chat.observeModelDisplay(frame.actions, row)
        val catalog = LocalHeaderCatalog.current
        val selection = observed.pending ?: observed.current ?: catalog?.defaultSelection?.takeUnless { row?.isSubagent == true }
        val label = selection?.let { modelRouteLabel(it, catalog) }
        listOfNotNull(if (observed.pending != null) "$label · ${strings.shellPending}" else label, frame.cwd).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actions != null) {
            val colors = DshThemeTokens.colors
            val active = chat.grant != null
            val cardShape = DshThemeTokens.style.cardShape()
            val fill = if (active) {
                colors.warningContainer.copy(alpha = 0.94f).compositeOver(MaterialTheme.colorScheme.surface)
            } else MaterialTheme.colorScheme.surfaceContainerLow
            val stroke = if (active) BorderStroke(0.5.dp, colors.warning.copy(alpha = 0.35f)) else null
            val contentTint = if (active) colors.onWarningContainer else MaterialTheme.colorScheme.onSurface
            val subtitleTint = if (active) colors.onWarningContainer.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant
            Surface(
                shape = cardShape,
                color = fill,
                border = stroke,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ChatGlyph(0xe050, size = 18, color = if (active) colors.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(strings.chatAutoApproveCommands, style = MaterialTheme.typography.bodyMedium, color = contentTint)
                        Text(
                            if (active) strings.chatAutoApproving else strings.chatAllowSessionBypass,
                            style = MaterialTheme.typography.bodySmall,
                            color = subtitleTint,
                        )
                    }
                    DshSwitch(checked = active, modifier = Modifier.testTag("chat-auto-approve"),
                        onCheckedChange = { if (it) confirm = true else chat.grant = null })
                }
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

internal val QuickPanelDestination.icon: Int get() = when (this) {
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationQuickPanel(
    slide: ChatPanelSlide,
    chat: Conversation?, model: ChatHostModel, carrier: DshCarrier, s: L10n, host: String,
    shortcuts: List<QuickPanelDestination>, current: () -> Boolean,
    open: (QuickPanelDestination) -> Unit, details: (DetailTab) -> Unit, terminal: () -> Unit,
    rename: (() -> Unit)?, onAddSsh: (() -> Unit)? = null,
    worktree: WorktreeSession? = null, sharedJobs: SessionJobs? = null, manageSchedule: ((String) -> Unit)? = null,
    onOpenSubagent: ((SubagentNode) -> Unit)? = null,
) {
    val view = model.chatView?.state
    var plugins by remember(view) { mutableStateOf(view?.overviewPlugins == true) }
    val feedback = androidx.compose.ui.platform.LocalHapticFeedback.current
    ChatPanelLayer(slide, s.commonClose, "quick-panel-layer", "quick-panel") { width ->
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
            val grant = model.pluginEntryGrant
            val showPlugins = grant != null && !model.agentOnly
            fun pluginCurrent() = grant != null && model.pluginEntryGrant === grant && current() && model.owns(carrier)
            Row(Modifier.padding(top = 12.dp, bottom = 8.dp, start = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ChatDetailTabs(
                    buildList {
                        add(ChatDetailTab("panel-overview", s.shellPanelOverview, 0xe062))
                        if (showPlugins) add(ChatDetailTab("panel-plugins", s.hubPlugins, 0xe0a0))
                    },
                    if (showPlugins && plugins) 1 else 0, Modifier.weight(1f),
                ) { index ->
                    feedback.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    plugins = index == 1
                    view?.overviewPlugins = plugins
                }
                IconButton(terminal, Modifier.testTag("panel-terminal")) { ChatGlyph(0xe04d, s.hubTerminal) }
                IconButton({ details(DetailTab.Trajectory) }, Modifier.testTag("panel-full")) {
                    ChatGlyph(0xe00a, s.shellPanelOpenFull)
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (showPlugins && plugins) {
                    ConversationPluginsPane(carrier, chat.id, s, ::pluginCurrent,
                        onPlugins = { if (pluginCurrent()) open(QuickPanelDestination.Plugins) }, local = model.managedLocal,
                        web = rememberStablePluginWeb(model, carrier, grant), safeMode = model.safeMode,
                        preferenceHost = model.pluginPreferenceHost,
                        extensions = LocalConversationExtensions.current,
                        deferLoad = slide.overlayDragging && slide.fraction < 0.99f)
                } else {
                    val frame by key(chat) { chat.session.state.collectAsStateWithLifecycle() }
                    val row = model.sessions.firstOrNull { it.sessionId == chat.id }
                    val observed = chat.observeModelDisplay(frame.actions, row)
                    val selectedModel = observed.current
                    // Mirror the keyboard's default for display only. Never save it as a session override.
                    val catalog = LocalHeaderCatalog.current
                    val displayModel = observed.pending ?: selectedModel ?: catalog?.defaultSelection?.takeUnless { row?.isSubagent == true }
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
                    if (pick && registration != null && !readOnly) ChatModelSheet(registration, s, initialSelection = selectedModel,
                        onDismiss = { pick = false },
                        onAccepted = { owner, read -> if (mounted()) model.modelReceipt(chat, owner, s, accepted = read) },
                        onReadSelection = { owner, read -> if (mounted()) model.readSelection(chat, owner, read) },
                        onSelected = { if (mounted()) model.modelReceipt(chat, registration, s, it) })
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
                                if (!readOnly && !model.safeMode) {
                                    SessionWorktreeRow(worktree, s, under)
                                }
                                val label = displayModel?.let { modelRouteLabel(it, catalog) } ?: s.viewModelSelect
                                SessionOverviewSetting(s.shellPanelModel,
                                    if (observed.pending == null) label else "$label · ${s.shellPending}",
                                    under || displayModel != null, 0xe077, "overview-model",
                                    enabled = !chat.busy, subtitleMaxLines = 6, open = choose)
                                modelControlEffort(displayModel, s)?.let {
                                    SessionOverviewSetting(s.engineFieldReasoningEffort,
                                        it, under,
                                        0xe0b5, "overview-effort", enabled = !chat.busy, open = choose)
                                }
                                val app = LocalContext.current.applicationContext as? StandaloneChatHost
                                SessionModeRows(carrier, frame, s, row?.projections?.permissionPreset, under, readOnly,
                                    local = if (model.managedLocal && !model.safeMode) app?.localPermissions else null,
                                    current = ::mounted)
                                SessionOverviewPreset(s, frame.progress.agentPreset ?: row?.projections?.agentPreset, under,
                                    carrier, registration) {
                                    mounted() && !readOnly && !chat.stopping && !chat.busy &&
                                        !chat.session.state.value.running && model.owns(carrier)
                                }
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
                        OverviewSubagents(model, frame, carrier, s, { registration != null && mounted() },
                            onOpenSubagent) {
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

@Composable
private fun OverviewSubagents(
    model: ChatHostModel, frame: NativeChatFrame, carrier: DshCarrier, s: L10n,
    current: () -> Boolean, onOpenSubagent: ((SubagentNode) -> Unit)?, openList: () -> Unit,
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
    SessionOverviewCard(s.hubTabSubagents, summary, openList, "overview-subagents") {
        for (node in direct.take(3)) {
            SubagentRow(node, s, Modifier.testTag("overview-subagent|" + node.id), enabled = current()) {
                if (current()) onOpenSubagent?.invoke(node)
            }
        }
        if (direct.size > 3) DshSettingsRow(s.shellPanelMore((direct.size - 3).toLong()), onClick = openList)
    }
}

@Composable
internal fun SubagentQuickPanel(
    slide: ChatPanelSlide,
    selected: SubagentNode,
    parentTitle: String?,
    workspace: String?,
    nodes: List<SubagentNode>,
    s: L10n,
    host: String,
    shortcuts: List<QuickPanelDestination>,
    onBackToParent: () -> Unit,
    onOpenSubagent: (SubagentNode) -> Unit,
    onTerminal: (() -> Unit)?,
    onOpenShortcut: (QuickPanelDestination) -> Unit,
) {
    val style = DshThemeTokens.style
    val related = remember(nodes, selected.id, selected.parent) {
        nodes.filter { it.id != selected.id && it.id != selected.parent }
    }
    val status = when {
        selected.mode == "external" -> null
        selected.running -> s.commonRunning
        selected.mode == "one-shot" -> s.chatReadOnlySubagent
        else -> s.agentLiveIdle
    }
    ChatPanelLayer(slide, s.commonClose, "subagent-panel-layer", "subagent-quick-panel") { width ->
        val under = width - 32.dp < 250.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        selected.label ?: selected.title ?: s.stateSubagent,
                        style = style.headerTitleTextStyle(MaterialTheme.typography.titleMedium),
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    val subtitle = listOfNotNull(selected.title?.takeUnless { it == selected.label }, status)
                        .joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onTerminal != null) {
                    IconButton({
                        slide.dismiss()
                        onTerminal()
                    }, Modifier.testTag("subagent-panel-terminal")) {
                        ChatGlyph(0xe04d, s.hubTerminal)
                    }
                }
                IconButton(slide::close, Modifier.testTag("subagent-panel-close")) {
                    ChatGlyph(0xe002, s.commonClose)
                }
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                DshSettingsSection(title = s.shellPanelOverview) {
                    DshSettingsRow(
                        parentTitle?.takeIf(String::isNotBlank)?.let { s.botsBackToParent(it) } ?: s.stateParentChat,
                        Modifier.testTag("subagent-panel-parent"),
                        leading = { ChatGlyph(0xe062) },
                        onClick = {
                            slide.dismiss()
                            onBackToParent()
                        },
                    )
                    val catalog = LocalHeaderCatalog.current
                    val model = LocalChildPanelModel.current?.let { modelRouteLabel(it, catalog) }
                        ?: selected.modelLabel(catalog)
                    model?.takeIf(String::isNotBlank)?.let { modelName ->
                        SessionOverviewSetting(s.shellPanelModel, modelName, true, 0xe077, "subagent-panel-model",
                            subtitleMaxLines = 6)
                    }
                    workspace?.takeIf(String::isNotBlank)?.let { path ->
                        val folder = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
                            .ifEmpty { path }
                        SessionOverviewSetting(s.shellPanelWorkspace, folder, under, 0xe089, "subagent-panel-workspace")
                    }
                    SessionOverviewSetting(s.shellPanelHost, host.ifBlank { s.commonThisPhone }, under, 0xe07b, "subagent-panel-host")
                }
                if (related.isNotEmpty()) {
                    DshSettingsSection(
                        Modifier.testTag("subagent-panel-related"),
                        title = s.botsSubagentCount(related.size.toLong()),
                    ) {
                        for (node in related) {
                            SubagentRow(
                                node,
                                s,
                                Modifier.padding(start = (node.depth.coerceAtMost(4) * 10).dp)
                                    .testTag("subagent-panel-node|" + node.id),
                            ) {
                                slide.dismiss()
                                onOpenSubagent(node)
                            }
                        }
                    }
                }
            }
            if (shortcuts.isNotEmpty()) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    for (item in shortcuts) {
                        IconButton({
                            slide.dismiss()
                            onOpenShortcut(item)
                        }, Modifier.testTag("quick-" + item.id)) {
                            ChatGlyph(item.icon, item.label(s))
                        }
                    }
                }
            }
        }
    }
}
