package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.chat.ChatPanelSlide
import io.github.kouzakiumi.dsh_pocket.chat.LocalHeaderCatalog
import io.github.kouzakiumi.dsh_pocket.chat.modelRouteLabel
import io.github.kouzakiumi.dsh_pocket.chat.rememberDelegationRows
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

data class SubagentNode(
    val parent: String, val id: String, val label: String?, val title: String?,
    val mode: String, val depth: Int, val running: Boolean, val model: String?,
    val teamMember: Boolean = false,
    val provider: String? = null,
) {
    fun modelLabel(catalog: ModelCatalog?): String? {
        if (model.isNullOrBlank() || provider.isNullOrBlank()) return model
        return modelRouteLabel(ModelSelection(provider, model), catalog)
    }
}

/** agents_state.dart buildLineage. Catalog order first, then unlisted children by update time.
 * A stale catalog cannot turn a main conversation or somebody else's child into a preview. */
fun subagentLineage(root: String, rows: List<SessionSummary>): List<SubagentNode> {
    if (root.isBlank()) return emptyList()
    val sessions = rows.groupBy { it.sessionId }
    val children = rows.filter { it.isSubagent }.groupBy { it.parentSessionId }
    val seen = mutableSetOf(root)
    val result = mutableListOf<SubagentNode>()
    fun visit(parent: String, depth: Int) {
        if (depth > 8) return
        val owner = sessions[parent]?.singleOrNull()
        val catalog = owner?.projections?.values?.get("subagentCatalog") as? JsonArray
        val entries = linkedMapOf<String, JsonObject?>()
        for (item in catalog.orEmpty().filterIsInstance<JsonObject>()) {
            val id = item.text("id")?.takeIf { it.isNotBlank() } ?: continue
            entries.putIfAbsent(id, item)
        }
        for (child in children[parent].orEmpty().sortedBy { it.updatedAt }) {
            if (child.sessionId.isNotBlank()) entries.putIfAbsent(child.sessionId, null)
        }
        for ((id, entry) in entries) {
            val matches = sessions[id]
            val child = matches?.singleOrNull()
            if (matches != null && (child == null || !child.isSubagent || child.parentSessionId != parent)) continue
            if (!seen.add(id)) continue
            val identity = child?.projections?.values?.get("subagent") as? JsonObject
            val mode = childMode(entry, identity)
            val title = child?.title?.trim()?.ifEmpty { null }
            val label = entry?.text("label")?.trim()?.ifEmpty { null }
                ?: identity?.text("label")?.trim()?.ifEmpty { null } ?: title
            val selected = child?.projections?.let {
                if (mode == "continuable" && child?.running == false) it.nextModel else it.lastUsedModel ?: it.nextModel
            }
            result.add(SubagentNode(parent, id, label, title?.takeUnless { it == label }, mode, depth,
                child?.running == true && mode != "external",
                selected?.model, provider = selected?.provider))
            if (mode != "external") visit(id, depth + 1)
        }
    }
    visit(root, 0)
    return result
}

@Composable
fun SubagentRow(
    node: SubagentNode, strings: L10n, modifier: Modifier = Modifier, enabled: Boolean = true, open: () -> Unit,
) {
    val subtitle = listOfNotNull(node.modelLabel(LocalHeaderCatalog.current), when {
        node.mode == "external" -> null
        node.running -> strings.commonRunning
        node.mode == "one-shot" -> strings.chatReadOnlySubagent
        else -> strings.agentLiveIdle
    }, node.title).joinToString(" · ")
    DshSettingsRow(node.label ?: strings.stateSubagent, modifier,
        subtitle = subtitle.takeIf { it.isNotBlank() }, enabled = enabled && node.mode != "external",
        subtitleMaxLines = 5,
        onClick = if (node.mode == "external") null else open)
}

internal fun List<SubagentNode>.visited(before: SubagentNode): SubagentNode? =
    singleOrNull { it.id == before.id && it.parent == before.parent && it.mode == before.mode && it.mode != "external" }

/** A directory label or a catalog-only preview is insufficient to open an interactive shell.
 * Require an unambiguous chain of stored children all the way to the current main chat. */
fun verifiedSubagentOwner(
    root: String, address: SubagentNode, rows: List<SessionSummary>, team: JsonObject? = null,
): SessionSummary? {
    if (address.mode != "continuable" || address.id == root || root.isBlank()) return null
    val sessions = rows.groupBy { it.sessionId }
    val owner = sessions[root]?.singleOrNull()?.takeUnless { it.isSubagent } ?: return null
    val child = sessions[address.id]?.singleOrNull() ?: return null
    if (!confirmedChild(address.parent, address.id, rows, forModel = address.teamMember)) return null
    if (address.teamMember) {
        val board = teamBoard(root, team ?: owner.projections.values, rows.associateBy { it.sessionId })
        return child.takeIf { board?.visited(address) != null }
    }
    val nodes = subagentLineage(root, rows)
    var node = nodes.visited(address) ?: return null
    while (node.parent != root) {
        val parent = node.parent
        node = nodes.singleOrNull { it.id == parent } ?: return null
        val row = sessions[node.id]?.singleOrNull() ?: return null
        if (!row.isSubagent || row.parentSessionId != node.parent) return null
    }
    return child
}

