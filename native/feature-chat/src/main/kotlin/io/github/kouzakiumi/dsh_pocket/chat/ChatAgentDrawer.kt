package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** One authenticated Agent route and directory. [owner] changes with the actual binding,
 * never when a status dot, the selected session or the current turn changes. */
data class ChatAgentDrawerSource(
    val owner: Any,
    val backendId: String,
    val workspace: String?,
    val strings: L10n,
    val active: () -> Boolean,
    val load: suspend () -> List<AgentSessionSummary>,
    val onResume: (AgentSessionSummary) -> Unit,
    val onNew: () -> Unit,
    val current: AgentSessionSummary? = null,
    val running: Boolean = false,
    val live: List<AgentLiveSession> = emptyList(),
    val retryDetection: (() -> Unit)? = null,
    val sameVisit: () -> Boolean = { true },
    val pending: String? = null,
    val snapshot: List<AgentSessionSummary>? = null,
    val readSnapshot: (suspend () -> List<AgentSessionSummary>?)? = null,
    val saveSnapshot: (suspend (List<AgentSessionSummary>) -> Unit)? = null,
    val detecting: Boolean = false,
    val onRetryCurrent: (() -> Unit)? = null,
    val canCreate: Boolean = true,
)

internal data class AgentDrawerRow(
    val session: AgentSessionSummary,
    val current: Boolean,
    val running: Boolean,
    val pending: String? = null,
)

/** Keep disambiguators visible even for truncated names. Never use a display name as a resume address. */
fun agentSessionTitles(names: List<String?>, untitled: String): List<String> {
    val titles = names.map { it?.trim().orEmpty().ifEmpty { untitled } }
    val counts = titles.groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return titles.map { title ->
        if (counts[title] == 1) title else {
            var number = (seen[title] ?: 0) + 1
            while ("#$number  $title" in counts) number++
            seen[title] = number
            "#$number  $title"
        }
    }
}

private fun String.inFolder(folder: String?): Boolean = folder == null ||
    (isNotBlank() && trimEnd('/', '\\') == folder.trimEnd('/', '\\'))

internal fun agentDrawerRows(source: ChatAgentDrawerSource, history: List<AgentSessionSummary>): List<AgentDrawerRow> {
    val live = source.live.filter { it.backendId == source.backendId && it.cwd.inFolder(source.workspace) }
        .groupBy { it.sessionId }.mapValues { (_, rows) -> chatEngineTone(rows.map { it.status }) }
    // A saved id is also the resume address. Don't turn an ambiguous result into a choice.
    val rows = history.filter { it.id.isNotBlank() && it.cwd.inFolder(source.workspace) }
        .groupBy { it.id }.values.mapNotNullTo(mutableListOf()) { it.singleOrNull() }
    val current = source.current?.takeIf { it.id.isNotBlank() }
    if (current != null) {
        val saved = rows.firstOrNull { it.id == current.id }
        if (saved != null || current.cwd.inFolder(source.workspace)) {
            if (saved != null) rows.remove(saved)
            rows.add(current.copy(
                title = current.title.ifBlank { saved?.title.orEmpty() },
                cwd = saved?.cwd ?: current.cwd,
                updatedAt = listOfNotNull(current.updatedAt, saved?.updatedAt).maxOrNull(),
                model = saved?.model ?: current.model,
            ))
        }
    }
    return rows.sortedByDescending { it.updatedAt ?: if (it.id == current?.id) Instant.MAX else Instant.MIN }
        .map { session ->
            val selected = session.id == current?.id
            val tone = live[session.id]
            AgentDrawerRow(session, selected, if (selected) source.running else tone != null,
                pending = when {
                    selected -> source.pending
                    tone == ChatEngineTone.Warn -> source.strings.agentLiveWaiting
                    else -> null
                })
        }
}

// A fresh, equal reply still retires all actions from the previous page.
internal class AgentDrawerPage(val history: List<AgentSessionSummary>)

internal class AgentDrawerCache {
    val scroll = LazyListState()
    var page by mutableStateOf<AgentDrawerPage?>(null)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var request by mutableIntStateOf(0)
    var active = true
    var running = false
    var lastSuccess: Long? = null
    var turns = 0

    fun refresh() {
        if (active && !loading) {
            lastSuccess = null
            request++
        }
    }

