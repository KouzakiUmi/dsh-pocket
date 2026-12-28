package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.ChatStatusDot
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class AgentPickerOptions(
    val nativeDsh: Boolean,
    val featured: List<AgentBackendInfo>,
    val more: List<AgentBackendInfo>,
)

internal fun agentPickerOptions(
    backends: List<AgentBackendInfo>, disabled: Set<String>, selected: String?, hasNativeDsh: Boolean,
): AgentPickerOptions {
    // Ambiguous IDs cannot be selected safely, even when one of their rows looks ready.
    val counts = backends.groupingBy { it.id }.eachCount()
    val visible = backends.filter {
        it.id.isNotBlank() && it.id.none(Char::isISOControl) && it.id !in disabled &&
            it.id != "dsh" && it.id != "acp:gemini" && counts[it.id] == 1
    }
    val native = hasNativeDsh || visible.none { it.id == "acp:dsh" && it.installed }
    val (featured, more) = visible.filterNot { native && it.id == "acp:dsh" }.partition {
        val preset = manualAgentInstall(it.id) != null
        !it.acp || it.installed || it.id == selected || it.id in alwaysListedAgents ||
            (it.installVersion != null && (it.id == "acp:pi" || preset)) || (it.detectionTimedOut && preset)
    }
    return AgentPickerOptions(native, featured, more)
}

internal fun agentPickerSubtitle(strings: L10n, item: AgentBackendInfo, progress: String?): String? {
    if (!progress.isNullOrBlank()) return progress
    val name = (item.apiKey as? JsonObject)?.get("name") as? JsonPrimitive
    return listOfNotNull(
        item.version?.takeIf { it.isNotBlank() },
        strings.agentBackendAcp.takeIf { item.acp },
        "API Key".takeIf { item.apiKey != null },
        name?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() },
    ).joinToString(" · ").ifEmpty { null }
}

/** The owner supplies a live Host snapshot, scrolling and navigation. A null pick selects native DSH. */
@Composable
fun AgentEnginePickerRows(
    strings: L10n,
    backends: List<AgentBackendInfo>,
    disabled: Set<String>,
    selected: String?,
    hasNativeDsh: Boolean,
    onPick: (AgentBackendInfo?) -> Unit,
    onSettings: (AgentBackendInfo) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    failed: Boolean = false,
    onRetry: (() -> Unit)? = null,
    installing: Map<String, String> = emptyMap(),
    enabled: Boolean = true,
) {
    val options = agentPickerOptions(backends, disabled, selected, hasNativeDsh)
    val ready = enabled && !loading && !failed
    val scope = key(enabled) { rememberCoroutineScope() }
    val retry by rememberUpdatedState(enabled && failed && !loading)
    Column(modifier.selectableGroup()) {
        if (options.nativeDsh) AgentPickerRow(strings, null, selected == null, null,
            ready || (enabled && hasNativeDsh), onPick, onSettings)
        if (loading) DshSettingsRow(strings.agentBackendDetecting, Modifier.testTag("switcher-detecting"),
            leading = { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) })
        else if (failed) DshSettingsRow(strings.agentBackendDetectFailed, Modifier.testTag("switcher-retry"),
            leading = { DshGlyph(0xe024) }, value = strings.commonRetry.takeIf { onRetry != null },
            enabled = enabled, onClick = onRetry?.let { action -> ({ if (scope.isActive && retry) action() }) })
        for (item in options.featured) key(item.id) {
            AgentPickerRow(strings, item, selected == item.id, installing[item.id], ready, onPick, onSettings)
        }
        if (options.more.isNotEmpty()) {
            var expanded by remember(options.more.map { it.id }) { mutableStateOf(false) }
            DshSettingsRow(if (expanded) strings.commonCollapse else strings.agentBackendMore,
                Modifier.testTag("switcher-more"), value = options.more.size.toString(), enabled = ready,
                leading = { DshGlyph(0xe004) }, trailing = { DshGlyph(if (expanded) 0xe008 else 0xe007, size = 18) },
                onClick = { if (scope.isActive && ready) expanded = !expanded })
            if (expanded) for (item in options.more) key(item.id) {
                AgentPickerRow(strings, item, selected == item.id, installing[item.id], ready, onPick, onSettings)
            }
        }
        if (backends.isNotEmpty()) DshSettingsRow(strings.agentsManage, Modifier.testTag("switcher-manage-agents"),
            subtitle = strings.agentsManageHint, leading = { DshGlyph(0xe03b) }, enabled = enabled,
            onClick = { if (scope.isActive && enabled) onManage() })
    }
}

@Composable
private fun AgentPickerRow(
    strings: L10n,
    item: AgentBackendInfo?,
    chosen: Boolean,
    progress: String?,
    enabled: Boolean,
    onPick: (AgentBackendInfo?) -> Unit,
    onSettings: (AgentBackendInfo) -> Unit,
) {
    val interactive = enabled && progress == null
    // Invalidate captured accessibility actions when the probe changes or a Host switch starts.
    val scope = key(item, interactive) { rememberCoroutineScope() }
    val feedback = LocalDshFeedback.current
    fun current() = scope.isActive && interactive
    val title = item?.label ?: strings.agentBackendDsh
    val tag = if (item == null) "switcher-dsh" else "switcher-agent-" + item.id
    DshSettingsRow(title, Modifier.testTag(tag).semantics { selected = chosen }.combinedClickable(
        role = Role.RadioButton, enabled = interactive,
        onLongClickLabel = strings.agentSettingsTitle.takeIf { item != null },
        onLongClick = if (item == null) null else ({ if (current()) onSettings(item) }),
        onClick = {
            if (current()) {
                feedback.emit(DshBeat.Tap)
                // Installation and detection retries stay on the explicit backend page.
                if (item != null && (!item.installed || item.unchecked || item.detectionTimedOut)) onSettings(item)
                else onPick(item)
            }
        },
    ), enabled = interactive,
        subtitle = if (item == null) strings.agentBackendDshSubtitle else agentPickerSubtitle(strings, item, progress),
        leading = { Box(Modifier.clearAndSetSemantics {}) { ChatAgentMark(item?.id ?: "dsh", title) } },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item != null) AgentPickerStatus(strings, item, progress != null)
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    if (chosen) DshGlyph(0xe02f, size = 20, color = MaterialTheme.colorScheme.primary)
                }
            }
        })
}

@Composable
private fun AgentPickerStatus(strings: L10n, item: AgentBackendInfo, installing: Boolean) {
    val colors = DshThemeTokens.colors
    val problem = agentBackendProblem(strings, item)
    val tone = when {
        installing -> MaterialTheme.colorScheme.primary
        item.unchecked || (!item.installed && !item.detectionTimedOut) -> colors.textTertiary
        problem != null -> colors.warning
        else -> colors.success
    }
    ChatStatusDot(installing, tone, Modifier.size(7.dp))
    Spacer(Modifier.width(6.dp))
    Text(if (installing) strings.agentBackendInstalling else problem ?: strings.agentBackendReady,
        modifier = Modifier.widthIn(max = 108.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Spacer(Modifier.width(6.dp))
}
