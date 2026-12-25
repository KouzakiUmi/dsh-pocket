package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPageReplyTest {
    private val rpcId = "rpc-page-1"

    private fun event(seq: Int, type: String = "test", data: JSONObject = JSONObject()) = JSONObject()
        .put("seq", seq)
        .put("time", 1000L + seq)
        .put("type", type)
        .put("data", data)

    private fun record(event: JSONObject) = JSONObject().put("type", "event").put("event", event)

    private fun pageValue(records: JSONArray, hasMore: Boolean? = false): JSONObject = JSONObject()
        .put("records", records)
        .also { if (hasMore != null) it.put("hasMore", hasMore) }

    private fun envelope(
        value: Any? = pageValue(JSONArray()),
        result: JSONObject? = null,
        rpc: Any? = rpcId,
        type: Any? = "server-response",
    ): JSONObject {
        val response = result ?: JSONObject().put("ok", true).put("value", value)
        return JSONObject().put("type", type).put("rpcId", rpc).put("result", response)
    }

    @Test fun decodesRecordsInOrderThroughSessionLogEventFromJson() {
        val title = event(
            3,
            "session/title",
            JSONObject().put("title", "Fixture title").put("source", JSONObject().put("kind", "user")),
        )
        val future = event(4, "future/event", JSONObject().put("value", 7))
        val page = SessionPageReply.decode(
            envelope(pageValue(JSONArray().put(record(title)).put(record(future)), hasMore = true)),
            rpcId,
        )!!
        assertTrue(page.hasMore)
        assertEquals(listOf(3, 4), page.events.map { it.seq })
        assertEquals(listOf("session/title", "future/event"), page.events.map { it.type })
        val typed = page.events[0] as TitleChangedEvent
        assertEquals("Fixture title", typed.title)
        assertEquals("user", typed.sourceKind)
        assertEquals("future/event", page.events[1].type)
    }

    @Test fun missingHasMoreDefaultsToFalseLikeDartHistory() {
        val page = SessionPageReply.decode(
            envelope(pageValue(JSONArray().put(record(event(1))), hasMore = null)),
            rpcId,
        )!!
        assertFalse(page.hasMore)
        assertEquals(listOf(1), page.events.map { it.seq })
    }

    @Test fun rejectsErrorMismatchedAndMalformedEnvelopes() {
        val goodValue = pageValue(JSONArray().put(record(event(1))))
        val error = JSONObject().put("ok", false).put(
            "error",
            JSONObject().put("code", "gateway/bad-request").put("message", "bad").put("details", JSONObject()),
        )
        assertNull(SessionPageReply.decode(envelope(value = goodValue, result = error), rpcId))
        assertNull(SessionPageReply.decode(envelope(value = goodValue, rpc = "wrong"), rpcId))
        assertNull(SessionPageReply.decode(envelope(value = goodValue, rpc = null), rpcId))
        assertNull(SessionPageReply.decode(envelope(value = goodValue, type = "client-request"), rpcId))
        assertNull(SessionPageReply.decode(envelope(value = goodValue, type = null), rpcId))
        assertNull(SessionPageReply.decode(JSONObject(), rpcId))

        val invalidResults = listOf<JSONObject>(
            JSONObject(),
            JSONObject().put("ok", "true").put("value", goodValue),
            JSONObject().put("ok", true),
            JSONObject().put("ok", true).put("value", "not-an-object"),
            JSONObject().put("ok", true).put("value", JSONObject()),
            JSONObject().put("ok", true).put("value", JSONObject().put("records", "not-an-array")),
            JSONObject().put("ok", true).put("value", JSONObject().put("records", JSONArray().put("bad-record"))),
            JSONObject().put("ok", true).put("value", JSONObject().put("records", JSONArray().put(JSONObject()))),
            JSONObject().put("ok", true).put(
                "value",
                JSONObject().put("records", JSONArray().put(JSONObject().put("event", JSONObject.NULL))),
            ),
        )
        for (result in invalidResults) {
            assertNull("expected malformed result to be rejected: $result", SessionPageReply.decode(envelope(result = result), rpcId))
        }
    }
}
