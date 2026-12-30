package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SessionOverviewSetting(
    title: String, value: String?, under: Boolean, icon: Int, tag: String,
    enabled: Boolean = true, subtitleMaxLines: Int = 3, open: (() -> Unit)? = null,
) {
    if (value.isNullOrBlank()) return
    DshSettingsRow(title, Modifier.testTag(tag), subtitle = value.takeIf { under }, value = value.takeUnless { under },
        leading = { ChatGlyph(icon, size = 20) }, enabled = enabled, onClick = open, subtitleMaxLines = subtitleMaxLines)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionOverviewPreset(
    s: L10n, fallback: String?, under: Boolean,
    carrier: DshCarrier? = null, actions: SessionActions? = null, current: () -> Boolean = { false },
) {
    val grant = actions?.preset?.collectAsState()?.value
    val preset = grant?.id ?: fallback
    if (actions == null || carrier == null || grant?.selectable != true || !current() ||
        !carrier.allowsEndpoint("agentPresets/list") || !carrier.allowsEndpoint("agentPresets/select")) {
        PresetLabel(s, preset, under)
        return
    }
    val live by rememberUpdatedState(current)
    key(actions, grant) {
        var open by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var retry by remember { mutableIntStateOf(0) }
        var rows by remember { mutableStateOf<List<NewChatChoice>?>(null) }
        var failure by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        fun valid() = actions.preset.value === grant && live()
        fun dismiss() { if (!busy) open = false }
        PresetLabel(s, preset, under) {
            if (valid() && !busy) { rows = null; failure = null; open = true }
        }
        if (open) {
            LaunchedEffect(retry) {
                try {
                    failure = null
                    rows = newChatPresets(carrier, s, ::valid).also { check(it.isNotEmpty()) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failure = s.featuresPresetsReadFailed
                }
            }
            DshBottomSheet(::dismiss, title = s.catalogAgentPresets, closeContentDescription = s.commonClose) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
                    if (busy || rows == null && failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    failure?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.error)
                        if (rows == null) TextButton(onClick = { retry++ }) { Text(s.commonRetry) }
                    }
                    DshSettingsSection {
                        rows.orEmpty().forEach { item ->
                            DshSettingsRow(item.title, Modifier.testTag("session-preset-" + item.id),
                                subtitle = item.detail, enabled = item.enabled && !busy && item.id != preset,
                                trailing = if (item.id == preset) ({ ChatGlyph(0xe02f) }) else null,
                                onClick = {
                                    if (valid() && open && !busy && item.enabled && item.id != preset &&
                                        rows?.any { it === item } == true) {
                                        busy = true
                                        failure = null
                                        scope.launch {
                                            try {
                                                val choices = newChatPresets(carrier, s, ::valid)
                                                check(choices.singleOrNull { it.id == item.id }?.enabled == true)
                                                if (open && valid()) actions.selectPreset(grant, item.id)
                                                open = false
                                            } catch (cancel: CancellationException) {
                                                throw cancel
                                            } catch (_: Exception) {
                                                if (valid()) failure = s.hostCardUnconfirmed
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetLabel(s: L10n, preset: String?, under: Boolean, open: (() -> Unit)? = null) {
    if (open != null && preset.isNullOrBlank()) {
        DshSettingsRow(s.catalogAgentPresets, Modifier.testTag("overview-preset"), onClick = open)
        return
    }
    if (preset.isNullOrBlank()) return
    val icon = when (preset) {
        "standard" -> 0xe0b4
        "chat" -> 0xe0ca
        "ptc" -> 0xe0d5
        "minimal" -> 0xe056
        "cordis" -> 0xe0d4
        else -> 0xe03b
    }
    SessionOverviewSetting(s.catalogAgentPresets, PresetEntry(preset).title(s), under, icon, "overview-preset", open = open)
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
