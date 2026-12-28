package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A quick link belongs to the shell. Session commands always belong to the displayed Agent. */
data class AgentQuickLink(val id: String, val label: String, val icon: Int, val open: () -> Unit)

internal fun agentPanelTarget(progress: Float, velocityDp: Float): Boolean =
    if (abs(velocityDp) >= 50f) velocityDp > 0 else progress >= .5f

private val planHeadingPrefix = Regex("^#+\\s*")

internal fun agentPlanTitle(text: String, fallback: String): String =
    text.lineSequence()
        .map { it.trim().replaceFirst(planHeadingPrefix, "").trim() }
        .firstOrNull { it.isNotEmpty() }
        ?: fallback

private val glide = CubicBezierEasing(.32f, .72f, 0f, 1f)

@Stable
internal class AgentPanelSlide(private val scope: CoroutineScope, private val animated: Boolean) {
    private var motion: Job? = null
    var fraction by mutableFloatStateOf(0f)
        private set
    val visible by derivedStateOf { fraction > 0f }
    var overlayDragging by mutableStateOf(false)
        private set

    private fun settle(open: Boolean, velocity: Float = 0f) {
        motion?.cancel()
        val target = if (open) 1f else 0f
        if (!animated || fraction == target) {
            fraction = target
            return
        }
        motion = scope.launch {
            animate(fraction, target, initialVelocity = velocity,
                animationSpec = if (velocity == 0f) tween(340, easing = glide)
                    else spring(dampingRatio = .85f, stiffness = 158f, visibilityThreshold = .002f),
            ) { value, _ -> fraction = value.coerceIn(0f, 1f) }
            fraction = target
        }
    }

    fun close() = settle(false)

    fun gesture(enabled: Boolean, overlay: Boolean = false, clearFocus: () -> Unit): Modifier {
        if (!enabled) return Modifier
        return Modifier.pointerInput(this, enabled, overlay) {
            val maxWidth = 360.dp.toPx()
            val gutter = 56.dp.toPx()
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                val extent = minOf(maxWidth, size.width.toFloat() - gutter)
                if (extent <= 0f) return@awaitEachGesture
                val opened = fraction >= .5f
                val tracker = VelocityTracker()
                tracker.addPosition(first.uptimeMillis, first.position)
                var dragging = false
                var previous = first.position.x
                try {
                    while (true) {
                        // Children (code panes, selections, lists and chips) have first refusal.
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.singleOrNull()
                        if (change == null || change.id != first.id || change.isConsumed) {
                            if (dragging) settle(opened)
                            break
                        }
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (!change.pressed) {
                            if (dragging) {
                                val speed = -tracker.calculateVelocity().x
                                val dp = speed / density
                                settle(agentPanelTarget(fraction, dp), if (abs(dp) >= 50f) speed / extent else 0f)
                                change.consume()
                            }
                            break
                        }
                        if (!dragging) {
                            val delta = change.position - first.position
                            val slop = viewConfiguration.touchSlop
                            if (abs(delta.y) > slop && abs(delta.y) >= abs(delta.x) * .6f) break
                            if (abs(delta.x) <= slop) continue
                            if (abs(delta.y) > abs(delta.x) * .6f || (delta.x > 0 && !visible)) break
                            dragging = true
                            if (overlay) overlayDragging = true
                            motion?.cancel()
                            clearFocus()
                        }
                        fraction = (fraction + (previous - change.position.x) / extent).coerceIn(0f, 1f)
                        previous = change.position.x
                        change.consume()
                    }
                } finally {
                    if (overlay && dragging) overlayDragging = false
                }
            }
        }
    }
}

@Composable
internal fun rememberAgentSlide(chat: AgentChat, enabled: Boolean): AgentPanelSlide {
    val animate = LocalChatPreferences.current.animations && systemMotionAllowed()
    return key(chat.activity.attachment, enabled, animate) {
        val scope = rememberCoroutineScope()
        remember { AgentPanelSlide(scope, animate) }
    }
}

