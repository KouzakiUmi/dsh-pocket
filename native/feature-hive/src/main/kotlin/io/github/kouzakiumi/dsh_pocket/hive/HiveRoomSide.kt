package io.github.kouzakiumi.dsh_pocket.hive

import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.delay
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark

internal val LocalHiveRoomTime = compositionLocalOf { System.currentTimeMillis() }

@Composable
internal fun HiveRoomFrame(
    state: HiveRoomScreenState, view: HiveRoomView?, strings: L10n, callbacks: HiveRoomCallbacks, modifier: Modifier,
    content: @Composable ColumnScope.(openDetails: (() -> Unit)?) -> Unit,
) {
    val id = state.selectedRoomId
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val dial = rememberHiveDial(state, view, strings, callbacks)
    val owner = LocalLifecycleOwner.current
    val now by produceState(System.currentTimeMillis(), owner, id, view != null) {
        if (view != null && id != null) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(10_000)
            }
        }
    }
    CompositionLocalProvider(LocalHiveDial provides dial, LocalHiveRoomTime provides now) {
        BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { dial.origin = it.positionInRoot() }) {
            val wide = maxWidth >= 960.dp && view != null
            val width = (maxWidth * .86f).coerceIn(280.dp, 380.dp).coerceAtMost(maxWidth)
            val pixels = with(LocalDensity.current) { width.toPx().coerceAtLeast(1f) }
            var shown by remember(id, wide, view != null) { mutableFloatStateOf(0f) }
            var motion by remember(id, wide, view != null) { mutableStateOf<Job?>(null) }
            fun settle(open: Boolean, velocity: Float = 0f) {
                motion?.cancel()
                if (open) focus.clearFocus()
                motion = scope.launch {
                    animate(shown, if (open) 1f else 0f, initialVelocity = velocity,
                        animationSpec = if (velocity == 0f) tween(if (open) 320 else 220)
                        else spring(dampingRatio = .82f, stiffness = 430f)) { value, _ ->
                        shown = value.coerceIn(0f, 1f)
                    }
                }
            }
            val show = if (view != null && !wide) ({ settle(true) }) else null
            val slide = if (show == null) Modifier else Modifier.pointerInput(id, pixels) {
                val tracker = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = {
                        motion?.cancel()
                        tracker.resetTracking()
                        focus.clearFocus()
                    },
                    onDragEnd = {
                        val speed = -tracker.calculateVelocity().x
                        if (kotlin.math.abs(speed) < 50.dp.toPx()) settle(shown >= .5f)
                        else settle(speed > 0, speed / pixels)
                    },
                    onDragCancel = { settle(shown >= .5f) },
                ) { change, dx ->
                    tracker.addPosition(change.uptimeMillis, change.position)
                    shown = (shown - dx / pixels).coerceIn(0f, 1f)
                }
            }
            Box(Modifier.fillMaxSize().then(slide)) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxHeight()) { content(show) }
                    if (wide && id != null && view != null) {
                        Box(Modifier.width(360.dp).fillMaxHeight().systemBarsPadding()) {
                            HiveTaskBoardContent(id, view, strings, callbacks.onAnswerTask, callbacks.onAssign,
                                state.inactiveTasks, onAddTask = callbacks.onAddTask,
                                state = state, onAction = callbacks.onTaskAction)
                        }
                    }
                }
                if (!wide && shown > 0f && id != null && view != null) {
                    BackHandler { settle(false) }
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = .28f * shown))
                        .clickable(interactionSource = null, indication = null) { settle(false) })
                    HiveRoomSide(id, view, state, callbacks, strings,
                        Modifier.align(Alignment.CenterEnd).width(width).offset { IntOffset((pixels * (1f - shown)).roundToInt(), 0) }
                            .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))) { settle(false) }
                }
            }
            HiveDialLayer()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiveMembersKey(
    room: String, view: HiveRoomView, state: HiveRoomScreenState, s: L10n, callbacks: HiveRoomCallbacks,
) {
    val dial = LocalHiveDial.current
    HiveRecipientKey(view, callbacks.onSelectRecipient != null, s)
    if (dial.menu) {
        fun close() { dial.menu = false }
        DshBottomSheet(onDismissRequest = ::close, title = s.roomMembersTitle) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
                .testTag("hive-members-panel")) {
                for (seat in view.seats.values) HiveMemberRow(room, seat, view, state, callbacks, s, ::close)
            }
        }
    }
}

