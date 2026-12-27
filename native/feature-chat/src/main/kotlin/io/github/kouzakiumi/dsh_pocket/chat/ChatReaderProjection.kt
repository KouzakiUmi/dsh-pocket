package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import java.util.IdentityHashMap

internal class ReaderWindow(
    val rows: List<NativeChatRow>, val limited: Boolean, val changedFrom: Int,
) {
    fun subtitle(running: Boolean, s: L10n): String {
        val status = if (running) s.commonRunning else s.agentLiveIdle
        return status + " · " + if (limited) s.nativeReaderLimited else s.nativeReaderLive
    }
}

private fun String.readerPrefix(limit: Int): String {
    if (length <= limit) return this
    val end = limit - 1
    return take(if (end > 0 && this[end - 1].isHighSurrogate()) end - 1 else end) + "…"
}

private fun String.withoutAgentFiles(): String {
    if ("Attached file: " !in this) return this
    val lines = split('\n')
    return lines.dropLastWhile { it.startsWith("Attached file: ") }.joinToString("\n").trimEnd()
}

/** The 2.3.25 reader's newest-first budgets. One projection per window, fed exclusively by the
 * owning timeline. Cache by object identity so a repeated protocol id cannot supply old text. */
internal class ChatReaderProjection(private val strings: L10n, private val agent: Boolean) {
    private data class Anchor(val seq: Int, val assistantId: String?)
    private var anchors = emptyMap<Anchor, Int>()
    private var nextAnchor = 0
    private var cache = IdentityHashMap<ChatItem, String>()
    private var previous = emptyList<NativeChatRow>()
    private val you = chatMaskedText(strings.hiveYou).readerPrefix(96)
    private val assistant = if (agent) chatMaskedText(strings.nativeReaderAgent).readerPrefix(96) else "DSH"

    private fun clean(item: ChatItem, raw: String): String {
        val text = if (item is UserChatItem) {
            // A peer envelope is not a user message. Never expose its metadata or hidden context.
            if (item.sourceKind != "user" || item.requestId?.startsWith("peer-") == true) return ""
            val shown = withoutAppNotes(if (agent) raw.withoutAgentFiles() else raw)
            GenerateHeader.parse(shown)?.second ?: shown
        } else chatReplyPlainText(withoutAppNotes(raw), strings)
        // Always mask the whole value before clipping. A cut can destroy a credential's signature.
        return chatMaskedText(withoutAppNotes(text).trimEnd())
    }

    fun project(items: List<ChatItem>): ReaderWindow {
        val next = IdentityHashMap<ChatItem, String>()
        val keyed = mutableMapOf<Anchor, Int>()
        val reusable = previous.mapNotNull { row -> row.anchorId?.let { it to row } }.toMap()
        val rows = ArrayList<NativeChatRow>()
        var remaining = 240_000
        var budget = 512_000
        var limited = false
        for (i in items.indices.reversed()) {
            if (rows.size == 500 || remaining <= 1 || items.size - i > 2048) {
                limited = true
                break
            }
            val item = items[i]
            val raw = when (item) {
                is UserChatItem -> item.text
                is AssistantChatItem -> if (item.screenLine) continue else item.text
                else -> continue
            }
            if (raw.isEmpty()) continue
            if (raw.length > 128_000) {
                limited = true
                continue
            }
            budget -= raw.length
            if (budget < 0) {
                limited = true
                break
            }
            val text = cache[item] ?: clean(item, raw)
            if (text.isBlank()) continue
            val body = text.readerPrefix(minOf(remaining, 16_000))
            remaining -= body.length
            if (body.length < text.length) limited = true
            val key = when (item) {
                is UserChatItem -> Anchor(item.seq, null)
                is AssistantChatItem -> if (!item.streaming) item.seq?.let { Anchor(it, item.id) } else null
                else -> null
            }
            val id = if (key == null || key in keyed) null else {
                next[item] = text
                (anchors[key] ?: ++nextAnchor).also { keyed[key] = it }
            }
            val mine = item is UserChatItem
            val row = NativeChatRow(mine, if (mine) you else assistant, body, id)
            rows += id?.let { reusable[it] }?.takeIf { it == row } ?: row
        }
        rows.reverse()
        cache = next
        anchors = keyed
        var firstChange = 0
        while (firstChange < minOf(previous.size, rows.size) && previous[firstChange] === rows[firstChange]) {
            firstChange++
        }
        if (firstChange != rows.size || firstChange != previous.size) previous = rows
        return ReaderWindow(previous, limited, firstChange)
    }
}
