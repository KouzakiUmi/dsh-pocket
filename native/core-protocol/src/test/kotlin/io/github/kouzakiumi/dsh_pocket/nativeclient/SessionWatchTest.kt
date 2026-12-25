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
        val link = SessionMux().also { assertNull(it.subscribe(owner)) }
        val events = link.opening.getString("streamId")
        val request = (link.receive(item(events, ready)).single().action as Action.Send).frame
        val follow = request.getString("streamId")
        fun send(frame: JSONObject) = link.receive(item(follow, frame)).singleOrNull()?.action
    }

    private fun gap(): Pair<Host, Action.Page> {
        val initial = Host()
        assertSame(Action.Publish, initial.send(snapshot(1)))
        assertEquals(Reason.LOST, (initial.link.close().first().action as Action.Stop).reason)
        val host = Host()
        assertTrue(initial.link.receive(item(host.follow, snapshot(70))).isEmpty())
        return host to (host.send(snapshot(6)) as Action.Page)
    }

    @Test fun readyOpensOnceAndOnlyTheCurrentStreamPublishes() {
        val host = Host()
        assertEquals("session/follow", host.request.getString("endpoint"))
        assertNotEquals(host.events, host.follow)
        assertTrue(host.link.receive(item(host.events, ready)).isEmpty())
        assertTrue(host.link.receive(item("other", snapshot(40))).isEmpty())
        assertSame(Action.Publish, host.send(snapshot(2)))
        assertNull(host.send(event(2)))
        assertSame(Action.Publish, host.send(event(3)))
        val stop = host.send(event(5)) as Action.Stop
        assertEquals(Reason.RESYNC, stop.reason)
        assertEquals(listOf(host.follow), stop.cancels.map { it.getString("streamId") })
        assertNull(host.send(event(4)))
        assertEquals(3, watch.transcript.cursor)
    }

    @Test fun twoPagesAndLiveFramesPublishInWireOrderAfterReconnect() {
        val (host, first) = gap()
        val request = first.body.getJSONObject("payload").getJSONObject("args").getJSONObject("request")
        assertEquals(6, request.getInt("beforeSeq"))
        assertEquals(6, request.getInt("throughSeq"))
        assertNull(host.send(event(7)))
        val second = host.link.page(first.rpcId, page(first.rpcId, 4, 5, more = true))!!.action as Action.Page
        assertNotEquals(first.rpcId, second.rpcId)
        assertNull(host.link.page(first.rpcId, null))
        assertNull(host.send(event(8)))
        assertEquals(1, watch.transcript.cursor)
        assertSame(Action.Publish, host.link.page(second.rpcId, page(second.rpcId, 2, 3))!!.action)
        assertEquals((1..8).toList(), watch.transcript.events.map { it.seq })
        assertEquals(8, watch.transcript.cursor)
    }

    @Test fun pageRejectionsMatchStreamRetryPolicyAndRequireTheRightRpcId() {
        fun refusal(code: String, retry: Boolean = false, stale: Boolean = false): Reason {
            val (host, read) = gap()
            val error = JSONObject().put("code", code).put("details", JSONObject().put("retryable", retry))
            val reply = JSONObject().put("type", "server-response").put("rpcId", if (stale) "other" else read.rpcId)
                .put("result", JSONObject().put("ok", false).put("error", error))
            val stop = host.link.page(read.rpcId, reply)!!.action as Action.Stop
            assertFalse(host.link.closed)
            assertEquals(1, watch.transcript.cursor)
            return stop.reason
        }
        assertEquals(Reason.REFUSED, refusal("session/not-found"))
        assertEquals(Reason.ERROR, refusal("gateway/internal"))
        assertEquals(Reason.ERROR, refusal("session/busy", retry = true))
        assertEquals(Reason.ERROR, refusal("session/not-found", stale = true))
    }

    @Test fun remoteFailureCarriesItsCodeIntoTheStop() {
        val host = Host()
        val refusal = host.link.receive(JSONObject().put("type", "error").put("streamId", host.follow)
            .put("error", JSONObject().put("code", "session/not-found"))).single().action as Action.Stop
        assertEquals(Reason.REFUSED, refusal.reason)
        assertEquals("session/not-found", refusal.code)
    }

    @Test fun pageFailureCarriesItsRemoteCodeIntoTheStop() {
        val (host, read) = gap()
        val error = JSONObject().put("code", "session/not-found")
        val reply = JSONObject().put("type", "server-response").put("rpcId", read.rpcId)
            .put("result", JSONObject().put("ok", false).put("error", error))
        val refusal = host.link.page(read.rpcId, reply)!!.action as Action.Stop
        assertEquals(Reason.REFUSED, refusal.reason)
        assertEquals("session/not-found", refusal.code)
    }

    @Test fun cancellationDropsBufferedFramesAndLateHistory() {
        val (host, read) = gap()
        assertNull(host.send(event(7)))
        val stop = host.link.cancel(watch)!!
        assertEquals(Reason.CANCELLED, stop.reason)
        assertEquals(read.rpcId, stop.cancelRpcId)
        assertNull(host.link.cancel(watch))
        val replacement = Host()
        assertSame(Action.Publish, replacement.send(snapshot(2)))
        assertNull(host.link.page(read.rpcId, page(read.rpcId, 2, 3, 4, 5)))
        assertEquals(2, watch.transcript.cursor)
    }

    @Test fun childSessionUsesTheSameParentOnReconnectAndPageRepair() {
        val child = SessionWatch("sub", SessionWatch.Parent("main", SessionWatch.Mode.ONE_SHOT))
        val initial = Host(child)
        assertSame(Action.Publish, initial.send(snapshot(1)))
        initial.link.close()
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
        val stop = host.link.receive(end).first().action as Action.Stop
        assertEquals(Reason.ENDED, stop.reason)
        assertEquals(read.rpcId, stop.cancelRpcId)
        val next = Host()
        assertNull(host.link.page(read.rpcId, page(read.rpcId, 2, 3, 4, 5)))
        assertTrue(next.link.receive(item(host.follow, snapshot(8))).isEmpty())
        assertSame(Action.Publish, next.send(snapshot(2)))
        assertEquals(2, watch.transcript.cursor)
    }

    @Test fun invalidHandshakeAndFailedPageCannotPublish() {
        val link = SessionMux()
        val first = link.receive(item(link.opening.getString("streamId"), event(1))).single().action as Action.Stop
        assertEquals(Reason.PROTOCOL, first.reason)
        assertEquals(1, first.cancels.size)
        val (host, read) = gap()
        val refusal = host.link.page(read.rpcId, page("wrong", 2, 3, 4, 5))!!.action as Action.Stop
        assertEquals(Reason.ERROR, refusal.reason)
        assertEquals(1, watch.transcript.cursor)
    }

    @Test fun oneHandshakeServesIndependentSubscriptionsAndCancelsOnlyTheirOwnStreams() {
        val one = SessionWatch("one")
        val two = SessionWatch("two")
        val mux = SessionMux()
        val events = mux.opening.getString("streamId")
        assertNull(mux.subscribe(one))
        assertNull(mux.subscribe(two))
        val opened = mux.receive(item(events, ready))
        assertEquals(2, opened.size)
        val streams = opened.associate { it.watch to (it.action as Action.Send).frame.getString("streamId") }
        val a = streams.getValue(one)
        val b = streams.getValue(two)
        assertNotEquals(a, b)
        assertNull(mux.subscribe(one))
        assertSame(one, mux.receive(item(a, snapshot(1))).single().watch)
        assertSame(two, mux.receive(item(b, snapshot(8))).single().watch)
        assertEquals(a, mux.cancel(one)!!.cancels.single().getString("streamId"))
        assertTrue(mux.receive(item(a, event(2))).isEmpty())
        assertSame(two, mux.receive(item(b, event(9))).single().watch)
        assertEquals(1, one.transcript.cursor)
        assertEquals(9, two.transcript.cursor)
        val fresh = mux.subscribe(one)!!.frame.getString("streamId")
        assertNotEquals(a, fresh)
        val read = mux.receive(item(fresh, snapshot(7))).single().action as Action.Page
        assertSame(two, mux.receive(item(b, event(10))).single().watch)
        assertEquals(read.rpcId, mux.cancel(one)!!.cancelRpcId)
        assertNull(mux.page(read.rpcId, page(read.rpcId, 2, 3, 4, 5, 6)))
        assertEquals(10, two.transcript.cursor)
        val stopped = mux.close(Reason.CANCELLED)
        assertEquals(listOf(two, null), stopped.map { it.watch })
        assertEquals(listOf(b, events), stopped.map { (it.action as Action.Stop).cancels.single().getString("streamId") })
        assertTrue(mux.closed)
        assertTrue(mux.close().isEmpty())
    }

    @Test fun cancellingBeforeReadyNeverOpensTheAbandonedWatch() {
        val mux = SessionMux()
        mux.subscribe(watch)
        assertTrue(mux.cancel(watch)!!.cancels.isEmpty())
        assertTrue(mux.receive(item(mux.opening.getString("streamId"), ready)).isEmpty())
        assertNotNull(mux.subscribe(watch))
    }

    @Test fun lossReturnsThePageCancellationBeforeAnotherConnectionCanOwnTheWatch() {
        val (host, read) = gap()
        val next = SessionMux()
        assertThrows(IllegalStateException::class.java) { next.subscribe(watch) }
        val stopped = host.link.close().first().action as Action.Stop
        assertEquals(read.rpcId, stopped.cancelRpcId)
        assertTrue(stopped.cancels.isEmpty())
        assertNull(next.subscribe(watch))
        assertNull(host.link.page(read.rpcId, page(read.rpcId, 2, 3, 4, 5)))
        assertEquals(1, watch.transcript.cursor)
    }

    @Test fun gapDuringDrainPublishesTheValidPrefixAndDiscardsTheRest() {
        val (host, read) = gap()
        for (seq in listOf(7, 9, 8)) assertNull(host.send(event(seq)))
        val stop = host.link.page(read.rpcId, page(read.rpcId, 2, 3, 4, 5))!!.action as Action.Stop
        assertEquals(Reason.RESYNC, stop.reason)
        assertTrue(stop.publish)
        assertEquals((1..7).toList(), watch.transcript.events.map { it.seq })
        assertNull(host.send(event(8)))
        assertNotNull(host.link.subscribe(watch))
    }

    @Test fun aMisroutedSnapshotCannotReplaceTheCurrentSessionOrStopItsNeighbour() {
        val other = SessionWatch("other")
        val host = Host()
        val otherId = host.link.subscribe(other)!!.frame.getString("streamId")
        val wrong = snapshot(3).put("header", JSONObject().put("id", "other"))
        val refusal = host.send(wrong) as Action.Stop
        assertEquals(Reason.RESYNC, refusal.reason)
        assertEquals(-1, watch.transcript.cursor)
        assertTrue(watch.transcript.events.isEmpty())
        assertFalse(host.link.closed)
        assertSame(other, host.link.receive(item(otherId, wrong)).single().watch)
        assertEquals(3, other.transcript.cursor)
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
