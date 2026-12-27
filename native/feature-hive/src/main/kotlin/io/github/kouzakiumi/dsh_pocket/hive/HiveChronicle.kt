package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** A neighbour's activity is useful to display, but only a direct session can be acted upon. */
internal fun HiveHostView.observedSession(room: String, seat: HiveRoomSeat): HiveHostSession? {
    val source = place(seat.node) ?: return null
    return source.sessions.singleOrNull { it.room == room && it.seat == seat.id }?.takeIf {
        it.agent == seat.agent && it.key.startsWith(seat.agent + "/") &&
            it.key.substringAfter('/').isNotBlank() && source.sessions.count { other -> other.key == it.key } == 1
    }
}

internal fun HiveRoomView.stalledTask(host: HiveHostView, room: String, now: Long): HiveRoomTask? {
    if (paused || now - (records.lastOrNull()?.time ?: now) < 90_000 ||
        tasks.values.any { it.state == HiveRoomTaskState.Need }) return null
    for (seat in seats.values) {
        val session = host.observedSession(room, seat)
        if (session != null && (session.busy || session.waiting || session.asks.isNotEmpty())) return null
        if (host.place(seat.node) == null && held(seat.id)?.state == HiveRoomTaskState.Doing) return null
    }
    return tasks.values.firstOrNull { it.state != HiveRoomTaskState.Done }
}

@Composable
internal fun HiveDigest(room: String, view: HiveRoomView, host: HiveHostView, s: L10n, now: Long) {
    val tasks = view.tasks.values
    val done = tasks.filter { it.state == HiveRoomTaskState.Done }.sortedByDescending { it.time }
    val held = buildList {
        if (view.paused) add(s.roomPaused)
        for (task in tasks.filter { it.state == HiveRoomTaskState.Doing }) {
            val seat = view.seats[task.who] ?: continue
            val since = host.observedSession(room, seat)?.still ?: continue
            add(s.roomDigestSilent(seat.displayName, task.title, ((now - since) / 60_000).coerceAtLeast(1)))
        }
        view.stalledTask(host, room, now)?.let { add(s.roomStuck(it.title)) }
        val away = view.seats.values.filter { host.place(it.node) == null }
        if (!view.settled && !view.paused && away.isNotEmpty()) add(s.roomAway(away.joinToString("、") { it.displayName }))
        addAll(tasks.filter { it.state == HiveRoomTaskState.Open }.mapNotNull { task ->
            task.needs.mapNotNull { view.tasks[it] }.firstOrNull { it.state != HiveRoomTaskState.Done }
                ?.let { s.roomDigestWaits(task.title, it.title) }
        }.take(2))
    }
    val owners = LocalHiveAskOwners.current
    val yours = buildList {
        for (task in tasks.filter { it.state == HiveRoomTaskState.Need }) {
            add(hiveHeadline(task.question.orEmpty()).ifEmpty { task.title })
        }
        for (seat in view.seats.values) {
            val session = host.observedSession(room, seat) ?: continue
            val asks = host.pendingAsks(seat.node, session, owners)
            asks.forEach { add(seat.displayName + "：" + it.ask.title) }
            if ((session.waiting || session.asks.isNotEmpty()) && asks.isEmpty()) add(s.roomHeldUp(seat.displayName))
        }
    }
    if (done.isEmpty() && held.isEmpty() && yours.isEmpty()) return
    Surface(Modifier.fillMaxWidth().testTag("hive-room-digest"), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.roomDigestProgress, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (tasks.isNotEmpty()) {
                    LinearProgressIndicator({ done.size.toFloat() / tasks.size }, Modifier.width(72.dp))
                    Text("  " + done.size + "/" + tasks.size, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (done.isEmpty()) Text(s.roomDigestNothing, style = MaterialTheme.typography.bodySmall)
            for (task in done.take(3)) Text("• " + task.title + "  " + hiveHeadline(task.result.orEmpty()),
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            if (done.size > 3) Text("+" + (done.size - 3), style = MaterialTheme.typography.labelSmall)
            DigestGroup(s.roomDigestYours, yours, MaterialTheme.colorScheme.primary)
            DigestGroup(s.roomDigestStuck, held, MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun DigestGroup(label: String, lines: List<String>, color: Color) {
    if (lines.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(color.copy(alpha = .08f), MaterialTheme.shapes.small).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
        for (line in lines) Text("• " + line, style = MaterialTheme.typography.bodySmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

internal fun List<HiveLine>.chronicle(): List<List<HiveLine>> {
    val bursts = mutableListOf<MutableList<HiveLine>>()
    for (line in this) {
        if (line.memberChat || line.privateChat) continue
        val before = bursts.lastOrNull()?.lastOrNull()
        if (before == null || (before.event == null) != (line.event == null) || line.time - before.time > 300_000) {
            bursts.add(mutableListOf(line))
        } else bursts.last().add(line)
    }
    return bursts.asReversed()
}

@Composable
internal fun ChronicleEntry(burst: List<HiveLine>, older: List<HiveLine>?, view: HiveRoomView, s: L10n, now: Long) {
    val start = burst.first().time
    val end = burst.last().time
    val talk = burst.first().event == null
    val steps = burst.count { it.event == "step" }
    val onlySteps = steps == burst.size
    val visible = burst.listed().asReversed()
    val cap = if (talk) 3 else 4
    val colors = MaterialTheme.colorScheme
    val tint = when {
        talk -> colors.tertiary
        burst.any { it.event == "need" } -> colors.primary
        burst.any { it.event == "trouble" || it.event == "open" } -> colors.error
        burst.any { it.event == "done" } -> colors.secondary
        else -> colors.outline
    }
    val summary = when {
        talk -> s.roomChronicleSaid(burst.size.toLong())
        onlySteps -> burst.mapNotNull { view.seats[it.sender]?.displayName }.distinct().joinToString("、") +
            " " + s.roomChronicleSteps(steps.toLong())
        end - start >= 60_000 -> s.roomSpan(start, end)
        else -> null
    }
    Row(Modifier.fillMaxWidth().testTag("hive-chronicle-" + burst.last().id)) {
        Text(if (talk) "○" else "▪", Modifier.width(20.dp), color = tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(listOfNotNull(hiveClock(end, now), summary).joinToString("  ·  "),
                style = MaterialTheme.typography.labelMedium)
            if (!onlySteps) Column(Modifier.fillMaxWidth().background(tint.copy(alpha = .07f),
                MaterialTheme.shapes.medium).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (line in visible.take(cap)) {
                    val result = if (line.event == "done") hiveHeadline(line.task?.result.orEmpty()) else ""
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val seat = view.seats[line.sender]
                        if (seat != null) ChatAgentMark(seat.agent, seat.label, 15)
                        else if (line.sender == HIVE_ROOM_YOU) Text(s.hiveYou, style = MaterialTheme.typography.labelSmall)
                        Text(line.eventLabel(s) + "  " + result, style = MaterialTheme.typography.bodySmall,
                            maxLines = if (talk) 1 else 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                val detail = listOfNotNull(if (visible.size > cap) "+" + (visible.size - cap) else null,
                    if (steps > 0) s.roomChronicleSteps(steps.toLong()) else null)
                if (detail.isNotEmpty()) Text(detail.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
            }
            val last = older?.lastOrNull()?.time
            if (last != null && start - last >= 1_800_000) Text("┊  " + s.roomChronicleGap(s.roomSpan(last, start)),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}
