package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.isActive

/** A quick link belongs to the shell. Session commands always belong to the displayed Agent. */
data class AgentQuickLink(val id: String, val label: String, val icon: Int, val open: () -> Unit)

private val planHeadingPrefix = Regex("^#+\\s*")

internal fun agentPlanTitle(text: String, fallback: String): String =
    text.lineSequence()
        .map { it.trim().replaceFirst(planHeadingPrefix, "").trim() }
        .firstOrNull { it.isNotEmpty() }
        ?: fallback

@Composable
internal fun AgentConversationPanel(
    slide: ChatPanelSlide, chat: AgentChat, backend: String, strings: L10n, actions: AgentScreenActions,
    onControls: (Boolean) -> Unit, onHandoff: (() -> Unit)?, pane: MutableState<AgentPane>,
) {
    val discoverPlugins = !slide.overlayDragging || slide.fraction >= 0.99f
    ChatPanelLayer(slide, strings.commonClose, "agent-panel-layer", "agent-quick-panel") {
        AgentPanelContent(chat, backend, strings, actions, onControls, onHandoff, pane, false, slide::close, discoverPlugins)
    }
}

internal enum class AgentPane { Info, Progress, Lanes, Changes, Usage, Plugins }

/** Title and /status remain available without swipe gestures, including on a permanent sidebar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentDetails(
    presentation: DetailPresentation, panelModifier: Modifier,
    chat: AgentChat, backend: String, strings: L10n, actions: AgentScreenActions,
    onControls: (Boolean) -> Unit, onHandoff: (() -> Unit)?, pane: MutableState<AgentPane>, close: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        AgentPanelContent(chat, backend, strings, actions, onControls, onHandoff, pane, true, close)
    }
    val surface = DshThemeTokens.surfaces.sheet.fallbackFill
    when (presentation) {
        DetailPresentation.Page -> Dialog(onDismissRequest = close,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize().testTag(AgentTags.Details), color = surface, content = content)
        }
        DetailPresentation.Sheet -> DshBottomSheet(
            onDismissRequest = close,
            modifier = Modifier.testTag(AgentTags.Details),
            showDragHandle = true,
        ) { content() }
        DetailPresentation.Panel -> {
            BackHandler(onBack = close)
            Surface(panelModifier.fillMaxHeight().testTag(AgentTags.Details), color = surface) {
                Box { content(); VerticalDivider(Modifier.align(Alignment.CenterStart)) }
            }
        }
    }
}

@Composable
private fun PanelActions(items: List<AgentQuickLink>, prefix: String, newEnabled: Boolean = true) {
    if (items.isEmpty()) return
    val measurer = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelLarge
    val pill = DshThemeTokens.surfaces.pill
    val footer = prefix == "agent-link-"
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        val needed = remember(items.map { it.label }, measurer, label, footer) {
            items.sumOf { measurer.measure(it.label, label, maxLines = 1).size.width }
        }
        val allowance = with(androidx.compose.ui.platform.LocalDensity.current) { (if (footer) 52.dp else 44.dp).roundToPx() }
        val stacked = items.size <= 3 && needed + allowance * items.size > constraints.maxWidth
        Row(if (stacked) Modifier.fillMaxWidth() else Modifier.align(Alignment.Center)
            .horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(if (footer) 6.dp else 0.dp)) {
            for (item in items) {
                val enabled = item.id != "new-chat" || newEnabled
                val tag = Modifier.testTag(prefix + item.id)
                if (footer && !stacked) {
                    AssistChip(onClick = item.open, label = { Text(item.label) },
                        shape = DshThemeTokens.style.pillShape(32f),
                        colors = AssistChipDefaults.assistChipColors(containerColor = pill.fallbackFill,
                            labelColor = MaterialTheme.colorScheme.onSurface),
                        border = BorderStroke(DshThemeTokens.style.borderWidth, pill.hairline),
                        leadingIcon = { ChatGlyph(item.icon, size = 16, color = MaterialTheme.colorScheme.primary) },
                        modifier = tag)
                } else TextButton(
                    onClick = item.open, enabled = enabled,
                    modifier = if (stacked) tag.weight(1f) else tag,
                    contentPadding = PaddingValues(horizontal = if (stacked) 2.dp else 10.dp, vertical = 4.dp),
                ) {
                    if (stacked) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ChatGlyph(item.icon, size = 18, color = LocalContentColor.current)
                        Spacer(Modifier.height(3.dp))
                        Text(item.label, style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        ChatGlyph(item.icon, size = 17, color = LocalContentColor.current)
                        Spacer(Modifier.width(6.dp))
                        Text(item.label, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentPanelContent(
    chat: AgentChat, backend: String, strings: L10n, actions: AgentScreenActions,
    onControls: (Boolean) -> Unit, onHandoff: (() -> Unit)?, pane: MutableState<AgentPane>, full: Boolean, close: () -> Unit,
    discoverPlugins: Boolean = true,
) {
    val log = chat.timeline
    val started = log.items.isNotEmpty() || chat.acceptedCount > 0 || log.running || log.turns.isNotEmpty()
    val tools = remember(log.items) { log.items.filterIsInstance<ToolChatItem>().filter { it.status == ToolStatus.SUCCEEDED } }
    val changed = remember(tools) { sessionChangedPaths(tools).isNotEmpty() }
    val plugins = if (discoverPlugins || pane.value == AgentPane.Plugins) actions.pluginPane?.invoke() else null
    val panes = buildList {
        add(AgentPane.Info to strings.shellPanelOverview)
        if (log.goal != null || log.todos.isNotEmpty() || log.plans.isNotEmpty()) add(AgentPane.Progress to strings.hubTabProgress)
        if (log.lanes.isNotEmpty() || log.relays.isNotEmpty() || chat.capabilities.subagents || chat.capabilities.subagentHistory) add(AgentPane.Lanes to strings.hubTabSubagents)
        if (changed) add(AgentPane.Changes to strings.hubTabChanges)
        if (chat.hasUsageInfo) {
            add(AgentPane.Usage to strings.activityUsage)
        }
        if (plugins != null) add(AgentPane.Plugins to strings.hubPlugins)
    }
    // Pane selection belongs to this attachment, not the lifetime of the overlay.
    var selected by pane
    val active = selected.takeIf { choice -> panes.any { it.first == choice } } ?: AgentPane.Info
    if (selected != active) SideEffect { selected = active }
    // Tapping the title must also reach the menu on wide layouts, with swipe disabled,
    // and when a scrollable code block occupies the entire reading area.
    val links = if (actions.sessionNavigation) actions.quickLinks else emptyList()
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    var more by remember(chat.id, chat.key, chat.instanceId) { mutableStateOf(false) }
    var renaming by remember(chat.id, chat.key, chat.instanceId) { mutableStateOf(false) }
    var renameText by remember(chat.id, chat.key, chat.instanceId) { mutableStateOf("") }
    var confirmEnd by remember(chat.id, chat.key, chat.instanceId) { mutableStateOf(false) }
    fun leavePanel(action: () -> Unit) {
        if (leaving || !scope.isActive || !actions.ownsComposer(chat)) return
        leaving = true
        close()
        action()
    }
    fun command(action: () -> Unit) {
        if (actions.activity.canRunCommand(chat)) leavePanel(action)
    }
    if (renaming && actions.onRenameChat != null) {
        val valid = renameText.trim().isNotEmpty() && renameText.trim().length <= 200
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(strings.commonRename) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("agent-pane-rename-input"),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = valid,
                    modifier = Modifier.testTag("agent-pane-rename-confirm"),
                    onClick = {
                        val next = renameText.trim()
                        renaming = false
                        if (next.isNotEmpty() && next.length <= 200 && actions.ownsComposer(chat)) {
                            actions.onRenameChat.invoke(chat, next)
                        }
                    },
                ) { Text(strings.commonRename) }
            },
            dismissButton = { TextButton({ renaming = false }) { Text(strings.commonCancel) } },
        )
    }
    if (confirmEnd && actions.onCloseChat != null) {
        DshConfirmDialog(
            title = strings.agentLiveEndTitle,
            message = strings.agentLiveEndBody,
            confirmLabel = strings.agentLiveEnd,
            dismissLabel = strings.commonCancel,
            destructive = true,
            onConfirm = {
                confirmEnd = false
                leavePanel { actions.onCloseChat.invoke(chat) }
            },
            onDismiss = { confirmEnd = false },
        )
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        val title = chat.title?.trim()?.takeIf { it.isNotEmpty() } ?: backend
        val status = chat.header(strings, backend, narrow = false).subtitle
        val style = DshThemeTokens.style
        val colors = MaterialTheme.colorScheme
        val canRename = chat.key != null && chat.capabilities.rename && actions.onRenameChat != null
        val canEnd = chat.key != null && actions.onCloseChat != null
        Row(Modifier.fillMaxWidth().padding(start = DshSheetGutter, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AgentMark(chat.backendId, backend)
            Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, modifier = Modifier.testTag("agent-pane-title"),
                    style = style.headerTitleTextStyle(MaterialTheme.typography.titleMedium),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!status.isNullOrBlank() && status != title) Text(status,
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (actions.sessionNavigation && (canRename || canEnd)) Box {
                IconButton({ more = true }, Modifier.testTag("agent-pane-more")) {
                    ChatGlyph(0xe004, strings.commonMore)
                }
                DropdownMenu(more, { more = false }) {
                    if (canRename) DropdownMenuItem(
                        text = { Text(strings.commonRename) },
                        leadingIcon = { ChatGlyph(0xe034, size = 18) },
                        modifier = Modifier.testTag("agent-pane-rename"),
                        onClick = {
                            more = false
                            renameText = chat.title.orEmpty()
                            renaming = true
                        },
                    )
                    if (canEnd) DropdownMenuItem(
                        text = { Text(strings.agentLiveEndSession, color = colors.error) },
                        leadingIcon = { ChatGlyph(0xe002, size = 18, color = colors.error) },
                        modifier = Modifier.testTag("agent-pane-end-session"),
                        onClick = { more = false; confirmEnd = true },
                    )
                }
            }
            IconButton(close, Modifier.testTag("agent-pane-close")) { ChatGlyph(0xe002, strings.commonClose) }
        }
        if (actions.sessionNavigation) {
            PanelActions(buildList {
                if (actions.onTerminal != null) add(AgentQuickLink("terminal", strings.hubTerminal, 0xe04d) {
                    leavePanel { actions.onTerminal.invoke(chat) { actions.ownsComposer(chat) } }
                })
                add(AgentQuickLink("history", strings.agentBackendHistory, 0xe0ae) {
                    leavePanel { actions.onHistory(chat.backendId) }
                })
                if (started) add(AgentQuickLink("new-chat", strings.commonNewChat, 0xe03f) {
                    command { actions.onNew(chat.backendId) }
                })
            }, "agent-pane-", newEnabled = !chat.configuring && !chat.stopping && !chat.sending &&
                chat.connection == AgentConnection.Connected)
        }
        if (panes.size > 1) ChatDetailTabs(
            panes.map { (pane, title) ->
                ChatDetailTab("agent-pane-" + pane.name.lowercase(), title, when (pane) {
                    AgentPane.Info -> 0xe062
                    AgentPane.Progress -> 0xe02a
                    AgentPane.Lanes -> 0xe0a3
                    AgentPane.Changes -> 0xe091
                    AgentPane.Usage -> 0xe0bd
                    AgentPane.Plugins -> 0xe0a0
                })
            },
            panes.indexOfFirst { it.first == active }, Modifier.padding(horizontal = DshSheetGutter),
        ) { selected = panes[it].first }
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp)) {
            when (active) {
                AgentPane.Info -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AgentOverviewRows(chat, strings, { mode -> command { onControls(mode) } },
                        onHandoff?.let { transfer -> { command(transfer) } }, actions.hostLabel)
                    if (full && chat.connection == AgentConnection.Connected) {
                        AgentActivityButtons(chat, strings) { panel ->
                            leavePanel { actions.activity.open(chat, panel) }
                        }
                    }
                    if (!started && links.isNotEmpty()) DshSheetGroup(title = strings.shellQuickPanel) {
                        links.forEach { link ->
                            DshSettingsRow(link.label, Modifier.testTag("agent-link-" + link.id),
                                leading = { ChatGlyph(link.icon, size = 20, color = colors.onSurfaceVariant) },
                                onClick = { leavePanel(link.open) })
                        }
                    }
                }
                AgentPane.Progress -> {
                    val plans = remember(log.plans) { log.plans.asReversed() }
                    val clock = remember(strings) {
                        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                            .withLocale(Locale.forLanguageTag(strings.locale.tag))
                            .withZone(ZoneId.systemDefault())
                    }
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        log.goal?.let { goal -> DshSheetGroup { DshSettingsRow(goal.objective, subtitle = goal.blocked) } }
                        if (log.todos.isNotEmpty()) {
                            val checklist = actions.checklist
                            if (checklist != null) checklist(log.todos, log.running)
                            else log.todos.forEach { Text(it.content, Modifier.padding(horizontal = DshSheetGutter)) }
                        }
                        plans.forEachIndexed { index, plan ->
                            key(plan.id) { AgentPlanCard(plan, latest = index == 0, strings, clock) }
                        }
                    }
                }
                AgentPane.Lanes -> AgentLanes(chat, strings, actions.activity) { lane ->
                    leavePanel { actions.activity.open(chat, AgentPanel.Lane(lane.ref)) }
                }
                AgentPane.Changes -> AgentChangesTab(tools, strings, log.turns)
                AgentPane.Usage -> AgentUsagePanel(chat, strings, actions.activity, openDetails = {
                    leavePanel { actions.activity.open(chat, AgentPanel.Usage) }
                })
                AgentPane.Plugins -> plugins?.invoke()
            }
        }
        if (started && links.isNotEmpty()) {
            HorizontalDivider(color = DshThemeTokens.surfaces.sheet.hairline, thickness = style.borderWidth)
            PanelActions(links.map { link -> link.copy(open = { leavePanel(link.open) }) }, "agent-link-")
        }
    }
}

@Composable
private fun AgentPlanCard(plan: AgentPlan, latest: Boolean, strings: L10n, clock: DateTimeFormatter) {
    var shown by remember(plan.id) { mutableStateOf(latest) }
    var expanded by remember(plan.id) { mutableStateOf(false) }
    val subtitle = listOfNotNull(
        if (plan.open) strings.agentPlanOpen else null,
        plan.time?.takeIf { it > 0 }?.let { clock.format(Instant.ofEpochMilli(it)) },
    ).joinToString(" · ").ifBlank { null }
    DshSheetGroup(title = if (latest) strings.agentPlansTitle else null) {
        DshSettingsRow(
            title = agentPlanTitle(plan.text, strings.agentPlansTitle),
            modifier = Modifier.testTag("agent-plan-" + plan.id),
            subtitle = subtitle,
            leading = { ChatGlyph(0xe0a6) },
            trailing = { ChatGlyph(if (shown) 0xe008 else 0xe007, size = 18) },
            showChevron = false,
            onClick = { shown = !shown },
        )
        if (shown) {
            Column(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (expanded) ChatMarkdown(plan.text, Modifier.fillMaxWidth())
                else Text(
                    plan.text,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton({ expanded = !expanded }, Modifier.testTag("agent-plan-expand-" + plan.id)) {
                    Text(if (expanded) strings.agentPlanReviewCollapse else strings.agentPlanReviewExpand)
                }
            }
        }
    }
}