    suspend fun read(source: ChatAgentDrawerSource) {
        if (!active || !source.active() || source.detecting || source.retryDetection != null) return
        if (lastSuccess?.let { System.nanoTime() - it < 10_000_000_000L } == true) return
        val started = turns
        loading = true
        error = null
        try {
            val rows = source.load()
            currentCoroutineContext().ensureActive()
            if (!active || !source.active()) return
            page = AgentDrawerPage(rows)
            if (started == turns) lastSuccess = System.nanoTime()
            source.saveSnapshot?.invoke(rows)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            if (!active || !source.active()) return
            lastSuccess = null
            val code = (failure as? DshRemoteException)?.code
            error = when {
                code == "agent-backends/unsupported" -> source.strings.agentBackendHistoryUnsupported
                // Some ACP peers serialize session/list with the active prompt. Keep
                // the current row/snapshot and let turn completion trigger one refresh.
                (running || source.running) && code in setOf("agent-backends/busy", "agent-backends/catalog-unavailable",
                    "agent-backends/failed") -> null
                else -> source.strings.agentBackendHistoryFailed
            }
        } finally {
            loading = false
            // If a turn ended during a long request the one-second refresh may already
            // have fired. Coalesce that change into a single follow-up, never a poll.
            if (started != turns && currentCoroutineContext().isActive && source.active()) refresh()
        }
    }
}

internal class AgentDrawerList(
    val source: ChatAgentDrawerSource, val cache: AgentDrawerCache, val rows: List<AgentDrawerRow>,
) {
    private val page = cache.page
    val titles = agentSessionTitles(rows.map { it.session.title }, source.strings.commonUntitledChat)
    val canOpen: Boolean get() = cache.active && !source.detecting && source.retryDetection == null
    val canCreate: Boolean get() = canOpen && source.canCreate
    private fun current() = canOpen && source.active() && source.sameVisit()

    fun startNew(): Boolean {
        if (!current() || !source.canCreate) return false
        source.onNew()
        return true
    }

    fun open(row: AgentDrawerRow): Boolean {
        if (!current() || cache.page !== page || rows.none { it === row }) return false
        if (row.current) {
            source.onRetryCurrent?.invoke()
        } else {
            if (page == null || page.history.none { it === row.session }) return false
            source.onResume(row.session)
        }
        return true
    }

    fun retry() {
        if (cache.active && source.active()) source.retryDetection?.invoke() ?: cache.refresh()
    }
}

