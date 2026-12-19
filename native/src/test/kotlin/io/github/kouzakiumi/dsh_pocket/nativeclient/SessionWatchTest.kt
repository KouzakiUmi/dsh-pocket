package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWatch.Action
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWatch.Reason
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** A fake carrier: callbacks enter the same watch as a real JSON transport. */
class SessionWatchTest {
    private val watch = SessionWatch("s")
    private val ready = JSONObject().put("type", "ready").put("clientId", "same-peer")

    private fun item(id: String, value: JSONObject) =
        JSONObject().put("type", "item").put("streamId", id).put("value", value)

    private fun event(seq: Int) = JSONObject().put("type", "event")
        .put("event", JSONObject().put("type", "test").put("seq", seq).put("data", JSONObject()))

    private fun snapshot(cursor: Int) = JSONObject().put("type", "snapshot")
        .put("cursor", cursor).put("records", JSONArray().put(event(cursor)))

    private fun page(id: String, vararg seq: Int, more: Boolean = false): JSONObject {
        val records = JSONArray()
        for (i in seq) records.put(event(i))
        val value = JSONObject().put("hasMore", more).put("records", records)
        return JSONObject().put("type", "server-response").put("rpcId", id)
            .put("result", JSONObject().put("ok", true).put("value", value))
    }

    private inner class Host(owner: SessionWatch = watch) {
        val link = owner.connect()
        val events = link.opening.getString("streamId")
        val request = (link.receive(item(events, ready)) as Action.Send).frame
        val follow = request.getString("streamId")
        fun send(frame: JSONObject) = link.receive(item(follow, frame))
    }

    private fun gap(): Pair<Host, Action.Page> {
        val initial = Host()
        assertSame(Action.Publish, initial.send(snapshot(1)))
        assertEquals(Reason.LOST, initial.link.lost()!!.reason)
        val host = Host()
        assertNull(initial.link.receive(item(host.follow, snapshot(70))))
        return host to (host.send(snapshot(6)) as Action.Page)
    }

    @Test fun readyOpensOnceAndOnlyTheCurrentStreamPublishes() {
        val host = Host()
        assertEquals("session/follow", host.request.getString("endpoint"))
        assertNotEquals(host.events, host.follow)
        assertNull(host.link.receive(item(host.events, ready)))
        assertNull(host.link.receive(item("other", snapshot(40))))
        assertSame(Action.Publish, host.send(snapshot(2)))
        assertNull(host.send(event(2)))
        assertSame(Action.Publish, host.send(event(3)))
        val stop = host.send(event(5)) as Action.Stop
        assertEquals(Reason.RESYNC, stop.reason)
        assertEquals(listOf(host.follow, host.events), stop.cancels.map { it.getString("streamId") })
        assertNull(host.send(event(4)))
        assertEquals(3, watch.transcript.cursor)
    }

    @Test fun twoPagesAndLiveFramesPublishInWireOrderAfterReconnect() {
        val (host, first) = gap()
        val request = first.body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
        assertEquals(6, request.getInt("beforeSeq"))
        assertEquals(6, request.getInt("throughSeq"))
        assertNull(host.send(event(7)))
        val second = host.link.page(first.rpcId, page(first.rpcId, 4, 5, more = true)) as Action.Page
        assertNotEquals(first.rpcId, second.rpcId)
        assertNull(host.link.page(first.rpcId, null))
        assertNull(host.send(event(8)))
        assertEquals(1, watch.transcript.cursor)
        assertSame(Action.Publish, host.link.page(second.rpcId, page(second.rpcId, 2, 3)))
        assertEquals((1..8).toList(), watch.transcript.events.map { it.seq })
        assertEquals(8, watch.transcript.cursor)
    }

    @Test fun cancellationDropsBufferedFramesAndLateHistory() {
        val (host, read) = gap()
        assertNull(host.send(event(7)))
        val stop = host.link.cancel()!!
        assertEquals(Reason.CANCELLED, stop.reason)
        assertEquals(read.rpcId, stop.cancelRpcId)
        assertNull(host.link.cancel())
        val replacement = Host()
        assertSame(Action.Publish, replacement.send(snapshot(2)))
        assertNull(host.link.page(read.rpcId, page(read.rpcId, 2, 3, 4, 5)))
        assertEquals(2, watch.transcript.cursor)
    }

    @Test fun childSessionUsesTheSameParentOnReconnectAndPageRepair() {
        val child = SessionWatch("sub", SessionWatch.Parent("main", SessionWatch.Mode.ONE_SHOT))
        val initial = Host(child)
        assertSame(Action.Publish, initial.send(snapshot(1)))
        val next = Host(child)
        assertNull(initial.send(event(2)))
        val page = next.send(snapshot(4)) as Action.Page
        for (body in listOf(initial.request, next.request, page.body)) {
            val route = body.getJSONObject("payload").getJSONObject("args")
                .getJSONObject("request").getJSONObject("address")
            assertEquals("subagent", route.getString("kind"))
            assertEquals("main", route.getString("parentSessionId"))
            assertEquals("sub", route.getString("childSessionId"))
            assertEquals("one-shot", route.getString("mode"))
        }
    }

    @Test fun losingTheEventsStreamRetiresPendingReadsEvenWhenThePeerIdIsReused() {
        val (host, read) = gap()
        val end = JSONObject().put("streamId", host.events).put("type", "end")
        val stop = host.link.receive(end) as Action.Stop
        assertEquals(Reason.ENDED, stop.reason)
        assertEquals(read.rpcId, stop.cancelRpcId)
        val next = Host()
        assertNull(host.link.page(read.rpcId, page(read.rpcId, 2, 3, 4, 5)))
        assertNull(next.link.receive(item(host.follow, snapshot(8))))
        assertSame(Action.Publish, next.send(snapshot(2)))
        assertEquals(2, watch.transcript.cursor)
    }

    @Test fun invalidHandshakeAndFailedPageCannotPublish() {
        val link = watch.connect()
        val first = link.receive(item(link.opening.getString("streamId"), event(1))) as Action.Stop
        assertEquals(Reason.PROTOCOL, first.reason)
        assertEquals(1, first.cancels.size)
        val (host, read) = gap()
        val refusal = host.link.page(read.rpcId, page("wrong", 2, 3, 4, 5)) as Action.Stop
        assertEquals(Reason.ERROR, refusal.reason)
        assertEquals(1, watch.transcript.cursor)
    }

    @Test fun stalledHistoryCannotAccumulateUnboundedFrames() {
        val (host, read) = gap()
        repeat(512) { assertNull(host.send(event(it + 7))) }
        val stop = host.send(event(519)) as Action.Stop
        assertEquals(Reason.OVERFLOW, stop.reason)
        assertEquals(read.rpcId, stop.cancelRpcId)
        assertEquals(1, watch.transcript.cursor)
    }
}
