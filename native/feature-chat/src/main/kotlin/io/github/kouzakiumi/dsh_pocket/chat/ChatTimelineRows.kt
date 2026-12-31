package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import org.json.JSONObject

/** Only the transcript that supplied these turn boundaries may use them. */
class ChatTurnLayout internal constructor(
    val items: List<ChatItem>,
    internal val turns: List<SessionTurn>,
    internal val running: Boolean,
    internal val foldCompletedTurns: Boolean,
    /** A resumed child has an independent saved transcript before its live events. */
    internal val saved: ChatTurnLayout? = null,
) {
    /** Resolve recovery against the original messages before inserting presentation-only commands. */
    fun withCommandNotices(display: List<ChatItem>): ChatTurnLayout =
        if (items === display) this else ChatTurnLayout(display, turns, running, foldCompletedTurns)
}

val LocalChatTurnLayout = compositionLocalOf<ChatTurnLayout?> { null }

@Composable
fun rememberChatTurnLayout(frame: NativeChatFrame, foldCompletedTurns: Boolean = true): ChatTurnLayout {
    val turns = remember(frame.session, frame.artifactLog) { sessionTurns(frame.artifactLog) }
    return remember(frame.items, turns, frame.running, foldCompletedTurns) {
        ChatTurnLayout(frame.items, turns, frame.running, foldCompletedTurns)
    }
}

/** Agent event positions belong to the same local sequence as its projected messages. */
data class AgentTurnBoundary(
    val turn: Int, val startSeq: Int, val start: Long,
    val endSeq: Int? = null, val end: Long? = null, val reason: String? = null,
)

// Some backends commit an empty assistant message for each tool call. They must not
// split a run of calls or displace the actual final reply. Keep a live animation slot.
internal fun agentDisplayItems(items: List<ChatItem>, fluid: Boolean): List<ChatItem> {
    fun hidden(item: ChatItem) = item is AssistantChatItem && item.images.isEmpty() &&
        !item.interrupted && !(fluid && item.streaming) && item.text.isBlank() && item.reasoning.isBlank()
    val first = items.indexOfFirst(::hidden)
    if (first < 0) return items
    return buildList {
        addAll(items.subList(0, first))
        for (index in first + 1 until items.size) if (!hidden(items[index])) add(items[index])
    }
}

@Composable
fun rememberAgentTurnLayout(
    items: List<ChatItem>, turns: List<AgentTurnBoundary>, running: Boolean, saved: ChatTurnLayout? = null,
): ChatTurnLayout {
    val fluid = currentChatMotion().fluid
    val fold = LocalChatPreferences.current.foldCompletedTurns
    val display = remember(items, fluid) { agentDisplayItems(items, fluid) }
    val traces = remember(turns) {
        turns.map { SessionTurn(it.turn, it.startSeq, it.endSeq, it.start, it.end, it.reason, emptyList()) }
    }
    return remember(display, traces, running, fold, saved) {
        if (saved == null || saved.items.isEmpty()) ChatTurnLayout(display, traces, running, fold)
        else if (display.isEmpty()) saved
        else ChatTurnLayout(saved.items + display, traces, running, fold, saved)
    }
}

internal sealed interface TimelineDisclosure {
    data class Process(val tools: Int, val messages: Int, val thoughts: Int,
        val calls: List<ToolChatItem> = emptyList()) : TimelineDisclosure
    class Tools(val calls: List<ToolChatItem>) : TimelineDisclosure
}

/** A tool view is only a rendering of a completed result. The renderer has no invocation callback. */
class ChatPluginToolCard(val title: String?, val content: @Composable () -> Unit)
val LocalChatPluginToolCard = compositionLocalOf<((Any) -> ChatPluginToolCard?)?> { null }

internal fun ToolChatItem.pluginView(): Any? {
    if (status != ToolStatus.SUCCEEDED || hasMeta("dsh-go/media")) return null
    val key = "dsh-go/view"
    return when (val data = meta) {
        is JSONObject -> data.opt(key)
        is Map<*, *> -> if (key in data) data[key] ?: JSONObject.NULL else null
        else -> null
    }
}

class TurnArtifactCards(val ends: Set<Int>, val render: @Composable (Int) -> Unit)
val LocalTurnArtifactCards = compositionLocalOf<TurnArtifactCards?> { null }

internal data class TimelineRow(
    val key: String, val source: Int, val disclosure: TimelineDisclosure? = null,
    val hideReasoning: Boolean = false,
    val changes: List<ToolChatItem>? = null, val groupedEdit: Boolean = false,
    val peerTalk: PeerTalk? = null, val artifactEnd: Int? = null,
    val cardOnly: ChatPluginToolCard? = null, val cardOutside: Boolean = false,
    val slice: ReplySlice? = null,
)

