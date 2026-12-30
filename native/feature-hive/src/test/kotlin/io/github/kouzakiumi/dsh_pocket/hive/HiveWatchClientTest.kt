package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentFeedLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
import org.junit.Assert.assertNull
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
        val dshStops = mutableListOf<String>()
        var failNextSend = false
        var linkCount = 0
        var initialFrames = emptyList<String>()
        var linkReady: CompletableDeferred<Unit>? = null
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
            initialFrames.forEach(::emitFrame)
            linkReady?.await()
            return AgentFeedLink(host, { frame ->
                if (failNextSend) {
                    failNextSend = false
                    error("announce failed")
                }
                sentFrames.add(frame)
            }, { linkClosedCount += 1 })
        }

        override suspend fun stopDsh(sessionId: String) {
            dshStops.add(sessionId)
        }

        override suspend fun close() {
            transportClosed = true
            pushChannel.close()
        }

        fun emitFrame(json: String) = emitFrame(Json.parseToJsonElement(json))

        fun emitFrame(frame: JsonElement) {
            frameHandler?.invoke(frame)
        }

        fun openChannelFor(feedName: String): Int {
            return sentFrames
                .filterIsInstance<JsonArray>()
                .last { it[0].jsonPrimitive.content == "open" && it[2].jsonPrimitive.content == feedName }[1]
                .jsonPrimitive.int
        }
    }

    @Test(timeout = 30_000)
    fun askRequiresTheOriginalConnectionPromptSeatAndIssuingNode(): Unit = runBlocking {
        val transport = FakeTransport()
        val client = HiveWatchClient(transport, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        try {
            client.start()
            val hive = transport.openChannelFor("host-a/hive")
            fun announce(pos: Int, title: String) = transport.emitFrame("""
                ["data",$hive,[[$pos,{"here":{"id":"host-a","sessions":[
                    {"key":"codex/1","room":"r","seat":"s","asks":[
                        {"id":"a","kind":"permission","title":"$title","options":[{"id":"yes","kind":"allow-once"}]}
                    ]}
                ]},"room":"r"}]]]
            """)
            announce(1, "Original")
            val room = transport.openChannelFor("host-a/t/r")
            transport.emitFrame("""["data",$room,[
                [1,{"id":"o","at":[1],"open":{"title":"Review"}}],
                [2,{"id":"s","at":[2],"seat":{"id":"s","agent":"codex","node":"host-a"}}]
            ]]""")
            val owner = checkNotNull(client.connection.value)
            val shown = client.current(owner).sessions.single()
            val ask = shown.asks.single()
            val response = HiveRoomAskAnswer("host-a", shown.key, ask.id, optionId = "yes")
            suspend fun tryAnswer(
                connection: HiveConnection = owner, session: HiveHostSession = shown,
                answer: HiveRoomAskAnswer = response,
            ) = runCatching { client.answerDisplayedAsk(connection, session, ask, answer, false, emptySet()) }
            assertTrue(tryAnswer(HiveConnection(owner.hostId)).isFailure)
            assertTrue(tryAnswer(session = shown.copy(seat = "other")).isFailure)
            assertTrue(tryAnswer(answer = response.copy(nodeId = "host-b")).isFailure)
            assertTrue(tryAnswer(answer = response.copy(optionId = "persistent")).isFailure)
            assertTrue(transport.rpcs.isEmpty())
            tryAnswer().getOrThrow()
            announce(2, "Replacement")
            assertTrue(tryAnswer().isFailure)
            assertEquals(listOf("ask-answer"), transport.rpcs.map { it.op })
            assertEquals(Json.parseToJsonElement("""{"key":"codex/1","ask":"a","option":"yes"}"""),
                transport.rpcs.single().args)
        } finally {
            client.close()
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
    fun relayOnlyRoutesRoomFeedsAndKeepsTheTwoChannelDirectionsSeparate() = runBlocking {
        val mesh = HiveMesh()
        val a = mutableListOf<JsonElement>()
        val b = mutableListOf<JsonElement>()
        val phone = AgentFeedLink("phone", { a.add(it) }, {})
        val desktop = AgentFeedLink("desk", { b.add(it) }, {})
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        fun receive(link: AgentFeedLink, json: String) = mesh.receive(link, Json.parseToJsonElement(json).jsonArray)
        try {
            mesh.join(phone, scope, { 70 }, { error("phone failed") })
            mesh.join(desktop, scope, { 80 }, { error("desktop failed") })
            assertTrue(receive(phone, """["open",1,"desk/session/private",{}]"""))
            assertEquals("""["data",1,null]""", a.last().toString())
            assertFalse(b.any { it.toString().contains("private") })
            assertTrue(receive(phone, """["open",1,"desk/t/r",{"epoch":"e","after":7}]"""))
            assertEquals("""["open",80,"desk/t/r",{"epoch":"e","after":7}]""", b.last().toString())
            assertFalse(receive(phone, """["data",1,[]]"""))
            assertTrue(receive(desktop, """["data",80,[[8,"turn"]]]"""))
            assertEquals("""["data",1,[[8,"turn"]]]""", a.last().toString())
            assertTrue(receive(phone, """["ack",1,"e",8]"""))
            assertEquals("""["ack",80,"e",8]""", b.last().toString())
            mesh.leave(desktop)
            // Only the denied private feed was terminated. A temporary disconnect is resumable.
            assertEquals(1, a.count { it.toString() == """["data",1,null]""" })
            assertTrue(receive(desktop, """["data",80,[[9,"late"]]]"""))
            assertFalse(a.any { it.toString().contains("late") })
        } finally {
            mesh.leave(phone)
            scope.coroutineContext.job.cancel()
        }
    }

    @Test(timeout = 30_000)
    fun followsReciprocalPathsAndDropsEveryStaleFeedBeforeRejoining() = runBlocking {
        val transport = FakeTransport()
        val client = HiveWatchClient(transport, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        try {
            client.start()
            client.start()
            assertEquals(1, transport.linkCount)
            transport.emitFrame("""["node","host-a",1,["desktop"],"a"]""")
            transport.emitFrame("""["node","third",1,["desktop"],"c"]""")
            assertFalse(transport.sentFrames.any { it.toString().contains("third/hive") })
            transport.emitFrame("""["node","desktop",1,["host-a","third"],"b"]""")
            val channel = transport.openChannelFor("third/hive")
            transport.emitFrame("""["data",$channel,[[1,{"here":{"id":"other"},"room":"r"}]]]""")
            val room = transport.openChannelFor("third/t/r")
            assertEquals("other", client.view.value.neighbours.single().id)
            transport.emitFrame("""["node","host-a",2,[],"a"]""")
            assertTrue(client.view.value.neighbours.isEmpty())
            assertTrue(transport.sentFrames.any { it.toString() == """["close",$room]""" })
            transport.emitFrame("""["node","host-a",1,["desktop"],"old"]""")
            transport.emitFrame("""["data",$channel,[[2,{"here":{"id":"stale"}}]]]""")
            assertTrue(client.view.value.neighbours.isEmpty())
            transport.emitFrame("""["node","host-a",3,["desktop"],"a"]""")
            assertTrue(transport.openChannelFor("third/hive") > channel)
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
                    "room-say" -> throw DshRemoteException("agent-backends/offline", "Offline")
                    else -> JsonObject(emptyMap())
                }
            },
        )
        val client = HiveWatchClient(transport, scope, selfNodeId = "p", selfBoot = "b", reconnectDelayMs = 10L)
        try {
            client.start()
            yield()

            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"here":{"id":"phone","sessions":[{"key":"dsh/1","room":"room-99","seat":"s1","busy":true}]}}]]]""")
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
            val room = transport.openChannelFor("host-a/t/room-99")
            transport.emitFrame("""["data",$room,[[1,{"id":"a","at":[1],"seat":{"id":"s1","node":"phone","agent":"dsh"}}]]]""")
            client.stopMember("dsh/1")
            assertEquals(listOf("1"), transport.dshStops)

            assertEquals(
                listOf("room-open", "room-add", "room-assign", "room-answer", "ask-answer", "room-stop"),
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
    fun sendingFromMapCreatesOnlyAnUnboundRoomThenAddressesTheExactSeat() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val transport = FakeTransport { _, _ -> Json.parseToJsonElement("""{"room":"r"}""") }
        val client = HiveWatchClient(transport, scope)
        try {
            client.start()
            yield()
            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"here":{"id":"phone","agents":[{"id":"codex"}]}}]]]""")
            val owner = checkNotNull(client.connection.value)
            fun picked() = client.current(owner).overview(emptySet()).members.single()
            val first = picked()
            client.speakTo(owner, first, "plan", "/work", emptySet(), true)
            assertEquals("room-open", transport.rpcs.single().op)
            assertEquals(Json.parseToJsonElement("""["codex"]"""), transport.rpcs.single().args["agents"])
            val channel = transport.openChannelFor("host-a/t/r")
            transport.emitFrame("""["data",$channel,[
                [1,{"id":"o","at":[1],"open":{"title":"Plan"}}],
                [2,{"id":"s","at":[2],"seat":{"id":"member","agent":"codex","node":"phone"}}]
            ]]""")
            yield()
            assertTrue(runCatching { client.speakTo(owner, first, "stale", null, emptySet(), true) }.isFailure)
            val second = picked()
            assertEquals("member", second.seat)
            client.speakTo(owner, second, "again", "/work", emptySet(), true)
            assertEquals("room-say", transport.rpcs.last().op)
            assertEquals(Json.parseToJsonElement("""{"room":"r","to":"member","text":"again"}"""),
                transport.rpcs.last().args)
            transport.emitFrame("""["data",$channel,null]""")
            assertTrue(runCatching { client.speakTo(owner, second, "gone", null, emptySet(), true) }.isFailure)
            assertEquals(2, transport.rpcs.size)
        } finally {
            client.close()
        }
    }

    @Test(timeout = 10_000)
    fun firstNodeCardReachesTheRoomOwnerWhenTheLinkIsInstalledDuringDecode() = runBlocking {
        val mesh = HiveMesh()
        val origin = FakeTransport("origin")
        val ready = CompletableDeferred<Unit>()
        val desk = FakeTransport("desk").apply { linkReady = ready }
        fun watch(t: FakeTransport) = HiveWatchClient(t,
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), selfNodeId = mesh.id, mesh = mesh)
        val first = watch(origin)
        val second = watch(desk)
        try {
            first.start()
            second.start()
            assertFalse(second.connected.value)
            val card = Json.parseToJsonElement("""["node","desk",1,["${mesh.id}"],"boot"]""").jsonArray
            // Finish link() just as the first card's sender is read. An idle peer may never
            // repeat this frame, even though its own direct presence feed is already readable.
            desk.emitFrame(JsonArray(object : AbstractList<JsonElement>() {
                override val size: Int get() = card.size
                override fun get(index: Int): JsonElement {
                    if (index == 1) ready.complete(Unit)
                    return card[index]
                }
            }))
            assertTrue(second.connected.value)
            assertEquals(origin.sentFrames.toString(), 1, origin.sentFrames.count { it == card })
        } finally {
            ready.complete(Unit)
            second.close()
            first.close()
        }
    }

    @Test
    fun rejoiningPeerCanResumeRoomSubscriptionsInItsInitialHandshakeBatch() = runBlocking {
        val a = FakeTransport("origin")
        val b = FakeTransport("desk").apply {
            initialFrames = listOf(
                """["open",1,"origin/t/old",{}]""",
                """["close",1]""",
                """["open",2,"origin/t/r",{"epoch":"epoch","after":10,"done":10}]""",
            )
        }
        val mesh = HiveMesh()
        fun watch(t: FakeTransport) = HiveWatchClient(t,
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), selfNodeId = mesh.id, mesh = mesh)
        val phone = watch(a)
        val desk = watch(b)
        try {
            phone.start()
            desk.start()
            val old = a.openChannelFor("origin/t/old")
            val channel = a.openChannelFor("origin/t/r")
            assertTrue(a.sentFrames.contains(Json.parseToJsonElement("""["close",$old]""")))
            assertTrue(a.sentFrames.contains(Json.parseToJsonElement(
                """["open",$channel,"origin/t/r",{"epoch":"epoch","after":10,"done":10}]""")))
            a.emitFrame("""["data",$channel,[[11,{"say":"catch up"}]]]""")
            assertTrue(b.sentFrames.contains(Json.parseToJsonElement("""["data",2,[[11,{"say":"catch up"}]]]""")))
            b.emitFrame("""["ack",2,"epoch",11]""")
            assertTrue(a.sentFrames.contains(Json.parseToJsonElement("""["ack",$channel,"epoch",11]""")))
        } finally {
            desk.close()
            phone.close()
        }
    }

    @Test(timeout = 30_000)
    fun crossDeviceCreationWaitsForTheCreatingHostsRosterAckAndNeverRetriesAWritingRpc(): Unit = runBlocking {
        val a = FakeTransport("origin-node") { _, _ -> Json.parseToJsonElement("""{"room":"r"}""") }
        val b = FakeTransport("other-node")
        val mesh = HiveMesh()
        fun watch(transport: FakeTransport) = HiveWatchClient(transport,
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), selfNodeId = mesh.id, mesh = mesh)
        val first = watch(a)
        val second = watch(b)
        try {
            first.start()
            second.start()
            val phone = a.openChannelFor("origin-node/hive")
            val desk = b.openChannelFor("other-node/hive")
            a.emitFrame("""["data",$phone,[[1,{"here":{"id":"phone","agents":[{"id":"codex"}]}}]]]""")
            b.emitFrame("""["data",$desk,[[1,{"here":{"id":"computer","agents":[{"id":"codex"}]}}]]]""")
            first.peer(second, second.source.value)
            val creating = async(start = CoroutineStart.UNDISPATCHED) {
                first.openRoom("Review", listOf("codex", "codex@computer"))
            }
            assertTrue(a.rpcs.isEmpty())
            a.emitFrame("""["open",91,"other-node/hive",{}]""")
            val relay = b.openChannelFor("other-node/hive")
            assertTrue(relay != desk)
            b.emitFrame("""["data",$relay,[[1,{"here":{"id":"computer","agents":[]}}]],{"epoch":"first"}]""")
            a.emitFrame("""["ack",91,"first",1]""")
            yield()
            assertTrue(a.rpcs.isEmpty())
            b.emitFrame("""["data",$relay,[[2,{"here":{"id":"computer","agents":[{"id":"codex"}]}}]]]""")
            a.emitFrame("""["ack",91,"expired",2]""")
            yield()
            assertTrue(a.rpcs.isEmpty())
            a.emitFrame("""["ack",91,"first",2]""")
            assertEquals("r", creating.await())
            assertEquals("room-open", a.rpcs.single().op)
            assertTrue(b.rpcs.isEmpty())

            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { first.openRoom("Not sent", listOf("another@computer")) }
            }
            second.close()
            assertTrue(pending.await().exceptionOrNull() is DshClosedException)
            assertEquals(1, a.rpcs.size)
        } finally {
            second.close()
            first.close()
        }
    }

    @Test(timeout = 30_000)
    fun mapUsesDirectDevicesForNewWorkAndModelsButSendsMessagesThroughTheRoomHolder(): Unit = runBlocking {
        val a = FakeTransport("phone")
        val b = FakeTransport("desk") { _, _ -> Json.parseToJsonElement("""{"room":"r"}""") }
        fun watch(transport: FakeTransport) = HiveWatchClient(transport,
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), across = false)
        val phone = watch(a)
        val desk = watch(b)
        try {
            phone.start()
            desk.start()
            val primary = a.openChannelFor("phone/hive")
            val peer = b.openChannelFor("desk/hive")
            a.emitFrame("""["data",$primary,[[1,{"here":{"id":"phone","agents":[{"id":"codex"}]}}]]]""")
            b.emitFrame("""["data",$peer,[[1,{"here":{"id":"desk","agents":[{"id":"codex"}]}}]]]""")
            val owner = checkNotNull(phone.connection.value)
            val remote = checkNotNull(desk.connection.value)
            val owners = mapOf("phone" to owner, "desk" to remote)
            fun displayed(): HiveHostView {
                phone.peer(desk, desk.source.value)
                return phone.current(owner)
            }
            fun cell(snapshot: HiveHostView) = snapshot.withNeighbourRooms().overview(emptySet())
                .members.single { it.node == "desk" }
            fun destination(view: HiveHostView) =
                checkNotNull(phone.mapDestination(view, owners, cell(view), emptySet()))
            suspend fun send(to: HiveMapDestination, text: String) =
                to.client.speakTo(to.owner, to.member, text, null, emptySet(), false)

            val first = displayed()
            val idle = destination(first)
            assertTrue(idle.client === desk)
            assertEquals(1, cell(first).device)
            assertEquals(0, idle.member.device)
            send(idle, "Review")
            assertTrue(a.rpcs.isEmpty())
            assertEquals("room-open", b.rpcs.single().op)
            assertEquals(Json.parseToJsonElement("""["codex"]"""), b.rpcs.single().args["agents"])
            assertFalse("cwd" in b.rpcs.single().args)

            val records = """[1,{"id":"o","at":[1],"open":{"title":"Review"}}],
                [2,{"id":"s","at":[2],"seat":{"id":"reviewer","agent":"codex","node":"desk"}}]"""
            val channel = b.openChannelFor("desk/t/r")
            b.emitFrame("""["data",$channel,[$records]]""")
            b.emitFrame("""["data",$peer,[[2,{"here":{"id":"desk","agents":[{"id":"codex"}],
                "sessions":[{"key":"codex/1","room":"r","seat":"reviewer"}]}}]]]""")
            val peerOnly = displayed()
            assertTrue(runCatching { send(idle, "stale") }.isFailure)
            send(destination(peerOnly), "again")
            assertEquals("room-say", b.rpcs.last().op)
            assertEquals(Json.parseToJsonElement("""{"room":"r","to":"reviewer","text":"again"}"""), b.rpcs.last().args)
            assertEquals(remote, phone.mapSeat(peerOnly, owners, "r", "reviewer", HiveSeatPanel.Mode)?.owner)

            a.emitFrame("""["data",$primary,[[2,{"room":"r"}]]]""")
            val localChannel = a.openChannelFor("phone/t/r")
            a.emitFrame("""["data",$localChannel,[$records]]""")
            val shared = displayed()
            val role = destination(shared)
            assertTrue(role.client === phone)
            send(role, "shared")
            assertEquals("room-say", a.rpcs.single().op)
            assertEquals(owner, phone.mapSeat(shared, owners, "r", "reviewer", HiveSeatPanel.Mode)?.owner)
            val model = checkNotNull(phone.mapSeat(shared, owners, "r", "reviewer", HiveSeatPanel.Model))
            assertEquals(remote, model.owner)
            assertEquals("codex/1", model.target.key)
            val replaced = owners + ("desk" to HiveConnection("desk"))
            assertNull(phone.mapSeat(shared, replaced, "r", "reviewer", HiveSeatPanel.Model))
            assertNull(phone.mapDestination(peerOnly, replaced, cell(peerOnly), emptySet()))
            assertNull(phone.mapDestination(shared, replaced, cell(shared), emptySet()))
            assertFalse(cell(shared).copy(room = null, seat = null).canSpeak(shared, emptySet()))
            phone.peer(desk, null)
            assertNull(phone.mapDestination(peerOnly, owners, cell(peerOnly), emptySet()))
            assertNull(phone.mapDestination(first, owners, cell(first), emptySet()))
            assertEquals(2, b.rpcs.size)
        } finally {
            desk.close()
            phone.close()
        }
    }

    @Test(timeout = 30_000)
    fun localOnlyWatchDoesNotRequestAnyNeighbourFeed(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val transport = FakeTransport()
        val client = HiveWatchClient(transport, scope, across = false)
        try {
            client.start()
            yield()
            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"here":{"id":"phone","agents":[{"id":"dsh"}]}}]]]""")
            transport.emitFrame("""["node","peer",1,["host-a"],"boot"]""")
            yield()
            assertTrue(transport.sentFrames.none { it.toString().contains("peer/") })
            assertNotNull(client.connection.value)
            assertTrue(client.view.value.neighbours.isEmpty())
        } finally {
            client.close()
        }
    }

    @Test(timeout = 30_000)
    fun roomFilesRequireLiveOwnershipAndDeliveredPathsAndEnforceTheAdvertisedLimits(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val transport = FakeTransport { _, _ ->
            Json.parseToJsonElement("""{"name":"note","size":2,"mediaType":"text/plain","data":"SGk="}""")
        }
        val client = HiveWatchClient(transport, scope)
        try {
            client.start()
            yield()
            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"room":"r","here":{"id":"phone",
                "files":{"maxFiles":2,"maxFileBytes":2,"maxMessageBytes":3}}}]]]""")
            yield()
            val channel = transport.openChannelFor("host-a/t/r")
            transport.emitFrame("""["data",$channel,[
                [1,{"id":"o","at":[1],"say":"Hi","files":[
                    {"id":"f","name":"note","size":2,"mediaType":"text/plain","host":"phone"},
                    {"id":"other","name":"else","size":2,"host":"peer"}]}],
                [2,{"id":"a","at":[2],"add":{"id":"t","title":"Task"}}],
                [3,{"id":"d","at":[3],"task":"t","on":"a","change":{"state":"done",
                    "made":[{"path":"folder/note","size":2,"host":"phone"}]}}]
            ]]""")
            yield()
            val owner = checkNotNull(client.connection.value)
            val room = client.current(owner).rooms.getValue("r").view(hostId = { owner.hostId })
            val files = room.records.first().files
            val file = HiveDocument.Said("o", files.first())
            val item = HiveDocument.Made("t", "d", room.tasks.getValue("t").made.single())
            val attachment = HiveUpload("../note", "text/plain", "Hi".encodeToByteArray())
            val valid = listOf(attachment)
            assertTrue(runCatching { client.sendAttachments(owner, "r", "Hi", null, valid + valid) }.isFailure)
            assertTrue(runCatching { client.sendAttachments(owner, "r", "Hi", "absent", valid) }.isFailure)
            assertTrue(runCatching { client.download(owner, "x", file) }.isFailure)
            assertTrue(runCatching { client.download(owner, "r", HiveDocument.Said("o", files.last())) }.isFailure)
            assertTrue(runCatching { client.download(owner, "r", item.copy(revision = "old")) }.isFailure)
            assertTrue(runCatching { client.download(owner, "r", item.copy(file = item.file.copy(path = "else"))) }.isFailure)
            assertTrue(runCatching { client.download(HiveConnection("phone"), "r", item) }.isFailure)
            assertTrue(transport.rpcs.isEmpty())
            client.sendAttachments(owner, "r", "Hi", null, valid)
            assertEquals("Hi", client.download(owner, "r", file).bytes.decodeToString())
            assertEquals("Hi", client.download(owner, "r", item).bytes.decodeToString())
            assertEquals(listOf("room-say", "room-file", "room-made"), transport.rpcs.map { it.op })
            assertEquals(Json.parseToJsonElement("""{"room":"r","text":"Hi","files":[
                {"name":"note","mediaType":"text/plain","data":"SGk="}]}"""), transport.rpcs[0].args)
            assertEquals(Json.parseToJsonElement("""{"room":"r","file":"f"}"""), transport.rpcs[1].args)
            assertEquals(Json.parseToJsonElement("""{"room":"r","task":"t","path":"folder/note"}"""),
                transport.rpcs[2].args)
            assertTrue(runCatching { file.decode(Json.parseToJsonElement("""{"size":2,"data":"YQ=="}""")) }.isFailure)
            transport.emitFrame("""["data",$channel,null]""")
            assertFalse("r" in client.current(owner).rooms)
            assertTrue(runCatching { client.download(owner, "r", item) }.isFailure)
            assertTrue(runCatching { client.sendAttachments(owner, "r", "Hi", null, valid) }.isFailure)
            assertEquals(3, transport.rpcs.size)
        } finally {
            client.close()
        }
    }

    @Test(timeout = 30_000)
    fun orderedSetupWritesOnlySupportedFieldsAndRechecksAvailabilityAtDispatch(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val transport = FakeTransport { _, _ -> Json.parseToJsonElement("""{"room":"opened"}""") }
        val client = HiveWatchClient(transport, scope)
        try {
            client.start()
            yield()
            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"here":{"id":"phone","agents":[{"id":"codex"},{"id":"dsh"}]}}]]]""")
            transport.emitFrame("""["node","peer",1,["host-a"],"boot"]""")
            yield()
            val peer = transport.openChannelFor("peer/hive")
            transport.emitFrame("""["data",$peer,[[1,{"here":{"id":"desk","agents":[{"id":"codex"}]}}]]]""")
            val owner = checkNotNull(client.connection.value)
            val local = HiveCandidate("phone", "codex")
            val remote = HiveCandidate("desk", "codex")
            val plan = HiveRoomSetup(
                seats = listOf(HiveSeatPick(local, "read-only"), HiveSeatPick(remote, "full-access", true)),
                first = setOf(remote), cwd = " /phone ", folders = mapOf("desk" to "/desk"), title = " Work ",
            )
            assertEquals("opened", client.createRoom(owner, "review", plan, emptySet(), false))
            assertEquals(Json.parseToJsonElement("""
                {"text":"review","agents":["codex","codex@desk"],"first":["codex@desk"],
                 "title":"Work","cwd":"/phone","folders":{"desk":"/desk"},
                 "modes":{"codex":"read-only","codex@desk":"full-access"}}
            """), transport.rpcs.single().args)
            client.createRoom(owner, "review", plan.copy(each = true), emptySet(), false)
            assertEquals(JsonPrimitive(true), transport.rpcs.last().args["each"])
            assertFalse("first" in transport.rpcs.last().args)
            transport.emitFrame("""["data",$peer,[[2,{"here":{"id":"desk","disabled":["codex"],"agents":[{"id":"codex"}]}}]]]""")
            assertTrue(runCatching { client.createRoom(owner, "review", plan, emptySet(), false) }.isFailure)
            assertEquals(2, transport.rpcs.size)
        } finally {
            client.close()
        }
    }

    @Test(timeout = 30_000)
    fun reconnectWithSameIdentityCannotFollowAnOldOpenOrCompleteAnOldMemberChange(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val gate = CompletableDeferred<Unit>()
        val transport = FakeTransport { op, _ ->
            gate.await()
            if (op == "room-open") Json.parseToJsonElement("""{"room":"old"}""")
            else Json.parseToJsonElement("""{"models":{"current":"first","options":[{"id":"next"}]}}""")
        }
        val client = HiveWatchClient(transport, scope, reconnectDelayMs = 60_000)
        fun announce() {
            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"here":{"id":"phone","agents":[{"id":"codex"}],
                "sessions":[{"key":"codex/one","room":"r","seat":"s"}]},"room":"r"}]]]""")
        }
        try {
            client.start()
            yield()
            announce()
            yield()
            val room = transport.openChannelFor("host-a/t/r")
            transport.emitFrame("""["data",$room,[[1,{"id":"a","at":[1],"seat":{"id":"s","node":"phone","agent":"codex"}}]]]""")
            val owner = checkNotNull(client.connection.value)
            val member = client.member(owner, checkNotNull(client.current(owner).seatTarget("r", "s")))
            val plan = HiveRoomSetup().toggle(HiveCandidate("phone", "codex"))
            val create = async { runCatching { client.createRoom(owner, "review", plan, emptySet(), false) } }
            val read = async { runCatching { member.read() } }
            yield()
            assertEquals(2, transport.rpcs.size)
            transport.pushChannel.send(AgentPush.Down)
            yield()
            assertEquals(null, client.connection.value)
            client.refresh()
            yield()
            announce()
            assertTrue(checkNotNull(client.connection.value) !== owner)
            gate.complete(Unit)
            assertTrue(create.await().exceptionOrNull() is DshClosedException)
            assertTrue(read.await().exceptionOrNull() is DshClosedException)
            assertTrue(runCatching { member.setMode("read-only") }.exceptionOrNull() is DshClosedException)
            assertTrue(runCatching { client.createRoom(owner, "review", plan, emptySet(), false) }.isFailure)
            assertEquals(2, transport.rpcs.size)
            assertFalse(transport.sentFrames.any { it.toString().contains("/t/old") })
        } finally {
            gate.complete(Unit)
            client.close()
        }
    }

    @Test(timeout = 30_000)
    fun changingHostBehindSameNodeClearsRoomCursorsAndInvalidatesThePriorOwner(): Unit = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext.job))
        val transport = FakeTransport()
        val client = HiveWatchClient(transport, scope, reconnectDelayMs = 60_000)
        try {
            client.start()
            yield()
            val hive = transport.openChannelFor("host-a/hive")
            transport.emitFrame("""["data",$hive,[[1,{"here":{"id":"before"},"room":"r"}]],{"epoch":"old"}]""")
            yield()
            val room = transport.openChannelFor("host-a/t/r")
            transport.emitFrame("""["data",$room,[[1,{"id":"s","at":[1],"seat":{"id":"s","node":"before","agent":"dsh"}}]]]""")
            val before = checkNotNull(client.connection.value)
            val member = client.member(before, checkNotNull(client.current(before).seatTarget("r", "s")))
            transport.emitFrame("""["data",$hive,[[2,{"here":{"id":"after"}}]]]""")
            assertEquals(null, client.connection.value)
            assertTrue(client.view.value.rooms.isEmpty())
            client.refresh()
            yield()
            val reopened = transport.openChannelFor("host-a/hive")
            assertTrue(reopened > hive)
            val frame = transport.sentFrames.filterIsInstance<JsonArray>().single {
                it[0].jsonPrimitive.content == "open" && it[1].jsonPrimitive.int == reopened
            }
            assertEquals(JsonObject(emptyMap()), frame[3])
            transport.emitFrame("""["data",$reopened,[[1,{"here":{"id":"after"}}]]]""")
            assertEquals("after", client.connection.value?.hostId)
            assertTrue(runCatching { member.setMode("default") }.exceptionOrNull() is DshClosedException)
            assertTrue(transport.rpcs.isEmpty())
            assertEquals(1, transport.sentFrames.count { it.toString().contains("/t/r") })
        } finally {
            client.close()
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
