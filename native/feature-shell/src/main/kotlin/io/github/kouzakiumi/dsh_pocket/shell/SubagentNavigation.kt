package io.github.kouzakiumi.dsh_pocket.shell

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.toRoute
import io.github.kouzakiumi.dsh_pocket.agent.SubagentNode
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary

internal fun SubagentVisitRoute.childRow(rows: List<SessionSummary>): SessionSummary? =
    rows.singleOrNull { it.sessionId == id }
        ?.takeIf { it.isSubagent && it.parentSessionId == parent && id != rootId && id != parent }

internal fun SubagentVisitRoute.directParent(nodes: List<SubagentNode>): SubagentNode? =
    nodes.singleOrNull { it.id == parent && it.id != rootId && it.mode != "external" }

internal fun SubagentVisitRoute.parentTitle(
    nodes: List<SubagentNode>, rows: List<SessionSummary>, rootTitle: String?,
): String? {
    if (parent == rootId) return rootTitle?.takeIf(String::isNotBlank)
        ?: rows.singleOrNull { it.sessionId == rootId && !it.isSubagent }?.title
    val node = directParent(nodes) ?: return null
    return node.label ?: node.title ?: rows.singleOrNull { it.sessionId == parent && it.isSubagent }?.title
}

/** System back follows the actual visit stack, including a sibling or the Team roster. */
internal fun NavController.leaveSubagent(entry: NavBackStackEntry) {
    if (currentBackStackEntry === entry && entry.destination.hasRoute<SubagentVisitRoute>()) popBackStack()
}

/** The explicitly labelled parent action follows ancestry, even after a jump between branches.
 * Retain an existing Team visit (including its stricter roster checks) when returning to it. */
internal fun NavController.openSubagentParent(
    entry: NavBackStackEntry, nodes: List<SubagentNode>, openRoot: () -> Unit,
) {
    if (currentBackStackEntry !== entry || !entry.destination.hasRoute<SubagentVisitRoute>()) return
    val route = entry.toRoute<SubagentVisitRoute>()
    if (route.parent == route.rootId) {
        openRoot()
        return
    }
    val target = route.directParent(nodes) ?: return
    while (true) {
        val top = currentBackStackEntry ?: return
        if (!top.destination.hasRoute<SubagentVisitRoute>()) break
        val visit = top.toRoute<SubagentVisitRoute>()
        if (visit.rootId != route.rootId) return
        if (visit.id == target.id && visit.parent == target.parent &&
            (visit.mode == target.mode || visit.teamMember)) return
        if (!popBackStack()) return
    }
    navigate(subagentRouteOf(route.rootId, target))
}
