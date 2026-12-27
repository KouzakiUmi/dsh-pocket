package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.chat.ChatTimeline
import io.github.kouzakiumi.dsh_pocket.chat.buildChatTimelineLabels
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSubagentPage
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Composable
internal fun AgentLanes(chat: AgentChat, strings: L10n, actions: AgentActivityController) {
    val tree = remember(chat.timeline.lanes) { agentLaneTree(chat.timeline.lanes) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tree.isEmpty()) item { FeatureEmptyView(FeatureKind.subagents, strings.botsNoSubagents, compact = true) }
        items(tree, key = { it.first.callId }) { (lane, indent) ->
            DshSheetGroup(Modifier.padding(start = (indent * 10).dp)) {
                Column(
                    Modifier.fillMaxWidth().testTag(AgentActivityTags.lane(lane.callId))
                        .clickable(role = Role.Button) { actions.open(chat, AgentPanel.Lane(lane.ref)) }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(lane.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LaneDetails(lane, strings, preview = true)
                }
            }
        }
    }
}

@Composable
private fun LaneDetails(lane: AgentLane, strings: L10n, preview: Boolean) {
    val status = when (lane.status) {
        "running" -> strings.agentLaneRunning
        "completed" -> strings.agentLaneDone
        "failed" -> strings.agentLaneFailed
        "cancelled", "stopped" -> strings.agentLaneCancelled
        else -> strings.agentLaneUnknown
    }
    val facts = listOfNotNull(
        status, lane.model, lane.lastTool, lane.toolUses?.let { strings.agentLaneTools(it) },
        lane.tokens?.let { strings.agentLaneTokens(it) }, lane.durationMs?.let(::agentDuration),
    )
    Text(
        facts.joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = when (lane.status) {
            "failed" -> MaterialTheme.colorScheme.error
            "running" -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
    lane.summary?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, maxLines = if (preview) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
    }
}

/** Claude pages back by count, Codex by an opaque cursor. A stuck window cannot keep duplicating rows. */
internal class AgentLaneHistory(
    val page: AgentSubagentPage? = null,
    private val events: List<JsonObject> = emptyList(),
    val items: List<ChatItem> = emptyList(),
) {
    fun prepend(older: AgentSubagentPage): AgentLaneHistory {
        if (older.hasOlder) {
            require(older.skippedFromStart > 0 || !older.sourceCursor.isNullOrBlank())
            require(page == null || older.skippedFromStart != page.skippedFromStart || older.sourceCursor != page.sourceCursor)
        }
        val merged = older.events + events
        val rows = AgentTimeline(lane = true).apply { apply(merged) }.snapshot().items
        return AgentLaneHistory(older.copy(events = emptyList()), merged, rows)
    }
}

private fun agentPrompt(chat: AgentChat, lane: AgentLane): UserChatItem? {
    val source = chat.timeline.items.filterIsInstance<ToolChatItem>().firstOrNull { it.callId == lane.callId } ?: return null
    val args = runCatching { Json.parseToJsonElement(source.arguments) as? JsonObject }.getOrNull()
    val prompt = args?.text("prompt")?.takeIf { it.isNotBlank() } ?: return null
    return UserChatItem(-1, 0L, prompt, emptyList(), emptyList())
}

@Composable
internal fun AgentLanePanel(
    chat: AgentChat,
    lane: AgentLane,
    strings: L10n,
    actions: AgentActivityController,
    loadImage: AgentImageReader?,
) {
    val canRead = chat.capabilities.subagentHistory && lane.agentId != null
    var history by remember { mutableStateOf(AgentLaneHistory()) }
    var request by remember { mutableIntStateOf(if (canRead && lane.items.isEmpty()) 1 else 0) }
    var loading by remember { mutableStateOf(request > 0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        try {
            val page = actions.history(chat, lane, history.page)
            if (page == null) failed = true
            else history = withContext(Dispatchers.Default) { history.prepend(page) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
        loading = false
    }
    fun load() {
        if (loading || !canRead) return
        failed = false
        loading = true
        request++
    }
    AgentPanelBack(lane.name, strings, { actions.open(chat, AgentPanel.Lanes) }) {
        if (chat.capabilities.subagents && lane.live && lane.agentId != null) {
            val stopping = chat.activity.stopping(lane.ref)
            TextButton(
                { actions.ask(chat, AgentAction.StopLane(lane)) },
                Modifier.testTag(AgentActivityTags.stopLane(lane.callId)),
                enabled = !stopping,
            ) {
                if (stopping) Text(strings.commonStopping)
                else Text(strings.commonStop, color = MaterialTheme.colorScheme.error)
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = DshSheetGutter).heightIn(max = 100.dp).verticalScroll(rememberScrollState())) {
        LaneDetails(lane, strings, preview = false)
    }
    when {
        loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        failed -> AgentReadError(strings.stateChatHistoryFailed, strings, ::load)
        history.page?.hasOlder == true -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(::load, Modifier.testTag(AgentActivityTags.Earlier)) { Text(strings.agentLaneEarlier) }
        }
    }
    val prompt = remember(lane.ref) { agentPrompt(chat, lane) }
    val rows = remember(history, lane.items, prompt) {
        history.items.ifEmpty { listOfNotNull(prompt) } + lane.items
    }
    if (rows.isEmpty() && !loading && !failed) {
        Text(strings.chatTimelineChronicleEmpty, Modifier.padding(DshSheetGutter))
    }
    if (rows.isNotEmpty()) {
        ChatTimeline(
            rows,
            remember(strings) { buildChatTimelineLabels(strings) },
            onTool = { tool -> openAgentTool(chat, tool, actions) },
            loadImage = loadImage,
        )
    }
}

internal fun openAgentTool(chat: AgentChat, tool: ToolChatItem, actions: AgentActivityController) {
    val lane = chat.timeline.lanes.firstOrNull { it.callId == tool.callId } ?: return
    actions.open(chat, AgentPanel.Lane(lane.ref))
}
