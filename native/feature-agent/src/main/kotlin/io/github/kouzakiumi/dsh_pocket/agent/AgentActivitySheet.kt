package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAction
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerActions
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import kotlinx.coroutines.CancellationException

internal object AgentActivityTags {
    const val Tasks = "agent-tasks"
    const val Lanes = "agent-lanes"
    const val Usage = "agent-usage"
    const val Queue = "agent-queue"
    const val Panel = "agent-activity"
    const val Confirm = "agent-activity-confirm"
    const val Back = "agent-activity-back"
    const val Earlier = "agent-lane-earlier"
    const val Retry = "agent-activity-retry"
    const val Compact = "agent-compact"
    const val Expand = "agent-usage-expand"
    const val OutputText = "agent-output-text"
    fun output(id: String) = "agent-output-$id"
    fun stopTask(id: String) = "agent-stop-task-$id"
    fun lane(id: String) = "agent-lane-$id"
    fun stopLane(id: String) = "agent-stop-lane-$id"
    fun resend(id: String) = "agent-resend-$id"
}

@Composable
internal fun AgentActivityBar(
    chat: AgentChat,
    strings: L10n,
    actions: AgentActivityController,
    showQueue: Boolean = true,
) {
    if (chat.connection != AgentConnection.Connected) return
    ActivityActions(chat, strings, showQueue) { actions.open(chat, it) }
}

@Composable
internal fun AgentActivityHost(
    chat: AgentChat,
    strings: L10n,
    actions: AgentActivityController,
    loadImage: AgentImageReader?,
) {
    if (chat.connection != AgentConnection.Connected) return
    val panel = chat.activity.panel ?: return
    key(chat.activity.visit) { ActivitySheet(chat, panel, strings, actions, loadImage) }
}

@Composable
internal fun AgentActivityButtons(chat: AgentChat, strings: L10n, onOpen: (AgentPanel) -> Unit) {
    ChatComposerActions { ActivityActions(chat, strings, onOpen = onOpen) }
}

/** A capacity alone supplies neither a reading nor an action. Some CLIs offer details on demand. */
val AgentChat.hasContextInfo: Boolean
    get() = capabilities.context || capabilities.compact || activity.compacting || timeline.usage.run {
        agentContextFraction(used, max) != null || compacting || compactionError != null
    }

internal val AgentChat.canReadQuota: Boolean
    get() = AgentAccountQuota.supports(backendId) && capabilities.accountQuota && connection == AgentConnection.Connected &&
        !instanceId.isNullOrBlank() && key != null && key.startsWith("$backendId/") &&
        key.substringAfter('/').isNotBlank() && (sessionId == null || key == "$backendId/$sessionId")

val AgentChat.hasUsageInfo: Boolean
    get() = canReadQuota || hasContextInfo || timeline.usage.run { cost != null || limits.isNotEmpty() || last != null }

