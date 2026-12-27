package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import io.github.kouzakiumi.dsh_pocket.chat.withChatQuote
import kotlinx.serialization.json.*

internal fun botMessage(quote: String?, body: String, room: Boolean): String {
    var block = withChatQuote(quote, "")
    // The room router scans blockquotes for mentions too. Escape after the quote length limit.
    if (room) block = block.replace(Regex("@(?!\u2060)"), "@\u2060")
    return if (block.isEmpty()) body.trim() else "$block\n\n${body.trim()}"
}

private fun JsonObject.sameMessage(other: JsonObject): Boolean =
    if (textValue("id") != null && other.textValue("id") != null) this["id"] == other["id"]
    else this["kind"] == other["kind"] && this["time"] == other["time"] && this["text"] == other["text"]

/** One instance per connection, plugin boot and selected conversation. Mutated on the UI dispatcher. */
internal class BotFeed(val address: BotAddress) {
    var reload by mutableIntStateOf(0)
        private set
    var messages by mutableStateOf(emptyList<JsonObject>())
        private set
    var streaming by mutableStateOf<String?>(null)
        private set
    var run by mutableStateOf<Any?>(null)
        private set
    val running get() = run != null
    var speaking by mutableStateOf<String?>(null)
        private set
    private var attempt: String? = null
    private var inFlight: MutableList<JsonObject>? = null
    private val pending = mutableStateListOf<JsonObject>()

    fun queued(text: String): JsonObject = buildJsonObject {
        put("kind", "user")
        put("text", text)
        put("time", System.currentTimeMillis())
        put("pending", true)
    }.also { pending.add(it) }

    fun failed(entry: JsonObject) { pending.removeAll { it === entry } }

    /** Both the visible row and the server's last user/assistant message must still be this card. */
    fun canReply(owner: JsonObject, fresh: JsonObject, latest: JsonObject): Boolean {
        if (address.room || address != fresh.addressFor(address.id, false) || !address.accepts(latest) ||
            owner.textValue("kind") != "bot" || owner.flag("live") || streaming != null || pending.isNotEmpty() ||
            latest.flag("running") || address.pending(fresh) != null || address.approvals(fresh).isNotEmpty() ||
            address.hostApprovals(fresh).isNotEmpty() || fresh.botWork(address.id)?.let { it.textValue("roomId") == null } == true
        ) return false
        fun relevant(row: JsonObject) = row.textValue("kind") == "user" ||
            row.textValue("kind") == "bot" && !row.textValue("text").isNullOrBlank()
        return messages.lastOrNull(::relevant) == owner && latest.rows("items").lastOrNull(::relevant) == owner
    }

    suspend fun send(client: BotClient, text: String) {
        val entry = queued(text)
        try {
            client.call("send", buildJsonObject { put("sessionId", address.id); put("text", text) })
        } catch (error: Exception) {
            failed(entry)
            throw error
        }
    }

    fun displayRows(ownTurn: Boolean): List<JsonObject> {
        val text = streaming.takeIf { ownTurn }
        if (pending.isEmpty() && text == null) return messages
        return buildList {
            addAll(messages)
            addAll(pending)
            if (text != null) add(buildJsonObject {
                put("kind", "bot"); put("text", text); put("live", true)
            })
        }
    }

    private fun settle(item: JsonObject) {
        if (item.textValue("kind") != "user") return
        val index = pending.indexOfFirst { it["text"] == item["text"] }
        if (index >= 0) pending.removeAt(index)
    }

    fun resetStream() {
        streaming = null
        attempt = null
    }

    fun event(kind: String, data: JsonObject) {
        if (kind == "hello") reload++
        if (kind == "hello" || kind == "lost") return resetStream()
        if (address.room && kind == "room" && data.textValue("roomId") == address.id) reload++
        if (!address.room && kind == "message" && data.textValue("botId") == address.id &&
            data.textValue("sessionId") != address.part) reload++
        if (address.room || data.textValue("botId") != address.id || data.textValue("sessionId") != address.part) return
        when (kind) {
            "stream" -> {
                val next = data.textValue("attemptId")?.takeIf { it.isNotBlank() } ?: return
                when {
                    data.textValue("phase") == "start" -> { attempt = next; streaming = "" }
                    attempt != next -> return
                    data.textValue("phase") == "end" -> resetStream()
                    else -> data.textValue("text")?.let { streaming = streaming.orEmpty() + it }
                }
            }
            "message" -> {
                val item = data["item"] as? JsonObject ?: return
                if (messages.any { it.sameMessage(item) }) return
                inFlight?.add(item)
                messages = messages + item
                settle(item)
                if (item.textValue("kind") == "bot") resetStream()
            }
        }
    }

    /** The newest page is authoritative except for live messages received during this read. */
    suspend fun load(pages: Int, read: suspend (JsonElement?) -> JsonObject): Boolean {
        val arrivals = mutableListOf<JsonObject>()
        inFlight = arrivals
        try {
            val latest = read(null)
            check(address.accepts(latest))
            var cursor = latest["cursor"]
            var rows = latest.rows("items")
            val cursors = mutableSetOf<JsonElement>()
            for (index in 1 until pages) {
                val token = cursor?.takeUnless { it == JsonNull } ?: break
                check(cursors.add(token))
                val page = read(token)
                check(address.accepts(page))
                rows = page.rows("items") + rows
                cursor = page["cursor"]
            }
            check(inFlight === arrivals)
            run = if (latest.flag("running")) run ?: Any() else null
            speaking = latest.textValue("speaking")
            rows.forEach { item -> if (messages.none { it.sameMessage(item) }) settle(item) }
            messages = rows + arrivals.filter { item -> rows.none { it.sameMessage(item) } }
            return cursor != null && cursor != JsonNull
        } finally {
            if (inFlight === arrivals) inFlight = null
        }
    }
}
