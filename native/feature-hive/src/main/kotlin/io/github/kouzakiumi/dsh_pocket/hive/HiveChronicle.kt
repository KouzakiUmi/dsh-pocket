package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** A neighbour's activity is useful to display, but only a direct session can be acted upon. */
internal fun HiveHostView.observedSession(room: String, seat: HiveRoomSeat): HiveHostSession? {
    val source = place(seat.node) ?: return null
    return source.sessions.singleOrNull { it.room == room && it.seat == seat.id }?.takeIf {
        it.agent == seat.agent && it.key.startsWith(seat.agent + "/") &&
            it.key.substringAfter('/').isNotBlank() && source.sessions.count { other -> other.key == it.key } == 1
    }
}

internal const val HIVE_STALL_MS = 90_000L

internal fun HiveRoomView.stalledTask(host: HiveHostView, room: String, now: Long): HiveRoomTask? {
    if (paused || now - (records.lastOrNull()?.time ?: now) < HIVE_STALL_MS ||
        tasks.values.any { it.state == HiveRoomTaskState.Need }) return null
    for (seat in seats.values) {
        val session = host.observedSession(room, seat)
        if (session != null && (session.busy || session.waiting || session.asks.isNotEmpty())) return null
    }
    if (away(host).any { held(it.id)?.state == HiveRoomTaskState.Doing }) return null
    return tasks.values.firstOrNull { it.state != HiveRoomTaskState.Done }
}

internal fun HiveRoomView.workers(host: HiveHostView, room: String) = seats.values.mapNotNull { seat ->
    val session = host.observedSession(room, seat)?.takeIf { it.busy } ?: return@mapNotNull null
    seat to session
}

/** Room pause is broader than a member cancellation. Never carry a confirmation into new work. */
internal data class HiveRoomStopScope(
    val opening: HiveRoomRecord,
    val request: String?,
    val workers: Map<String, Pair<String, String>>,
    val claims: Set<String>,
)

