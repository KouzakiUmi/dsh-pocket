package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentFeedLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HiveWatchClientTest {
    private data class RecordedRpc(val op: String, val args: JsonObject)

    private class FakeTransport(
        private val host: String = "host-a",
        var onRequest: suspend (String, JsonObject) -> JsonElement? = { _, _ -> JsonObject(emptyMap()) },
    ) : HiveTransport {
        val pushChannel = Channel<AgentPush>(Channel.UNLIMITED)
        override val pushes: Flow<AgentPush> = pushChannel.receiveAsFlow()

        val sentFrames = mutableListOf<JsonElement>()
        val rpcs = mutableListOf<RecordedRpc>()
        var failNextSend = false
        var linkCount = 0
        var linkClosedCount = 0
        var transportClosed = false
        private var frameHandler: ((JsonElement) -> Unit)? = null

        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement? {
            rpcs.add(RecordedRpc(op, args))
            return onRequest(op, args)
        }

        override suspend fun link(node: String, onFrame: (JsonElement) -> Unit): AgentFeedLink {
            linkCount += 1
            frameHandler = onFrame
            return AgentFeedLink(host, { frame ->
                if (failNextSend) {
                    failNextSend = false
                    error("announce failed")
                }
                sentFrames.add(frame)
            }, { linkClosedCount += 1 })
        }

        override suspend fun close() {
            transportClosed = true
            pushChannel.close()
        }

        fun emitFrame(json: String) {
            frameHandler?.invoke(Json.parseToJsonElement(json))
        }

        fun openChannelFor(feedName: String): Int {
            return sentFrames
                .filterIsInstance<JsonArray>()
                .last { it[0].jsonPrimitive.content == "open" && it[2].jsonPrimitive.content == feedName }[1]
                .jsonPrimitive.int
        }
    }

    @Test(timeout = 30_000)
    fun failedAnnouncementRetiresLinkBeforeRetry(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val transport = FakeTransport().apply { failNextSend = true }
        val client = HiveWatchClient(transport, scope, reconnectDelayMs = 60_000L)
        try {
            client.start()
            yield()
            yield()
            assertFalse(client.connected.value)
            assertEquals("announce failed", client.error.value)
            assertEquals(1, transport.linkClosedCount)
            client.refresh()
            yield()
            assertTrue(client.connected.value)
            assertEquals(2, transport.linkCount)
            assertEquals(null, client.error.value)
            assertTrue(transport.rpcs.isEmpty())
        } finally {
            client.close()
        }
    }

    @Test(timeout = 30_000)
    fun reconnectResumesKnownRoomsAndNeighboursWithoutAnotherAnnouncement(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val transport = FakeTransport()
        val client = HiveWatchClient(transport, scope, reconnectDelayMs = 60_000L)
        try {
            client.start()
            yield()
            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"room":"r"}]],{"epoch":"h"}]""")
            transport.emitFrame("""["node","peer",1,["host-a"],"boot"]""")
            yield()
            val peer = transport.openChannelFor("peer/hive")
            val room = transport.openChannelFor("host-a/t/r")
            transport.emitFrame("""["data",$room,[[7,{"id":"a","at":[1],"time":100,"by":"you","open":{"title":"Before"}},{"b":"m"}]],{"epoch":"r1"}]""")
            transport.pushChannel.send(AgentPush.Down)
            yield()
            assertFalse(client.connected.value)
            client.refresh()
            yield()
            assertTrue(client.connected.value)
            assertTrue(transport.openChannelFor("peer/hive") > peer)
            val resumed = transport.openChannelFor("host-a/t/r")
            assertTrue(resumed > room)
            val open = transport.sentFrames.filterIsInstance<JsonArray>().single {
                it[0].jsonPrimitive.content == "open" && it[1].jsonPrimitive.int == resumed
            }
            assertEquals(Json.parseToJsonElement("""{"epoch":"r1","after":7,"done":7,"mark":"m"}"""), open[3])
            transport.emitFrame("""["data",$hive,[[2,{"room":"stale"}]]]""")
            transport.emitFrame("""["data",${transport.openChannelFor("host-a/hive")},[[2,{"room":"live"}]]]""")
            yield()
            assertTrue(transport.openChannelFor("host-a/t/live") > resumed)
            assertFalse(transport.sentFrames.any { it.toString().contains("/t/stale") })
        } finally {
            client.close()
        }
    }

    @Test(timeout = 30_000)
    fun linkSubscribesFeedsIngestsRecordsAcksAndDiscoversNeighbours(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val transport = FakeTransport()
        val client = HiveWatchClient(
            transport = transport,
            scope = scope,
            selfNodeId = "pocket-1",
            selfBoot = "boot-1",
            reconnectDelayMs = 10L,
        )
        try {
            client.start()
            yield()
            assertTrue(client.connected.value)
            val hiveCh = transport.openChannelFor("host-a/hive")
            val talkCh = transport.openChannelFor("host-a/talk")
            assertTrue(hiveCh != talkCh)

            // Emit host metadata + room announcement.
            transport.emitFrame(
                """["data",$hiveCh,[[1,{"here":{"id":"host-a","name":"Phone"},"room":"room-1"},{"b":"m1"}]],{"epoch":"e1","floor":0,"head":1}]""",
            )
            yield()
            assertEquals(true, client.supported.value)
            assertTrue(transport.sentFrames.any { it is JsonArray && it[0].jsonPrimitive.content == "ack" && it[1].jsonPrimitive.int == hiveCh })

            val roomCh = transport.openChannelFor("host-a/t/room-1")
            transport.emitFrame(
                """["data",$roomCh,[[1,{"id":"r1","at":[1],"time":100,"by":"you","open":{"title":"Alpha"},"say":"Hello"}]],{"epoch":"er1","floor":0,"head":1}]""",
            )
            yield()
            assertEquals("Alpha", client.view.value.rooms["room-1"]?.view()?.title)

            val before = client.view.value
            transport.emitFrame(
                """["data",$roomCh,[[2,{"id":"r2","at":[2],"time":110,"by":"you","say":"Again"}]]]""",
            )
            assertEquals(1, before.rooms.getValue("room-1").size)
            assertEquals(2, client.view.value.rooms.getValue("room-1").size)
            assertTrue(before != client.view.value)

            // Announce neighbour node linked through host-a.
            transport.emitFrame("""["node","host-b",1,["host-a"],"boot-b"]""")
            yield()
            val peerHiveCh = transport.openChannelFor("host-b/hive")
            transport.emitFrame(
                """["data",$peerHiveCh,[[1,{"here":{"id":"host-b","name":"Desktop"}}]],{"epoch":"eb1","floor":0,"head":1}]""",
            )
            yield()
            assertEquals(1, client.view.value.neighbours.size)
            assertEquals("Desktop", client.view.value.neighbours.single().name)
            assertNotNull(transport.openChannelFor("host-b/talk"))

            // Refresh reopens active feeds with a new channel number.
            client.refresh()
            yield()
            val refreshedHiveCh = transport.openChannelFor("host-a/hive")
            assertTrue(refreshedHiveCh > hiveCh)

            // Stale frame on old channel is ignored.
            transport.emitFrame(
                """["data",$hiveCh,[[2,{"room":"stale-room"}]],{"epoch":"e1","floor":0,"head":2}]""",
            )
            yield()
            assertFalse("stale-room" in client.view.value.rooms)
        } finally {
            client.close()
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun roomWritesMatchDartWireShapesAndNeverAutoRetry(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val transport = FakeTransport(
            onRequest = { op, _ ->
                when (op) {
                    "room-open" -> Json.parseToJsonElement("""{"room":"room-99"}""")
                    "cancel" -> Json.parseToJsonElement("""{"outcome":"confirmed"}""")
                    "room-say" -> throw DshRemoteException("agent-backends/offline", "Offline")
                    else -> JsonObject(emptyMap())
                }
            },
        )
        val client = HiveWatchClient(transport, scope, selfNodeId = "p", selfBoot = "b", reconnectDelayMs = 10L)
        try {
            client.start()
            yield()

            val opened = client.openRoom("Plan release", listOf("dsh"), title = "Release", each = true,
                modes = mapOf("dsh" to "default"))
            assertEquals("room-99", opened)
            assertEquals("room-open", transport.rpcs.last().op)
            assertEquals(Json.parseToJsonElement("""{"dsh":"default"}"""), transport.rpcs.last().args["modes"])

            client.addTask("room-99", "Build", to = "s1")
            client.assign("room-99", "t1", "s1")
            client.answerTask("room-99", "t1", "Ship")
            client.answerAsk("dsh/1", "ask-1", optionId = "allow", text = "  ok  ")
            client.stopRoom("room-99")
            client.stopMember("dsh/1")

            assertEquals(
                listOf("room-open", "room-add", "room-assign", "room-answer", "ask-answer", "room-stop", "cancel"),
                transport.rpcs.map { it.op },
            )
            val askArgs = transport.rpcs[4].args
            assertEquals("dsh/1", askArgs["key"]?.jsonPrimitive?.contentOrNull)
            assertEquals("ask-1", askArgs["ask"]?.jsonPrimitive?.contentOrNull)
            assertEquals("allow", askArgs["option"]?.jsonPrimitive?.contentOrNull)
            assertEquals("ok", askArgs["text"]?.jsonPrimitive?.contentOrNull)

            try {
                client.say("room-99", "Hi", to = "s1")
                fail("expected failure to propagate")
            } catch (error: DshRemoteException) {
                assertEquals("agent-backends/offline", error.code)
            }
            assertEquals(1, transport.rpcs.count { it.op == "room-say" })
        } finally {
            client.close()
            supervisor.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun unsupportedHostLinkDownAndCloseLifecycleBehaveCleanly(): Unit = runBlocking {
        val supervisor = SupervisorJob(coroutineContext.job)
        val scope = CoroutineScope(coroutineContext + supervisor)
        val transport = FakeTransport()
        val client = HiveWatchClient(transport, scope, selfNodeId = "p", selfBoot = "b", reconnectDelayMs = 15L)
        try {
            client.start()
            yield()
            val hiveCh = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hiveCh,null]""")
            yield()
            assertEquals(false, client.supported.value)

            // Link down triggers reconnect.
            transport.pushChannel.send(AgentPush.Down)
            yield()
            assertFalse(client.connected.value)
            kotlinx.coroutines.delay(40L)
            yield()
            assertEquals(2, transport.linkCount)

            // Close is idempotent and blocks further writes.
            client.close()
            client.close()
            assertTrue(transport.transportClosed)
            assertTrue(transport.linkClosedCount >= 1)
            try {
                client.say("r1", "nope")
                fail("expected DshClosedException")
            } catch (_: DshClosedException) {
                // expected
            }
        } finally {
            supervisor.cancel()
        }
    }
}
