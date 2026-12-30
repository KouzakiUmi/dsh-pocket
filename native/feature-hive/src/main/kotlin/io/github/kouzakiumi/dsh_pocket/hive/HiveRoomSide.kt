package io.github.kouzakiumi.dsh_pocket.hive

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelGesture
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelLayer
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatPanelSlide

internal val LocalHiveRoomTime = compositionLocalOf { System.currentTimeMillis() }

@Composable
internal fun HiveRoomFrame(
    state: HiveRoomScreenState, view: HiveRoomView?, strings: L10n, callbacks: HiveRoomCallbacks, modifier: Modifier,
    content: @Composable ColumnScope.(wide: Boolean, openDetails: (() -> Unit)?) -> Unit,
) {
    val id = state.selectedRoomId
    val focus = LocalFocusManager.current
    val dial = rememberHiveDial(state, view, strings, callbacks)
    val owner = LocalLifecycleOwner.current
    val now by produceState(System.currentTimeMillis(), owner, id, view?.records?.lastOrNull()?.id) {
        if (view != null && id != null) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                value = System.currentTimeMillis()
                delay(10_000)
            }
        }
    }
    CompositionLocalProvider(LocalHiveDial provides dial, LocalHiveRoomTime provides now) {
        BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { dial.origin = it.positionInRoot() }) {
            val enabled = id != null && view != null
            val wide = enabled && maxWidth >= 960.dp
            val slide = rememberChatPanelSlide(state.host.id to id, enabled)
            val show: (() -> Unit)? = if (enabled) ({
                focus.clearFocus()
                slide.open()
            }) else null
            // The room keeps its own full width. Changes in panel travel only move the overlay.
            Column(Modifier.fillMaxSize().then(ChatPanelGesture(slide, enabled))) {
                content(wide, show)
            }
            if (id != null && view != null) {
                ChatPanelLayer(slide, strings.commonClose, "hive-side-layer", "hive-side-panel") {
                    HiveRoomSide(id, view, state, callbacks, strings, Modifier.fillMaxSize(), slide::close)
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HiveMemberRow(
    room: String, seat: HiveRoomSeat, view: HiveRoomView, state: HiveRoomScreenState,
    callbacks: HiveRoomCallbacks, s: L10n, close: (() -> Unit)?,
) {
    val host = state.host
    val open = host.memberAction(room, seat, LocalHiveProfiles.current, callbacks)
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
                .combinedClickable(
                    enabled = open != null,
                    onClick = {
                        close?.invoke()
                        open?.invoke()
                    },
                    onLongClickLabel = s.commonMore,
                    onLongClick = callbacks.onManageMember?.let { manage ->
                        {
                            close?.invoke()
                            manage(room, seat.id)
                        }
                    },
                ).padding(vertical = 8.dp)) {
                Text(seat.displayName, style = MaterialTheme.typography.titleSmall)
                Text(detail, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                val done = view.tasks.values.count { it.who == seat.id && it.state == HiveRoomTaskState.Done }
                val said = view.records.count { it.by == seat.id && it.say != null }
                if (done + said > 0) Text(s.roomSideTasks + " " + done + " · " + s.roomSideSaid + " " + said,
                    style = MaterialTheme.typography.labelSmall)
            }
            if (callbacks.onSelectRecipient != null && host.canReceiveInRoom(seat, state.disabledLocally)) {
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
    val end = if (view.over) view.records.lastOrNull()?.time ?: now else now
    val minutes = ((end - first) / 60_000).coerceAtLeast(0)
    val span = if (minutes < 60) s.roomSpanMinutes(minutes) else s.roomSpanHours(minutes / 60, minutes % 60)
    Surface(modifier.fillMaxHeight().testTag("hive-side"), color = Color.Transparent) {
        LazyColumn(Modifier.fillMaxSize().systemBarsPadding().testTag("hive-side-list"), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(HiveSideSpacing)) {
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
            if (callbacks.onStopRoom != null && view.stopScope(state.host, room, now) != null) item {
                TextButton({ callbacks.onStopRoom.invoke(room) }, Modifier.testTag("hive-side-stop")) {
                    Text(s.roomStopAll, color = MaterialTheme.colorScheme.error)
                }
            }
            if (bursts.isNotEmpty()) item { Text(s.roomChronicleTitle, style = MaterialTheme.typography.titleSmall) }
            val shown = if (all) bursts.size else minOf(8, bursts.size)
            items(shown, key = { "history/" + bursts[it].last().id }) { index ->
                ChronicleEntry(bursts[index], bursts.axis(index, shown), view, s, now)
            }
            if (bursts.size > shown) item {
                TextButton({ all = true }, Modifier.padding(start = 12.dp).testTag("hive-chronicle-more")) {
                    Text(s.roomChronicleMore((bursts.size - shown).toLong()))
                }
            }
        }
    }
}
