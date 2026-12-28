package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.*

private val appNotes = Regex("""<dsh-note>[\s\S]*?</dsh-note>\n?""")
private val spaces = Regex("""\s+""")

fun withoutAppNotes(text: String): String = if ("<dsh-note>" in text) appNotes.replace(text, "") else text

internal fun sessionPrompt(text: String): String {
    val shown = withoutAppNotes(text)
    val preview = if (shown.length <= 1024) shown else MessageChunks(shown)[0]
    return chatMaskedText(spaces.replace(preview.trim(), " "))
}

/** Keep synthetic notes out of navigation and disambiguate reused provider call IDs by dispatch. */
internal class SessionRows(items: List<ChatItem>) {
    private val prompts = items.filterIsInstance<UserChatItem>()
    private val calls = items.filterIsInstance<ToolChatItem>().groupBy { it.callId }
    private val replies = items.filterIsInstance<AssistantChatItem>().associateBy { it.seq }

    fun prompt(turn: SessionTurn, nextStart: Int?): UserChatItem? {
        val hit = prompts.binarySearchBy(turn.startSeq) { it.seq }
        return prompts.getOrNull(if (hit < 0) -hit - 1 else hit)?.takeIf {
            (turn.endSeq == null || it.seq <= turn.endSeq) && (nextStart == null || it.seq < nextStart)
        }
    }

    fun tool(span: SessionSpan): ToolChatItem? {
        val rows = calls[span.callId ?: return null] ?: return null
        return rows.singleOrNull { it.callSeq == span.callSeq } ?: rows.singleOrNull { it.callSeq == null }
    }

    fun reply(span: SessionSpan) = replies[span.seq]
}

/** Exactly three or more consecutive completed tool spans in the same model step fold together. */
internal fun sessionSpanGroups(spans: List<SessionSpan>): List<List<SessionSpan>> = buildList {
    var first = 0
    while (first < spans.size) {
        val span = spans[first]
        var end = first + 1
        if (span.kind == SpanKind.Tool && span.end != null) {
            while (end < spans.size && spans[end].let { it.kind == SpanKind.Tool && it.end != null && it.step == span.step }) end++
        }
        if (end - first >= 3) add(spans.subList(first, end))
        else for (index in first until end) add(listOf(spans[index]))
        first = end
    }
}

internal data class SessionChange(val change: ChatFileChange, val edits: Int, val lastTurn: Int?)

internal fun String.sessionPath(): String {
    var path = trim()
    while (path.startsWith("./")) path = path.drop(2)
    return path.removePrefix("/root/workspace/")
}

fun sessionChangedPaths(tools: List<ToolChatItem>) = buildSet {
    for (tool in tools) for (change in chatFileChanges(tool, includeDiff = false)) {
        val path = change.path.sessionPath()
        if (path.isNotBlank()) add(path)
    }
}

internal fun agentTurnForSeq(seq: Int, turns: List<AgentTurnBoundary>): Int? {
    for (index in turns.indices) {
        val turn = turns[index]
        val nextStart = turns.getOrNull(index + 1)?.startSeq
        if (seq >= turn.startSeq && (turn.endSeq == null || seq <= turn.endSeq) &&
            (nextStart == null || seq < nextStart)
        ) return turn.turn
    }
    return null
}

/** Keep each invocation's supplied hunks in order, including repeated edits of the same file.
 * A missing before/after pair never becomes a claim of zero changed lines. */
internal fun sessionChanges(
    tools: List<ToolChatItem>,
    turns: List<SessionTurn>,
    turnOf: ((ToolChatItem) -> Int?)? = null,
): List<SessionChange> {
    val dispatches = buildMap<Pair<String, Int>, Int> {
        for (turn in turns) for (span in turn.spans) {
            if (span.kind == SpanKind.Tool && span.callId != null) put(span.callId to span.seq, turn.turn)
        }
    }
    val grouped = linkedMapOf<String, MutableList<Pair<ChatFileChange, Int?>>>()
    val positions = SessionFilePositions()
    for (tool in tools) {
        val callSeq = tool.callSeq
        val lastTurn = if (turnOf != null) turnOf(tool)
            else if (callSeq != null) dispatches[tool.callId to callSeq]
            else dispatches.entries.singleOrNull { it.key.first == tool.callId }?.value
        for (change in positions.apply(tool)) {
            val path = change.path.sessionPath()
            if (path.isNotBlank()) grouped.getOrPut(path) { mutableListOf() }.add(change to lastTurn)
        }
    }
    return grouped.map { (path, edits) ->
        val complete = edits.all { it.first.added != null && it.first.removed != null }
        val change = ChatFileChange(
            path, if (complete) edits.sumOf { it.first.added!! } else null,
            if (complete) edits.sumOf { it.first.removed!! } else null,
            created = edits.first().first.created, deleted = edits.last().first.deleted,
            hunks = edits.flatMapIndexed { index, (file, _) -> file.hunks.map { it.copy(edit = index + 1) } },
        )
        SessionChange(change, edits.size, edits.last().second)
    }
}

internal fun agentSessionChanges(tools: List<ToolChatItem>, turns: List<AgentTurnBoundary>): List<SessionChange> =
    sessionChanges(tools, emptyList()) { tool -> tool.seq?.let { agentTurnForSeq(it, turns) } }
