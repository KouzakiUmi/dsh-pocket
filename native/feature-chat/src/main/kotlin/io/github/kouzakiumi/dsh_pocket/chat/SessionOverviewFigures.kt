package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

@Composable
fun SessionOverviewFigures(
    frame: NativeChatFrame, s: L10n, title: String?, rename: (() -> Unit)?,
    trajectory: () -> Unit, changes: () -> Unit, context: () -> Unit,
) {
    val turns = remember(frame.artifactLog) { sessionTurns(frame.artifactLog) }
    val files = remember(frame.artifactLog, frame.session) {
        sessionChangedPaths(frame.items.filterIsInstance<ToolChatItem>()).size
    }
    OverviewFigures(turns, sessionUsage(frame, turns).usage, files, s, title?.takeIf { it.isNotBlank() } ?: s.commonNewChat,
        rename, trajectory, changes, context)
}

@Composable
internal fun OverviewFigures(
    turns: List<SessionTurn>, usage: SessionUsage, files: Int, s: L10n, title: String, rename: (() -> Unit)?,
    trajectory: () -> Unit, changes: () -> Unit, context: () -> Unit,
) {
    val active = turns.lastOrNull { it.end == null }
    val spent = remember(turns) { turns.sumOf { it.durationMs?.coerceAtLeast(0) ?: 0L } }
    val total = spent + (active?.let { sessionElapsed(it.start, it.end) } ?: 0L)
    val speed = remember(turns) { sessionSpeedLabel(sessionSpeed(turns)) }
    val muted = DshThemeTokens.colors.textTertiary
    val small = MaterialTheme.typography.bodySmall
    Column(Modifier.fillMaxWidth().testTag("overview-title").then(
        if (rename != null) Modifier.clickable(role = Role.Button, onClickLabel = s.shellRenameChat, onClick = rename)
        else Modifier).padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, Modifier.weight(1f, fill = false), maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium)
            if (rename != null) ChatGlyph(0xe034, size = 16, color = muted)
        }
        Text(when {
            turns.isEmpty() -> s.hubSessionNoTurns
            active != null -> s.hubSessionTurnsRunning(turns.size.toLong())
            else -> s.hubSessionTurns(turns.size.toLong())
        }, style = small, color = muted)
    }
    DshSettingsSection {
        val labels = listOf(s.hubSessionElapsed, s.hubSessionSteps, s.hubSessionChangedFiles, s.hubSessionTokenSpeed)
        val values = listOf(sessionClock(total), turns.sumOf { it.steps }.toString(), files.toString(), speed ?: "—")
        val tags = listOf("overview-elapsed", "overview-steps", "overview-files", "overview-speed")
        val targets = listOf(trajectory, trajectory, changes, context)
        val measure = rememberTextMeasurer()
        val density = LocalDensity.current
        val widest = remember(labels, small, measure, density) {
            with(density) {
                maxOf(44.dp * fontScale, labels.maxOf { measure.measure(it, small, maxLines = 1).size.width.toDp() })
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp)) {
            val columns = if (maxWidth / 4 - 8.dp >= widest) 4 else 2
            Column {
                for (group in labels.indices.chunked(columns)) Row(Modifier.fillMaxWidth()) {
                    for (i in group) Column(Modifier.weight(1f).testTag(tags[i])
                        .clickable(role = Role.Button, onClick = targets[i]).padding(horizontal = 4.dp, vertical = 6.dp)) {
                        Text(values[i], style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(labels[i], style = small, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().testTag("overview-context").clickable(role = Role.Button, onClick = context)
            .padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val fraction = usage.fraction
            val tone = contextTone(fraction ?: 0.0)
            val totalTokens = usage.input + usage.output
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.hubTabContext, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (fraction != null && usage.contextWindow != null) {
                    Text(sessionPercent(fraction), color = if (fraction >= .6) tone else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelMedium)
                    Text("  " + sessionTokenLabel(usage.contextTokens ?: 0L) + " / " + sessionTokenLabel(usage.contextWindow ?: 0L),
                        style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LinearProgressIndicator(progress = { fraction?.toFloat() ?: 0f }, color = tone, modifier = Modifier.fillMaxWidth())
            val hint = when {
                fraction == null -> if (totalTokens > 0) s.activityUsageWaiting else s.activityUsageAfterMessage
                fraction > .85 -> s.activityUsageContextFull
                else -> listOfNotNull(totalTokens.takeIf { it > 0 }?.let { s.shellPanelTokensUsed(sessionTokenLabel(it)) },
                    usage.hitRate?.let { s.hubSessionCacheHit(sessionPercent(it)) }).joinToString(" · ")
            }
            if (hint.isNotEmpty()) Text(hint, style = small,
                color = if (fraction != null && fraction > .85) DshThemeTokens.colors.warning else muted)
        }
    }
}
