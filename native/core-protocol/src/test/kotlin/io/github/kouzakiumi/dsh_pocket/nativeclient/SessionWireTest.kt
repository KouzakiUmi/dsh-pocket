package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for [SessionWire] envelope encoding against the Dart client contract. */
class SessionWireTest {
    private fun sessionAddress(): JSONObject = JSONObject()
        .put("sessionId", "s1")
        .put("workspaceId", "w1")

    @Test
    fun eventsOpensHostEventsStreamWithEmptyArgs() {
        val frame = SessionWire.events("ev-1")
        assertEquals("open", frame.getString("type"))
        assertEquals("ev-1", frame.getString("streamId"))
        assertEquals("\$events", frame.getString("endpoint"))
        val args = frame.getJSONObject("payload").getJSONObject("args")
        assertEquals(0, args.length())
    }

    @Test
    fun followUsesDefaultWindowAndAssistantStreamOptions() {
        val address = sessionAddress()
        val frame = SessionWire.follow("sub-1", address)
        address.put("sessionId", "mutated")

        assertEquals("open", frame.getString("type"))
        assertEquals("sub-1", frame.getString("streamId"))
        assertEquals("session/follow", frame.getString("endpoint"))

        val request = frame.getJSONObject("payload")
            .getJSONObject("args")
            .getJSONObject("request")
        assertEquals("s1", request.getJSONObject("address").getString("sessionId"))
        assertEquals("w1", request.getJSONObject("address").getString("workspaceId"))
        assertTrue(request.getBoolean("assistantStream"))
        assertEquals(500, request.getInt("maxMessages"))

        val window = request.getJSONObject("turnWindow")
        assertEquals(50, window.getInt("minMessages"))
        assertEquals(2, window.getInt("minTurns"))
    }

    @Test
    fun quietFollowOmitsTheTrueOnlyAssistantStreamOption() {
        val frame = SessionWire.follow("sub-1", sessionAddress(), assistantStream = false)
        val request = frame.getJSONObject("payload")
            .getJSONObject("args")
            .getJSONObject("request")
        assertFalse(request.has("assistantStream"))
    }

    @Test
    fun cancelEncodesStreamId() {
        val frame = SessionWire.cancel("sub-1")
        assertEquals(2, frame.length())
        assertEquals("cancel", frame.getString("type"))
        assertEquals("sub-1", frame.getString("streamId"))
    }

    @Test
    fun pageEncodesHttpRpcEnvelopeWithThroughAndBeforeSeq() {
        val address = sessionAddress()
        val history = SessionFollow.HistoryRequest(from = 5, before = 12L, through = 20)
        val frame = SessionWire.page("rpc-1", address, history)
        address.put("sessionId", "mutated")

        assertEquals("client-request", frame.getString("type"))
        assertEquals("rpc-1", frame.getString("rpcId"))
        assertEquals("session/events", frame.getString("method"))

        val request = frame.getJSONObject("payload")
            .getJSONObject("args")
            .getJSONObject("request")
        assertEquals("s1", request.getJSONObject("address").getString("sessionId"))
        assertEquals("w1", request.getJSONObject("address").getString("workspaceId"))
        assertEquals(20, request.getInt("throughSeq"))
        assertEquals(12L, request.getLong("beforeSeq"))
        assertFalse(request.has("from"))
        assertEquals(500, request.getInt("maxMessages"))
        assertFalse(request.has("turnWindow"))
    }
}
