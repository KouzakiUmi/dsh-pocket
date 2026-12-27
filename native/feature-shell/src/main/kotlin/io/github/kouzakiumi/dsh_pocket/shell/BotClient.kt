package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.visualReplyChip
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.json.*

internal fun JsonObject.textValue(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.flag(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true
internal fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
internal fun JsonObject.ids(key: String) = (get(key) as? JsonArray).orEmpty()
    .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

internal data class BotAddress(
    val id: String, val room: Boolean, val part: String?, val members: List<String>,
    val createdAt: JsonElement? = null,
) {
    init { require(id.isNotBlank()) }
    val key get() = if (room) "roomId" else "botId"
    fun accepts(page: JsonObject) = if (room) page.textValue("roomId") == id else
        (page.textValue("sessionId") ?: "") == part.orEmpty()
    fun approvals(state: JsonObject): List<JsonObject> =
        (state["work"] as? JsonObject)?.rows("approvals").orEmpty().filter {
            val bot = it.textValue("botId")
            val scope = it.textValue("roomId")
            val session = it.textValue("sessionId")
            it.flag("answerable") && !it.textValue("id").isNullOrBlank() && !session.isNullOrBlank() &&
                if (room) scope == id && bot in members else scope == null && bot == id && session == part
        }

    /** A member's hidden room session must never be registered as a DM. */
    fun hostApprovals(state: JsonObject): List<JsonObject> {
        if (room || part.isNullOrBlank() || state.addressFor(id, false) != this) return emptyList()
        return (state["work"] as? JsonObject)?.rows("approvals").orEmpty().filter {
            !it.flag("answerable") && it.textValue("botId") == id && it.textValue("roomId") == null &&
                it.textValue("sessionId") == part
        }
    }

    companion object {
        fun from(row: JsonObject, room: Boolean): BotAddress? {
            val id = row.textValue("id")?.takeIf { it.isNotBlank() } ?: return null
            val session = row.textValue("sessionId") ?: id.takeUnless { room }
            return BotAddress(id, room, session, row.ids("members"), row["createdAt"]?.takeUnless { it == JsonNull })
        }
    }
}

internal fun JsonObject.addressFor(id: String, room: Boolean): BotAddress? {
    val match = (rows("bots") + rows("rooms")).singleOrNull { it.textValue("id") == id } ?: return null
    if (match !in rows(if (room) "rooms" else "bots")) return null
    return BotAddress.from(match, room)
}

internal fun botStateRequest(locale: String, previous: JsonObject?): JsonObject = buildJsonObject {
    put("locale", locale)
    put("avatars", "ref")
    previous?.intField("revision")?.let { put("since", it) }
    previous?.textValue("modelsKey")?.let { put("models", it) }
}

/** A conditional state answer replaces all volatile fields. Absent work means no pending
 * approvals, not permission to keep displaying the previous turn's controls. */
internal fun botTeamSnapshot(previous: JsonObject?, answer: JsonObject): JsonObject {
    if (!answer.flag("unchanged")) return answer
    val saved = checkNotNull(previous)
    val revision = checkNotNull(saved.intField("revision"))
    check("revision" !in answer || answer.intField("revision") == revision)
    return buildJsonObject {
        val live = setOf("activity", "work", "memoryReviews")
        saved.forEach { (key, value) -> if (key !in live && key != "unchanged") put(key, value) }
        live.forEach { key -> answer[key]?.let { put(key, it) } }
        answer.textValue("readOnly")?.let { put("readOnly", it) }
    }
}

internal class BotClient(val carrier: DshCarrier, val current: () -> Boolean) {
    private suspend fun verify() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw RetiredSessionOperation()
    }

    /** HTTP and relay use the same envelope. Never retry a write on the other transport. */
    suspend fun call(endpoint: String, payload: JsonObject = buildJsonObject {}): JsonElement? {
        verify()
        val envelope = buildJsonObject { put("endpoint", endpoint); put("payload", payload) }
        val timeout = if (endpoint == "send") 40.seconds else 20.seconds
        val response = when {
            carrier is HttpWsCarrier -> carrier.botCall(envelope, timeout)
            carrier.allowsEndpoint("dsBot/call") && carrier.allowsEndpoint("dsBot/feed") ->
                carrier.call("dsBot/call", envelope, timeout)
            else -> throw DshCarrierRefusedException("unavailable", "DS Bot unavailable")
        }
        verify()
        val result = when (response) {
            is DshRpcResult.Error -> throw response.error
            is DshRpcResult.Ok -> response.value as? JsonObject ?: throw DshProtocolException("Missing bot reply")
        }
        val ok = result["ok"] as? JsonPrimitive
        if (ok == null || ok.isString || ok.booleanOrNull == null) throw DshProtocolException("Invalid bot reply")
        if (!ok.boolean) throw DshRemoteException((result["error"] as? JsonObject)?.textValue("code") ?: "bot", "Bot request failed")
        return result["value"]
    }

    suspend fun hello() = call("hello", buildJsonObject {
        putJsonObject("client") { put("name", "dsh-go"); put("platform", "android") }
        putJsonArray("api") { add(1) }
    }) as JsonObject

    suspend fun state(locale: String, previous: JsonObject? = null) =
        botTeamSnapshot(previous, call("state", botStateRequest(locale, previous)) as JsonObject)

    suspend fun chat(address: BotAddress, cursor: JsonElement? = null): JsonObject {
        val page = call(if (address.room) "room-chat" else "chat", buildJsonObject {
            put(address.key, address.id)
            if (cursor != null && cursor != JsonNull) put("cursor", cursor)
        }) as JsonObject
        check(address.accepts(page))
        return page
    }

    fun events() = channelFlow<Pair<String, JsonObject>> {
        fun event(kind: String, data: JsonObject) {
            // Never deliver a stream with missing deltas. Reconnect and reload on overflow.
            if (trySend(kind to data).isFailure) close(DshProtocolException("DS Bot feed backlog"))
        }
        verify()
        if (carrier is HttpWsCarrier) {
            carrier.watchBotEvents(::event)
            return@channelFlow
        }
        check(carrier.allowsEndpoint("dsBot/feed"))
        val id = UUID.randomUUID().toString()
        val link = carrier.openLink()
        val ended = CompletableDeferred<Unit>()
        try {
            link.start({ frame ->
                if (frame.textValue("streamId") == id) when (frame.textValue("type")) {
                    "item" -> {
                        val value = frame["value"] as? JsonObject
                        val kind = value?.textValue("event")
                        if (kind != null) event(kind, value["data"] as? JsonObject ?: JsonObject(emptyMap()))
                    }
                    "end", "error" -> ended.complete(Unit)
                }
            }, { _, _ -> ended.complete(Unit) })
            verify()
            link.open(id, "dsBot/feed", buildJsonObject { putJsonObject("args") {} })
            ended.await()
        } finally {
            runCatching { link.cancel(id) }
            withContext(NonCancellable) { runCatching { link.close() } }
        }
    }
}

internal fun botChatItems(rows: List<JsonObject>, room: Boolean, team: JsonObject, s: L10n): List<ChatItem> =
    rows.mapIndexedNotNull { index, row ->
        val text = row.textValue("text").orEmpty()
        val label = row.textValue("name")
        val time = (row["time"] as? JsonPrimitive)?.longOrNull
        when (row.textValue("kind")) {
            "user" -> UserChatItem(index, time ?: 0L, when {
                text.isEmpty() && (row.intField("images") ?: 0) > 0 -> s.botsImagePlaceholder
                else -> visualReplyChip(text, s) ?: text
            }, emptyList(), emptyList())
            "bot" -> AssistantChatItem("bot-" + (row.textValue("id") ?: index),
                if (room && !label.isNullOrBlank()) "$label\n\n$text" else text, "", index, time,
                turn = if (room) index else null, streaming = row.flag("live"))
            "event" -> row.botEvent(room, team, s).takeIf { it.isNotEmpty() }?.let { NoticeChatItem(index, "bot", it) }
            "answer" -> if (room) null else NoticeChatItem(index, "bot", s.botsAnsweredQuestion)
            "divider" -> if (room) null else NoticeChatItem(index, "bot", s.botsEarlierMessages)
            else -> null
        }
    }
