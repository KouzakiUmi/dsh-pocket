package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import org.json.JSONObject

@Composable
internal fun TimelineGlyph(icon: Int, ink: Color, fill: Color = ink.copy(alpha = .10f), description: String? = null) {
    val style = DshThemeTokens.style
    val shape = DshShapeTokens.cornerShape(style.scaleRadius(7f), style = style.shapes.cornerStyle)
    Box(Modifier.size(24.dp).background(fill, shape), contentAlignment = Alignment.Center) {
        ChatGlyph(icon, description, 15, ink)
    }
}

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
        val canonical = chatToolName(tool.name)
        when (canonical) {
            "bash", "pwsh", "shell", "exec_command" -> commands++
            "read", "read_image", "write", "edit", "str_replace_editor" -> if (happened) {
                val args = runCatching { JSONObject(tool.arguments) }.getOrNull()
                val path = (args?.opt("path") as? String ?: args?.opt("file_path") as? String ?: args?.opt("Path") as? String)
                    ?.sessionPath()?.takeIf { it.isNotBlank() } ?: "#" + tool.key
                if (canonical == "read" || canonical == "read_image" || args?.opt("command") == "view") read.add(path)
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

internal fun processLabel(row: TimelineDisclosure.Process, labels: ChatTimelineLabels): ToolGroupLabel {
    val s = labels.visualStrings
    val failures = row.calls.count { it.status == ToolStatus.FAILED || it.status == ToolStatus.DENIED }
    val summary = if (s == null) labels.process else buildList {
        // The assistant can finish a turn even when a command failed.
        if (failures == 0) add(s.commonCompleted)
        if (row.tools > 0) add(s.chatTurnToolCalls(row.tools.toLong()))
        if (row.messages > 0) add(s.chatTurnMessages(row.messages.toLong()))
        if (row.tools == 0 && row.messages == 0 && row.thoughts > 0) add(s.chatTurnThoughts(row.thoughts.toLong()))
    }.joinToString(" · ")
    return ToolGroupLabel(summary, failures)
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
            is TimelineDisclosure.Process -> processLabel(row, labels)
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
            if (summary.failures > 0) TimelineGlyph(0xe060, DshThemeTokens.colors.danger)
            else {
                val icon = when (row) {
                    is TimelineDisclosure.Process -> 0xe053
                    is TimelineDisclosure.Tools -> if (row.calls.all { chatToolName(it.name) in setOf("bash", "pwsh") }) 0xe04d else 0xe0b4
                }
                TimelineGlyph(icon, muted)
            }
            Text(summary.text, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (summary.failures > 0) {
                val failed = s?.commonFailed ?: labels.toolStatus[ToolStatus.FAILED].orEmpty()
                Text("$failed · ${summary.failures}", color = DshThemeTokens.colors.danger,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            if (!expanded) trailing()
            Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (expanded) 90f else 0f), tint = muted)
        }
        if (footer != null && s != null) TurnLabel(footer, s)
    }
}

/** Process and tool groups can each span several lazy items. Pin the open ancestors of the
 * visible row, shrinking each header against the end of its own range. */
@Composable
internal fun TimelineDisclosureList(
    modifier: Modifier, listModifier: Modifier, state: LazyListState, padding: PaddingValues,
    display: TimelineRows, labels: ChatTimelineLabels, gaps: Map<Int, Int>, collapse: (String, Int) -> Unit,
    content: LazyListScope.(State<List<IntRange>>) -> Unit,
) {
    val heights = remember { mutableStateMapOf<Int, Int>() }
    val pinned = remember(display, state, gaps) {
        derivedStateOf {
            if (display.openBlocks.isEmpty()) return@derivedStateOf emptyList<IntRange>()
            val visible = state.layoutInfo.visibleItemsInfo
            val result = ArrayList<IntRange>(2)
            var occupied = 0
            for (block in display.openBlocks) {
                val parent = result.lastOrNull()
                if (parent != null && block.first > parent.last) break
                val top = visible.firstOrNull { it.offset + it.size > occupied } ?: break
                if (top.index < block.first || display.keys.getOrNull(top.index) != top.key) break
                if (top.index > block.last ||
                    top.index == block.first && top.offset + gaps.getValue(block.first) >= occupied) continue
                occupied += heights[result.size] ?: 0
                result.add(block)
            }
            result
        }
    }
    fun covered(depth: Int = pinned.value.size): Int {
        var pixels = 0
        val visible = state.layoutInfo.visibleItemsInfo
        for (level in 0 until depth) {
            val block = pinned.value.getOrNull(level) ?: break
            val height = heights[level] ?: 0
            val end = visible.firstOrNull { it.key == display.keys[block.last] }
            pixels += if (end == null) height else (end.offset + end.size - pixels).coerceIn(0, height)
        }
        return pixels
    }
    val viewport = remember(state, pinned) {
        TimelineViewport { state.layoutInfo.beforeContentPadding + covered() }
    }
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTimelineViewport provides viewport) {
            LazyColumn(
                modifier = listModifier.onPlaced { viewport.coordinates = it }.drawWithContent {
                    if (pinned.value.isEmpty()) drawContent() else {
                        clipRect(top = viewport.top().toFloat()) { this@drawWithContent.drawContent() }
                    }
                },
                state = state, contentPadding = padding, horizontalAlignment = Alignment.CenterHorizontally,
                // The stretch effect moves painted messages even at a clamped scroll offset.
                overscrollEffect = null,
            ) { content(pinned) }
        }
        pinned.value.forEachIndexed { level, block ->
            val row = display.rows[block.first]
            Box(Modifier.fillMaxWidth().padding(padding)
                .offset { IntOffset(0, covered(level)) }.clipToBounds(), contentAlignment = Alignment.TopCenter) {
                TimelineDisclosureRow(checkNotNull(row.disclosure), row.key, true, labels, footer = null,
                    modifier = Modifier.onSizeChanged { heights[level] = it.height }.offset {
                        IntOffset(0, covered(level + 1) - covered(level) - (heights[level] ?: 0))
                    }) {
                    if (pinned.value.getOrNull(level) == block) {
                        collapse(row.key, gaps.getValue(block.first) - covered(level))
                    }
                }
            }
        }
    }
}