@Composable
internal fun rememberAgentDrawer(source: ChatAgentDrawerSource, visible: Boolean): AgentDrawerList {
    val cache = remember {
        AgentDrawerCache().also { seeded ->
            source.snapshot?.let { seeded.page = AgentDrawerPage(it) }
        }
    }
    val shown by rememberUpdatedState(visible)
    DisposableEffect(cache) { onDispose { cache.active = false } }
    LaunchedEffect(source.owner, source.backendId, source.workspace) {
        if (cache.page == null && source.readSnapshot != null) {
            val stored = source.readSnapshot.invoke()
            if (stored != null && cache.active && source.active() && cache.page == null) {
                cache.page = AgentDrawerPage(stored)
            }
        }
    }
    LaunchedEffect(visible, cache.request, source.detecting, source.retryDetection == null) {
        if (visible) cache.read(source)
    }
    val activeTurn = source.running || source.live.any { it.backendId == source.backendId &&
        it.sessionId != source.current?.id && (it.status == "running" || it.status == "requires-action") &&
        it.cwd.inFolder(source.workspace) }
    LaunchedEffect(activeTurn) {
        val ended = cache.running && !activeTurn
        cache.running = activeTurn
        if (ended) {
            cache.turns++
            cache.lastSuccess = null
            if (shown) {
                delay(1_000)
                if (shown && cache.lastSuccess == null) cache.refresh()
            }
        }
    }
    val page = cache.page
    return remember(source, page) { AgentDrawerList(source, cache, agentDrawerRows(source, page?.history.orEmpty())) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSessionList(
    list: AgentDrawerList?, label: String, labels: ChatHomeLabels, modifier: Modifier,
    header: (@Composable () -> Unit)?, closeDrawer: () -> Unit, query: String = "",
) {
    val cache = list?.cache
    // Keep original positions for duplicate titles and original row identities for resume.
    val matches = remember(list, query) {
        list?.rows?.indices?.filter { index ->
            val row = list.rows[index].session
            query.isEmpty() || list.titles[index].contains(query, ignoreCase = true) ||
                row.cwd.contains(query, ignoreCase = true) || row.model?.contains(query, ignoreCase = true) == true ||
                row.id.contains(query, ignoreCase = true)
        }.orEmpty()
    }
    val source = list?.source
    val failure = if (source?.retryDetection != null && !source.detecting) source.strings.agentBackendHistoryFailed else cache?.error
    val refreshing = (cache?.loading == true || source?.detecting == true) && cache?.page != null
    PullToRefreshBox(isRefreshing = refreshing,
        onRefresh = { list?.retry() }, modifier = modifier) {
        LazyColumn(Modifier.fillMaxSize().testTag(ChatHomeTags.SessionList), state = cache?.scroll ?: remember { LazyListState() },
            contentPadding = PaddingValues(bottom = 16.dp)) {
            if (header != null) item(key = "home-controls") { Column { header() } }
            if (matches.isEmpty() && cache?.page == null && failure == null) {
                item(key = "agent-loading") { AgentSessionSkeleton(labels.loading) }
                return@LazyColumn
            }
            if (source != null) item(key = "agent-heading") { SectionTitle(source.strings.agentBackendHistoryTitle(label)) }
            if (failure != null) item(key = "agent-failure") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(failure, style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
                    if (failure != source?.strings?.agentBackendHistoryUnsupported) {
                        TextButton(onClick = { list?.retry() }, modifier = Modifier.testTag("home-agent-retry")) { Text(labels.retry) }
                    }
                }
            } else if (matches.isEmpty() && source != null) item(key = "agent-empty") {
                Text(if (query.isEmpty()) source.strings.agentBackendHistoryEmpty else labels.noMatches,
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = DshThemeTokens.colors.textTertiary)
            }
            if (list != null) itemsIndexed(matches, key = { _, index -> "agent-session-" + list.rows[index].session.id }) { _, index ->
                val row = list.rows[index]
                key(cache?.page) {
                    AgentSessionTile(row, list.titles[index], list.source) { if (list.open(row)) closeDrawer() }
                }
            }
        }
    }
}

@Composable
private fun AgentSessionSkeleton(label: String) {
    val opacity = if (LocalChatPreferences.current.animations && systemMotionAllowed()) {
        rememberInfiniteTransition(label = "agent-loading").animateFloat(
            .55f, 1f, infiniteRepeatable(tween(2400, easing = DrawerStandardEasing), RepeatMode.Reverse),
            label = "agent-loading-opacity",
        )
    } else null
    val fill = MaterialTheme.colorScheme.onSurface.copy(alpha = if (DshThemeTokens.isDark) .09f else .07f)
    Column(Modifier.fillMaxWidth().semantics { contentDescription = label }.graphicsLayer { alpha = opacity?.value ?: 1f }
        .padding(start = 20.dp, end = 20.dp, top = 23.dp)) {
        Box(Modifier.size(28.dp, 8.dp).background(fill, CircleShape))
        Spacer(Modifier.height(9.dp))
        for (width in listOf(.72f, .5f, .64f, .42f, .58f)) {
            Column(Modifier.fillMaxWidth().height(56.dp), verticalArrangement = Arrangement.Center) {
                Box(Modifier.fillMaxWidth(width).height(10.dp).background(fill, CircleShape))
                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth(width * .45f).height(8.dp).background(fill, CircleShape))
            }
        }
    }
}

@Composable
private fun AgentSessionTile(row: AgentDrawerRow, title: String, source: ChatAgentDrawerSource, onClick: () -> Unit) {
    val session = row.session
    val detail = listOfNotNull(
        session.updatedAt?.takeIf { it > Instant.EPOCH }?.let { sessionWhen(it.toEpochMilli(), source.strings) },
        session.cwd.takeIf { source.workspace == null && it.isNotEmpty() }?.let { path ->
            path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { path }
        },
    ).joinToString(" · ")
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).heightIn(min = if (detail.isEmpty()) 48.dp else 56.dp)
        .clip(DshThemeTokens.style.cardShape()).then(if (row.current) Modifier.background(colors.primaryContainer) else Modifier)
        .clickable(role = Role.Button, onClick = onClick).testTag("home-agent-session-" + session.id)
        .semantics { selected = row.current }.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ChatGlyph(0xe0b3, size = 20,
            color = if (row.current) colors.onPrimaryContainer else colors.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (row.current) colors.onPrimaryContainer else colors.onSurface,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp,
                    fontWeight = if (row.current) FontWeight.SemiBold else FontWeight.Normal))
            if (detail.isNotEmpty()) Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = if (row.current) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
        if (row.pending != null) {
            Spacer(Modifier.width(8.dp))
            ChatGlyph(0xe082, row.pending, size = 18, color = DshThemeTokens.colors.warning)
        } else if (row.running) ChatStatusDot(true, MaterialTheme.colorScheme.primary,
            Modifier.padding(start = 10.dp).size(7.dp).semantics { contentDescription = source.strings.shellCurrentlyRunning })
    }
}