/** A full-screen destination, never a pane inside the details pager. Team membership
 * must still be observed after the roster has been popped off the back stack. */
@Composable
fun SubagentVisit(
    carrier: DshCarrier, nodes: List<SubagentNode>, frame: NativeChatFrame, address: SubagentNode,
    strings: L10n, current: () -> Boolean, drafts: ChildDrafts?, back: () -> Unit,
    quickPanelEnabled: Boolean = false,
    quickPanel: (@Composable (ChatPanelSlide) -> Unit)? = null,
) {
    if (address.teamMember) {
        key(TeamConnection(carrier), frame.session, frame.actions, address) {
            TeamMemberVisit(carrier, frame.session, address, strings, current, drafts, back,
                quickPanelEnabled = quickPanelEnabled, quickPanel = quickPanel)
        }
        return
    }
    val selected = nodes.visited(address)
    if (selected == null) {
        LaunchedEffect(address) { if (current()) back() }
        return
    }
    val latest by rememberUpdatedState(nodes)
    val name = selected.label ?: strings.stateSubagent
    val member = TeamMember(selected.id, name, false, "active", null, selected.running, selected.model, null, selected.mode)
    key(TeamConnection(carrier), frame.actions, selected.parent, selected.id, selected.mode) {
        ChildPromptScreen(carrier, selected.parent, member, strings, load = { childTranscript(carrier, selected.parent, member) },
            onBack = back, current = { current() && latest.visited(address) != null }, drafts = drafts,
            quickPanelEnabled = quickPanelEnabled, quickPanel = quickPanel)
    }
}

@Composable
fun SubagentsTab(
    carrier: DshCarrier, nodes: List<SubagentNode>, frame: NativeChatFrame, calls: List<ToolChatItem>,
    strings: L10n, current: () -> Boolean, drafts: ChildDrafts? = null,
    onOpenSubagent: ((SubagentNode) -> Unit)? = null,
) {
    key(TeamConnection(carrier), frame.session, frame.actions) {
        val delegations = rememberDelegationRows(frame, calls, strings)
        SubagentSections(nodes, strings, current, onOpenSubagent, if (calls.isEmpty()) null else delegations)
    }
}

@Composable
internal fun SubagentSections(
    nodes: List<SubagentNode>, strings: L10n, current: () -> Boolean,
    onOpenSubagent: ((SubagentNode) -> Unit)?, delegations: (@Composable () -> Unit)?,
) {
    val latest by rememberUpdatedState(nodes)
    var live by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { live = false } }
    LazyColumn(Modifier.fillMaxSize().testTag("session-subagents"),
        verticalArrangement = Arrangement.spacedBy(24.dp)) {
        if (nodes.isEmpty() && delegations == null) item {
            FeatureEmptyView(FeatureKind.subagents, strings.hubSessionNoSubagents, Modifier.padding(vertical = 24.dp))
        }
        if (nodes.isNotEmpty()) item(key = "subagent-tree") {
            DshSettingsSection(Modifier.testTag("subagent-tree"), title = strings.botsSubagentCount(nodes.size.toLong())) {
                nodes.forEach { node ->
                    key(node.id, node.parent, node.mode) {
                        var rowLive by remember { mutableStateOf(true) }
                        DisposableEffect(Unit) { onDispose { rowLive = false } }
                        SubagentRow(node, strings, Modifier.padding(start = (node.depth.coerceAtMost(4) * 10).dp)
                            .testTag("subagent-" + node.id),
                            enabled = onOpenSubagent != null) {
                            if (rowLive && live && current()) latest.visited(node)?.let { onOpenSubagent?.invoke(it) }
                        }
                    }
                }
            }
        }
        if (delegations != null) item(key = "subagent-delegations") {
            DshSettingsSection(Modifier.testTag("subagent-delegations"),
                title = if (nodes.isEmpty()) null else strings.hubSessionDelegations) {
                delegations()
            }
        }
    }
}

data class HeaderAgents(val team: Boolean, val children: Int, val running: Int)

/** An explicitly disabled agentTeam projection on newer hosts is an ordinary chat. */
fun headerAgents(root: String, rows: List<SessionSummary>): HeaderAgents {
    val values = rows.firstOrNull { it.sessionId == root }?.projections?.values
    if (values != null && values["agentTeam"] is JsonObject) {
        val board = teamBoard(root, values, rows.associateBy { it.sessionId })
        if (board != null && board.enabled != false) {
            val members = board.members.filterNot { it.lead }
            return HeaderAgents(true, members.size, members.count { it.running })
        }
    }
    val direct = subagentLineage(root, rows).filter { it.depth == 0 }
    return HeaderAgents(false, direct.size, direct.count { it.running })
}
