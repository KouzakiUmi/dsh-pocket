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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

@Composable
internal fun HiveHome(state: HiveRoomScreenState, s: L10n, actions: HiveRoomCallbacks, scroll: ScrollState) {
    if (state.host.id.isBlank()) return
    val live = remember(state.host, state.disabledLocally) { state.host.overview(state.disabledLocally) }
    val hour = rememberHiveHour(live)
    val frame = hour.head?.let(live::frameAt)
    val snapshot = remember(live, frame) {
        if (frame == null) live else state.host.overview(state.disabledLocally, frame)
    }
    val labels = remember(s, snapshot) {
        hiveCanvasLabels(s).copy(cellDescription = { cell, status ->
            val device = snapshot.canvas.devices[cell.deviceIndex]
            when {
                cell.devicePlaceholder -> device.name + " · " + s.hiveConnected
                cell.id == HIVE_ROOM_YOU -> s.hiveYou + " · " + s.hiveOnline
                else -> listOf(cell.label, device.name, cell.description ?: status).joinToString(" · ")
            }
        })
    }
    val active = snapshot.members.filter { it.busy || it.waiting }
    val busy = active.count { it.busy }.toLong()
    val members = snapshot.members.size.toLong()
    val devices = snapshot.canvas.devices.size.toLong()
    val map = LocalHiveMapActions.current
    val profiles = LocalHiveProfiles.current
    val feedback = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    var pickedDevice by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedHost by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedSession by rememberSaveable { mutableStateOf<String?>(null) }
    // Slot 0 belongs to the first working session. When order changes, keep following the
    // original session on that device and never direct the second tap to its replacement.
    val pinned = pickedSession
    val target = live.members.firstOrNull {
        if (pinned != null) it.node == pickedHost && it.session?.key == pinned
        else it.id == state.selectedCellId && (pickedHost == null || it.node == pickedHost)
    }
    val picked = if (state.selectedCellId == null) null else snapshot.members.firstOrNull { it.id == target?.id }
    LaunchedEffect(state.selectedCellId, target?.id, state.loading) {
        if (!state.loading && state.selectedCellId != null && state.selectedCellId != HIVE_ROOM_YOU &&
            state.selectedCellId != target?.id) actions.onSelectCell(target?.id)
    }
    val index = snapshot.canvas.devices.indexOfFirst { it.id == pickedDevice }.takeIf { it >= 0 }
    val you = state.selectedCellId == HIVE_ROOM_YOU
    val selected = if (you || picked != null || index != null) HiveMapSelection(picked, index, you) else null
    val owners = LocalHiveAskOwners.current
    // A peer's own room feed may arrive after its seat already appears in the merged map.
    val pending = remember(state.host, live, owners) { live.members.flatMap { member ->
        state.host.pendingAsks(member.node, member.session, owners)
    } }
    // Local function references compare by declaration even if their captured selection changed.
    // Use a lambda so the canvas's long-lived gesture handlers always see the current selection.
    val pick: (String?) -> Unit = select@{ id ->
        focus.clearFocus()
        pickedDevice = null
        if (id != null && (picked?.id == id || you && id == HIVE_ROOM_YOU)) {
            val open = if (hour.head == null) picked?.chatAction(state, actions, map, profiles) else null
            if (open != null) {
                open()
            } else {
                pickedHost = null
                pickedSession = null
                actions.onSelectCell(null)
            }
            return@select
        }
        if (id != null) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val member = live.members.firstOrNull { it.id == id }
        pickedHost = member?.node
        pickedSession = member?.session?.key
        actions.onSelectCell(id)
    }
    val chooseDevice: (Int) -> Unit = { i ->
        focus.clearFocus()
        actions.onSelectCell(null)
        pickedHost = null
        pickedSession = null
        pickedDevice = snapshot.canvas.devices[i].id.takeUnless { it == pickedDevice }
        if (pickedDevice != null) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val header: @Composable (Int) -> Unit = { shown ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(if (busy > 0) s.hiveCounts(devices, members, busy) else s.hiveCountsQuiet(devices, members),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (hour.head == null) HivePendingAsks(pending, state, s, actions, shown = shown)
    }
    val panel: @Composable BoxScope.() -> Unit = {
        HiveMapPanel(selected, snapshot, state, actions, s, hour, pick)
    }
    val canvas: @Composable (Modifier, Boolean) -> Unit = { modifier, wide ->
        val cell = if (you) HIVE_ROOM_YOU else picked?.id
        val local = map?.local == true
        val figure = remember(snapshot, cell, index, s, wide, local) {
            val base = snapshot.canvas
            val placeholders = base.devices.mapIndexedNotNull { i, device ->
                if (device.cellIds.isNotEmpty()) null else HiveCanvasCell("empty-device:$i", i, device.name, devicePlaceholder = true)
            }
            base.copy(
                selectedCellId = cell, selectedDeviceIndex = index, roomy = wide,
                devices = base.devices.mapIndexed { i, device ->
                    if (i == 0 && local) device.copy(phone = true, name = s.commonThisPhone) else device
                },
                cells = base.cells.map { if (it.id == HIVE_ROOM_YOU) it.copy(label = s.hiveYou) else it } + placeholders,
                related = cell?.let(snapshot::mates),
            )
        }
        HiveAnimatedMap(figure, snapshot, hour, labels, modifier.testTag(HiveRoomTags.Canvas), pick, chooseDevice)
    }
    val create = actions.onCreateRoom?.takeIf { live.members.isNotEmpty() }
    val empty: @Composable () -> Unit = {
        if (!state.loading) {
            val none = live.members.isEmpty()
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (none) s.hiveNoAgents else s.hiveEmptyTitle, style = MaterialTheme.typography.titleMedium)
                Text(if (none) s.hiveNoAgentsText else s.hiveEmptyText, style = MaterialTheme.typography.bodyMedium)
                if (create != null) Button(create) { Text(s.hiveNewRoom) }
            }
        }
    }
    val events: @Composable () -> Unit = {
        val names = snapshot.members.associate { it.id to it.name } + (HIVE_ROOM_YOU to s.hiveYou)
        if (snapshot.listed.isNotEmpty()) {
            HiveHeading(s.desktopHiveActivity)
            for (event in snapshot.listed) key(event.id) {
                val name = if (event.name == HIVE_ROOM_YOU) s.hiveYou else event.name
                val to = when {
                    event.all -> null
                    event.recipient == HIVE_ROOM_YOU -> s.hiveYou
                    else -> event.recipient ?: names[event.to.firstOrNull()]
                }
                val room = event.room?.let { snapshot.rooms[it]?.title }?.takeIf { snapshot.rooms.size > 1 }
                val sender = if (to == null) name else "$name → $to"
                HiveActivityLine(listOfNotNull(sender, room, s.ago(event.time, hour.now)).joinToString(" · "),
                    event.localized(s), "hive-event-${event.id}") {
                    if (event.room != null) actions.onSelectRoom(event.room) else pick(event.cell)
                }
            }
        }
    }
    val rooms = snapshot.rooms.entries.toList()
    val mapHeight = (LocalConfiguration.current.screenHeightDp * .38f).coerceIn(270f, 360f).dp
    BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding().testTag("hive-home"), contentAlignment = Alignment.TopCenter) {
        val width = minOf(1760.dp, maxWidth)
        if (width >= 960.dp) {
            Row(Modifier.width(width).fillMaxHeight().padding(horizontal = 28.dp, vertical = 12.dp).testTag("hive-wide"),
                horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width((width * .22f).coerceIn(256.dp, 340.dp)).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    header(1)
                    HiveHeading(s.desktopHiveRooms, rooms.size)
                    if (rooms.isEmpty()) empty() else {
                        Column(Modifier.testTag(HiveRoomTags.RoomList), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            for ((id, view) in rooms) key(id) {
                                HiveRoomCard(id, view, snapshot, s, hour.now, Modifier.fillMaxWidth(), actions.onSelectRoom, wide = true)
                            }
                        }
                        if (create != null) OutlinedButton(create, Modifier.fillMaxWidth()) { Text(s.hiveNewRoom) }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.fillMaxSize()) {
                        canvas(Modifier.fillMaxWidth().weight(1f), true)
                        HiveHourStrip(live, hour, s)
                    }
                    panel()
                }
                Column(Modifier.width((width * .22f).coerceIn(256.dp, 340.dp)).verticalScroll(rememberScrollState())) {
                    events()
                }
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    header(2)
                    canvas(Modifier.fillMaxWidth().height(mapHeight), false)
                    HiveHourStrip(live, hour, s)
                    if (active.isNotEmpty()) {
                        HiveHeading(s.hiveNowTitle, active.size)
                        HiveActive(active, snapshot, hour, s, pick)
                    }
                    if (rooms.isNotEmpty()) {
                        HiveHeading(s.desktopHiveRooms, rooms.size)
                        val itemWidth = if (rooms.size == 1) width - 32.dp else (width * .74f).coerceIn(240.dp, 320.dp)
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth().testTag(HiveRoomTags.RoomList)) {
                            items(rooms, key = { it.key }) { (id, view) ->
                                HiveRoomCard(id, view, snapshot, s, hour.now, Modifier.width(itemWidth), actions.onSelectRoom)
                            }
                        }
                    } else if (snapshot.listed.isEmpty()) empty()
                    events()
                    if (selected != null) Spacer(Modifier.height(260.dp))
                }
                panel()
            }
        }
    }
}

private fun HiveOverviewEvent.localized(s: L10n) = when (kind) {
    HiveEventKind.Say -> hiveHeadline(text)
    HiveEventKind.Claim -> s.hiveClaimed(text)
    HiveEventKind.Step -> text
    HiveEventKind.Done -> s.hiveFinished(text)
    HiveEventKind.Need -> s.hiveAsksYou(hiveHeadline(text))
    HiveEventKind.Back -> s.hiveGaveBack(text)
    HiveEventKind.Trouble -> s.hiveTrouble(hiveHeadline(text))
    HiveEventKind.Afresh -> s.hiveAfresh
}

@Composable
private fun HiveHeading(label: String, count: Int? = null) {
    Text(label + (count?.let { "  $it" } ?: ""), modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun HiveActivityLine(title: String, detail: String, tag: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(tag).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 5.dp)) {
        Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
