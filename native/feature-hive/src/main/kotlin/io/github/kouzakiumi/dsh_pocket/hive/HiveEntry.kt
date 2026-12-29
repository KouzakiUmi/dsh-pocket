package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Prefer a room waiting for a decision, even if another room received a more recent message. */
private fun HiveOverview.entryRoom(s: L10n): Pair<String, Boolean>? {
    val (id, room) = rooms.entries.firstOrNull { (_, view) ->
        view.tasks.values.any { it.state == HiveRoomTaskState.Need }
    } ?: rooms.entries.firstOrNull() ?: return null
    return roomStatus(id, room, s, System.currentTimeMillis())
}

/** The host switcher always offers Hive. Reading this label must not start a connection. */
fun HiveHostView.entryStatus(strings: L10n): String {
    val overview = withNeighbourRooms().overview(emptySet())
    overview.entryRoom(strings)?.let { return it.first }
    if (overview.members.isEmpty()) return strings.hiveSubtitle
    val devices = overview.canvas.devices.size.toLong()
    val agents = overview.members.size.toLong()
    val busy = overview.members.count { it.busy }.toLong()
    return if (busy > 0) strings.hiveCounts(devices, agents, busy) else strings.hiveCountsQuiet(devices, agents)
}

/** The agent list only has a Hive entry once at least one agent is available. */
@Composable
fun HiveEntryCard(view: HiveHostView, strings: L10n, open: () -> Unit) {
    val overview = remember(view) { view.withNeighbourRooms().overview(emptySet()) }
    if (overview.members.isEmpty()) return
    val (status, mine) = overview.entryRoom(strings) ?: (strings.hiveSubtitle to false)
    val colors = MaterialTheme.colorScheme
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val tint = rememberHiveCanvasTint()
    Surface(onClick = open, modifier = Modifier.fillMaxWidth()
        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp).testTag("hive-entry-card"),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        shape = style.groupShape(),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 13.dp, bottom = 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChatGlyph(0xe09c, size = 24, color = tint.honey)
            Column(Modifier.weight(1f)) {
                Text(strings.hiveTitle, style = MaterialTheme.typography.titleMedium)
                Text(status, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = if (mine) colors.primary else colors.onSurfaceVariant)
            }
            HiveEntryMarks(overview.members, 22)
            Icon(DshIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(15.dp), tint = colors.onSurfaceVariant)
        }
    }
}

/** Trailing marks for the host switcher. A first visit can use an empty view. */
@Composable
fun HiveEntryMarks(view: HiveHostView) {
    val members = remember(view) { view.withNeighbourRooms().overview(emptySet()).members }
    HiveEntryMarks(members, 20)
}

@Composable
private fun HiveEntryMarks(members: List<HiveOverviewMember>, size: Int) {
    val shown = members.take(4)
    if (shown.isEmpty()) return
    val step = size * .72f
    val tint = rememberHiveCanvasTint()
    Box(Modifier.size((size + 2 + step * (shown.size - 1)).dp, (size + 2).dp)) {
        for ((index, member) in shown.withIndex()) {
            Box(Modifier.offset(x = (step * index).dp)
                .background(tint.solid, RoundedCornerShape((size * .3f + 1).dp)).padding(1.dp)
                .testTag("hive-entry-mark-${member.id}")) {
                ChatAgentMark(member.agent, member.name, size)
            }
        }
    }
}
