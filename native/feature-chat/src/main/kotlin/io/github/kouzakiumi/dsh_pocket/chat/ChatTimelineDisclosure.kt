package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import org.json.JSONObject

internal data class ToolGroupLabel(val text: String, val failures: Int)

/** Counts describe work, not tool arguments. Repeated reads of the same file count once. */
internal fun toolGroupLabel(tools: List<ToolChatItem>, s: L10n): ToolGroupLabel {
    val read = linkedSetOf<String>()
    val edited = linkedSetOf<String>()
    var commands = 0L
    var searches = 0L
    var web = 0L
    var agents = 0L
    var todos = false
    var other = 0L
    var failed = 0
    for (tool in tools) {
        if (tool.status == ToolStatus.FAILED) {
            val refused = "no sandbox backend is usable"
            if (tool.failure?.reason?.contains(refused) == true || tool.resultText.contains(refused)) continue
            failed++
        }
        val happened = when (tool.status) {
            ToolStatus.DENIED, ToolStatus.FAILED, ToolStatus.CANCELLED -> false
            else -> true
        }
        when (tool.name) {
            "bash", "pwsh", "shell", "exec_command" -> commands++
            "read", "read_image", "write", "edit", "str_replace_editor" -> if (happened) {
                val args = runCatching { JSONObject(tool.arguments) }.getOrNull()
                val path = (args?.opt("path") as? String ?: args?.opt("file_path") as? String)
                    ?.sessionPath()?.takeIf { it.isNotBlank() } ?: "#" + tool.key
                if (tool.name == "read" || tool.name == "read_image" || args?.opt("command") == "view") read.add(path)
                else edited.add(path)
            }
            "apply_patch" -> if (tool.status == ToolStatus.SUCCEEDED) {
                edited.addAll(sessionChangedPaths(listOf(tool)))
                val stopped = when (val meta = tool.meta) {
                    is JSONObject -> meta.opt("stopped") == true
                    is Map<*, *> -> meta["stopped"] == true
                    else -> false
                }
                if (stopped) failed++
            }
            "grep", "glob" -> searches++
            "web_fetch", "web_search" -> web++
            "subagent", "subagent_fork", "list_agents", "wait_agent", "send_message", "interrupt_agent",
            "workflow", "ralph" -> agents++
            "team_task_create", "team_task_list", "team_task_get", "team_task_update", "todo_write",
            "timeline_tree", "timeline_tasks", "timeline_pull", "timeline_read", "timeline_reply" -> todos = true
            else -> other++
        }
    }
    val text = buildList {
        if (commands > 0) add(s.activitySummaryCommands(commands))
        if (edited.isNotEmpty()) add(s.activitySummaryEditedFiles(edited.size.toLong()))
        if (read.isNotEmpty()) add(s.activitySummaryReadFiles(read.size.toLong()))
        if (searches > 0) add(s.activitySummarySearches(searches))
        if (web > 0) add(s.activitySummaryWeb(web))
        if (agents > 0) add(s.activitySummarySubagents(agents))
        if (todos) add(s.activitySummaryTodo)
        if (other > 0) add(s.activitySummaryOther(other))
    }.joinToString(" · ").ifBlank { s.activitySummaryTotal(tools.size.toLong()) }
    return ToolGroupLabel(text, failed)
}

@Composable
internal fun TimelineDisclosureRow(
    row: TimelineDisclosure, key: String, expanded: Boolean, labels: ChatTimelineLabels,
    footer: ChatTurnFootnote?, modifier: Modifier = Modifier, pinnedElsewhere: Boolean = false,
    trailing: @Composable () -> Unit = {}, toggle: () -> Unit,
) {
    val s = labels.visualStrings
    val feedback = LocalDshFeedback.current
    val summary = remember(row, labels) {
        when (row) {
            is TimelineDisclosure.Process -> ToolGroupLabel(if (s == null) labels.process else buildList {
                add(s.commonCompleted)
                if (row.tools > 0) add(s.chatTurnToolCalls(row.tools.toLong()))
                if (row.messages > 0) add(s.chatTurnMessages(row.messages.toLong()))
                if (row.tools == 0 && row.messages == 0 && row.thoughts > 0) add(s.chatTurnThoughts(row.thoughts.toLong()))
            }.joinToString(" · "), 0)
            is TimelineDisclosure.Tools -> if (s != null) toolGroupLabel(row.calls, s)
                else ToolGroupLabel(labels.tool + " · " + row.calls.size, row.calls.count { it.status == ToolStatus.FAILED })
        }
    }
    val text = if (s != null && summary.failures > 0) s.chatToolFailures(summary.text, summary.failures.toLong())
        else summary.text
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // The original row can be partially on screen. Only one action should be reachable.
    val action = if (pinnedElsewhere) Modifier.clearAndSetSemantics {} else Modifier
        .testTag("chat-disclosure-" + key)
        .clickable(role = Role.Button, onClickLabel = if (expanded) labels.collapse else labels.expand) {
            feedback.emit(DshBeat.Tick)
            toggle()
        }.semantics { contentDescription = text }
    Column(modifier.widthIn(max = DshSpace.readingWidth).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).then(action),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatGlyph(if (row is TimelineDisclosure.Process) 0xe053 else 0xe04d, size = 18, color = muted)
            Text(summary.text, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary.failures > 0) Text(summary.failures.toString(), color = DshThemeTokens.colors.danger,
                style = MaterialTheme.typography.labelMedium)
            if (!expanded) trailing()
            Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (expanded) -90f else 90f), tint = muted)
        }
        if (footer != null && s != null) TurnLabel(footer, s)
    }
}

