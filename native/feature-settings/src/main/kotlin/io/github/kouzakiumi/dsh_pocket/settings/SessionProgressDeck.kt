package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatShimmerText
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

@Composable
internal fun ProgressDeck(
    s: L10n, cards: List<DockCard>, folded: Boolean, onFold: (Boolean) -> Unit,
    progress: NativeChatProgress, todos: DockTodos?, goal: ProgressGoal?, activity: DockActivity?,
    busy: Boolean, reducedMotion: Boolean, onGoal: () -> Unit, onTrajectory: () -> Unit,
    sameClock: Boolean = false, running: Boolean = activity != null, showWhale: Boolean = true,
    showTokens: Boolean = true,
    accessory: (@Composable () -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val stacked = folded && cards.size > 1
    var turns by remember(cards, stacked) { mutableIntStateOf(0) }
    var todoOpen by remember(todos != null) { mutableStateOf(false) }
    fun fold(value: Boolean) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onFold(value)
    }
    fun turn(delta: Int): Boolean {
        if (delta != 0) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            turns = Math.floorMod(turns + delta, cards.size)
        }
        return true
    }
    val pill = DshThemeTokens.style.pillShape(36f)
    val surface = DshThemeTokens.surfaces.pill
    val shown = if (stacked) listOf(cards.dockFront(turns)) else cards
    val peeks = if (stacked) minOf(cards.lastIndex, 2) else 0
    val density = LocalDensity.current.density
    var drag by remember { mutableFloatStateOf(0f) }
    val swipe = rememberDraggableState { delta -> drag += delta }
    val action = if (!stacked) Modifier else Modifier
        .testTag("progress-deck")
        .draggable(swipe, Orientation.Vertical, onDragStarted = { drag = 0f },
            onDragStopped = { turn(dockTurn(drag / density, it / density)) })
        .clickable(role = Role.Button, onClickLabel = s.chatDockSpread) { fold(false) }
        .clearAndSetSemantics {
            contentDescription = s.chatDockFolded(cards.size.toLong())
            customActions = listOf(
                CustomAccessibilityAction(s.chatDockNext) { turn(1) },
                CustomAccessibilityAction(s.chatDockPrevious) { turn(-1) },
            )
        }

    // Keep the input and approvals reachable on small screens and with large fonts.
    val config = LocalConfiguration.current
    val keyboard = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
    val available = (config.screenHeightDp.dp - keyboard).coerceAtLeast(0.dp)
    val limit = (available * 0.5f).coerceAtLeast(56.dp)
    val surfaces = DshThemeTokens.surfaces
    val fill = surface.effectiveFill(surfaces.blurEnabled)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxAccessory = maxWidth / 2
        if (stacked) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f).animateContentSize().then(action)) {
                    for (index in peeks downTo 1) {
                        Box(Modifier.align(Alignment.TopCenter).padding(top = (6 * (peeks - index)).dp)
                            .fillMaxWidth(1f - 0.05f * index).height(36.dp)
                            .background(fill.copy(alpha = fill.alpha * (1f - 0.18f * index)), pill)
                            .border(surface.hairlineWidthDp.dp, surface.hairline, pill))
                    }
                    Column(Modifier.fillMaxWidth().padding(top = (6 * peeks).dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (card in shown) key(card) {
                            Column(Modifier.fillMaxWidth().dshGlassSurface(pill, surface)) {
                                when (card) {
                                    DockCard.Timeline -> TimelinePill(s, progress, stacked = true)
                                    DockCard.Todos -> if (todos != null) {
                                        TodoPill(s, todos, stacked = true, open = false) {}
                                    }
                                    DockCard.Goal -> if (goal != null) GoalPill(s, goal, stacked = true, busy, onGoal)
                                    DockCard.Activity -> if (activity != null) ActivityPill(
                                        s, progress, activity, todos.takeIf { folded && running }, stacked = true,
                                        reducedMotion, sameClock, showWhale, showTokens, onTrajectory,
                                    )
                                }
                            }
                        }
                    }
                }
                if (accessory != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.widthIn(max = maxAccessory)) { accessory() }
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.fillMaxWidth().heightIn(max = limit).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((index, card) in shown.withIndex()) key(card) {
                        val expanded = card == DockCard.Todos && todoOpen
                        Row(verticalAlignment = if (accessory != null && index == shown.lastIndex) Alignment.Bottom else Alignment.Top) {
                            val shape = if (expanded) DshThemeTokens.style.cardShape() else pill
                            Column(Modifier.weight(1f).dshGlassSurface(shape, if (expanded) surfaces.card else surface)) {
                                when (card) {
                                    DockCard.Timeline -> TimelinePill(s, progress, stacked = false)
                                    DockCard.Todos -> if (todos != null) {
                                        TodoPill(s, todos, stacked = false, open = todoOpen) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            todoOpen = !todoOpen
                                        }
                                    }
                                    DockCard.Goal -> if (goal != null) GoalPill(s, goal, stacked = false, busy, onGoal)
                                    DockCard.Activity -> if (activity != null) ActivityPill(
                                        s, progress, activity, todos.takeIf { folded && running }, stacked = false,
                                        reducedMotion, sameClock, showWhale, showTokens, onTrajectory,
                                    )
                                }
                            }
                            if (cards.size > 1 && index == 0) {
                                Spacer(Modifier.width(8.dp))
                                Box(Modifier.size(36.dp).dshGlassSurface(pill, surface, surfaces.blurEnabled)
                                    .clickable(role = Role.Button) { fold(true) }
                                    .semantics { contentDescription = s.chatDockFold },
                                    contentAlignment = Alignment.Center) {
                                    ProgressGlyph(Glyph.Fold)
                                }
                            }
                            if (accessory != null && index == shown.lastIndex) {
                                Spacer(Modifier.width(8.dp))
                                Box(Modifier.widthIn(max = maxAccessory)) { accessory() }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PillRow(
    modifier: Modifier, icon: Glyph, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    content: @Composable RowScope.() -> Unit,
) {
    Row(modifier.fillMaxWidth().heightIn(min = 36.dp).padding(start = 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ProgressGlyph(icon, tint)
        Spacer(Modifier.width(12.dp))
        content()
    }
}

@Composable
private fun PillText(text: String, modifier: Modifier = Modifier, title: Boolean = false,
                     color: Color = if (title) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, modifier, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = if (title) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall)
}

@Composable
private fun GoalPill(s: L10n, goal: ProgressGoal, stacked: Boolean, busy: Boolean, onClick: () -> Unit) {
    val muted = DshThemeTokens.colors.textTertiary
    val stopped = goal.phase == "paused" || goal.disarmed
    val (glyph, status, tint) = when {
        goal.phase == "blocked" -> Triple(Glyph.Warning, s.chatGoalBlocked, DshThemeTokens.colors.warning)
        stopped -> Triple(Glyph.Pause, s.commonPaused, muted)
        else -> Triple(Glyph.Goal, null, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val headline = goal.headline
    val label = if (status == null) s.chatGoalSemantics(headline) else s.chatGoalStateSemantics(headline, status)
    val action = if (stacked) Modifier else Modifier.testTag("progress-dock-goal")
        .clickable(enabled = !busy, onClickLabel = s.chatGoalActions, role = Role.Button, onClick = onClick)
        .clearAndSetSemantics { contentDescription = label }
    PillRow(action, glyph, tint) {
        PillText(s.chatGoal, title = true)
        Spacer(Modifier.width(6.dp))
        PillText(headline, Modifier.weight(1f), color = if (stopped) muted else MaterialTheme.colorScheme.onSurfaceVariant)
        if (status != null) PillText(status, Modifier.padding(start = 10.dp), title = true, color = tint)
        Spacer(Modifier.width(10.dp))
        if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp)
        else ProgressGlyph(Glyph.More, muted)
    }
}

@Composable
fun SessionChecklist(strings: L10n, rows: List<NativeProgressTodo>, running: Boolean) {
    if (rows.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val surfaces = DshThemeTokens.surfaces
    val shape = if (open) DshThemeTokens.style.cardShape() else DshThemeTokens.style.pillShape(36f)
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)
        .dshGlassSurface(shape, if (open) surfaces.card else surfaces.pill, surfaces.blurEnabled)) {
        TodoPill(strings, DockTodos(rows, running, strings), stacked = false, open = open) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            open = !open
        }
    }
}

@Composable
private fun TodoPill(s: L10n, todos: DockTodos, stacked: Boolean, open: Boolean, toggle: () -> Unit) {
    val label = s.chatTodoSemantics(todos.count, todos.label)
    val action = if (stacked) Modifier else Modifier.testTag("progress-todos")
        .clickable(role = Role.Button, onClickLabel = if (open) s.chatCollapseTodos else s.chatExpandTodos, onClick = toggle)
        .clearAndSetSemantics { contentDescription = label }
    PillRow(action, Glyph.Todos) {
        PillText(todos.count, title = true)
        PillText(" · " + todos.label, Modifier.weight(1f))
        ProgressLine(todos.fraction)
        val angle by animateFloatAsState(if (open) 180f else 0f, label = "checklist")
        Icon(DshIcons.ChevronRight, null, Modifier.padding(start = 10.dp).size(20.dp).rotate(angle - 90f),
            tint = DshThemeTokens.colors.textTertiary)
    }
    if (open) TodoList(s, todos)
}

@Composable
private fun TodoList(s: L10n, todos: DockTodos) {
    val height = minOf(196.dp, LocalConfiguration.current.screenHeightDp.dp * 0.3f)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = todos.current.coerceAtLeast(0))
    // Centre the item being worked on once when opening. Do not fight the user's subsequent scroll.
    LaunchedEffect(list) {
        val current = todos.current
        if (current >= 0) {
            val row = snapshotFlow { list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current } }
                .filterNotNull().first()
            val offset = ((list.layoutInfo.viewportSize.height - row.size) / 2).coerceAtLeast(0)
            list.scrollToItem(current, -offset)
        }
    }
    LazyColumn(Modifier.testTag("progress-checklist").fillMaxWidth().heightIn(max = height), state = list,
        contentPadding = PaddingValues(start = 8.dp, end = 16.dp, bottom = 8.dp)) {
        items(todos.rows.size) { index ->
            val todo = todos.rows[index]
            val muted = DshThemeTokens.colors.textTertiary
            val (glyph, tint, status) = when (todo.status) {
                "completed" -> Triple(Glyph.Completed, DshThemeTokens.colors.success, s.commonCompleted)
                "in_progress" -> Triple(Glyph.Working, MaterialTheme.colorScheme.primary, s.commonInProgress)
                else -> Triple(Glyph.Pending, muted, s.chatTodoNotStarted)
            }
            val label = s.chatTodoItemSemantics(todo.content, status)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).clearAndSetSemantics { contentDescription = label }) {
                ProgressGlyph(glyph, tint)
                Spacer(Modifier.width(12.dp))
                Text(todo.content, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (glyph == Glyph.Completed) muted else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (glyph == Glyph.Working) FontWeight.SemiBold else null)
            }
        }
    }
}

