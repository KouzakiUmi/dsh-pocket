package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** The compact task and live summaries stay beside the conversation. Only one detail panel opens at once. */
@Composable
internal fun HiveRoomDock(
    active: HiveRoomTab,
    room: HiveRoomView?,
    live: Boolean,
    sessions: List<HiveHostSession>,
    s: L10n,
    select: (HiveRoomTab) -> Unit,
    toggleLive: () -> Unit,
) {
    val tasks = room?.tasks.orEmpty().values
    val need = tasks.firstOrNull { it.state == HiveRoomTaskState.Need }
    val doing = tasks.firstOrNull { it.state == HiveRoomTaskState.Doing }
    val done = tasks.count { it.state == HiveRoomTaskState.Done }
    val task = need ?: doing
    val who = task?.who?.let { room?.seats?.get(it)?.displayName }
    val title = when {
        room?.paused == true -> s.roomPaused
        room?.allFinished == true -> s.hiveAllDone
        task != null && who != null -> s.hiveDoing(who, task.title)
        task != null -> task.title
        else -> s.roomBoard
    }
    val busy = sessions.filter { it.busy || it.waiting || it.asks.isNotEmpty() }
    val liveNames = busy.mapNotNull { room?.seats?.get(it.seat)?.displayName }.joinToString("、")
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (active == HiveRoomTab.Timeline) {
            Surface(onClick = { select(HiveRoomTab.Board) },
                modifier = Modifier.weight(1f).testTag(HiveRoomTags.TabBoard), shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), overflow = TextOverflow.Ellipsis,
                        maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    if (tasks.isNotEmpty()) Text(" $done/" + tasks.size, style = MaterialTheme.typography.labelMedium)
                    Text("  ⌃")
                }
            }
            if (!room?.seats.isNullOrEmpty()) {
                TextButton(toggleLive, Modifier.widthIn(max = 135.dp).testTag("hive-live-toggle")) {
                    Text(if (live) s.commonClose else liveNames.ifEmpty { s.roomMembersTitle },
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            TextButton({ select(HiveRoomTab.Timeline) }, Modifier.weight(1f).testTag(HiveRoomTags.TabTimeline)) {
                Text(s.chatTimeline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (active == HiveRoomTab.Rooms) {
                TextButton({ select(HiveRoomTab.Board) }, Modifier.testTag(HiveRoomTags.TabBoard)) { Text(s.roomBoard) }
            }
        }
        if (active != HiveRoomTab.Rooms) {
            TextButton({ select(HiveRoomTab.Rooms) }, Modifier.testTag(HiveRoomTags.TabRooms)) {
                Text(s.desktopHiveRooms, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun HiveWaitingRoom(
    roomId: String,
    view: HiveRoomView,
    sessions: List<HiveHostSession>,
    state: HiveRoomScreenState,
    callbacks: HiveRoomCallbacks,
    strings: L10n,
) {
    for (session in sessions) {
        if (session.waiting && session.asks.isEmpty()) {
            val name = view.seats[session.seat]?.displayName ?: session.label
            Text(strings.roomHeldUp(name), Modifier.fillMaxWidth().clickable(enabled = callbacks.onOpenMemberChat != null) {
                callbacks.onOpenMemberChat?.invoke(session)
            }.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (!view.settled && !view.paused) {
        val away = view.seats.values.filter { state.host.place(it.node) == null }
        if (away.isNotEmpty()) Text(strings.roomAway(away.joinToString("、") { it.displayName }),
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
    val task = view.tasks.values.firstOrNull { it.state == HiveRoomTaskState.Need && it.id !in state.inactiveTasks }
    if (task != null && callbacks.onAnswerTask != null && state.activeTab == HiveRoomTab.Timeline) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).testTag("hive-room-question"),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(task.question ?: task.title, style = MaterialTheme.typography.titleSmall)
            HiveTaskAnswer(task, roomId, callbacks.onAnswerTask, true, strings)
        }
    }
}

@Composable
internal fun HiveTaskAnswer(
    task: HiveRoomTask, roomId: String, answer: (String, String, String) -> Unit, enabled: Boolean, strings: L10n,
) {
    var other by remember(roomId, task.id, task.rev) { mutableStateOf(task.options.isEmpty()) }
    var response by remember(roomId, task.id, task.rev) { mutableStateOf("") }
    if (task.options.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            task.options.forEachIndexed { index, option ->
                OutlinedButton({ answer(roomId, task.id, option) }, Modifier.testTag(HiveRoomTags.taskOption(task.id, index)),
                    enabled = enabled && option.isNotBlank()) { Text(option, maxLines = 1) }
            }
            if (!other) TextButton({ other = true }, enabled = enabled) { Text(strings.roomOther) }
        }
    }
    if (other) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                response, { if (it.length <= 100_000) response = it },
                Modifier.weight(1f).testTag("hive-task-answer-" + task.id), enabled = enabled,
                placeholder = { Text(strings.roomOther) }, maxLines = 3,
            )
            TextButton({ answer(roomId, task.id, response.trim()) }, Modifier.testTag("hive-task-send-" + task.id),
                enabled = response.isNotBlank() && enabled) { Text(strings.commonSend) }
        }
    }
}
