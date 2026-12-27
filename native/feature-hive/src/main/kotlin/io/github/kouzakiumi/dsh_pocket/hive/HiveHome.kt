package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

private fun hiveTime(time: Long) = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiveHome(state: HiveRoomScreenState, s: L10n, actions: HiveRoomCallbacks, scroll: ScrollState) {
    if (state.host.id.isBlank()) return
    val configuration = LocalConfiguration.current
    val live = remember(state.host, state.disabledLocally) { state.host.overview(state.disabledLocally) }
    var head by remember { mutableStateOf<Long?>(null) }
    var seeking by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000L); now = System.currentTimeMillis() } }
    LaunchedEffect(seeking, head != null) {
        if (!seeking) while (head != null) {
            delay(120)
            head = head?.plus(12_000L)?.takeIf { it < now }
        }
    }
    val snapshot = remember(live, head) { if (head == null) live else state.host.overview(state.disabledLocally, head) }
    val labels = remember(s) { hiveCanvasLabels(s) }
    val active = snapshot.members.filter { it.status != HiveCellStatus.Idle }
    val busy = active.count { it.status == HiveCellStatus.Busy }.toLong()
    val members = snapshot.members.size.toLong()
    val devices = snapshot.canvas.devices.size.toLong()
    var pickedDevice by remember { mutableStateOf<Int?>(null) }
    val picked = snapshot.members.firstOrNull { it.id == state.selectedCellId }
    val device = pickedDevice?.let { snapshot.canvas.devices.getOrNull(it) }
    val pending = remember(live) { live.members.filter { it.device == 0 }.flatMap { member ->
        member.session?.let { session -> session.asks.map { session to it } }.orEmpty()
    } }
    fun closePanel() { actions.onSelectCell(null); pickedDevice = null }
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(scroll)
            .padding(vertical = 10.dp).testTag("hive-home"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(if (busy > 0) s.hiveCounts(devices, members, busy) else s.hiveCountsQuiet(devices, members),
            Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (head == null) HivePendingAsks(pending, state, s, actions)
        HiveCanvas(
            state = snapshot.canvas.copy(selectedCellId = picked?.id, selectedDeviceIndex = pickedDevice),
            labels = labels,
            modifier = Modifier.fillMaxWidth().height((configuration.screenHeightDp * .38f).coerceIn(270f, 360f).dp)
                .testTag(HiveRoomTags.Canvas),
            onSelectCell = { pickedDevice = null; actions.onSelectCell(it) },
            onSelectDevice = { actions.onSelectCell(null); pickedDevice = it },
        )
        if (live.activity.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.hiveLastHour, style = MaterialTheme.typography.labelMedium)
                Slider(
                    modifier = Modifier.weight(1f).testTag("hive-seek"),
                    value = (1f - (now - (head ?: now)) / 3_600_000f).coerceIn(0f, 1f),
                    onValueChange = { seeking = true; head = now - ((1f - it) * 3_600_000L).toLong() },
                    onValueChangeFinished = { seeking = false },
                )
                head?.let { TextButton({ seeking = false; head = null }) { Text(s.hiveBackToNow(hiveTime(it))) } }
            }
        }
        if (active.isNotEmpty()) {
            HiveHeading(s.hiveNowTitle, active.size)
            active.forEach { member ->
                HiveActivityLine(member.name, member.detail ?: labels.statusLabel(member.status)) {
                    actions.onSelectCell(member.id)
                }
            }
        }
        val rooms = snapshot.rooms.entries.toList()
        if (rooms.isNotEmpty()) {
            HiveHeading(s.desktopHiveRooms, rooms.size)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().testTag(HiveRoomTags.RoomList),
            ) {
                items(rooms, key = { it.key }) { (id, view) ->
                    val width = if (rooms.size == 1) (configuration.screenWidthDp - 32).dp
                        else (configuration.screenWidthDp * .74f).coerceIn(240f, 320f).dp
                    Card(onClick = { actions.onSelectRoom(id) },
                        modifier = Modifier.width(width).heightIn(min = 178.dp).testTag(HiveRoomTags.roomItem(id))) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(view.title.ifBlank { id }, style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val done = view.tasks.values.count { it.state == HiveRoomTaskState.Done }
                            Text(when {
                                view.paused -> s.roomPaused
                                view.allFinished -> s.hiveAllDone
                                view.tasks.isNotEmpty() -> s.roomProgress(view.tasks.size.toLong(), done.toLong())
                                else -> s.roomMembers(view.seats.size.toLong())
                            }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            Text(view.seats.values.joinToString(" · ") { it.displayName },
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val latest = view.records.lastOrNull { it.say != null || it.trouble != null }
                            val task = view.tasks.values.firstOrNull { it.state == HiveRoomTaskState.Need }
                            Text(task?.question ?: latest?.say ?: latest?.trouble.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (snapshot.activity.isNotEmpty()) {
            HiveHeading(s.desktopHiveActivity)
            snapshot.activity.take(24).forEach { event ->
                val sender = if (event.name == HIVE_ROOM_YOU) s.hiveYou else event.name
                val room = event.room?.let { snapshot.rooms[it]?.title }?.takeIf { rooms.size > 1 }
                HiveActivityLine(listOfNotNull(sender, room, event.time.takeIf { it > 0 }?.let(::hiveTime)).joinToString(" · "),
                    event.text) {
                    if (event.room != null) actions.onSelectRoom(event.room) else actions.onSelectCell(event.cell)
                }
            }
        } else if (rooms.isEmpty() && !state.loading) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val empty = live.members.isEmpty()
                Text(if (empty) s.hiveNoAgents else s.hiveEmptyTitle, style = MaterialTheme.typography.titleMedium)
                Text(if (empty) s.hiveNoAgentsText else s.hiveEmptyText, style = MaterialTheme.typography.bodyMedium)
                actions.onCreateRoom?.let { Button(it) { Text(s.hiveNewRoom) } }
            }
        }
    }
    if (picked != null || device != null) {
        DshBottomSheet(onDismissRequest = ::closePanel, title = picked?.name ?: device?.name.orEmpty()) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (picked != null) {
                    Text(snapshot.canvas.devices[picked.device].name + " · " + labels.statusLabel(picked.status))
                    picked.detail?.let { Text(it) }
                    picked.room?.let { id ->
                        Button({ closePanel(); actions.onSelectRoom(id) }) {
                            Text(snapshot.rooms[id]?.title?.ifBlank { id } ?: id)
                        }
                    }
                    val session = picked.session
                    if (picked.device == 0 && session != null && actions.onOpenMemberChat != null) {
                        TextButton({ closePanel(); actions.onOpenMemberChat.invoke(session) }) { Text(s.hiveOpenChat) }
                    }
                } else {
                    snapshot.members.filter { it.device == pickedDevice }.forEach { member ->
                        HiveActivityLine(member.name, member.detail ?: labels.statusLabel(member.status)) {
                            pickedDevice = null
                            actions.onSelectCell(member.id)
                        }
                    }
                    LocalHiveAcross.current?.let { mesh ->
                        // With discovery disabled the local device remains the route to turn it on again.
                        if (devices > 1 || !mesh.enabled || mesh.failed) HiveAcrossRow(mesh, s)
                    }
                }
            }
        }
    }
}

@Composable
private fun HiveHeading(label: String, count: Int? = null) {
    Text(label + (count?.let { "  $it" } ?: ""), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun HiveActivityLine(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 5.dp)) {
        Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
