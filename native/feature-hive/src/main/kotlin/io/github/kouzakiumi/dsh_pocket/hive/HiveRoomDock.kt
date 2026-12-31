package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerActionKey
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ComposerKeyMode
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.ChatShimmerText
import io.github.kouzakiumi.dsh_pocket.chat.systemMotionAllowed
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val dockPreference = "chat_dock_folded"

/** A member's previous two distinct activities stay available while the live card is folded. */
internal data class HiveWorkTrace(val since: Long, val doing: String?, val earlier: List<String> = emptyList()) {
    fun note(next: String?) = if (next == null || next == doing) this
        else copy(doing = next, earlier = (earlier + listOfNotNull(doing)).takeLast(2))
}

@Composable
internal fun HiveRoomDock(
    room: String, view: HiveRoomView, state: HiveRoomScreenState, s: L10n, callbacks: HiveRoomCallbacks,
    maxDetail: Dp, wide: Boolean, live: Boolean, showLive: (Boolean) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    val changes = remember(prefs) { Channel<Boolean>(Channel.CONFLATED) }
    var touched by remember { mutableStateOf(false) }
    var folded by remember { mutableStateOf(true) }
    LaunchedEffect(prefs) {
        val stored = withContext(Dispatchers.IO) { runCatching { prefs.boolean(dockPreference) }.getOrNull() }
        if (!touched && stored != null) folded = stored
        for (value in changes) withContext(Dispatchers.IO) { runCatching { prefs.putBoolean(dockPreference, value) } }
    }
    val haptic = LocalHapticFeedback.current
    val now = LocalHiveRoomTime.current
    val workers = view.workers(state.host, room)
    val tasks = view.tasks.values
    val stuck = view.stalledTask(state.host, room, now)
    val hasTasks = view.paused || tasks.isNotEmpty()
    val deck = hasTasks && workers.isNotEmpty()
    val stack = deck && folded
    val canOpen = tasks.isNotEmpty() && !wide
    var tasksFront by remember(stack) { mutableStateOf(false) }
    var previous by remember { mutableStateOf(emptyMap<String, HiveWorkTrace>()) }
    var leader by remember { mutableStateOf<String?>(null) }
    val traces = workers.associate { (seat, session) ->
        val details = if (session.still == null) s.hiveNowText(session, now) else null
        seat.id to (previous[seat.id] ?: HiveWorkTrace(now, null)).note(details)
    }
    val alive = workers.filter { !it.second.waiting && it.second.still == null }
    val lead = alive.firstOrNull { traces[it.first.id]?.doing != previous[it.first.id]?.doing }
        ?: alive.firstOrNull { it.first.id == leader } ?: alive.firstOrNull() ?: workers.firstOrNull()
    SideEffect {
        previous = traces
        leader = lead?.first?.id
    }
    val board = state.activeTab == HiveRoomTab.Board
    LaunchedEffect(stack, canOpen, workers.isEmpty(), board) {
        if (stack || workers.isEmpty() || board) showLive(false)
        if (board && (stack || !canOpen)) callbacks.onSelectTab(HiveRoomTab.Timeline)
    }
    fun fold(next: Boolean) {
        if (next) {
            showLive(false)
            if (board) callbacks.onSelectTab(HiveRoomTab.Timeline)
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        touched = true
        folded = next
        changes.trySend(next)
    }
    fun turn(): Boolean {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        tasksFront = !tasksFront
        return true
    }
    if (!hasTasks && workers.isEmpty()) return
    val density = LocalDensity.current.density
    var drag by remember { mutableFloatStateOf(0f) }
    val swipe = rememberDraggableState { drag += it }
    val gesture = if (stack) Modifier.testTag("hive-dock-folded")
        .draggable(swipe, Orientation.Vertical, onDragStarted = { drag = 0f },
            onDragStopped = { if (abs(it) / density > 300 || abs(drag) / density > 16.8f) turn() })
        .clickable(role = Role.Button, onClickLabel = s.chatDockSpread) { fold(false) }
        .semantics {
            contentDescription = s.chatDockFolded(2L)
            customActions = listOf(CustomAccessibilityAction(s.chatDockNext, ::turn),
                CustomAccessibilityAction(s.chatDockPrevious, ::turn))
        } else Modifier

    val stop = callbacks.onStopRoom?.takeIf { view.stopScope(state.host, room, now, workers) != null }
    val done = tasks.count { it.state == HiveRoomTaskState.Done }
    val question = tasks.firstOrNull { it.state == HiveRoomTaskState.Need }
    val doing = tasks.filter { it.state == HiveRoomTaskState.Doing }.sortedByDescending { it.progress }
    val current = doing.firstOrNull()
    val who = view.seats[current?.who]
    val silent = workers.firstOrNull { (seat, session) -> session.still != null && doing.any { it.who == seat.id } }
    val waiting = view.seats.values.firstOrNull { state.host.observedSession(room, it)?.waiting == true }
    val taskWords = when {
        view.paused -> s.roomPaused
        stuck != null -> s.roomStuck(stuck.title)
        silent != null -> s.hiveStillWho(silent.first.displayName,
            ((now - checkNotNull(silent.second.still)) / 60_000).coerceAtLeast(1))
        question != null -> s.hiveWaitsOn(question.title)
        waiting != null -> s.roomHeldUp(waiting.displayName)
        current == null && workers.isNotEmpty() -> s.hiveThinking(workers.joinToString("、") { it.first.displayName })
        done == tasks.size -> s.hiveAllDone
        view.each && doing.isNotEmpty() -> s.hiveThinking(doing.joinToString("、") { view.seats[it.who]?.displayName.orEmpty() })
        who != null && current != null -> s.hiveDoing(who.displayName, current.title)
        current != null -> current.title
        else -> s.hiveNobodyYet
    }

    val motion = LocalChatPreferences.current.animations && systemMotionAllowed()
    val resize = if (motion) Modifier.animateContentSize(tween(190)) else Modifier
    Column(Modifier.fillMaxWidth().padding(horizontal = DshSpace.floatInset, vertical = 2.dp).then(resize),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (hasTasks && (!stack || tasksFront)) Row(verticalAlignment = Alignment.Bottom) {
            HiveDockCard(Modifier.weight(1f).then(gesture), stack, board && canOpen && !stack, maxDetail,
                tag = if (board) HiveRoomTags.TabTimeline else HiveRoomTags.TabBoard, label = s.roomBoard,
                title = taskWords, extra = if (tasks.isEmpty()) null else "$done/" + tasks.size, member = null,
                progress = if (tasks.isEmpty()) null else done.toFloat() / tasks.size,
                toggle = if (!canOpen) null else ({
                    showLive(false)
                    callbacks.onSelectTab(if (board) HiveRoomTab.Timeline else HiveRoomTab.Board)
                })) {
                HiveTaskBoardContent(room, view, s, callbacks.onAnswerTask, callbacks.onAssign,
                    state.inactiveTasks, onAddTask = callbacks.onAddTask,
                    state = state, onAction = callbacks.onTaskAction)
            }
            if (deck && !stack) {
                IconButton({ fold(true) }, Modifier.size(48.dp).testTag("hive-dock-fold")) {
                    ChatGlyph(0xe052, s.chatDockFold, size = 20)
                }
            } else if (stop != null) StopRoomButton(s) { stop(room) }
        }
        if (lead != null && (!stack || !tasksFront)) Row(verticalAlignment = Alignment.Bottom) {
            val (seat, session) = lead
            val detail = liveWords(session, traces[seat.id], now, s)
            HiveDockCard(Modifier.weight(1f).then(gesture), stack, live && !stack && !board, maxDetail,
                tag = "hive-live-toggle", label = s.hiveNowTitle, title = if (live) s.hiveNowTitle else seat.displayName + "  " + detail,
                extra = if (!live && workers.size > 1) "+" + (workers.size - 1) else null, member = seat, progress = null,
                alive = !live && !session.waiting && session.still == null,
                toggle = {
                    if (board) callbacks.onSelectTab(HiveRoomTab.Timeline)
                    showLive(!live)
                }) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag(HiveRoomTags.MemberStrip)) {
                    for ((worker, currentSession) in workers) key(worker.id) {
                        LiveWorker(room, worker, currentSession, traces[worker.id], state.host, view, s, now, callbacks)
                    }
                }
            }
            if (stop != null) StopRoomButton(s) { stop(room) }
        }
    }
}

