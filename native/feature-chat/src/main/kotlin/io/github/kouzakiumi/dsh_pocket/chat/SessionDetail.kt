package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

val LocalSessionClockSkew = compositionLocalOf { 0L }

@Composable
internal fun sessionElapsed(start: Long, end: Long?): Long {
    if (end != null) return (end - start).coerceAtLeast(0)
    val localStart = start + LocalSessionClockSkew.current
    val elapsed by produceState((System.currentTimeMillis() - localStart).coerceAtLeast(0), localStart) {
        while (true) {
            delay(1000)
            value = (System.currentTimeMillis() - localStart).coerceAtLeast(0)
        }
    }
    return elapsed
}

@Composable
fun SessionHero(
    frame: NativeChatFrame, strings: L10n, title: String? = null, jobs: Int = 0, modifier: Modifier = Modifier,
    gutter: Dp = 24.dp,
) {
    val turns = remember(frame.artifactLog) { sessionTurns(frame.artifactLog) }
    val tools = remember(frame.session, frame.artifactLog) { frame.items.filterIsInstance<ToolChatItem>() }
    val files = remember(tools) { sessionChangedPaths(tools).size }
    SessionStats(turns, strings, title, files, tools.count { it.name == "subagent" || it.name == "subagent_fork" },
        jobs, modifier, gutter)
}

@Composable
internal fun SessionStats(
    turns: List<SessionTurn>, s: L10n, title: String?, files: Int, agents: Int, jobs: Int,
    modifier: Modifier = Modifier, gutter: Dp = 24.dp,
) {
    val running = turns.lastOrNull { it.end == null }
    val completed = remember(turns) { turns.sumOf { it.durationMs?.coerceAtLeast(0) ?: 0L } }
    val total = completed + (running?.let { sessionElapsed(it.start, it.end) } ?: 0L)
    val count = turns.size.toLong()
    val label = when {
        turns.isEmpty() -> s.hubSessionNoTurns
        running == null -> s.hubSessionTurns(count)
        else -> s.hubSessionTurnsRunning(count)
    }
    val stats = buildList {
        add(sessionClock(total) to s.hubSessionElapsed)
        add(turns.sumOf { it.steps }.toString() to s.hubSessionSteps)
        add(files.toString() to s.hubSessionChangedFiles)
        if (agents > 0) add(agents.toString() to s.hubTabSubagents)
        if (jobs > 0) add(jobs.toString() to s.hubSessionJobs)
    }
    val muted = DshThemeTokens.colors.textTertiary
    Column(modifier.fillMaxWidth().padding(start = gutter, end = gutter, bottom = 20.dp)) {
        if (title != null) Text(title, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            stats.forEach { (value, caption) ->
                Column(Modifier.weight(1f)) {
                    Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Text(caption, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun SessionEmpty(icon: Int, title: String, hint: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChatGlyph(icon, size = 30, color = DshThemeTokens.colors.textTertiary)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = DshThemeTokens.colors.textTertiary)
    }
}

/** Agent tools share the file grouping, patch viewer and raw-copy path with the main timeline. */
@Composable
fun AgentChangesTab(tools: List<ToolChatItem>, strings: L10n, turns: List<AgentTurnBoundary> = emptyList()) {
    val files by produceState<List<SessionChange>?>(null, tools, turns) {
        value = withContext(Dispatchers.Default) { agentSessionChanges(tools, turns) }
    }
    val rows = files
    if (rows == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(18.dp))
    } else SessionChangesList(rows, strings)
}

@Composable
fun ChangesTab(frame: NativeChatFrame, strings: L10n, modifier: Modifier = Modifier) {
    key(frame.session, frame.artifactLog == null) {
        val tools = remember(frame.artifactLog) {
            frame.items.filterIsInstance<ToolChatItem>().filter { it.status == ToolStatus.SUCCEEDED }
        }
        val files by produceState<List<SessionChange>?>(null, tools, frame.oldestSeq) {
            value = withContext(Dispatchers.Default) { sessionChanges(tools, sessionTurns(frame.artifactLog)) }
        }
        val rows = files
        if (rows == null) Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(18.dp))
        } else SessionChangesList(rows, strings, modifier)
    }
}

@Composable
private fun DiffCounts(added: Int?, removed: Int?) {
    val colors = DshThemeTokens.colors
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (added == null || removed == null) Text("—", color = colors.textTertiary)
        else {
            Text("+$added", color = colors.diffAddFg, style = MaterialTheme.typography.labelLarge)
            Text("−$removed", color = colors.diffDelFg, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun SessionChangesList(files: List<SessionChange>, s: L10n, modifier: Modifier = Modifier) {
    var selected by remember { mutableStateOf<ChatDiffSelection?>(null) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        if (files.isEmpty()) {
            item { SessionEmpty(0xe091, s.hubSessionNoChanges, s.hubSessionShellChangesHint) }
            return@LazyColumn
        }
        item {
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(s.hubSessionFileCount(files.size.toLong()), style = MaterialTheme.typography.labelLarge,
                    color = DshThemeTokens.colors.textTertiary)
                val known = files.all { it.change.added != null && it.change.removed != null }
                DiffCounts(if (known) files.sumOf { it.change.added!! } else null,
                    if (known) files.sumOf { it.change.removed!! } else null)
            }
        }
        itemsIndexed(files, key = { _, file -> file.change.path }) { index, file ->
            val change = file.change
            val style = DshThemeTokens.style
            val top = if (file === files.first()) style.groupRadius else 0f
            val bottom = if (file === files.last()) style.groupRadius else 0f
            val path = change.path.replace('\\', '/')
            Surface(shape = DshShapeTokens.cornerShape(top, top, bottom, bottom, style.shapes.cornerStyle),
                color = DshThemeTokens.surfaces.card.effectiveFill(DshThemeTokens.surfaces.blurEnabled)) {
                DshSettingsRow(path.substringAfterLast('/'), modifier = Modifier.testTag("session-change-" + change.path),
                    subtitle = listOfNotNull(path.substringBeforeLast('/', "").ifBlank { null },
                        file.lastTurn?.let { s.hubSessionTurn(it.toLong()) },
                        if (file.edits > 1) s.hubSessionEditCount(file.edits.toLong()) else null).joinToString(" · "),
                    leading = {
                        if (change.created) ChatGlyph(0xe090, color = DshThemeTokens.colors.success)
                        else ChatGlyph(0xe04c)
                    },
                    trailing = { DiffCounts(change.added, change.removed) },
                    showChevron = true, onClick = { selected = ChatDiffSelection(files.map { it.change }, index) })
            }
        }
        item {
            Text(s.hubSessionChangesNote, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall,
                color = DshThemeTokens.colors.textTertiary)
        }
    }
    selected?.let { change ->
        Dialog(onDismissRequest = { selected = null }, properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn,
        )) { ChatFileDiff(change.files, change.index, s, s.hubSessionChanges) { selected = null } }
    }
}
