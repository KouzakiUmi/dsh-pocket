package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.sessionEvents
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.json.JSONObject

internal data class ChildWindow(val before: Int, val through: Int)

internal fun ChatTranscript.olderWindow(): ChildWindow? {
    val before = oldestSeq ?: return null
    return if (hasMoreHistory && before > 0) ChildWindow(before, newestSeq ?: before) else null
}

internal fun childAddress(parent: String, id: String, mode: String): JSONObject {
    require(parent.isNotBlank() && id.isNotBlank() && id != parent)
    require(mode == "continuable" || mode == "one-shot" || mode == "unknown")
    return JSONObject().put("kind", "subagent").put("parentSessionId", parent)
        .put("childSessionId", id).put("mode", mode)
}

/** 'session/events' on the same child route. The carrier already matched and unwrapped the RPC.
 * A successful page must join this prefix without a hole or replacing any live event. */
internal suspend fun childPage(
    carrier: DshCarrier, parent: String, id: String, mode: String, window: ChildWindow,
    purpose: HistoryMode = HistoryMode.SCROLLBACK, current: () -> Boolean,
): HistoryPage = withContext(Dispatchers.Default) {
    require(window.before > 0 && window.through >= window.before)
    require(purpose != HistoryMode.FORK)
    val envelope = SessionWire.older("child", childAddress(parent, id, mode), window.before, window.through, purpose)
    val args = Json.parseToJsonElement(envelope.getJSONObject("payload").getJSONObject("args").toString()).jsonObject
    ensureActive()
    val value = when (val result = carrier.sessionEvents(args, current = current)) {
        is DshRpcResult.Error -> throw result.error
        is DshRpcResult.Ok -> result.value as? JsonObject ?: error("Invalid child page")
    }
    ensureActive()
    check(current())
    val records = value["records"] as? JsonArray ?: error("Missing child history")
    val more = value.flag("hasMore") == true
    require(records.size <= window.before && (records.isNotEmpty() || !more))
    val first = window.before - records.size
    val events = records.mapIndexed { index, row ->
        val event = row.jsonObject.getValue("event").jsonObject
        val seq = event["seq"] as? JsonPrimitive
        require(seq != null && !seq.isString && seq.intOrNull == first + index && !event.text("type").isNullOrBlank())
        SessionLogEvent.fromJson(JSONObject(event.toString()))
    }
    HistoryPage(events, more)
}

internal fun Iterable<SessionLogEvent>.childReceipts() = filterIsInstance<UserMessageEvent>()
    .mapNotNullTo(mutableSetOf()) { event -> event.requestId?.takeIf { event.isHumanPrompt } }

internal fun transcriptReceipts(messages: Iterable<Message>) = messages.mapNotNull { message ->
    message.source.requestId?.takeIf { message.source.isHuman }
}
