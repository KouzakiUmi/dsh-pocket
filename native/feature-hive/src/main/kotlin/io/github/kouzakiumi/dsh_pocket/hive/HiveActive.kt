package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatShimmerText
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Share the room dock's two-deed memory. A slot moving to another session starts a fresh trace. */
@Composable
internal fun HiveActive(
    active: List<HiveOverviewMember>, snapshot: HiveOverview, hour: HiveHour, s: L10n, pick: (String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val live = hour.head == null
    val local = LocalHiveMapActions.current?.local == true
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        shape = style.groupShape(),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
        Column {
            for ((index, member) in active.withIndex()) key(member.node, member.session?.key ?: member.id, live) {
                val task = member.task
                val since = task?.since
                val now = hour.now
                var prior by remember { mutableStateOf(HiveWorkTrace(now, null)) }
                val still = member.session?.still
                val trace = if (still == null) prior.note(member.doing(s, now)) else prior
                SideEffect { prior = trace }
                val words = when {
                    member.waiting -> s.hiveWaitsForYou
                    still != null -> s.hiveStill(((now - still) / 60_000).coerceAtLeast(1))
                    else -> trace.doing ?: s.roomLiveThinking
                }
                val device = if (snapshot.canvas.devices.size == 1) null else if (member.device == 0 && local)
                    s.commonThisPhone else snapshot.canvas.devices[member.device].name
                val taskName = task?.let { snapshot.rooms[member.room]?.taskLabel(it, s) ?: it.title }
                val alive = member.busy && !member.waiting && still == null
                if (index > 0) HorizontalDivider(Modifier.padding(start = 46.dp), color = colors.outlineVariant)
                Row(Modifier.fillMaxWidth().testTag("hive-active-${member.id}").clickable { pick(member.id) }
                    .padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HiveLiveMark(member.agent, member.name, alive && live && hour.foreground)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(member.name, Modifier.widthIn(max = 112.dp), style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(taskName, device).joinToString(" · "), Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (task != null && task.steps.size in 2..8) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(task.steps.size) { i ->
                                    Spacer(Modifier.size(4.dp, 7.dp).background(
                                        if (i < task.step) colors.primary else colors.outlineVariant, MaterialTheme.shapes.small))
                                }
                            }
                            val start = since ?: trace.since
                            if (now - start >= 60_000) Text(s.roomSpan(start, now), style = MaterialTheme.typography.labelSmall)
                        }
                        AnimatedContent(words, label = "Hive live action",
                            transitionSpec = { (slideInVertically { it / 2 } + fadeIn()) togetherWith fadeOut() }) { action ->
                            if (member.waiting) Text(action, style = MaterialTheme.typography.bodyMedium,
                                color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            else ChatShimmerText(action, alive && live && hour.foreground, MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (alive && trace.earlier.isNotEmpty()) {
                            Text(trace.earlier.asReversed().joinToString("  ·  "), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