@Composable
private fun StopRoomButton(s: L10n, stop: () -> Unit) {
    ChatComposerActionKey(s.roomStopAll, HiveRoomTags.StopRoom, ComposerKeyMode.StopRun,
        enabled = true, onTap = stop)
}

@Composable
private fun HiveDockCard(
    modifier: Modifier, stack: Boolean, open: Boolean, maxDetail: Dp, tag: String, label: String,
    title: String, extra: String?, member: HiveRoomSeat?, progress: Float?, toggle: (() -> Unit)?,
    alive: Boolean = false, content: @Composable () -> Unit,
) {
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val cardShape = if (open) style.cardShape() else style.pillShape(40f)
    val glass = if (open) surfaces.card else surfaces.pill
    Box(modifier) {
        if (stack) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth(.95f).height(32.dp)
            .background(glass.fill.copy(alpha = glass.fill.alpha * 0.72f), cardShape))
        Surface(Modifier.fillMaxWidth().padding(top = if (stack) 6.dp else 0.dp)
            .dshGlassSurface(cardShape, glass, surfaces.blurEnabled),
            shape = cardShape, color = androidx.compose.ui.graphics.Color.Transparent) {
            Column {
                if (open && maxDetail > 0.dp) {
                    Box(Modifier.fillMaxWidth().heightIn(max = maxDetail)) { content() }
                    HorizontalDivider()
                }
                val action = if (stack) Modifier else Modifier.testTag(tag)
                    .semantics { contentDescription = label }
                    .then(if (toggle == null) Modifier else Modifier.clickable(onClick = toggle))
                Row(Modifier.fillMaxWidth().then(action).heightIn(min = 40.dp).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (member != null) HiveLiveMark(member.agent, member.label, alive)
                    else ChatGlyph(0xe02a, size = 18, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ChatShimmerText(title, alive, MaterialTheme.typography.labelLarge, Modifier.weight(1f),
                        overflow = TextOverflow.Ellipsis, maxLines = 1)
                    if (extra != null) Text(extra, style = MaterialTheme.typography.labelMedium)
                    if (progress != null) LinearProgressIndicator({ progress }, Modifier.width(34.dp))
                    if (!stack && toggle != null) ChatGlyph(if (open) 0xe007 else 0xe008,
                        size = 16, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun liveWords(session: HiveHostSession, trace: HiveWorkTrace?, now: Long, s: L10n) = when {
    session.waiting -> s.hiveWaitsForYou
    session.still != null -> s.hiveStill(((now - session.still) / 60_000).coerceAtLeast(1))
    else -> trace?.doing ?: s.roomLiveThinking
}

@Composable
internal fun HiveLiveMark(agent: String, label: String, alive: Boolean) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val light = MaterialTheme.colorScheme.primary
    val turn = if (alive && LocalChatPreferences.current.animations && systemMotionAllowed()) {
        rememberInfiniteTransition(label = "work").animateFloat(0f, 360f,
            infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "work phase")
    } else null
    Box(Modifier.size(26.dp).drawBehind {
        val rim = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(track, style = rim)
        if (turn != null) drawArc(light, turn.value, 65f, false, style = rim)
    }, contentAlignment = Alignment.Center) {
        ChatAgentMark(agent, label, 16)
    }
}

@Composable
private fun LiveWorker(
    room: String, seat: HiveRoomSeat, session: HiveHostSession, trace: HiveWorkTrace?, host: HiveHostView,
    view: HiveRoomView, s: L10n, now: Long, callbacks: HiveRoomCallbacks,
) {
    val direct = host.seatTarget(room, seat.id)?.let { host.directSession(it) }
    val open = host.memberAction(room, seat, LocalHiveProfiles.current, callbacks)
    val task = view.held(seat.id)
    val alive = !session.waiting && session.still == null
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HiveLiveMark(seat.agent, seat.label, alive)
        Column(Modifier.weight(1f).testTag(HiveRoomTags.member(session.key))
            .clickable(enabled = open != null) { open?.invoke() }.padding(vertical = 4.dp)) {
            val since = trace?.since ?: now
            Text(seat.displayName + if (now - since >= 60_000) "  " + s.roomSpan(since, now) else "",
                style = MaterialTheme.typography.titleSmall)
            if (task != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
                if (task.steps.size in 2..8) repeat(task.steps.size) { index ->
                    val tint = if (index < task.step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    Spacer(Modifier.padding(start = 2.dp).size(8.dp, 4.dp).background(tint, MaterialTheme.shapes.small))
                }
            }
            AnimatedContent(liveWords(session, trace, now, s), label = "live activity", transitionSpec = {
                (fadeIn() + slideInVertically { it / 2 }) togetherWith (fadeOut() + slideOutVertically { -it / 2 })
            }) { words ->
                ChatShimmerText(words, alive, MaterialTheme.typography.bodySmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            if (alive) trace?.earlier?.asReversed()?.forEach {
                Text(s.roomLiveBefore(it), style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (callbacks.onManageMember != null) {
            TextButton({ callbacks.onManageMember.invoke(room, seat.id) }, Modifier.testTag(HiveRoomTags.manage(seat.id))) {
                Text(s.commonMore)
            }
        }
        if (direct != null && callbacks.onStopMember != null) {
            TextButton({ callbacks.onStopMember.invoke(direct.key) }, Modifier.testTag(HiveRoomTags.stopMember(direct.key))) {
                Text(s.botsStopMember, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
internal fun HiveWaitingRoom(
    roomId: String,
    view: HiveRoomView,
    state: HiveRoomScreenState,
    callbacks: HiveRoomCallbacks,
    strings: L10n,
) {
    val profiles = LocalHiveProfiles.current
    val owners = LocalHiveAskOwners.current
    for (seat in view.seats.values) {
        val session = state.host.observedSession(roomId, seat) ?: continue
        if ((session.waiting || session.asks.isNotEmpty()) && view.held(seat.id)?.state != HiveRoomTaskState.Need &&
            state.host.pendingAsks(seat.node, session, owners).isEmpty()) {
            val name = seat.displayName
            val open = state.host.memberAction(roomId, seat, profiles, callbacks)
            Row(Modifier.fillMaxWidth().testTag("hive-held-" + session.key)
                .clickable(enabled = open != null) { open?.invoke() }
                .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                ChatAgentMark(session.agent, session.label, 22)
                Text(strings.roomHeldUp(name), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (open != null) Text(strings.roomSee, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (!view.over) {
        val away = view.away(state.host)
        if (away.isNotEmpty()) Text(strings.roomAway(away.joinToString("、") { it.displayName }),
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
    val task = view.tasks.values.firstOrNull { it.state == HiveRoomTaskState.Need && it.id !in state.inactiveTasks }
    if (task != null && callbacks.onAnswerTask != null && state.activeTab == HiveRoomTab.Timeline) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).testTag("hive-room-question"),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                view.seats[task.who]?.let { ChatAgentMark(it.agent, it.label, 22) }
                Text(task.question ?: task.title, style = MaterialTheme.typography.titleSmall)
            }
            HiveTaskAnswer(task, roomId, callbacks.onAnswerTask, true, strings)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HiveTaskAnswer(
    task: HiveRoomTask, roomId: String, answer: (String, String, String) -> Unit, enabled: Boolean, strings: L10n,
) {
    var other by remember(roomId, task.id, task.rev) { mutableStateOf(task.options.isEmpty()) }
    var response by remember(roomId, task.id, task.rev) { mutableStateOf("") }
    if (!other) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            task.options.forEachIndexed { index, option ->
                OutlinedButton({ answer(roomId, task.id, option) }, Modifier.testTag(HiveRoomTags.taskOption(task.id, index)),
                    enabled = enabled && option.isNotBlank()) { Text(option, maxLines = 1) }
            }
            TextButton({ other = true }, Modifier.testTag("hive-task-other-" + task.id), enabled = enabled) {
                Text(strings.roomOther)
            }
        }
    }
    if (other) {
        fun send() { if (enabled && response.isNotBlank()) answer(roomId, task.id, response.trim()) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                response, { if (it.length <= 100_000) response = it },
                Modifier.weight(1f).testTag("hive-task-answer-" + task.id), enabled = enabled,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                placeholder = { Text(strings.roomOther) }, maxLines = 5,
            )
            TextButton(::send, Modifier.testTag("hive-task-send-" + task.id),
                enabled = response.isNotBlank() && enabled) { Text(strings.commonSend) }
        }
    }
}
