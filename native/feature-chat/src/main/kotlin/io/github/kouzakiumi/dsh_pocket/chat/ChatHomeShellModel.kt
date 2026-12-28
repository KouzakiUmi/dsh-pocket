package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import org.json.JSONObject

/*
 * Pure list rules of the home drawer, ported from the Flutter drawer
 * (sessions_state.dart `_visible`, drawer_view_state.dart `drawerBlocks`).
 */

enum class ChatHomeSection { Pinned, Folders, Today, Yesterday, ThisWeek, Earlier, Results }

enum class ChatHomeFilter { All, Running, Pending, Unread }

/** Placement of an empty drawer slot: Flutter `_Centered` (Alignment(0, -0.4)) vs `_FilterEmpty` (top 56dp). */
internal data class DrawerEmptySpec(val centerBiasY: Float, val topPaddingDp: Float?)

internal fun drawerEmptySpec(filter: ChatHomeFilter): DrawerEmptySpec =
    if (filter != ChatHomeFilter.All) DrawerEmptySpec(centerBiasY = 0f, topPaddingDp = 56f)
    else DrawerEmptySpec(centerBiasY = -0.4f, topPaddingDp = null)

/** One capsule in the drawer's engine switcher; a null [backendId] is native DSH. */
data class ChatEngineOption(
    val backendId: String?,
    val iconId: String,
    val label: String,
    val signInMissing: Boolean = false,
)

enum class ChatEngineTone { Warn, Busy }

internal const val CHAT_ACP_DSH_BACKEND = "acp:dsh"

/** SharedPreferences key from agent_backend_state.dart (`agent_backend.<kind>.<id>`). */
fun chatEnginePreferenceKey(hostKind: String, hostId: String): String = "agent_backend.$hostKind.$hostId"

/**
 * agent_known_state.dart `resolveAgentEngineOptions`: one DSH entry plus installed,
 * non-disabled non-DSH agents. Omit `acp:dsh` when native DSH is present; use `acp:dsh`
 * as the DSH entry on agent-only computers where it is installed.
 */
fun resolveChatEngineOptions(
    known: List<AgentBackendInfo>,
    dshLabel: String,
    hasNativeDsh: Boolean,
    disabled: Set<String> = emptySet(),
): List<ChatEngineOption> {
    if (known.isEmpty()) return emptyList()
    val visible = known.filter { it.installed && it.id != "acp:gemini" && it.id !in disabled }.distinctBy { it.id }
    val acpDsh = visible.firstOrNull { it.id == CHAT_ACP_DSH_BACKEND }
    val others = visible.filter { it.id != CHAT_ACP_DSH_BACKEND }
    if (others.isEmpty() && (hasNativeDsh || acpDsh == null)) return emptyList()
    val dsh = if (!hasNativeDsh && acpDsh != null) {
        ChatEngineOption(backendId = acpDsh.id, iconId = acpDsh.id, label = dshLabel, signInMissing = acpDsh.signInMissing)
    } else {
        ChatEngineOption(backendId = null, iconId = "dsh", label = dshLabel)
    }
    return listOf(dsh) + others.map {
        ChatEngineOption(backendId = it.id, iconId = it.id, label = it.label, signInMissing = it.signInMissing)
    }
}

/** agent_engine_bar.dart `toneOf`: `requires-action` (warn) wins over `running` (busy). */
fun chatEngineTone(statuses: List<String>): ChatEngineTone? = when {
    "requires-action" in statuses -> ChatEngineTone.Warn
    "running" in statuses -> ChatEngineTone.Busy
    else -> null
}

fun chatEngineTones(live: List<AgentLiveSession>): Map<String, ChatEngineTone> =
    live.asSequence().map { it.backendId }.distinct().mapNotNull { id ->
        val tone = chatEngineTone(live.filter { it.backendId == id }.map { it.status })
        if (tone != null) id to tone else null
    }.toMap()

/**
 * One login owns the baseline, not the composable drawer (which unmounts when closed).
 * The first directory snapshot counts as read, including chats in other workspaces.
 * Only remember timestamps and IDs, never titles, messages or a previous host's state.
 */
class ChatHomeSeen(raw: String? = null, private val save: ((String) -> Unit)? = null) {
    private var baseline: Instant? = null
    private val seen = mutableMapOf<String, Instant>()
    private var previous: String? = null

