package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark

internal fun HiveRoomView.taskLabel(task: HiveRoomTask, s: L10n): String {
    val seat = seats[task.who]
    return if (each && seat != null) s.hiveViewOf(seat.displayName) else task.title
}

internal fun HiveOverview.roomStatus(id: String, view: HiveRoomView, s: L10n, now: Long): Pair<String, Boolean> =
    view.status(s, now, roomMembers(id, view))

private fun HiveOverview.roomMembers(id: String, view: HiveRoomView): Map<String, HiveOverviewMember?> {
    val cells = seats.getValue(id)
    return view.seats.mapValues { (seat, _) -> members.firstOrNull { it.id == cells[seat] } }
}

/** A decision for the person takes precedence over the last line of conversation. */
private fun HiveRoomView.status(
    s: L10n, now: Long, agents: Map<String, HiveOverviewMember?>,
): Pair<String, Boolean> {
    val jobs = tasks.values
    jobs.firstOrNull { it.state == HiveRoomTaskState.Need }?.let { return s.hiveWaitsOn(taskLabel(it, s)) to true }
    agents.values.filterNotNull().firstOrNull { it.status == HiveCellStatus.Waiting }?.let {
        return s.roomHeldUp(it.name) to true
    }
    if (paused) return s.hiveStopped to false
    val doing = jobs.filter { it.state == HiveRoomTaskState.Doing }.sortedByDescending { it.progress }
    if (now - records.last().time >= HIVE_STALL_MS && agents.values.none { it?.session?.busy == true || it?.status == HiveCellStatus.Busy }
        && doing.none { agents[it.who] == null }) {
        jobs.firstOrNull { it.state != HiveRoomTaskState.Done }?.let { return s.hiveStuck(taskLabel(it, s)) to true }
    }
    fun name(task: HiveRoomTask) = seats[task.who]?.displayName.orEmpty()
    for (task in doing) {
        val since = agents[task.who]?.session?.still ?: continue
        val minutes = (now - since) / 60_000
        if (minutes >= 4) return s.hiveStillWho(name(task), minutes) to true
    }
    if (each && doing.isNotEmpty()) return s.hiveThinking(doing.joinToString("、", transform = ::name)) to false
    doing.firstOrNull()?.let { return s.hiveDoing(name(it), it.title) to false }
    if (jobs.isNotEmpty()) {
        val active = seats.values.filter { agents[it.id]?.session?.busy == true }
        if (active.isNotEmpty()) return s.hiveThinking(active.joinToString("、") { it.displayName }) to false
        return (if (over) s.hiveAllDone else s.hiveNobodyYet) to false
    }
    val first = seats.values.firstOrNull()
    if (first != null && agents[first.id]?.session?.busy == true) return s.hiveNoTasks(first.displayName) to false
    return hiveHeadline(records.lastOrNull { it.say != null }?.say.orEmpty()) to false
}

@Composable
internal fun HiveRoomCard(
    id: String, view: HiveRoomView, snapshot: HiveOverview, s: L10n, now: Long, modifier: Modifier, open: (String) -> Unit,
    wide: Boolean = false,
) {
    val agents = snapshot.roomMembers(id, view)
    val (status, mine) = view.status(s, now, agents)
    val colors = MaterialTheme.colorScheme
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val limit = if (wide) 4 else 3
    Surface(
        onClick = { open(id) },
        modifier = modifier.heightIn(min = if (wide) 0.dp else 178.dp).testTag(HiveRoomTags.roomItem(id)),
        shape = style.cardShape(),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp).heightIn(min = if (wide) 0.dp else 156.dp),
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
                    if (!wide) Text("$done/${view.tasks.size}", style = MaterialTheme.typography.labelMedium)
                }
            }
            for (seat in view.seats.values.take(limit)) {
                val cell = agents[seat.id]
                val task = view.held(seat.id)
                val current = when {
                    cell?.waiting == true || task?.state == HiveRoomTaskState.Need -> s.hiveWaitsForYou
                    !wide && cell != null && cell.session?.let { it.doing != null || it.still != null } == true ->
                        cell.doing(s, now).orEmpty()
                    task != null -> view.taskLabel(task, s)
                    cell != null -> cell.statusText(s)
                    snapshot.canvas.devices.any { it.id == seat.node } -> s.hiveIdle
                    else -> s.roomMemberAway
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ChatAgentMark(seat.agent, seat.label, 17)
                    Text(seat.displayName, Modifier.widthIn(max = 112.dp), style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(current, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        color = if (cell?.waiting == true) colors.primary else colors.onSurfaceVariant,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            val remaining = view.seats.size - limit
            if (wide && remaining > 0) Text("+$remaining", style = MaterialTheme.typography.bodySmall)
            if (!wide) Spacer(Modifier.weight(1f))
            val last = view.records.lastOrNull { it.say != null }
            val summary = if (mine || last == null) status else {
                val speaker = if (last.by == HIVE_ROOM_YOU) s.hiveYou else view.seats[last.by]?.displayName.orEmpty()
                speaker + "  " + hiveHeadline(last.say.orEmpty())
            }
            val more = if (!wide && remaining > 0 && !mine) "+$remaining  " else ""
            Text(more + summary, style = MaterialTheme.typography.bodySmall, maxLines = if (wide) 2 else 1,
                color = if (mine) colors.primary else colors.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
        }
    }
}