@Composable
internal fun AgentSlideGesture(slide: AgentPanelSlide, enabled: Boolean): Modifier {
    val focus = LocalFocusManager.current
    return slide.gesture(enabled) { focus.clearFocus() }
        .then(if (slide.visible) Modifier.clearAndSetSemantics {} else Modifier)
}

@Composable
internal fun AgentConversationPanel(
    slide: AgentPanelSlide, chat: AgentChat, backend: String, strings: L10n, actions: AgentScreenActions,
    onControls: () -> Unit, onHandoff: (() -> Unit)?, pane: MutableState<AgentPane>,
) {
    if (!slide.visible && !slide.overlayDragging) return
    if (slide.visible) BackHandler { slide.close() }
    val focus = LocalFocusManager.current
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val radius = style.scaleRadius(24f)
    val scrim = surfaces.scrim
    // A separate host window would lose the opening drag and the system home transition.
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag("agent-panel-layer")
        .then(slide.gesture(true, overlay = true) { focus.clearFocus() })) {
        if (slide.visible) {
            Box(Modifier.fillMaxSize().drawBehind { drawRect(scrim.copy(alpha = scrim.alpha * slide.fraction)) }
                .clickable(interactionSource = null, indication = null, onClickLabel = strings.commonClose) { slide.close() })
            val width = minOf(360.dp, (maxWidth - 56.dp).coerceAtLeast(0.dp))
            Surface(Modifier.align(Alignment.CenterEnd).width(width).fillMaxHeight()
                .graphicsLayer { translationX = size.width * (1f - slide.fraction) }.testTag("agent-quick-panel"),
                shape = DshShapeTokens.cornerShape(radius, 0f, 0f, radius, style.shapes.cornerStyle),
                color = surfaces.sheet.effectiveFill(surfaces.blurEnabled),
            ) {
                AgentPanelContent(chat, backend, strings, actions, onControls, onHandoff, pane, false, slide::close)
            }
        }
    }
}

internal enum class AgentPane { Info, Progress, Lanes, Changes, Usage }

