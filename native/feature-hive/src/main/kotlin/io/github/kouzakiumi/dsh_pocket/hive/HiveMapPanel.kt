package io.github.kouzakiumi.dsh_pocket.hive

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal data class HiveMapSelection(val member: HiveOverviewMember?, val device: Int?, val you: Boolean)

@Composable
internal fun BoxScope.HiveMapPanel(
    selection: HiveMapSelection?,
    snapshot: HiveOverview,
    state: HiveRoomScreenState,
    actions: HiveRoomCallbacks,
    s: L10n,
    hour: HiveHour,
    onPick: (String?) -> Unit,
) {
    val density = LocalDensity.current
    BackHandler(enabled = selection != null) { onPick(null) }
    // Keep the old contents just for the exit transition. No modal scrim intercepts taps on the map.
    var last by remember { mutableStateOf<HiveMapSelection?>(null) }
    SideEffect { if (selection != null) last = selection }
    AnimatedVisibility(
        visible = selection != null,
        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp),
        enter = slideInVertically(tween(230)) { it } + fadeIn(tween(150)),
        exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(160)),
    ) {
        val selected = selection ?: last ?: return@AnimatedVisibility
        val member = selected.member
        val index = selected.device
        val device = snapshot.canvas.devices.getOrNull(index ?: member?.device ?: 0) ?: return@AnimatedVisibility
        val labels = hiveCanvasLabels(s)
        val title = if (selected.you) s.hiveYou else member?.name ?: device.name
        val about = when {
            selected.you -> s.hiveOnline
            member != null -> device.name + " · " + labels.statusLabel(member.status)
            index == 0 && LocalHiveMapActions.current?.local == true -> s.hiveThisDevice
            else -> s.hiveConnected
        }
        val max = with(density) { 200.dp.toPx() }
        val close by rememberUpdatedState({ onPick(null) })
        BoxWithConstraints(Modifier.widthIn(max = 600.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            Surface(Modifier.fillMaxWidth().heightIn(max = maxHeight * .68f).testTag("hive-map-panel"),
                shape = MaterialTheme.shapes.extraLarge, shadowElevation = 8.dp, tonalElevation = 5.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth().testTag("hive-map-handle").draggable(
                        state = rememberDraggableState { },
                        orientation = Orientation.Vertical,
                        onDragStopped = { if (it > max) close() },
                    ), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(about, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        TextButton({ onPick(null) }, Modifier.testTag("hive-map-close")) { Text(s.hiveClose) }
                    }
                    key(member?.id, member?.room, member?.session?.key, member?.seat, device.id, selected.you) {
                        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            when {
                                selected.you -> HiveMemberTalk(HIVE_ROOM_YOU, snapshot, s, hour.now)
                                member != null -> HiveMapMemberPanel(
                                    member, snapshot, state, actions, s, hour.now, selection != null && hour.head == null,
                                )
                                else -> {
                                    val roster = snapshot.members.filter { it.device == index }
                                    if (index == 0) HiveMapRosterItem(HIVE_ROOM_YOU, s.hiveYou, s.hiveOnline, onPick)
                                    if (roster.isEmpty() && index != 0) Text(s.hiveNoAgents)
                                    for (cell in roster) {
                                        HiveMapRosterItem(cell.id, cell.name,
                                            cell.doing(s, hour.now) ?: cell.task?.title ?: labels.statusLabel(cell.status), onPick)
                                    }
                                    LocalHiveAcross.current?.let { mesh ->
                                        if (snapshot.canvas.devices.size > 1 || !mesh.enabled || mesh.failed) HiveAcrossRow(mesh, s)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HiveMapRosterItem(id: String, name: String, status: String, pick: (String?) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("hive-roster-$id").clickable { pick(id) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(status, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