    init {
        val json = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
        baseline = (json?.opt("baseline") as? Number)?.toLong()?.let(Instant::ofEpochMilli)
        val entries = json?.optJSONObject("seen")
        if (entries != null) for (id in entries.keys()) {
            val value = (entries.opt(id) as? Number)?.toLong() ?: continue
            seen[id] = Instant.ofEpochMilli(value)
        }
    }

    fun update(sessions: List<SessionSummary>, currentId: String?): Set<String> {
        var dirty = baseline == null
        val initial = baseline ?: sessions.maxOfOrNull { it.updatedAt }?.also { baseline = it }
            ?: return emptySet()
        val listed = mutableSetOf<String>()
        val unread = mutableSetOf<String>()
        for (session in sessions) {
            val id = session.sessionId
            if (session.isSubagent || !listed.add(id)) continue
            if ((id == currentId || id == previous) && session.updatedAt > (seen[id] ?: Instant.MIN)) {
                seen[id] = session.updatedAt
                dirty = true
            }
            if (id != currentId && !session.running && session.updatedAt > (seen[id] ?: initial)) {
                unread.add(id)
            }
        }
        previous = currentId
        if (listed.isNotEmpty() && seen.keys.retainAll(listed)) dirty = true
        if (dirty && save != null) {
            save.invoke(JSONObject().put("baseline", initial.toEpochMilli())
                .put("seen", JSONObject(seen.mapValues { it.value.toEpochMilli() })).toString())
        }
        return unread
    }
}

data class ChatHomeGroup(val section: ChatHomeSection, val sessions: List<SessionSummary>, val folder: ChatFolder? = null)

internal fun List<ChatHomeGroup>.selectableIds(): Set<String> =
    filter { it.folder?.collapsed != true }.flatMapTo(linkedSetOf()) { block -> block.sessions.map { it.sessionId } }

internal data class WorkspaceSection(val title: String?, val rows: List<Workspace>)

fun Workspace.drawerTitle(defaultTitle: String): String = when (val name = title.trim()) {
    "default-workspace" -> defaultTitle
    "" -> path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
    else -> name
}

internal fun drawerPath(path: String, local: Boolean, phoneStorage: String, phonePath: (String) -> String): String =
    when {
        !local -> path
        path == "/sdcard" -> phoneStorage
        path.startsWith("/sdcard/") -> phonePath(path.removePrefix("/sdcard/"))
        path == "/root" -> "~"
        path.startsWith("/root/") -> "~" + path.removePrefix("/root")
        else -> path
    }

