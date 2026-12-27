package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** A decision for the person takes precedence over the last line of conversation. */
private fun HiveRoomView.status(
    s: L10n, now: Long, agents: Map<String, HiveOverviewMember?>,
): Pair<String, Boolean> {
    val jobs = tasks.values
    jobs.firstOrNull { it.state == HiveRoomTaskState.Need }?.let { return s.hiveWaitsOn(it.title) to true }
    agents.values.filterNotNull().firstOrNull { it.status == HiveCellStatus.Waiting }?.let {
        return s.roomHeldUp(it.name) to true
    }
    if (paused) return s.hiveStopped to false
    val doing = jobs.filter { it.state == HiveRoomTaskState.Doing }.sortedByDescending { it.progress }
    if (now - records.last().time >= 90_000 && agents.values.none { it?.session?.busy == true || it?.status == HiveCellStatus.Busy }
        && doing.none { agents[it.who] == null }) {
        jobs.firstOrNull { it.state != HiveRoomTaskState.Done }?.let { return s.hiveStuck(it.title) to true }
    }
    fun name(task: HiveRoomTask) = seats[task.who]?.displayName.orEmpty()
    for (task in doing) {
        val since = agents[task.who]?.session?.still ?: continue
        val minutes = (now - since) / 60_000
        if (minutes >= 4) return s.hiveStillWho(name(task), minutes) to true
    }
    if (each && doing.isNotEmpty()) return s.hiveThinking(doing.joinToString("、", transform = ::name)) to false
    doing.firstOrNull()?.let { return s.hiveDoing(name(it), it.title) to false }
    if (jobs.isNotEmpty()) return (if (jobs.all { it.state == HiveRoomTaskState.Done }) s.hiveAllDone else s.hiveNobodyYet) to false
    val first = seats.values.firstOrNull()
    if (first != null && agents[first.id]?.session?.busy == true) return s.hiveNoTasks(first.displayName) to false
    return hiveHeadline(records.lastOrNull { it.say != null }?.say.orEmpty()) to false
}

@Composable
internal fun HiveRoomCard(
    id: String, view: HiveRoomView, snapshot: HiveOverview, s: L10n, now: Long, modifier: Modifier, open: (String) -> Unit,
) {
    val cells = snapshot.seats.getValue(id)
    val agents = view.seats.mapValues { (seat, _) -> snapshot.members.firstOrNull { it.id == cells[seat] } }
    val (status, mine) = view.status(s, now, agents)
    val colors = MaterialTheme.colorScheme
    val labels = hiveCanvasLabels(s)
    Card(onClick = { open(id) }, modifier = modifier.heightIn(min = 178.dp).testTag(HiveRoomTags.roomItem(id))) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp).heightIn(min = 156.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(view.title.ifBlank { id }, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.ago(view.records.last().time, now), style = MaterialTheme.typography.bodySmall)
            }
            if (view.tasks.isNotEmpty()) {
                val done = view.tasks.values.count { it.state == HiveRoomTaskState.Done }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (job in view.tasks.values) {
                        val color = when (job.state) {
                            HiveRoomTaskState.Done -> colors.primary
                            HiveRoomTaskState.Need -> colors.error
                            HiveRoomTaskState.Doing -> colors.secondary
                            else -> colors.outlineVariant
                        }
                        Spacer(Modifier.weight(1f).height(5.dp).background(color, MaterialTheme.shapes.small))
                    }
                    Text("$done/${view.tasks.size}", style = MaterialTheme.typography.labelMedium)
                }
            }
            for (seat in view.seats.values.take(3)) {
                val cell = agents[seat.id]
                val current = when {
                    cell == null -> if (snapshot.canvas.devices.any { it.id == seat.node }) s.hiveIdle else s.roomMemberAway
                    cell.status == HiveCellStatus.Waiting -> s.hiveWaitsForYou
                    else -> cell.doing(s, now) ?: cell.task?.title ?: labels.statusLabel(cell.status)
                }
                Text(seat.displayName + "  " + current, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    color = if (cell?.status == HiveCellStatus.Waiting) colors.primary else colors.onSurfaceVariant,
                    overflow = TextOverflow.Ellipsis)
            }
            val last = view.records.lastOrNull { it.say != null }
            val summary = if (mine || last == null) status else {
                val speaker = if (last.by == HIVE_ROOM_YOU) s.hiveYou else view.seats[last.by]?.displayName.orEmpty()
                speaker + "  " + hiveHeadline(last.say.orEmpty())
            }
            val more = if (view.seats.size > 3 && !mine) "+${view.seats.size - 3}  " else ""
            Text(more + summary, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                color = if (mine) colors.primary else colors.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
        }
    }
}