@Composable
private fun HiveMemberRow(
    room: String, seat: HiveRoomSeat, view: HiveRoomView, state: HiveRoomScreenState,
    callbacks: HiveRoomCallbacks, s: L10n, close: (() -> Unit)?,
) {
    val host = state.host
    val bound = host.seatTarget(room, seat.id)?.let { host.directSession(it) }
    val place = host.place(seat.node)
    val observed = host.observedSession(room, seat)
    val mode = observed?.mode ?: seat.mode
    val active = view.held(seat.id)
    val detail = when {
        place == null -> s.roomMemberAway
        observed?.waiting == true || !observed?.asks.isNullOrEmpty() -> s.hiveWaitsForYou
        active != null -> active.title
        observed?.busy == true -> s.hiveNowText(observed) ?: s.hiveBusy
        else -> place.name.ifBlank { place.id }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChatAgentMark(seat.agent, seat.label, 24)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f).testTag("hive-side-seat-" + seat.id)
                .clickable(enabled = place != null && seat.id != HIVE_ROOM_YOU &&
                    (callbacks.onManageMember != null || bound != null && callbacks.onOpenMemberChat != null)) {
                    close?.invoke()
                    if (bound != null && callbacks.onOpenMemberChat != null) callbacks.onOpenMemberChat.invoke(bound)
                    else callbacks.onManageMember?.invoke(room, seat.id)
                }.padding(vertical = 8.dp)) {
                Text(seat.displayName, style = MaterialTheme.typography.titleSmall)
                Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                val done = view.tasks.values.count { it.who == seat.id && it.state == HiveRoomTaskState.Done }
                val said = view.records.count { it.by == seat.id && it.say != null }
                if (done + said > 0) Text(s.roomSideTasks + " " + done + " · " + s.roomSideSaid + " " + said,
                    style = MaterialTheme.typography.labelSmall)
            }
            if (callbacks.onSelectRecipient != null && host.canAddress(seat, state.disabledLocally)) {
                IconButton({
                    callbacks.onSelectRecipient.invoke(room, seat.id)
                    close?.invoke()
                }, Modifier.semantics { contentDescription = s.roomSideSayTo(seat.displayName) }
                    .testTag("hive-side-to-" + seat.id)) {
                    Text("@", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        if (place != null && seat.id != HIVE_ROOM_YOU && (callbacks.onManageSeat != null || callbacks.onManageMember != null)) {
            fun inspect(panel: HiveSeatPanel) {
                if (callbacks.onManageSeat != null) callbacks.onManageSeat.invoke(room, seat.id, panel)
                else callbacks.onManageMember?.invoke(room, seat.id)
            }
            Row(Modifier.padding(start = 28.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton({ inspect(HiveSeatPanel.Mode) }, Modifier.testTag("hive-side-mode-" + seat.id),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(s.hiveModeBadge(mode), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (skipsHiveApproval(mode)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
                TextButton({ inspect(HiveSeatPanel.Model) }, Modifier.testTag("hive-side-model-" + seat.id)
                    .semantics { contentDescription = seat.displayName + " · " + s.shellPanelModel },
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(s.shellPanelModel + " ⌄", maxLines = 1)
                }
            }
        }
        HorizontalDivider()
    }
}

internal fun L10n.ago(time: Long, now: Long): String {
    val seconds = (now - time) / 1000L
    return when {
        seconds < 8 -> hiveJustNow
        seconds < 60 -> hiveSecondsAgo(seconds)
        seconds < 3600 -> hiveMinutesAgo(seconds / 60)
        seconds < 86400 -> hiveHoursAgo(seconds / 3600)
        else -> hiveDaysAgo(seconds / 86400)
    }
}

@Suppress("DEPRECATION")
@Composable
private fun HiveRoomSide(
    room: String, view: HiveRoomView, state: HiveRoomScreenState, callbacks: HiveRoomCallbacks,
    s: L10n, modifier: Modifier, close: (() -> Unit)?,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(room) { mutableStateOf(false) }
    val now = LocalHiveRoomTime.current
    var all by remember(room) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1800); copied = false } }
    val first = view.records.firstOrNull()?.time ?: now
    val bursts = remember(view) { view.roomHistory().chronicle() }
    val made = view.tasks.values.filter { it.state == HiveRoomTaskState.Done && (it.made.isNotEmpty() || !it.result.isNullOrBlank()) }
    val files = view.records.filter { it.files.isNotEmpty() }
    val end = if (view.settled || view.paused) view.records.lastOrNull()?.time ?: now else now
    val minutes = ((end - first) / 60_000).coerceAtLeast(0)
    val span = if (minutes < 60) s.roomSpanMinutes(minutes) else s.roomSpanHours(minutes / 60, minutes % 60)
    Surface(modifier.fillMaxHeight().testTag("hive-side"), tonalElevation = 4.dp) {
        LazyColumn(Modifier.fillMaxSize().systemBarsPadding().testTag("hive-side-list"), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(view.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (close != null) TextButton(close, Modifier.testTag("hive-side-close")) { Text(s.commonClose) }
                }
                Text((if (view.each) s.hiveHowEach else s.hiveHowSplit) + " · " + s.roomSideStarted(s.ago(first, now)),
                    style = MaterialTheme.typography.bodySmall)
                val tasks = view.tasks
                val done = tasks.values.count { it.state == HiveRoomTaskState.Done }
                val figures = listOf(s.roomSideTasks to (if (tasks.isEmpty()) "–" else "$done/" + tasks.size),
                    s.roomSideSaid to view.records.count { it.say != null }.toString(), s.roomSideTime to span)
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                    figures.forEach { (label, value) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(value, style = MaterialTheme.typography.titleMedium)
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                HiveDigest(room, view, state.host, s, now)
                Spacer(Modifier.height(12.dp))
                Text(s.roomMembersTitle, style = MaterialTheme.typography.titleSmall)
            }
            items(view.seats.values.toList(), key = { "seat/" + it.id }) {
                HiveMemberRow(room, it, view, state, callbacks, s, close)
            }
            if (made.isNotEmpty()) item { Text(s.roomMade, style = MaterialTheme.typography.titleSmall) }
            items(made, key = { "made/" + it.id }) { task ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    view.seats[task.who]?.let { ChatAgentMark(it.agent, it.label, 18) }
                    Text(task.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(s.ago(task.time, now), style = MaterialTheme.typography.labelSmall)
                }
                task.result?.let { Text(hiveHeadline(it), maxLines = 3, overflow = TextOverflow.Ellipsis) }
                HiveMadeChips(task, s)
            }
            if (files.isNotEmpty()) item { Text(s.roomSideFiles, style = MaterialTheme.typography.titleSmall) }
            items(files, key = { "file/" + it.id }) { record ->
                record.files.forEach { HiveDocumentChip(HiveDocument.Said(record.id, it), s) }
            }
            view.cwd?.takeIf { it.isNotBlank() }?.let { cwd ->
                item {
                    Text(s.roomSideFolder, style = MaterialTheme.typography.titleSmall)
                    Text(cwd, style = MaterialTheme.typography.bodyMedium)
                    TextButton({ clipboard.setText(AnnotatedString(cwd)); copied = true },
                        Modifier.testTag("hive-copy-folder")) { Text(if (copied) s.commonCopied else s.roomSideCopyFolder) }
                }
            }
            if (!view.paused && callbacks.onStopRoom != null &&
                view.seats.values.any { state.host.observedSession(room, it)?.busy == true }) item {
                TextButton({ callbacks.onStopRoom.invoke(room) }, Modifier.testTag("hive-side-stop")) {
                    Text(s.roomStopAll, color = MaterialTheme.colorScheme.error)
                }
            }
            if (bursts.isNotEmpty()) item { Text(s.roomChronicleTitle, style = MaterialTheme.typography.titleSmall) }
            val shown = if (all) bursts.size else minOf(8, bursts.size)
            items(shown, key = { "history/" + bursts[it].last().id }) { index ->
                ChronicleEntry(bursts[index], if (index + 1 < shown) bursts[index + 1] else null, view, s, now)
            }
            if (bursts.size > shown) item {
                TextButton({ all = true }, Modifier.testTag("hive-chronicle-more")) {
                    Text(s.roomChronicleMore((bursts.size - shown).toLong()))
                }
            }
        }
    }
}
