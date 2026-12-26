package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/*
 * Pure list rules of the home drawer, ported from the Flutter drawer
 * (sessions_state.dart `_visible`, drawer_view_state.dart `drawerBlocks`).
 */

enum class ChatHomeSection { Pinned, Today, Yesterday, ThisWeek, Earlier, Results }

data class ChatHomeGroup(val section: ChatHomeSection, val sessions: List<SessionSummary>)

internal data class WorkspaceSection(val title: String?, val rows: List<Workspace>)

/** Like Dart workspaceSections, preserve the Host's order within each local section. */
internal fun workspaceSections(
    workspaces: List<Workspace>,
    prefs: WorkspacePrefs,
    pinnedTitle: String,
    otherTitle: String,
): List<WorkspaceSection> {
    val pins = prefs.pinned.toSet()
    val pinned = mutableListOf<Workspace>()
    val groups = linkedMapOf<String, MutableList<Workspace>>()
    val rest = mutableListOf<Workspace>()
    for (row in workspaces) {
        val group = prefs.groups[row.workspaceId]
        when {
            row.workspaceId in pins -> pinned.add(row)
            group.isNullOrBlank() -> rest.add(row)
            else -> groups.getOrPut(group) { mutableListOf() }.add(row)
        }
    }
    return buildList {
        if (pinned.isNotEmpty()) add(WorkspaceSection(pinnedTitle, pinned))
        for ((name, rows) in groups) add(WorkspaceSection(name, rows))
        if (rest.isNotEmpty()) add(WorkspaceSection(if (isEmpty()) null else otherTitle, rest))
    }
}

fun chatHomeTitle(session: SessionSummary, untitled: String): String =
    session.title?.trim()?.takeIf { it.isNotEmpty() } ?: untitled

/**
 * The drawer's rows: blank, subagent and archived sessions are left out, newest first.
 * A search gives one flat [ChatHomeSection.Results] group; every word must be in the title.
 * A [workspaceId] that is not in [workspaces] shows nothing rather than every conversation.
 */
fun chatHomeGroups(
    sessions: List<SessionSummary>,
    untitled: String,
    now: Instant,
    zone: ZoneId,
    query: String = "",
    workspaces: List<Workspace> = emptyList(),
    workspaceId: String? = null,
    pinnedIds: List<String> = emptyList(),
    archivedIds: Set<String> = emptySet(),
): List<ChatHomeGroup> {
    val members = workspaceId?.let { id ->
        workspaces.firstOrNull { it.workspaceId == id }?.sessionIds?.toHashSet() ?: emptySet<String>()
    }
    val visible = sessions
        .filter { !it.blank && !it.isSubagent && it.sessionId !in archivedIds }
        .filter { members == null || it.sessionId in members }
        .distinctBy { it.sessionId }
        .sortedWith(compareByDescending<SessionSummary> { it.updatedAt }.thenBy { it.sessionId })

    val terms = query.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isNotEmpty()) {
        val matches = visible.filter { session ->
            val title = chatHomeTitle(session, untitled)
            terms.all { title.contains(it, ignoreCase = true) }
        }
        return if (matches.isEmpty()) emptyList() else listOf(ChatHomeGroup(ChatHomeSection.Results, matches))
    }

    val byId = visible.associateBy { it.sessionId }
    val pinned = pinnedIds.distinct().mapNotNull { byId[it] }
    val pinnedSet = pinned.mapTo(HashSet()) { it.sessionId }
    val today = now.atZone(zone).toLocalDate()
    // Weeks start on Monday.
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val days = visible.filterNot { it.sessionId in pinnedSet }.groupBy { session ->
        val date = session.updatedAt.atZone(zone).toLocalDate()
        val age = ChronoUnit.DAYS.between(date, today)
        when {
            age <= 0 -> ChatHomeSection.Today
            age == 1L -> ChatHomeSection.Yesterday
            !date.isBefore(monday) -> ChatHomeSection.ThisWeek
            else -> ChatHomeSection.Earlier
        }
    }
    return buildList {
        if (pinned.isNotEmpty()) add(ChatHomeGroup(ChatHomeSection.Pinned, pinned))
        for (section in ChatHomeSection.entries) {
            days[section]?.let { add(ChatHomeGroup(section, it)) }
        }
    }
}

/**
 * Flutter `AdaptiveLayout`: the list stays beside the chat on an expanded window that still
 * leaves the chat 600dp next to the 320dp list; a phone on its side stays compact.
 */
fun chatHomeSidebarFits(widthDp: Float, heightDp: Float): Boolean = widthDp >= 920f && heightDp >= 480f
