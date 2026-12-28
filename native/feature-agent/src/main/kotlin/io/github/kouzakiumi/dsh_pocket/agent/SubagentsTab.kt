package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureEmptyView
import io.github.kouzakiumi.dsh_pocket.core.design.FeatureKind
import io.github.kouzakiumi.dsh_pocket.chat.rememberDelegationRows
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

data class SubagentNode(
    val parent: String, val id: String, val label: String?, val title: String?,
    val mode: String, val depth: Int, val running: Boolean, val model: String?,
)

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
            result.add(SubagentNode(parent, id, label, title?.takeUnless { it == label }, mode, depth,
                child?.running == true && mode != "external",
                (child?.projections?.lastUsedModel ?: child?.projections?.nextModel)?.model))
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
    val subtitle = listOfNotNull(node.title, node.model, when {
        node.mode == "external" -> null
        node.running -> strings.commonRunning
        node.mode == "one-shot" -> strings.chatReadOnlySubagent
        else -> strings.agentLiveIdle
    }).joinToString(" · ")
    DshSettingsRow(node.label ?: strings.stateSubagent, modifier,
        subtitle = subtitle.takeIf { it.isNotBlank() }, enabled = enabled && node.mode != "external",
        onClick = if (node.mode == "external") null else open)
}

internal fun List<SubagentNode>.visited(before: SubagentNode): SubagentNode? =
    singleOrNull { it.id == before.id && it.parent == before.parent && it.mode == before.mode && it.mode != "external" }

/** Overview and full tree share the same child reader and visit-scoped grant.
 * A replacement identity, parent or mode requires another explicit visit. */
@Composable
fun SubagentVisit(
    carrier: DshCarrier, nodes: List<SubagentNode>, frame: NativeChatFrame, address: SubagentNode,
    strings: L10n, current: () -> Boolean, drafts: ChildDrafts?, back: () -> Unit,
) {
    val selected = nodes.visited(address)
    if (selected == null) {
        LaunchedEffect(address) { back() }
        return
    }
    val name = selected.label ?: strings.stateSubagent
    val member = TeamMember(selected.id, name, false, "active", null, selected.running, selected.model, null, selected.mode)
    key(TeamConnection(carrier), frame.actions, selected.parent, selected.id, selected.mode) {
        ChildPreview(carrier, selected.parent, member, strings, load = { childTranscript(carrier, selected.parent, member) },
            onBack = back, current = current, drafts = drafts)
    }
}

@Composable
fun SubagentsTab(
    carrier: DshCarrier, nodes: List<SubagentNode>, frame: NativeChatFrame, calls: List<ToolChatItem>,
    strings: L10n, current: () -> Boolean, drafts: ChildDrafts? = null,
) {
    var preview by remember(TeamConnection(carrier), frame.session, frame.actions) {
        mutableStateOf<SubagentNode?>(null, referentialEqualityPolicy())
    }
    val address = preview
    if (address != null) {
        SubagentVisit(carrier, nodes, frame, address, strings, { current() && preview === address }, drafts,
            back = { if (preview === address) preview = null })
        return
    }
    val delegations = rememberDelegationRows(frame, calls, strings)
    LazyColumn(Modifier.fillMaxSize().testTag("session-subagents"),
        verticalArrangement = Arrangement.spacedBy(24.dp)) {
        if (nodes.isEmpty() && calls.isEmpty()) item {
            FeatureEmptyView(FeatureKind.subagents, strings.hubSessionNoSubagents, Modifier.padding(vertical = 24.dp))
        }
        if (nodes.isNotEmpty()) item(key = "subagent-tree") {
            DshSettingsSection(title = strings.botsSubagentCount(nodes.size.toLong())) {
                nodes.forEach { node ->
                    SubagentRow(node, strings, Modifier.padding(start = (node.depth * 14).dp).testTag("subagent-" + node.id)) {
                        if (current() && nodes.visited(node) != null) preview = node
                    }
                }
            }
        }
        if (calls.isNotEmpty()) item(key = "subagent-delegations") {
            DshSettingsSection(title = if (nodes.isEmpty()) null else strings.hubSessionDelegations) {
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