@Composable
private fun ProgressLine(fraction: Float) {
    val pill = RoundedCornerShape(18.dp)
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.padding(start = 10.dp).size(28.dp, 3.dp).clip(pill).background(color.copy(alpha = 0.15f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(color, pill))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActivityPill(
    s: L10n, progress: NativeChatProgress, activity: DockActivity,
    todos: DockTodos?, stacked: Boolean, reducedMotion: Boolean, sameClock: Boolean, showWhale: Boolean,
    showTokens: Boolean, onClick: () -> Unit,
) {
    var stats by remember { mutableStateOf(false) }
    LaunchedEffect(stats) { if (stats) { delay(4000); stats = false } }
    val rate = progress.rate
    val gauge = remember(rate == null) { DockSpeedGauge() }
    var speed by remember(gauge) { mutableDoubleStateOf(0.0) }
    var level by remember(gauge) { mutableIntStateOf(1) }
    LaunchedEffect(rate, sameClock) {
        if (rate == null) return@LaunchedEffect
        do {
            val now = System.currentTimeMillis()
            speed = rate.tokensPerSecond(now, sameClock)
            level = gauge.update(speed, now)
            if (speed <= 0 && level == 1) break
            delay(250)
        } while (true)
    }
    val action = if (stacked) Modifier else Modifier.testTag("progress-activity")
        .combinedClickable(role = Role.Button, onClickLabel = s.chatViewTurnTrace,
            onLongClick = { stats = true }, onClick = onClick)
    Row(action.fillMaxWidth().heightIn(min = 36.dp).padding(start = if (showWhale) 5.dp else 14.dp,
        end = 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (showWhale) ProgressActivitySprite(activity, s, reducedMotion, level)
        val step = progress.stepStartedAt
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            ChatShimmerText(activity.title, active = !reducedMotion &&
                activity.title != s.commonWaitingApproval && activity.title != s.commonWaitingAnswer,
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis, exclusive = false)
            if (stats && (step != null || (showTokens && rate != null))) {
                ActivityClock(step, Modifier.weight(1f).padding(start = 6.dp), s, speed.takeIf { showTokens && rate != null })
            } else {
                ActivityDetail(s, activity, progress, Modifier.weight(1f).padding(start = 6.dp))
            }
        }
        val since = progress.turnStartedAt ?: step
        if (since != null) ActivityClock(since, Modifier.padding(start = 6.dp))
        if (todos != null) {
            val long = LocalConfiguration.current.screenWidthDp >= 390
            val count = if (long) s.chatProgress(todos.done.toLong(), todos.rows.size.toLong()) else todos.count
            PillText(count, Modifier.padding(start = 10.dp))
            ProgressLine(todos.fraction)
        }
    }
}

@Composable
private fun ActivityDetail(s: L10n, activity: DockActivity, progress: NativeChatProgress, modifier: Modifier) {
    val copy = activity.copy
    if (copy == null || copy.narration != null) {
        PillText(copy?.narration ?: activity.detail, modifier)
        return
    }
    val phrases = remember(s) { ActivityPhrases(s) }
    val turn = progress.turnStartedAt
    val step = progress.stepStartedAt
    val skew = progress.clockSkewMs
    val value = key(phrases, copy, turn, step, skew) {
        val now = remember { System.currentTimeMillis() }
        produceState(remember { phrases.line(copy, turn, step, now, skew) }) {
            val start = step ?: turn ?: return@produceState
            while (true) {
                val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0L)
                delay(ActivityWindow - elapsed % ActivityWindow)
                value = phrases.line(copy, turn, step, System.currentTimeMillis(), skew)
            }
        }
    }
    PillText(if (activity.detail.isEmpty()) value.value else "${activity.detail} · ${value.value}", modifier)
}

@Composable
private fun ActivityClock(started: Long?, modifier: Modifier, step: L10n? = null, speed: Double? = null) {
    val clock = if (started == null) null else produceState(progressClock(System.currentTimeMillis() - started), started) {
        while (true) {
            val elapsed = System.currentTimeMillis() - started
            value = progressClock(elapsed)
            delay(1000 - elapsed.coerceAtLeast(0) % 1000)
        }
    }.value
    val text = if (step == null) clock.orEmpty() else listOfNotNull(
        clock?.let { step.chatCurrentStep(it) },
        speed?.let { if (it >= 1.0) step.chatTokensPerSecond(it.roundToLong()) else step.chatNoTokensStreaming },
    ).joinToString(" · ")
    PillText(text, modifier, color = DshThemeTokens.colors.textTertiary)
}

private enum class Glyph { Todos, Goal, Pause, Warning, More, Fold, Completed, Working, Pending }

@Composable
private fun ProgressGlyph(icon: Glyph, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val modifier = Modifier.size(20.dp).padding(1.dp)
    if (icon == Glyph.Warning) {
        Icon(DshIcons.Warning, null, modifier, tint = color)
        return
    }
    Canvas(modifier) {
        val u = size.width / 18f
        val stroke = 1.6f * u
        fun line(x: Int, y: Int, endX: Int, endY: Int) =
            drawLine(color, Offset(u * x, u * y), Offset(u * endX, u * endY), stroke, StrokeCap.Round)
        when (icon) {
            Glyph.Goal -> {
                line(4, 16, 4, 2); line(4, 2, 14, 2); line(14, 2, 12, 6)
                line(12, 6, 14, 10); line(14, 10, 4, 10)
            }
            Glyph.Pause -> { line(6, 4, 6, 14); line(12, 4, 12, 14) }
            Glyph.More -> for (i in 4..14 step 5) drawCircle(color, 1.4f * u, Offset(i * u, 9 * u))
            Glyph.Todos -> for (i in 4..14 step 5) {
                line(7, i, 15, i)
                if (icon == Glyph.Todos) { line(2, i, 3, i + 1); line(3, i + 1, 5, i - 1) }
                else drawCircle(color, u, Offset(3 * u, i * u))
            }
            Glyph.Fold -> {
                line(5, 3, 9, 7); line(9, 7, 13, 3)
                line(5, 15, 9, 11); line(9, 11, 13, 15)
            }
            Glyph.Pending, Glyph.Completed, Glyph.Working -> {
                drawCircle(color, 7 * u, style = Stroke(stroke))
                if (icon == Glyph.Working) drawCircle(color, 3 * u)
                if (icon == Glyph.Completed) { line(5, 9, 8, 12); line(8, 12, 13, 6) }
            }
            Glyph.Warning -> Unit
        }
    }
}