/** The last live batch stays in place between the final result and the next dispatch. */
internal data class ToolBatch(val group: String, val all: Set<String>, val shown: Set<String>)

internal class TimelineRows(
    val rows: List<TimelineRow>, val sourceToRow: IntArray, val liveBatch: ToolBatch?,
    /** Inclusive display indices, outer process before any tool run it contains. */
    val openBlocks: List<IntRange> = emptyList(),
) {
    val keys = rows.map { it.key }

    // Only called for a folded header. A footer attached to a hidden invocation stays reachable.
    fun hiddenFooters(items: List<ChatItem>, footnotes: ChatTurnFootnotes?): Map<Int, ChatTurnFootnote> {
        if (footnotes == null) return emptyMap()
        return buildMap {
            for (source in items.indices) {
                val row = sourceToRow[source]
                if (rows[row].disclosure != null || rows[row].peerTalk != null) {
                    footnotes.forItem(items[source])?.let { put(row, it) }
                }
            }
        }
    }
}

/** Count actual new rows after the previous raw tail. A prepend, a folded turn opening,
 * or regrouping tool calls can change display keys without delivering another message. */
internal fun newTimelineRows(
    previousSource: List<String>, previousRows: List<String>, source: List<String>, next: TimelineRows,
): Map<String, Int> {
    val previousTail = previousSource.lastOrNull() ?: return emptyMap()
    val end = source.lastIndexOf(previousTail)
    val edge = next.sourceToRow.getOrNull(end) ?: return emptyMap()
    if (edge == next.rows.lastIndex) return emptyMap()
    return buildMap {
        for (index in edge + 1 until next.rows.size) {
            val row = next.rows[index]
            if (row.disclosure != null || row.peerTalk != null || (row.slice?.start ?: 0) > 0) continue
            if (row.changes != null || row.artifactEnd != null) {
                if (row.key in previousRows) continue
            } else if (row.source <= end) continue
            put(row.key, size)
        }
    }
}

internal fun tailAdvanced(previous: ChatItem?, next: ChatItem?): Boolean {
    if (previous == null || next == null || previous === next || previous.key != next.key) return false
    return when {
        previous is AssistantChatItem && next is AssistantChatItem ->
            previous.text != next.text || previous.reasoning != next.reasoning
        previous is ToolChatItem && next is ToolChatItem ->
            previous.status != next.status || previous.arguments != next.arguments
        else -> false
    }
}

private val ToolChatItem.active: Boolean get() = pendingApproval != null || when (status) {
    ToolStatus.STREAMING, ToolStatus.RUNNING, ToolStatus.AWAITING_APPROVAL -> true
    else -> false
}

private fun ToolChatItem.hasMeta(name: String) = when (val data = meta) {
    is JSONObject -> data.has(name)
    is Map<*, *> -> data.containsKey(name)
    else -> false
}

// An interactive result must never be lost behind a collapsed tool group or turn.
private fun ToolChatItem.hasVisibleCard() =
    hasMeta("dsh-go/media") ||
        chatToolName(name) == "ask_user_question" || name == "peers" || name.startsWith("peers_") ||
        resultParts.any { it is FilePart }

private val fileTools = setOf("write", "edit", "apply_patch", "str_replace_editor")
private val ToolChatItem.edit: Boolean get() = status == ToolStatus.SUCCEEDED && chatToolName(name) in fileTools

internal fun List<SessionTurn>.owner(item: ChatItem): SessionTurn? {
    if (isEmpty()) return null
    val seq = item.turnPoint ?: return null
    val hit = binarySearchBy(seq) { it.startSeq }
    val trace = getOrNull(if (hit < 0) -hit - 2 else hit) ?: return null
    if (trace.endSeq != null && seq > trace.endSeq) return null
    if (item is AssistantChatItem && item.turn != null && item.turn != trace.turn) return null
    return trace
}

/** Like chat_rows.dart, cut at user interjections as well as real turn boundaries. Build only
 * visible lazy-list rows, never a stack of empty placeholders or a giant expanded Column. */