/** Like Dart workspaceSections, preserve the Host's order within each local section. */
internal fun workspaceSections(
    workspaces: List<Workspace>,
    prefs: WorkspacePrefs,
    pinnedTitle: String,
    otherTitle: String,
    query: String = "",
    titleOf: (Workspace) -> String = { it.title },
    pathOf: (String) -> String = { it },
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
    val sections = buildList {
        if (pinned.isNotEmpty()) add(WorkspaceSection(pinnedTitle, pinned))
        for ((name, rows) in groups) add(WorkspaceSection(name, rows))
        if (rest.isNotEmpty()) add(WorkspaceSection(if (isEmpty()) null else otherTitle, rest))
    }
    val term = query.trim()
    if (term.isEmpty()) return sections
    // A pin can still match its saved group. Filter after grouping to preserve host order.
    return sections.mapNotNull { section ->
        val matches = section.rows.filter {
            titleOf(it).contains(term, ignoreCase = true) || it.path.contains(term, ignoreCase = true) ||
                pathOf(it.path).contains(term, ignoreCase = true) ||
                prefs.groups[it.workspaceId]?.contains(term, ignoreCase = true) == true
        }
        if (matches.isEmpty()) null else section.copy(rows = matches)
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
    filter: ChatHomeFilter = ChatHomeFilter.All,
    pendingIds: Set<String> = emptySet(),
    unreadIds: Set<String> = emptySet(),
): List<ChatHomeGroup> = chatHomeRows(sessions, workspaces, workspaceId, archivedIds)
    .sections(untitled, now, zone, query, pinnedIds, filter, pendingIds, unreadIds)

/** Scope before counting or filtering. Search and filter changes reuse the sorted inventory. */
internal fun chatHomeRows(
    sessions: List<SessionSummary>,
    workspaces: List<Workspace>,
    workspaceId: String?,
    archivedIds: Set<String>,
): List<SessionSummary> {
    val members = workspaceId?.let { id ->
        workspaces.firstOrNull { it.workspaceId == id }?.sessionIds?.toHashSet() ?: emptySet<String>()
    }
    return sessions.asSequence()
        .filter { !it.blank && !it.isSubagent && it.sessionId !in archivedIds }
        .filter { members == null || it.sessionId in members }
        .distinctBy { it.sessionId }
        .sortedWith(compareByDescending<SessionSummary> { it.updatedAt }.thenBy { it.sessionId })
        .toList()
}

internal fun List<SessionSummary>.sections(
    untitled: String,
    now: Instant,
    zone: ZoneId,
    query: String,
    pinnedIds: List<String>,
    filter: ChatHomeFilter,
    pendingIds: Set<String>,
    unreadIds: Set<String>,
    layout: ChatFolderLayout = ChatFolderLayout(),
    index: ChatFolderIndex = ChatFolderIndex(layout, pinnedIds) { it },
    collapse: ((List<SessionSummary>) -> List<SessionSummary>)? = null,
    scoped: Boolean = false,
    created: Map<String, Instant> = emptyMap(),
    order: List<String>? = null,
): List<ChatHomeGroup> {
    fun date(row: SessionSummary) = if (layout.created) created[row.sessionId] ?: row.updatedAt else row.updatedAt
    fun representatives(rows: List<SessionSummary>): List<SessionSummary> {
        val visible = collapse?.invoke(rows) ?: rows
        return if (!layout.created) visible
            else visible.sortedWith(compareByDescending<SessionSummary>(::date).thenBy { it.sessionId })
    }
    val terms = query.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isNotEmpty() || filter != ChatHomeFilter.All) {
        // Status results form one flat list in activity order, irrespective of pin order.
        val matches = this.filter { session ->
            val eligible = when (filter) {
                ChatHomeFilter.All -> true
                ChatHomeFilter.Running -> session.running
                ChatHomeFilter.Pending -> session.sessionId in pendingIds
                ChatHomeFilter.Unread -> session.sessionId in unreadIds
            }
            eligible && (terms.isEmpty() || chatHomeTitle(session, untitled).let { title ->
                terms.all { title.contains(it, ignoreCase = true) }
            })
        }
        return if (matches.isEmpty()) emptyList() else listOf(ChatHomeGroup(ChatHomeSection.Results, representatives(matches)))
    }

    val visible = representatives(this)
    val byId = visible.associateBy { index.group(it.sessionId) }
    val pinned = index.pinned.keys.mapNotNull { byId[it] }.filter { index.folder(it.sessionId) == null }
    val filed = visible.groupBy { index.folder(it.sessionId) }
    val pinnedSet = pinned.mapTo(HashSet()) { it.sessionId }
    val today = now.atZone(zone).toLocalDate()
    // Weeks start on Monday.
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val days = filed[null].orEmpty().filterNot { it.sessionId in pinnedSet }.groupBy { session ->
        val date = date(session).atZone(zone).toLocalDate()
        val age = ChronoUnit.DAYS.between(date, today)
        when {
            age <= 0 -> ChatHomeSection.Today
            age == 1L -> ChatHomeSection.Yesterday
            !date.isBefore(monday) -> ChatHomeSection.ThisWeek
            else -> ChatHomeSection.Earlier
        }
    }
    return buildList {
        val preferred = order.orEmpty().mapNotNull { key ->
            ChatHomeSection.entries.firstOrNull { it.name.equals(key, ignoreCase = true) }
        }
        for (section in (preferred + ChatHomeSection.entries).distinct()) when (section) {
            ChatHomeSection.Pinned -> if (pinned.isNotEmpty()) add(ChatHomeGroup(section, pinned))
            ChatHomeSection.Folders -> for (folder in layout.folders) {
                val members = filed[folder.id].orEmpty()
                if (scoped && members.isEmpty()) continue
                val sorted = members.sortedBy { index.group(it.sessionId) !in index.pinned }
                add(ChatHomeGroup(section, sorted, folder))
            }
            else -> days[section]?.let { add(ChatHomeGroup(section, it)) }
        }
    }
}

/**
 * Flutter `AdaptiveLayout`: the list stays beside the chat on an expanded window that still
 * leaves the chat 600dp next to the 320dp list; a phone on its side stays compact.
 */
fun chatHomeSidebarFits(widthDp: Float, heightDp: Float, detailOpen: Boolean = false): Boolean {
    val right = if (detailOpen) (widthDp * .3f - 2f).coerceIn(360f, 420f) else 0f
    return widthDp >= 320f + 600f + right && heightDp >= 480f
}
