package io.github.kouzakiumi.dsh_pocket.agent

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.chat.AgentTurnBoundary
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatTimeline
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatTurnLayout
import io.github.kouzakiumi.dsh_pocket.chat.buildChatTimelineLabels
import io.github.kouzakiumi.dsh_pocket.chat.rememberAgentTurnLayout
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSubagentPage
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private fun relayStateLabel(strings: L10n, state: String): String? = when (state) {
    "sending" -> strings.chatSending
    "failed" -> strings.commonFailed
    "issued", "queued" -> strings.agentRelaySent
    "delivered" -> strings.agentRelayDelivered
    "held" -> strings.agentRelayHeld
    "refused" -> strings.agentRelayRefused
    "expired" -> strings.agentRelayExpired
    else -> null
}

@Composable
internal fun AgentLanes(
    chat: AgentChat, strings: L10n, actions: AgentActivityController,
    onOpenLane: ((AgentLane) -> Unit)? = null,
) {
    val tree = remember(chat.timeline.lanes) { agentLaneTree(chat.timeline.lanes) }
    val relays = remember(chat.timeline.relays) { chat.timeline.relays.asReversed() }
    val laneNames = remember(chat.timeline.lanes) {
        chat.timeline.lanes.mapNotNull { lane -> lane.agentId?.let { it to (lane.kind ?: lane.name) } }.toMap()
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tree.isEmpty() && relays.isEmpty()) item { FeatureEmptyView(FeatureKind.subagents, strings.botsNoSubagents, compact = true) }
        items(tree, key = { it.first.callId }) { (lane, indent) ->
            DshSheetGroup(Modifier.padding(start = (indent.coerceAtMost(4) * 10).dp)) {
                Column(
                    Modifier.fillMaxWidth().testTag(AgentActivityTags.lane(lane.callId))
                        .clickable(role = Role.Button) {
                            if (onOpenLane != null) onOpenLane(lane) else actions.open(chat, AgentPanel.Lane(lane.ref))
                        }
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(lane.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LaneDetails(chat, lane, strings, preview = true)
                }
            }
        }
        if (relays.isNotEmpty()) item(key = "agent-relays") {
            DshSheetGroup(title = strings.agentRelaysTitle) {
                fun who(id: String?) = if (id == null) strings.agentRelayMain
                    else laneNames[id]?.trim()?.ifEmpty { null } ?: strings.agentLaneTitle
                relays.forEach { relay ->
                    val direction = "${who(relay.from)} → ${who(relay.to)}"
                    val body = relay.text.trim()
                    val subtitle = listOfNotNull(
                        if (body.isNotEmpty()) direction else null,
                        relayStateLabel(strings, relay.state),
                    ).joinToString(" · ").ifBlank { null }
                    DshSettingsRow(
                        title = body.ifEmpty { direction },
                        modifier = Modifier.semantics(mergeDescendants = true) {}.testTag("agent-relay-" + relay.id),
                        subtitle = subtitle,
                        leading = { ChatGlyph(0xe017) },
                        showChevron = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun LaneDetails(chat: AgentChat, lane: AgentLane, strings: L10n, preview: Boolean) {
    val status = when (lane.status) {
        "running" -> strings.agentLaneRunning
        "completed" -> strings.agentLaneDone
        "failed" -> strings.agentLaneFailed
        "cancelled", "stopped" -> strings.agentLaneCancelled
        else -> strings.agentLaneUnknown
    }
    val facts = listOfNotNull(
        status, chat.modelRoute(lane.model, LocalAgentModelChannel.current, lane.provider),
        lane.lastTool, lane.toolUses?.let { strings.agentLaneTools(it) },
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
    val turns: List<AgentTurnBoundary> = emptyList(),
) {
    fun prepend(older: AgentSubagentPage): AgentLaneHistory {
        if (older.hasOlder) {
            require(older.skippedFromStart > 0 || !older.sourceCursor.isNullOrBlank())
            require(page == null || older.skippedFromStart != page.skippedFromStart || older.sourceCursor != page.sourceCursor)
        }
        val merged = older.events + events
        val snapshot = AgentTimeline(lane = true).apply { apply(merged) }.snapshot()
        return AgentLaneHistory(older.copy(events = emptyList()), merged, snapshot.items, snapshot.turns)
    }

    /** The first history request can finish after a relay has arrived. Only drop a
     * replay with a stable host id and matching payload, never a repeated sentence. */
    fun before(live: List<ChatItem>): List<ChatItem> {
        if (live.isEmpty() || items.isEmpty()) return items
        fun id(row: ChatItem): String? = when (row) {
            is UserChatItem -> row.requestId?.takeIf(String::isNotBlank)?.let { "user:$it" }
            is ToolChatItem -> row.callId.takeIf(String::isNotBlank)?.let { "tool:$it" }
            is AssistantChatItem -> row.rowKey?.takeIf { it != "a:" && !row.streaming }
            else -> null
        }
        val active = live.associateBy(::id)
        return items.filterNot { row ->
            val current = active[id(row) ?: return@filterNot false]
            when {
                row is UserChatItem && current is UserChatItem -> row.text == current.text &&
                    row.sourceKind == current.sourceKind && row.images == current.images && row.files == current.files
                row is AssistantChatItem && current is AssistantChatItem -> row.text == current.text &&
                    row.reasoning == current.reasoning && row.interrupted == current.interrupted && row.images == current.images
                row is ToolChatItem && current is ToolChatItem -> row.name == current.name &&
                    row.arguments == current.arguments && row.status == current.status &&
                    row.resultParts == current.resultParts && row.meta == current.meta
                else -> false
            }
        }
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
): Unit = key(lane.ref) {
    val canRead = chat.capabilities.subagentHistory && lane.agentId != null
    var history by remember { mutableStateOf(actions.peekLaneHistory(lane) ?: AgentLaneHistory()) }
    var request by remember {
        mutableIntStateOf(if (canRead && lane.items.isEmpty() && history.items.isEmpty() && history.page == null) 1 else 0)
    }
    var loading by remember { mutableStateOf(request > 0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        try {
            val page = actions.history(chat, lane, history.page)
            if (page == null) failed = true
            else {
                val next = withContext(Dispatchers.Default) { history.prepend(page) }
                history = next
                actions.saveLaneHistory(lane, next)
            }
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
    BackHandler { actions.open(chat, AgentPanel.Lanes) }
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
        LaneDetails(chat, lane, strings, preview = false)
    }
    when {
        loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        failed -> AgentReadError(strings.stateChatHistoryFailed, strings, ::load)
        history.page?.hasOlder == true -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(::load, Modifier.testTag(AgentActivityTags.Earlier)) { Text(strings.agentLaneEarlier) }
        }
    }
    val prompt = remember(lane.ref) { agentPrompt(chat, lane) }
    val earlier = remember(history, lane.items) { history.before(lane.items) }
    val saved = rememberAgentTurnLayout(earlier, history.turns, running = false)
    val live = remember(history.items, lane.items, prompt) {
        if (history.items.isEmpty() && prompt != null) listOf(prompt) + lane.items else lane.items
    }
    val layout = rememberAgentTurnLayout(live, lane.turns, running = lane.live, saved = saved)
    if (layout.items.isEmpty() && !loading && !failed) {
        Text(strings.chatTimelineChronicleEmpty, Modifier.padding(DshSheetGutter))
    }
    if (layout.items.isNotEmpty()) CompositionLocalProvider(LocalChatTurnLayout provides layout) {
        ChatTimeline(
            layout.items,
            remember(strings) { buildChatTimelineLabels(strings) },
            onTool = { tool -> openAgentTool(chat, tool, actions) },
            diffOwner = lane.ref,
            loadImage = loadImage,
        )
    }
}

internal fun openAgentTool(chat: AgentChat, tool: ToolChatItem, actions: AgentActivityController) {
    val lane = chat.timeline.lanes.firstOrNull { it.callId == tool.callId } ?: return
    actions.open(chat, AgentPanel.Lane(lane.ref))
}