internal fun timelineRows(
    items: List<ChatItem>, keys: List<String>, turns: List<SessionTurn>, running: Boolean,
    foldCompleted: Boolean, expanded: Set<String>, previous: ToolBatch? = null, artifactEnds: Set<Int> = emptySet(),
    cards: Map<ToolChatItem, ChatPluginToolCard?> = emptyMap(),
    withHistory: Boolean = false,
    slices: Map<Int, List<ReplySlice>> = emptyMap(),
    saved: ChatTurnLayout? = null,
): TimelineRows {
    val rows = ArrayList<TimelineRow>()
    val positions = IntArray(items.size)
    val openBlocks = mutableListOf<IntRange>()
    var batch: ToolBatch? = null
    // A host can supply arbitrary assistant row keys, including text that looks like our headers.
    val occupied = keys.filterTo(hashSetOf()) { it.startsWith("fold:") }
    fun header(name: String): String {
        var candidate = "fold:" + name
        while (!occupied.add(candidate)) candidate += ":"
        return candidate
    }
    if (withHistory) rows.add(TimelineRow(header("history"), source = -1))
    var mergeEdits = false
    val talks = mutableMapOf<Int, PeerTalk>()
    val grouped = mutableMapOf<Int, Int>()
    fun collectTalks(start: Int, end: Int, knownTurn: Boolean) {
        var turn = PeerTurn()
        var at = start
        while (at < end) {
            val item = items[at]
            if (item !is ToolChatItem || !item.canJoinPeerTalk()) {
                if (item is UserChatItem && !knownTurn) turn = PeerTurn()
                at++
                continue
            }
            val first = at++
            while (at < end && (items[at] as? ToolChatItem)?.canJoinPeerTalk() == true) at++
            val talk = turn.talk(items.subList(first, at).filterIsInstance<ToolChatItem>(), running && at == items.size)
                ?: continue
            talks[first] = talk
            for (index in first + 1 until at) grouped[index] = first
        }
    }
    fun ToolChatItem.separate() = hasVisibleCard() || cards[this] != null || (!mergeEdits && edit)
    fun raw(index: Int, hideReasoning: Boolean = false, cardOutside: Boolean = false) {
        val group = grouped[index]
        if (group != null) {
            positions[index] = positions[group]
            return
        }
        val item = items[index]
        if (item is NoticeChatItem && item.kind == "aborted" &&
            (items.getOrNull(index - 1) as? AssistantChatItem)?.interrupted == true) {
            positions[index] = positions[index - 1]
            return
        }
        positions[index] = rows.size
        val parts = slices[index]
        if (parts != null && item is AssistantChatItem && parts.isNotEmpty()) {
            for (part in parts) {
                val key = if (part.start == 0) keys[index] else header("part:" + keys[index] + ":" + part.start)
                rows.add(TimelineRow(key, index, hideReasoning = hideReasoning || part.start != 0, slice = part))
            }
            return
        }
        rows.add(TimelineRow(keys[index], index, hideReasoning = hideReasoning, peerTalk = talks[index],
            groupedEdit = mergeEdits && item is ToolChatItem && item.edit, cardOutside = cardOutside))
    }
    fun toolRun(start: Int, end: Int) {
        if (end - start < 3) {
            for (index in start until end) raw(index)
            return
        }
        val key = header("tools:" + keys[start])
        val calls = (start until end).map { items[it] as ToolChatItem }
        val header = rows.size
        rows.add(TimelineRow(key, start, TimelineDisclosure.Tools(calls)))
        val active = (start until end).filter { (items[it] as ToolChatItem).active }.map { keys[it] }.toSet()
        val tail = running && end == items.size
        val live = if (tail || active.isNotEmpty()) {
            val old = previous?.takeIf { it.group == key }
            val all = keys.subList(start, end).toSet()
            val added = if (old == null) emptySet() else all - old.all
            val shown = when {
                added.isNotEmpty() -> added + active
                old != null -> old.shown.intersect(all) + active
                active.isNotEmpty() -> active
                else -> setOf(keys[end - 1])
            }
            if (end == items.size) batch = ToolBatch(key, all, shown)
            shown
        } else emptySet()
        for (index in start until end) {
            if (key in expanded || keys[index] in live) raw(index) else positions[index] = header
        }
        if (key in expanded) openBlocks.add(header..rows.lastIndex)
    }
    fun piece(start: Int, end: Int, turn: SessionTurn?) {
        var process = -1
        var processItems = emptySet<Int>()
        if (foldCompleted && turn?.reason == "completed" && turn.endSeq != null && turn.end != null) {
            val finalAnswers = (start until end).filter { index ->
                val item = items[index]
                item is AssistantChatItem && item.isFinalAnswer && item.text.isNotBlank()
            }.toMutableSet()
            if (finalAnswers.isEmpty()) {
                val last = (end - 1 downTo start).firstOrNull { items[it] is AssistantChatItem || items[it] is ToolChatItem }
                if (last != null && (items[last] as? AssistantChatItem)?.text?.isNotBlank() == true) finalAnswers.add(last)
            }
            var tools = 0
            var messages = 0
            var thoughts = 0
            val hide = (start until end).filter { index ->
                when (val item = items[index]) {
                    is AssistantChatItem -> {
                        if (item.reasoning.isNotBlank()) thoughts++
                        val hidden = index !in finalAnswers && item.images.isEmpty() && !item.interrupted
                        if (hidden && item.text.isNotBlank()) messages++
                        hidden
                    }
                    is ToolChatItem -> (!item.active && (!item.separate() || cards[item] != null)).also { if (it) tools++ }
                    else -> false
                }
            }.toSet()
            // A single shell row already folds its command and result. A second
            // disclosure hides the command, its status and an open streaming row.
            val shell = hide.singleOrNull()?.let { items[it] as? ToolChatItem }
            val oneCommand = shell != null && thoughts == 0 && cards[shell] == null &&
                chatToolName(shell.name) in setOf("bash", "pwsh")
            if (!oneCommand && hide.isNotEmpty() && (tools > 0 || messages > 0 || thoughts > 1)) {
                val key = header("turn:" + turn.startSeq + ":" + keys[start])
                val processRow = rows.size
                val calls = hide.mapNotNull { index -> (items[index] as? ToolChatItem)?.takeUnless { it in cards } }
                rows.add(TimelineRow(key, start, TimelineDisclosure.Process(tools, messages, thoughts, calls)))
                val outside = hide.mapNotNull { index ->
                    val item = items[index] as? ToolChatItem ?: return@mapNotNull null
                    cards[item]?.let { index to it }
                }.toMap()
                if (outside.isNotEmpty()) {
                    // A folded tool keeps its raw parameters in the process row. Its card
                    // stays at the original chronological position, even when reopened.
                    if (key in expanded) {
                        for (index in hide) raw(index, cardOutside = index in outside)
                        openBlocks.add(processRow..rows.lastIndex)
                    }
                    for (index in start until end) {
                        val card = outside[index]
                        if (card != null) rows.add(TimelineRow(header("card:" + keys[index]), index, cardOnly = card))
                        if (index !in hide) raw(index, key !in expanded && index in finalAnswers)
                        else if (key !in expanded) positions[index] = processRow
                    }
                    return
                }
                if (key !in expanded) {
                    for (index in start until end) {
                        if (index in hide) positions[index] = processRow else raw(index, index in finalAnswers)
                    }
                    return
                }
                process = processRow
                processItems = hide
            }
        }
        var cursor = start
        while (cursor < end) {
            val first = cursor++
            val tool = items[first] as? ToolChatItem
            if (tool == null || tool.separate()) raw(first)
            else {
                while (cursor < end && (items[cursor] as? ToolChatItem)?.separate() == false) cursor++
                toolRun(first, cursor)
            }
        }
        if (process >= 0) {
            // Stop at the first row outside this process, even when a turn has multiple
            // final answers. A nested run or paged reply can change the display indices.
            var last = process
            while (last < rows.lastIndex && rows[last + 1].source in processItems) last++
            if (last > process) openBlocks.add(process..last)
        }
    }
    val remaining = artifactEnds.toMutableSet()
    var cursor = 0
    while (cursor < items.size) {
        val first = cursor
        // Both child transcripts number their own events from one. Split even if the
        // adjoining pages have no known turn so calls cannot group across the seam.
        val prefix = saved?.takeIf { first < it.items.size }
        val traces = prefix?.turns ?: turns
        val limit = prefix?.items?.size ?: items.size
        val turn = traces.owner(items[first])
        var end = first + 1
        while (end < limit && traces.owner(items[end]) === turn) end++
        collectTalks(first, end, turn != null)
        mergeEdits = turn != null
        while (cursor < end) {
            val start = cursor++
            if (items[start] is UserChatItem) raw(start)
            else {
                while (cursor < end && items[cursor] !is UserChatItem) cursor++
                piece(start, cursor, turn)
            }
        }
        // Tool edits before and after an interjection belong to the same turn. The shared diff
        // renderer receives the whole sequence, including the read windows that locate hunks.
        if (mergeEdits) {
            val anchor = (first until end).firstOrNull { (items[it] as? ToolChatItem)?.edit == true }
            if (anchor != null) rows.add(TimelineRow(header("files:" + keys[anchor]), anchor,
                changes = items.subList(first, end).filterIsInstance<ToolChatItem>()))
            val seq = turn?.endSeq
            if (seq != null && remaining.remove(seq)) {
                rows.add(TimelineRow(header("artifacts:$seq"), end - 1, artifactEnd = seq))
            }
        }
    }
    openBlocks.sortBy { it.first }
    return TimelineRows(rows, positions, batch, openBlocks)
}
