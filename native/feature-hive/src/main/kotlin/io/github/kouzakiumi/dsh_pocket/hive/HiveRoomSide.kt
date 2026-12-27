package io.github.kouzakiumi.dsh_pocket.hive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import java.text.DateFormat
import java.util.Date

private fun Modifier.hiveSlide(open: Boolean, onChange: () -> Unit): Modifier = pointerInput(open) {
    var travel = 0f
    detectHorizontalDragGestures(
        onDragStart = { travel = 0f },
        onDragEnd = { if ((if (open) travel else -travel) >= 54.dp.toPx()) onChange() },
    ) { _, delta -> travel += delta }
}

@Composable
internal fun HiveRoomFrame(
    state: HiveRoomScreenState, view: HiveRoomView?, strings: L10n, callbacks: HiveRoomCallbacks, modifier: Modifier,
    content: @Composable ColumnScope.(openDetails: (() -> Unit)?) -> Unit,
) {
    val id = state.selectedRoomId
    val focus = LocalFocusManager.current
    var open by remember(id) { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 960.dp && view != null
        val show = if (view != null && !wide) ({ focus.clearFocus(); open = true }) else null
        val stage = if (show != null) Modifier.hiveSlide(false, show) else Modifier
        Row(Modifier.fillMaxSize()) {
            Column(stage.weight(1f).fillMaxHeight()) { content(show) }
            if (wide && id != null && view != null) {
                HiveRoomSide(id, view, state, callbacks, strings, Modifier.width(360.dp), null)
            }
        }
        if (!wide && open && id != null && view != null) {
            BackHandler { open = false }
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = .35f))
                .clickable { open = false })
            HiveRoomSide(id, view, state, callbacks, strings,
                Modifier.align(Alignment.CenterEnd).width(minOf(maxWidth * .9f, 390.dp))
                    .hiveSlide(true) { open = false }) { open = false }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun HiveMembersKey(
    room: String, view: HiveRoomView, state: HiveRoomScreenState, s: L10n, callbacks: HiveRoomCallbacks,
) {
    var menu by remember(room) { mutableStateOf(false) }
    var recipient by remember(room) { mutableStateOf(false) }
    val label = state.recipient?.let { view.seats[it]?.displayName } ?: s.hiveEverybody
    Surface(shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.testTag("hive-members-key")
            .semantics { contentDescription = s.hiveRecipientKey(label) }
            .combinedClickable(onClick = { menu = true },
                onLongClick = if (callbacks.onSelectRecipient != null) ({ recipient = true }) else null)) {
        Text(state.recipient?.let { "@$label" } ?: view.seats.size.toString(),
            Modifier.widthIn(min = 40.dp, max = 88.dp).padding(horizontal = 13.dp, vertical = 10.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
    if (recipient || menu) {
        fun close() { menu = false; recipient = false }
        DshBottomSheet(onDismissRequest = ::close, title = if (recipient) s.hiveRecipientKey(label) else s.roomMembersTitle) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
                .testTag("hive-members-panel")) {
                if (recipient) {
                    TextButton({ callbacks.onClearRecipient?.invoke(room); close() },
                        Modifier.fillMaxWidth().testTag("hive-to-all")) { Text(s.hiveEverybody) }
                }
                for (seat in view.seats.values) {
                    if (recipient) {
                        if (state.host.canAddress(seat, state.disabledLocally)) {
                            TextButton({ callbacks.onSelectRecipient?.invoke(room, seat.id); close() },
                                Modifier.fillMaxWidth().testTag("hive-to-" + seat.id)) { Text(seat.displayName) }
                        }
                    } else {
                        HiveMemberRow(room, seat, view, state, callbacks, s, ::close)
                    }
                }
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
    val mode = bound?.mode ?: seat.mode
    val active = view.held(seat.id)
    val detail = when {
        place == null -> s.roomMemberAway
        bound?.waiting == true || !bound?.asks.isNullOrEmpty() -> s.hiveWaitsForYou
        active != null -> active.title
        bound?.busy == true -> bound.doing?.title ?: s.hiveBusy
        else -> place.name.ifBlank { place.id }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).testTag("hive-side-seat-" + seat.id)
                .clickable(enabled = callbacks.onManageMember != null || bound != null && callbacks.onOpenMemberChat != null) {
                    close?.invoke()
                    if (bound != null && callbacks.onOpenMemberChat != null) callbacks.onOpenMemberChat.invoke(bound)
                    else callbacks.onManageMember?.invoke(room, seat.id)
                }.padding(vertical = 8.dp)) {
                Text(seat.displayName, style = MaterialTheme.typography.titleSmall)
                Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            if (callbacks.onManageMember != null) {
                TextButton({ close?.invoke(); callbacks.onManageMember.invoke(room, seat.id) },
                    Modifier.testTag("hive-side-mode-" + seat.id)) {
                    Text(mode?.let { s.hiveModeName(it) } ?: s.shellPanelModel,
                        color = if (skipsHiveApproval(mode)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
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
        HorizontalDivider()
    }
}

private fun L10n.ago(time: Long, now: Long): String {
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
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var limit by remember(room) { mutableIntStateOf(24) }
    LaunchedEffect(Unit) { while (true) { delay(15_000L); now = System.currentTimeMillis() } }
    LaunchedEffect(copied) { if (copied) { delay(1800); copied = false } }
    val first = view.records.firstOrNull()?.time ?: now
    val lines = remember(view, state.host, room) { view.lines(state.host, room) }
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
                    s.roomSideSaid to lines.count { it.event == null }.toString(), s.roomSideTime to span)
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                    figures.forEach { (label, value) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(value, style = MaterialTheme.typography.titleMedium)
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Text(s.roomMembersTitle, style = MaterialTheme.typography.titleSmall)
            }
            items(view.seats.values.toList(), key = { "seat/" + it.id }) {
                HiveMemberRow(room, it, view, state, callbacks, s, close)
            }
            if (made.isNotEmpty()) item { Text(s.roomMade, style = MaterialTheme.typography.titleSmall) }
            items(made, key = { "made/" + it.id }) { task ->
                Text(task.title, style = MaterialTheme.typography.titleSmall)
                task.result?.let { Text(hiveHeadline(it), maxLines = 3, overflow = TextOverflow.Ellipsis) }
                task.made.forEach { HiveDocumentChip(HiveDocument.Made(task.id, task.rev, it), s) }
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
            if (!view.paused && callbacks.onStopRoom != null) item {
                TextButton({ callbacks.onStopRoom.invoke(room) }, Modifier.testTag("hive-side-stop")) {
                    Text(s.roomStopAll, color = MaterialTheme.colorScheme.error)
                }
            }
            if (lines.isNotEmpty()) item { Text(s.roomChronicleTitle, style = MaterialTheme.typography.titleSmall) }
            if (lines.size > limit) item {
                TextButton({ limit += 24 }) { Text(s.roomChronicleMore((lines.size - limit).toLong())) }
            }
            items(lines.takeLast(limit)) { line ->
                val name = if (line.sender == HIVE_ROOM_YOU) s.hiveYou else view.seats[line.sender]?.displayName ?: line.sender
                Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(line.time)) + " · " + name,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(hiveHeadline(line.text), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