/** The list recycles its first row while the rest of a process is still visible. Keep
 * just its collapse action in view. No extra list slots, background fill or scroll requests. */
@Composable
internal fun TimelineDisclosureList(
    modifier: Modifier, listModifier: Modifier, state: LazyListState, padding: PaddingValues,
    display: TimelineRows, labels: ChatTimelineLabels, gaps: Map<Int, Int>, collapse: (String, Int) -> Unit,
    content: LazyListScope.(State<IntRange?>) -> Unit,
) {
    val pinned = remember(display, state, gaps) {
        derivedStateOf {
            if (display.openBlocks.isEmpty()) return@derivedStateOf null
            // Lazy item offsets are relative to the end of beforeContentPadding (below the chrome).
            val top = state.layoutInfo.visibleItemsInfo.firstOrNull { it.offset + it.size > 0 }
                ?: return@derivedStateOf null
            if (display.keys.getOrNull(top.index) != top.key) return@derivedStateOf null
            display.openBlocks.firstOrNull { block ->
                top.index in block && (top.index != block.first || top.offset + gaps.getValue(block.first) < 0)
            }
        }
    }
    var height by remember { mutableIntStateOf(0) }
    fun visibleHeight(block: IntRange): Int {
        val last = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == display.keys[block.last] }
        return if (last == null) height else (last.offset + last.size).coerceIn(0, height)
    }
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = listModifier.drawWithContent {
                val block = pinned.value
                if (block == null) drawContent() else {
                    val bottom = state.layoutInfo.beforeContentPadding + visibleHeight(block)
                    clipRect(top = bottom.toFloat()) { this@drawWithContent.drawContent() }
                }
            },
            state = state, contentPadding = padding, horizontalAlignment = Alignment.CenterHorizontally,
            // The stretch effect moves painted messages even at a clamped scroll offset.
            overscrollEffect = null,
        ) { content(pinned) }
        val block = pinned.value ?: return@Box
        val row = display.rows[block.first]
        Box(Modifier.fillMaxWidth().padding(padding).clipToBounds(), contentAlignment = Alignment.TopCenter) {
            TimelineDisclosureRow(checkNotNull(row.disclosure), row.key, true, labels, footer = null,
                modifier = Modifier.onSizeChanged { height = it.height }
                    .offset { IntOffset(0, visibleHeight(block) - height) }) {
                if (pinned.value == block) collapse(row.key, gaps.getValue(block.first))
            }
        }
    }
}

/** A single tool stays in one lazy item. Place the real header (including its hit target)
 * inside the measured tool, and clip only the body sliding behind it, as in DisclosureColumn. */
@Composable
internal fun TimelineToolBlock(
    state: LazyListState, key: String, expanded: Boolean, inset: Int,
    header: @Composable () -> Unit, body: @Composable () -> Unit,
) {
    val spacing = 6.dp
    fun shift(): Int {
        if (!expanded) return 0
        val top = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset ?: return 0
        return (-top - inset).coerceAtLeast(0)
    }
    Layout(content = {
        header()
        Column(Modifier.drawWithContent {
            val covered = shift() - spacing.roundToPx()
            if (covered <= 0) drawContent() else if (covered < size.height) {
                clipRect(top = covered.toFloat()) { this@drawWithContent.drawContent() }
            }
        }, verticalArrangement = Arrangement.spacedBy(spacing)) { body() }
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val title = children[0].measure(loose)
        val details = children[1].measure(loose)
        val gap = if (details.height > 0) spacing.roundToPx() else 0
        val travel = gap + details.height
        layout(title.width, title.height + travel) {
            details.placeRelative(0, title.height + gap)
            title.placeRelative(0, shift().coerceAtMost(travel), zIndex = 1f)
        }
    }
}
