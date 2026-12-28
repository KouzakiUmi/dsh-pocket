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
import androidx.compose.foundation.lazy.items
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
)

internal data class AgentDrawerRow(val session: AgentSessionSummary, val current: Boolean, val running: Boolean)

private fun String.inFolder(folder: String?): Boolean = folder == null ||
    (isNotBlank() && trimEnd('/', '\\') == folder.trimEnd('/', '\\'))

internal fun agentDrawerRows(source: ChatAgentDrawerSource, history: List<AgentSessionSummary>): List<AgentDrawerRow> {
    val busy = source.live.filter { it.backendId == source.backendId &&
        (it.status == "running" || it.status == "requires-action") }.mapTo(mutableSetOf()) { it.sessionId }
    // A saved id is also the resume address. Don't turn an ambiguous result into a choice.
    val rows = history.filter { it.id.isNotBlank() && it.cwd.inFolder(source.workspace) }
        .groupBy { it.id }.values.mapNotNullTo(mutableListOf()) { it.singleOrNull() }
    val current = source.current?.takeIf { it.id.isNotBlank() }
    if (current != null) {
        val saved = rows.firstOrNull { it.id == current.id }
        if (saved != null || current.cwd.inFolder(source.workspace)) {
            if (saved != null) rows.remove(saved)
            rows.add(current.copy(
                title = current.title.ifEmpty { saved?.title.orEmpty() },
                cwd = saved?.cwd ?: current.cwd,
                updatedAt = listOfNotNull(current.updatedAt, saved?.updatedAt).maxOrNull(),
                model = saved?.model ?: current.model,
            ))
        }
    }
    return rows.sortedByDescending { it.updatedAt ?: if (it.id == current?.id) Instant.MAX else Instant.MIN }
        .map { session ->
            val selected = session.id == current?.id
            AgentDrawerRow(session, selected, if (selected) source.running else session.id in busy)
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
        if (!active || !source.active() || source.retryDetection != null) return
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
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            if (!active || !source.active()) return
            lastSuccess = null
            error = if ((failure as? DshRemoteException)?.code == "agent-backends/unsupported")
                source.strings.agentBackendHistoryUnsupported else source.strings.agentBackendHistoryFailed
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
    val canOpen: Boolean get() = cache.active && source.retryDetection == null
    private fun current() = canOpen && source.active() && source.sameVisit()

    fun startNew(): Boolean {
        if (!current()) return false
        source.onNew()
        return true
    }

    fun open(row: AgentDrawerRow): Boolean {
        if (!current() || cache.page !== page || rows.none { it === row }) return false
        if (!row.current) {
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
    val cache = remember { AgentDrawerCache() }
    val shown by rememberUpdatedState(visible)
    DisposableEffect(cache) { onDispose { cache.active = false } }
    LaunchedEffect(visible, cache.request) {
        if (visible) cache.read(source)
    }
    LaunchedEffect(source.running) {
        val ended = cache.running && !source.running
        cache.running = source.running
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
    header: (@Composable () -> Unit)?, closeDrawer: () -> Unit,
) {
    val cache = list?.cache
    val rows = list?.rows.orEmpty()
    val source = list?.source
    val failure = if (source?.retryDetection != null) source.strings.agentBackendHistoryFailed else cache?.error
    PullToRefreshBox(isRefreshing = cache?.loading == true && cache.page != null,
        onRefresh = { list?.retry() }, modifier = modifier) {
        LazyColumn(Modifier.fillMaxSize().testTag(ChatHomeTags.SessionList), state = cache?.scroll ?: remember { LazyListState() },
            contentPadding = PaddingValues(bottom = 16.dp)) {
            if (header != null) item(key = "home-controls") { Column { header() } }
            if (rows.isEmpty() && cache?.page == null && failure == null) {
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
            } else if (rows.isEmpty() && source != null) item(key = "agent-empty") {
                Text(source.strings.agentBackendHistoryEmpty,
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = DshThemeTokens.colors.textTertiary)
            }
            if (list != null) items(rows, key = { "agent-session-" + it.session.id }) { row ->
                key(cache?.page) { AgentSessionTile(row, list.source) { if (list.open(row)) closeDrawer() } }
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
private fun AgentSessionTile(row: AgentDrawerRow, source: ChatAgentDrawerSource, onClick: () -> Unit) {
    val session = row.session
    val detail = listOfNotNull(
        session.updatedAt?.takeIf { it > Instant.EPOCH }?.let { sessionWhen(it.toEpochMilli(), source.strings) },
        session.cwd.takeIf { source.workspace == null && it.isNotEmpty() }?.let { path ->
            path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { path }
        },
    ).joinToString(" · ")
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = if (DshThemeTokens.isDark) .18f else .09f)
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).heightIn(min = if (detail.isEmpty()) 44.dp else 56.dp)
        .clip(MaterialTheme.shapes.medium).then(if (row.current) Modifier.background(fill) else Modifier)
        .clickable(role = Role.Button, onClick = onClick).testTag("home-agent-session-" + session.id)
        .semantics { selected = row.current }.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(session.title.ifEmpty { source.strings.commonNewChat }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 21.sp,
                    fontWeight = if (row.current) FontWeight.SemiBold else FontWeight.Normal))
            if (detail.isNotEmpty()) Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
        }
        if (row.running) ChatStatusDot(true, MaterialTheme.colorScheme.primary,
            Modifier.padding(start = 10.dp).size(7.dp).semantics { contentDescription = source.strings.shellCurrentlyRunning })
    }
}