internal fun HiveRoomView.stopScope(
    host: HiveHostView, room: String, now: Long,
    workers: List<Pair<HiveRoomSeat, HiveHostSession>> = this.workers(host, room),
): HiveRoomStopScope? {
    if (paused || host.id.isBlank() || room.isBlank()) return null
    // The board and the live feed arrive separately. A fresh claim can precede the first
    // busy frame. An old assignment (including one on an offline host) proves nothing.
    val claims: Set<String> = if (workers.isNotEmpty()) emptySet() else tasks.values.mapNotNullTo(mutableSetOf()) { task ->
        if (task.state != HiveRoomTaskState.Doing || task.time <= 0 || now - task.time !in 0L until HIVE_STALL_MS) {
            return@mapNotNullTo null
        }
        val seat = seats[task.who] ?: return@mapNotNullTo null
        task.rev.takeIf { host.place(seat.node) != null }
    }
    if (workers.isEmpty() && (claims.isEmpty() || stalledTask(host, room, now) != null)) return null
    val opening = records.firstOrNull { "open" in it.json } ?: return null
    val request = records.lastOrNull { it.by == HIVE_ROOM_YOU || it.finished != null || it.afresh }?.id
    return HiveRoomStopScope(opening, request, workers.associate { (seat, session) ->
        seat.id to (seat.node to session.key)
    }, claims)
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
        val away = view.away(host)
        if (!view.over && away.isNotEmpty()) add(s.roomAway(away.joinToString("、") { it.displayName }))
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
            if ((session.waiting || session.asks.isNotEmpty()) && asks.isEmpty() &&
                view.held(seat.id)?.state != HiveRoomTaskState.Need) add(s.roomHeldUp(seat.displayName))
        }
    }
    if (done.isEmpty() && held.isEmpty() && yours.isEmpty()) return
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    Surface(Modifier.fillMaxWidth().testTag("hive-room-digest"), shape = style.cardShape(),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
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

internal val HiveSideSpacing = 8.dp
internal data class ChronicleAxis(val above: Boolean, val below: Boolean, val gap: Long?)

/** The last collapsed entry points to “more”, but does not reveal the next gap yet. */
internal fun List<List<HiveLine>>.axis(index: Int, shown: Int): ChronicleAxis {
    val gap = if (index + 1 < shown) this[index].first().time - this[index + 1].last().time else null
    return ChronicleAxis(index > 0, index < lastIndex, gap?.takeIf { it >= 1_800_000 })
}

@Composable
internal fun ChronicleEntry(burst: List<HiveLine>, axis: ChronicleAxis, view: HiveRoomView, s: L10n, now: Long) {
    val start = burst.first().time
    val end = burst.last().time
    val talk = burst.first().event == null
    val steps = burst.count { it.event == "step" }
    val onlySteps = steps == burst.size
    val visible = burst.listed().asReversed()
    val cap = if (talk) 3 else 4
    val colors = MaterialTheme.colorScheme
    val palette = rememberHiveCanvasTint()
    val tint = when {
        talk -> colors.tertiary
        burst.any { it.event == "need" } -> palette.accent
        burst.any { it.event == "trouble" || it.event == "open" } -> DshThemeTokens.colors.warning
        burst.any { it.event == "done" } -> palette.honey
        else -> DshThemeTokens.colors.textTertiary
    }
    val summary = when {
        talk -> s.roomChronicleSaid(burst.size.toLong())
        onlySteps -> burst.mapNotNull { view.seats[it.sender]?.displayName }.distinct().joinToString("、") +
            " " + s.roomChronicleSteps(steps.toLong())
        end - start >= 60_000 -> s.roomSpan(start, end)
        else -> null
    }
    val id = burst.last().id
    val rail = colors.outlineVariant.copy(alpha = .8f)
    Column(Modifier.fillMaxWidth().testTag("hive-chronicle-$id")) {
        Box(Modifier.fillMaxWidth().drawBehind {
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - 7.dp.toPx() else 7.dp.toPx()
            val y = 9.dp.toPx()
            val clear = 7.dp.toPx()
            if (axis.above) drawLine(rail, Offset(x, 0f), Offset(x, y - clear), 1.dp.toPx())
            if (axis.below) {
                val bottom = size.height + if (axis.gap == null) HiveSideSpacing.toPx() else 0f
                drawLine(rail, Offset(x, y + clear), Offset(x, bottom), 1.dp.toPx())
            }
        }) {
            Box(Modifier.size(14.dp, 18.dp), contentAlignment = Alignment.Center) {
                if (talk) Box(Modifier.size(9.dp).border(1.6.dp, tint, CircleShape).testTag("hive-talk-ring-$id"))
                else Box(Modifier.size(8.dp).background(tint, RoundedCornerShape(2.dp)).testTag("hive-work-mark-$id"))
            }
            Column(Modifier.fillMaxWidth().padding(start = 22.dp, bottom = if (onlySteps) 0.dp else 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(listOfNotNull(hiveClock(end, now), summary).joinToString("  ·  "),
                    Modifier.heightIn(min = 18.dp), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!onlySteps) Column(Modifier.fillMaxWidth().testTag("hive-chronicle-card-$id")
                    .background(tint.copy(alpha = .07f), MaterialTheme.shapes.medium)
                    .border(.6.dp, tint.copy(alpha = .18f), MaterialTheme.shapes.medium)
                    .padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
            }
        }
        if (axis.gap != null) {
            Text(s.roomChronicleGap(s.roomSpan(0L, axis.gap)), Modifier.fillMaxWidth().testTag("hive-chronicle-gap-$id")
                .drawBehind {
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - 7.dp.toPx() else 7.dp.toPx()
                    drawLine(rail, Offset(x, 0f), Offset(x, size.height + HiveSideSpacing.toPx()), 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 3.5.dp.toPx())))
                }.padding(start = 22.dp, top = 6.dp, bottom = 6.dp),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}