/** Title and /status remain available without swipe gestures, including on a permanent sidebar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentDetails(
    presentation: DetailPresentation, panelModifier: Modifier,
    chat: AgentChat, backend: String, strings: L10n, actions: AgentScreenActions,
    onControls: () -> Unit, onHandoff: (() -> Unit)?, pane: MutableState<AgentPane>, close: () -> Unit,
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
        DetailPresentation.Sheet -> ModalBottomSheet(onDismissRequest = close,
            modifier = Modifier.testTag(AgentTags.Details), containerColor = surface,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { content() }
        DetailPresentation.Panel -> {
            BackHandler(onBack = close)
            Surface(panelModifier.fillMaxHeight().testTag(AgentTags.Details), color = surface) {
                Box { content(); VerticalDivider(Modifier.align(Alignment.CenterStart)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentPanelContent(
    chat: AgentChat, backend: String, strings: L10n, actions: AgentScreenActions,
    onControls: () -> Unit, onHandoff: (() -> Unit)?, pane: MutableState<AgentPane>, full: Boolean, close: () -> Unit,
) {
    val log = chat.timeline
    val started = log.items.isNotEmpty() || chat.acceptedCount > 0 || log.running || log.turns.isNotEmpty()
    val tools = remember(log.items) { log.items.filterIsInstance<ToolChatItem>().filter { it.status == ToolStatus.SUCCEEDED } }
    val changed = remember(tools) { sessionChangedPaths(tools).isNotEmpty() }
    val usage = log.usage
    val panes = buildList {
        add(AgentPane.Info to strings.shellPanelOverview)
        if (log.goal != null || log.todos.isNotEmpty() || log.plans.isNotEmpty()) add(AgentPane.Progress to strings.hubTabProgress)
        if (log.lanes.isNotEmpty() || log.relays.isNotEmpty()) add(AgentPane.Lanes to strings.hubTabSubagents)
        if (changed) add(AgentPane.Changes to strings.hubTabChanges)
        if (usage.max != null || usage.used != null || usage.last != null || usage.cost != null ||
            usage.limits.isNotEmpty() || (started && (chat.capabilities.context || chat.capabilities.compact))) {
            add(AgentPane.Usage to strings.activityUsage)
        }
    }
    // Pane selection belongs to this attachment, not the lifetime of the overlay.
    var selected by pane
    val active = selected.takeIf { choice -> panes.any { it.first == choice } } ?: AgentPane.Info
    if (selected != active) SideEffect { selected = active }
    val links = if (full) emptyList() else actions.quickLinks
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    fun leavePanel(action: () -> Unit) {
        if (leaving || !scope.isActive || !actions.ownsComposer(chat)) return
        leaving = true
        close()
        action()
    }
    fun command(action: () -> Unit) {
        if (actions.activity.canRunCommand(chat)) leavePanel(action)
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AgentMark(chat.backendId, backend)
            Text(backend, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!full) IconButton({ leavePanel { actions.onHistory(chat.backendId) } }, Modifier.testTag("agent-pane-history")) {
                ChatGlyph(0xe0ae, strings.agentBackendHistory)
            }
            if (!full && started) IconButton({ command { actions.onNew(chat.backendId) } }, Modifier.testTag("agent-pane-new-chat"),
                enabled = !chat.configuring && !chat.stopping && !chat.sending && chat.connection == AgentConnection.Connected) {
                ChatGlyph(0xe03f, strings.commonNewChat)
            }
            IconButton(close, Modifier.testTag("agent-pane-close")) { ChatGlyph(0xe002, strings.commonClose) }
        }
        if (panes.size > 1) SecondaryScrollableTabRow(
            selectedTabIndex = panes.indexOfFirst { it.first == active }, edgePadding = 0.dp,
            containerColor = Color.Transparent, minTabWidth = 64.dp,
        ) {
            panes.forEach { (option, title) ->
                Tab(selected = option == active, onClick = { selected = option },
                    text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("agent-pane-" + option.name.lowercase()))
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) {
            when (active) {
                AgentPane.Info -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AgentOverviewRows(chat, backend, strings, { command(onControls) },
                        onHandoff?.let { transfer -> { command(transfer) } }, actions.hostLabel)
                    if (full && chat.connection == AgentConnection.Connected) {
                        AgentActivityButtons(chat, strings) { panel ->
                            leavePanel { actions.activity.open(chat, panel) }
                        }
                    }
                    if (!started && links.isNotEmpty()) DshSheetGroup {
                        links.forEach { link ->
                            DshSettingsRow(link.label, Modifier.testTag("agent-link-" + link.id),
                                leading = { ChatGlyph(link.icon) }, onClick = { leavePanel(link.open) })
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
                            else log.todos.forEach { Text(it.content) }
                        }
                        plans.forEachIndexed { index, plan ->
                            key(plan.id) { AgentPlanCard(plan, latest = index == 0, strings, clock) }
                        }
                    }
                }
                AgentPane.Lanes -> AgentLanes(chat, strings, actions.activity)
                AgentPane.Changes -> AgentChangesTab(tools, strings, log.turns)
                AgentPane.Usage -> AgentUsagePanel(chat, strings, actions.activity, openDetails = {
                    leavePanel { actions.activity.open(chat, AgentPanel.Usage) }
                })
            }
        }
        if (started && links.isNotEmpty()) Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            links.forEach { link ->
                AssistChip(onClick = { leavePanel(link.open) }, label = { Text(link.label) },
                    leadingIcon = { ChatGlyph(link.icon, size = 16) }, modifier = Modifier.testTag("agent-link-" + link.id))
            }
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