@Composable
private fun ActivityActions(chat: AgentChat, strings: L10n, showQueue: Boolean = true, onOpen: (AgentPanel) -> Unit) {
    val log = chat.timeline
    val usage = log.usage
    val caps = chat.capabilities
    if (showQueue && log.queue.isNotEmpty()) {
        val dropped = log.queue.any { it.dropped && it.ref !in chat.activity.resent }
        val label = if (dropped) strings.agentControlQueuedDropped else strings.agentQueued
        ChatComposerAction("$label · ${log.queue.size}", 0xe018, Modifier.testTag(AgentActivityTags.Queue),
            alert = dropped) { onOpen(AgentPanel.Queue) }
    }
    if (log.tasks.isNotEmpty() || caps.tasks) {
        val running = log.tasks.count { it.live }
        val label = if (running > 0) strings.agentControlTasksRunning(running.toLong()) else strings.agentControlTasks
        ChatComposerAction(label, 0xe0a7, Modifier.testTag(AgentActivityTags.Tasks)) { onOpen(AgentPanel.Tasks) }
    }
    if (log.lanes.isNotEmpty() || log.relays.isNotEmpty() || caps.subagents || caps.subagentHistory) {
        val label = if (log.lanes.isEmpty()) strings.agentCmdAgents else strings.botsSubagentCount(log.lanes.size.toLong())
        ChatComposerAction(label, 0xe0a3, Modifier.testTag(AgentActivityTags.Lanes)) { onOpen(AgentPanel.Lanes) }
    }
    if (chat.hasUsageInfo) {
        val limit = usage.limits.maxByOrNull { it.utilization }?.takeIf { it.utilization >= 0.8 }
        val percent = agentContextFraction(usage.used, usage.max)
        val compacting = usage.compacting || chat.activity.compacting
        val label = when {
            compacting -> strings.agentControlCompacting
            limit != null -> strings.agentControlLimitUsed(agentWindowName(strings, limit.name), agentPercent(limit.utilization))
            percent != null -> "${strings.activityUsage} · ${agentPercent(percent)}"
            else -> strings.activityUsage
        }
        ChatComposerAction(label, 0xe0bd, Modifier.testTag(AgentActivityTags.Usage),
            alert = limit != null && !compacting) { onOpen(AgentPanel.Usage) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActivitySheet(
    chat: AgentChat,
    panel: AgentPanel,
    strings: L10n,
    actions: AgentActivityController,
    loadImage: AgentImageReader?,
) {
    val title = when (panel) {
        AgentPanel.Tasks -> strings.agentControlTasks
        AgentPanel.Lanes -> strings.agentCmdAgents
        AgentPanel.Usage -> strings.activityUsage
        AgentPanel.Queue -> strings.agentQueued
        is AgentPanel.Output -> strings.featuresJobOutput
        is AgentPanel.Lane -> strings.agentLaneTitle
    }
    DshBottomSheet(
        title = title,
        showDragHandle = false,
        closeContentDescription = strings.commonClose,
        modifier = Modifier.testTag(AgentActivityTags.Panel),
        onDismissRequest = { actions.open(chat, null) },
    ) {
        val failure = chat.activity.failed
        if (failure != null) {
            Text(
                if (failure is AgentAction.Compact) strings.chatCommandCompactionFailed else strings.stateChatStopFailed,
                modifier = Modifier.padding(horizontal = DshSheetGutter),
                color = MaterialTheme.colorScheme.error,
            )
        }
        when (panel) {
            AgentPanel.Tasks -> AgentTasks(chat, strings, actions)
            AgentPanel.Lanes -> AgentLanes(chat, strings, actions)
            AgentPanel.Usage -> {
                // Size the body, not the modal window. Material must own the full
                // window to anchor the sheet to its bottom edge.
                val extent = if (chat.canReadQuota || chat.capabilities.context)
                    Modifier.heightIn(max = 560.dp).fillMaxHeight(.72f) else Modifier
                Box(Modifier.testTag("agent-usage-body").then(extent)) {
                    AgentUsagePanel(chat, strings, actions)
                }
            }
            AgentPanel.Queue -> QueuedInputs(chat, strings, actions)
            is AgentPanel.Output -> chat.timeline.tasks.firstOrNull { it.ref === panel.ref }?.let {
                AgentOutput(chat, it, strings, actions)
            }
            is AgentPanel.Lane -> chat.timeline.lanes.firstOrNull { it.ref === panel.ref }?.let {
                AgentLanePanel(chat, it, strings, actions, loadImage)
            }
        }
    }
    val action = chat.activity.confirmation ?: return
    val compact = action is AgentAction.Compact
    DshConfirmDialog(
        title = when (action) {
            is AgentAction.Compact -> strings.agentControlCompactTitle
            is AgentAction.StopTask -> strings.featuresJobStopTitle
            is AgentAction.StopLane -> "${strings.commonStop} · ${strings.agentLaneTitle}"
        },
        message = when (action) {
            is AgentAction.Compact -> strings.agentControlCompactBody
            is AgentAction.StopTask -> action.name
            is AgentAction.StopLane -> action.name
        }.take(600),
        confirmLabel = if (compact) strings.agentControlCompactConfirm else strings.commonStop,
        dismissLabel = strings.commonCancel,
        destructive = true,
        modifier = Modifier.testTag(AgentActivityTags.Confirm),
        onConfirm = { actions.confirm(chat) },
        onDismiss = { actions.decline(chat) },
    )
}

@Composable
internal fun AgentPanelBack(title: String, strings: L10n, onBack: () -> Unit, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onBack, Modifier.testTag(AgentActivityTags.Back)) {
            Icon(DshIcons.ArrowBack, strings.commonBack)
        }
        Text(
            title,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        action()
    }
}

@Composable
internal fun AgentReadError(message: String, strings: L10n, retry: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter, vertical = 4.dp),
        shape = DshThemeTokens.style.cardShape(),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(DshIcons.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp))
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(retry, Modifier.testTag(AgentActivityTags.Retry)) { Text(strings.commonRetry) }
        }
    }
}

/** The caller keys this composition by visit and resource. Leaving cancels its sole read. */
@Composable
internal fun <T : Any> AgentRead(
    strings: L10n,
    message: String,
    load: suspend () -> T? = { null },
    initial: T? = null,
    onLoad: (suspend (Boolean) -> T?)? = null,
    content: @Composable (T, () -> Unit) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember(attempt) { mutableStateOf(!(attempt == 0 && initial != null)) }
    var value by remember { mutableStateOf(initial) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        if (attempt == 0 && initial != null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        failed = false
        try {
            val loaded = if (onLoad != null) onLoad(attempt > 0) else load()
            if (loaded != null) value = loaded
            else failed = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
        loading = false
    }
    val result = value
    when {
        result == null && loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        result == null -> AgentReadError(message, strings) { attempt++ }
        else -> Column {
            // Background reads must not move existing controls out from under a finger.
            content(result) { if (!loading) attempt++ }
            if (failed && !loading) AgentReadError(message, strings) { attempt++ }
        }
    }
}

@Composable
private fun QueuedInputs(chat: AgentChat, strings: L10n, actions: AgentActivityController) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(chat.timeline.queue, key = { it.id }) { item ->
            val resend = item.dropped && item.ref !in chat.activity.resent && !actions.locallyTracked(chat, item.id)
            val label = when {
                item.ref in chat.activity.uncertain -> strings.agentSubmitUnsure
                item.dropped -> strings.agentControlQueuedDropped
                item.steer -> strings.chatSteerNextStep
                else -> strings.chatQueuedAfterTurn
            }
            DshSheetGroup(title = label) {
                Column(Modifier.padding(12.dp)) {
                    Text(item.text, style = MaterialTheme.typography.bodyMedium)
                    if (resend && item.text.isNotBlank()) {
                        TextButton(
                            { actions.retryQueued(chat, item) },
                            Modifier.testTag(AgentActivityTags.resend(item.id)),
                            enabled = !chat.sending && !chat.configuring && chat.takesInputNow,
                        ) { Text(strings.agentControlResend) }
                    }
                }
            }
        }
    }
}