private class TimelineViewport(val top: () -> Int) {
    var coordinates: LayoutCoordinates? = null
}

private class HeaderPlacement {
    var shift by mutableIntStateOf(0)
    var height by mutableIntStateOf(0)
}

private class TimelineAnchor(val state: ChatTimelineState, val key: String)
private val LocalTimelineViewport = compositionLocalOf<TimelineViewport?> { null }
private val LocalTimelineAnchor = compositionLocalOf<TimelineAnchor?> { null }
private val LocalTimelineHeader = compositionLocalOf<HeaderPlacement?> { null }
private val LocalAncestorHeight = compositionLocalOf<() -> Int> { { 0 } }

@Composable
internal fun TimelineRowAnchor(state: ChatTimelineState, key: String, content: @Composable () -> Unit) {
    val anchor = remember(state, key) { TimelineAnchor(state, key) }
    CompositionLocalProvider(LocalTimelineAnchor provides anchor, content = content)
}

/** Call inside the header's composition. Undo exactly this header's displacement on collapse.
 * A code fence can start halfway through a message, below several other pinned controls. */
@Composable
internal fun rememberTimelineBlockToggle(): (Boolean) -> Unit {
    val anchor = LocalTimelineAnchor.current
    val header = LocalTimelineHeader.current
    return remember(anchor, header) {
        { expanded ->
            if (anchor != null) {
                val state = anchor.state
                val shift = header?.shift ?: 0
                if (!expanded) state.holdExpansion()
                else if (shift > 0) {
                    val list = state.listState
                    list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == anchor.key }?.let { row ->
                        state.onUserScroll()
                        list.requestScrollToItem(row.index, -row.offset - shift)
                    }
                }
            }
        }
    }
}

/** Place the real header and its hit target within the block. Read scroll geometry during
 * placement, keeping markdown composition and text measurement independent of every scroll tick. */
@Composable
internal fun TimelinePinnedBlock(
    expanded: Boolean, modifier: Modifier = Modifier, spacing: Dp = 0.dp,
    header: @Composable () -> Unit, body: @Composable () -> Unit,
) {
    val viewport = LocalTimelineViewport.current
    val ancestorHeight = LocalAncestorHeight.current
    val placement = remember { HeaderPlacement() }
    val nestedHeight = remember(ancestorHeight, placement, expanded) {
        { ancestorHeight() + if (expanded) placement.height else 0 }
    }
    Layout(modifier = modifier, content = {
        CompositionLocalProvider(LocalTimelineHeader provides placement) { Box { header() } }
        CompositionLocalProvider(LocalAncestorHeight provides nestedHeight) {
            Column(Modifier.drawWithContent {
                // Keep one physical pixel of an existing gap when the body slides underneath.
                // At a shared edge Android can blend the first row of the card into the last
                // row of the transparent header. Leave layout, hit targets and gapless blocks alone.
                val collapsibleGap = (spacing.roundToPx() - 1).coerceAtLeast(0)
                val covered = placement.shift - collapsibleGap
                if (covered <= 0) drawContent() else if (covered < size.height) {
                    clipRect(top = covered.toFloat()) { this@drawWithContent.drawContent() }
                }
            }, verticalArrangement = Arrangement.spacedBy(spacing)) { body() }
        }
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val title = children[0].measure(loose)
        val details = children[1].measure(loose)
        val gap = if (details.height > 0) spacing.roundToPx() else 0
        val travel = gap + details.height
        layout(maxOf(constraints.minWidth, title.width, details.width), title.height + travel) {
            val origin = viewport?.coordinates
            val here = coordinates
            val shift = if (expanded && viewport != null && origin?.isAttached == true && here?.isAttached == true &&
                origin.findRootCoordinates() === here.findRootCoordinates()) {
                val naturalTop = origin.localPositionOf(here, Offset.Zero).y.roundToInt()
                (viewport.top() + ancestorHeight() - naturalTop).coerceIn(0, travel)
            } else 0
            placement.height = title.height
            placement.shift = shift
            details.placeRelative(0, title.height + gap)
            title.placeRelative(0, shift, zIndex = 1f)
        }
    }
}
