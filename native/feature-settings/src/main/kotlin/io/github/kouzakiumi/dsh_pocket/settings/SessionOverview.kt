package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress

@Composable
fun SessionOverviewSetting(
    title: String, value: String?, under: Boolean, icon: Int, tag: String,
    enabled: Boolean = true, open: (() -> Unit)? = null,
) {
    if (value.isNullOrBlank()) return
    DshSettingsRow(title, Modifier.testTag(tag), subtitle = value.takeIf { under }, value = value.takeUnless { under },
        leading = { ChatGlyph(icon, size = 20) }, enabled = enabled, onClick = open)
}

@Composable
fun SessionOverviewPreset(s: L10n, preset: String?, under: Boolean) {
    if (preset.isNullOrBlank()) return
    val icon = when (preset) {
        "standard" -> 0xe0b4
        "chat" -> 0xe0ca
        "ptc" -> 0xe0d5
        "minimal" -> 0xe056
        "cordis" -> 0xe0d4
        else -> 0xe03b
    }
    SessionOverviewSetting(s.catalogAgentPresets, PresetEntry(preset).title(s), under, icon, "overview-preset")
}

@Composable
fun SessionOverviewVersion(carrier: DshCarrier, s: L10n, under: Boolean, current: () -> Boolean) {
    key(PresetOwnerKey(carrier)) {
        var release by remember { mutableStateOf(carrier.hostVersion) }
        val live by rememberUpdatedState(current)
        LaunchedEffect(carrier) {
            if (release == null && carrier is HttpWsCarrier && live()) {
                val value = carrier.sessionRelease()
                if (live()) release = value
            }
        }
        val version = release?.trim()?.removePrefix("v")?.takeIf { it.length in 1..128 && it.none(Char::isISOControl) }
        SessionOverviewSetting(s.commonVersion, version?.let { "DSH v$it" }, under, 0xe062, "overview-version")
    }
}

@Composable
fun SessionProgressOverview(progress: NativeChatProgress, running: Boolean, s: L10n, open: () -> Unit) {
    val goal = progress.goal
    val todos = progress.todos
    if (goal == null && todos.isEmpty()) return
    val colors = DshThemeTokens.colors
    val primary = MaterialTheme.colorScheme.primary
    SessionOverviewCard(s.hubTabProgress, null, open, "overview-progress") {
        if (goal != null) {
            val (icon, color) = when (goal.phase) {
                "complete" -> 0xe053 to colors.success
                "blocked" -> 0xe060 to colors.warning
                "paused" -> 0xe066 to colors.textTertiary
                else -> 0xe0a5 to primary
            }
            val phase = goal.blockedReason?.let { s.hubSessionBlockedReason(it) }
                ?: goal.toDockGoal()?.status(s) ?: if (goal.phase == "complete") s.commonCompleted else goal.phase
            val rounds = goal.maxRounds?.let { s.hubSessionTurnOf(goal.rounds, it) } ?: s.hubSessionTurn(goal.rounds)
            DshSettingsRow(goal.objective, subtitle = "$phase · $rounds", leading = { ChatGlyph(icon, color = color) },
                onClick = open, showChevron = false)
        }
        if (todos.isNotEmpty()) {
            val counts = DockTodos(todos, running, s)
            val remaining = todos.filter { it.status != "completed" }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(s.hubSessionTodos, style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { counts.fraction }, modifier = Modifier.weight(1f),
                    color = if (remaining.isEmpty()) colors.success else primary)
                Text(counts.count, style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
            }
            for (todo in remaining.take(3)) {
                val active = todo.status == "in_progress"
                DshSettingsRow(todo.content, leading = {
                    ChatGlyph(if (active) 0xe068 else 0xe054, color = if (active) primary else colors.textTertiary)
                })
            }
            if (remaining.size > 3) DshSettingsRow(s.shellPanelTodosLeft((remaining.size - 3).toLong()), onClick = open)
        }
    }
}

@Composable
fun SessionOverviewCard(
    title: String, summary: String?, open: () -> Unit, tag: String, content: @Composable ColumnScope.() -> Unit,
) {
    val muted = DshThemeTokens.colors.textTertiary
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(tag).clickable(role = Role.Button, onClick = open)
            .semantics { heading() }.heightIn(min = 36.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary != null) Text(summary, Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp), tint = muted)
        }
        DshSettingsSection(content = content)
    }
}
