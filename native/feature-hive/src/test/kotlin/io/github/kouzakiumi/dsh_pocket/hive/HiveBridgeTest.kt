package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** No synthetic success frames. The real Rooms, Node and agentBackends/watch handlers answer. */
class HiveBridgeTest {
    @Test(timeout = 30_000) fun nativeWatchCreatesRoomAndReadsBackMessagesAndTasks() = runBlocking {
        val host = Bridge()
        val client = HiveWatchClient(host)
        try {
            withTimeout(18_000) {
                client.start()
                client.view.first { view -> view.agents.any { it.id == "helper" } }
                client.connection.first { it != null }
                val room = client.openRoom("Please review", listOf("helper"), title = "Native test")
                client.view.first { it.rooms[room]?.all?.any { record -> record.say == "Finished review" } == true }
                client.say(room, "Follow up")
                client.addTask(room, "Check output")
                val log = client.view.first {
                    it.rooms[room]?.view()?.tasks?.values?.any { task -> task.title == "Check output" } == true
                }.rooms.getValue(room)
                assertEquals(1, log.all.count { it.say == "Follow up" })
                assertEquals("Native test", log.view().title)
            }
        } finally {
            try { client.close() } finally { host.close() }
        }
    }

    @Test(timeout = 40_000) fun twoAgentHostsExchangeRoomTrafficThroughOnePocketNode() = runBlocking {
        val phone = Bridge()
        val desktop = Bridge("desk")
        val mesh = HiveMesh()
        val first = HiveWatchClient(phone, mesh)
        val second = HiveWatchClient(desktop, mesh)
        try {
            withTimeout(24_000) {
                first.start()
                second.start()
                first.connection.first { it != null }
                second.connection.first { it != null }
                val peer = second.view.first { it.agents.any { agent -> agent.id == "helper" } }
                assertNotEquals(first.view.value.id, peer.id)
                first.peer(second, peer)
                assertSame(second, first.directSource(peer.id))
                val room = first.openRoom("Please review on the desktop", listOf("helper@" + peer.id, "helper"),
                    title = "Shared")
                val copy = second.view.first { view ->
                    view.rooms[room]?.all?.any { it.say == "Answered by desktop" } == true
                }
                val original = first.view.first { view ->
                    view.rooms[room]?.all?.any { it.say == "Answered by desktop" } == true
                }
                assertEquals(1, phone.roomOpens.get())
                assertEquals(0, desktop.roomOpens.get())
                assertEquals("Shared", copy.rooms.getValue(room).view().title)
                assertEquals(1, original.rooms.getValue(room).all.count { it.say == "Answered by desktop" })
            }
        } finally {
            first.close()
            second.close()
            phone.close()
            desktop.close()
        }
    }

    @Test(timeout = 40_000) fun directedMessageSentWhileADesktopIsOfflineWakesOnlyThatMemberOnRejoin() = runBlocking {
        val phone = Bridge()
        val desktop = Bridge("desk")
        val mesh = HiveMesh()
        val first = HiveWatchClient(phone, mesh)
        val second = HiveWatchClient(desktop, mesh)
        val resumed = HiveWatchClient(desktop, mesh)
        try {
            withTimeout(24_000) {
                first.start()
                second.start()
                first.connection.first { it != null }
                second.connection.first { it != null }
                val peer = second.view.first { it.agents.any { agent -> agent.id == "helper" } }
                first.peer(second, peer)
                val room = first.openRoom("Review on desktop", listOf("helper@" + peer.id, "helper"), title = "Rejoin")
                val initial = first.view.first { view ->
                    view.rooms[room]?.all?.any { it.say == "Answered by desktop" } == true
                }.rooms.getValue(room)
                val seat = initial.view().seats.values.single { it.node == peer.id }
                first.peer(second, null)
                second.close()
                val offline = first.view.first { it.place(peer.id) == null }
                assertTrue(offline.canReceiveInRoom(seat, emptySet()))
                assertFalse(offline.canAddress(seat, emptySet()))
                first.say(room, "After reconnect", seat.id)
                val sent = first.view.first { it.rooms[room]?.all?.any { row -> row.say == "After reconnect" } == true }
                    .rooms.getValue(room).all.single { it.say == "After reconnect" }
                assertEquals(listOf(seat.id), sent.to)
                resumed.start()
                resumed.connection.first { it != null }
                for (watch in listOf(resumed, first)) {
                    val log = withTimeoutOrNull(15_000) {
                        watch.view.first { view ->
                            view.rooms[room]?.all?.count { it.say == "Answered by desktop" } == 2
                        }.rooms.getValue(room).all
                    } ?: error(listOf(resumed, first).joinToString { client ->
                        val host = client.source.value
                        "host=${host.id} connected=${client.connected.value} " +
                            "peers=${host.neighbours.map { it.id }} " +
                            "log=${host.rooms[room]?.all?.map { it.by to it.say }}"
                    })
                    assertEquals(1, log.count { it.id == sent.id })
                    assertEquals(listOf(seat.id), log.dropWhile { it.id != sent.id }.drop(1)
                        .filter { it.say != null }.map { it.by })
                }
                assertEquals(1, phone.roomOpens.get())
                assertEquals(0, desktop.roomOpens.get())
            }
        } finally {
            first.close()
            second.close()
            resumed.close()
            phone.close()
            desktop.close()
        }
    }

    private class Bridge(name: String = "host") : DshCarrier {
        override val kind = "fixture"
        val roomOpens = java.util.concurrent.atomic.AtomicInteger()
        private val root = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .first { it.resolve("runtime/tests/fixtures/native-hive.mjs").isFile }
        private val process = ProcessBuilder("node", "runtime/tests/fixtures/native-hive.mjs", name).directory(root)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        private val output = process.outputStream.bufferedWriter(Charsets.UTF_8)
        private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
        private val streams = ConcurrentHashMap<String, DshMuxFrameHandler>()
        private val worker = CoroutineScope(Dispatchers.IO).launch {
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        val frame = Json.parseToJsonElement(line).jsonObject
                        frame["error"]?.let { error(it.toString()) }
                        frame["id"]?.let { pending.remove(it.jsonPrimitive.content)?.complete(frame.getValue("result")) }
                        frame["streamId"]?.let { streams[it.jsonPrimitive.content]?.invoke(frame) }
                    }
                }
            } finally {
                pending.values.forEach { it.completeExceptionally(IllegalStateException("bridge stopped")) }
            }
        }

        @Synchronized private fun send(id: String, endpoint: String, payload: JsonObject) {
            output.write(buildJsonObject {
                put("id", id)
                put("endpoint", endpoint)
                put("payload", payload)
            }.toString())
            output.newLine()
            output.flush()
        }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            if (args["request"]?.jsonObject?.get("op")?.jsonPrimitive?.content == "room-open") roomOpens.incrementAndGet()
            val id = UUID.randomUUID().toString()
            val result = CompletableDeferred<JsonElement>()
            pending[id] = result
            send(id, endpoint, buildJsonObject { put("args", args) })
            return DshRpcResult.Ok(result.await())
        }

        override suspend fun openLink(options: DshMuxOptions) = object : DshMuxLink {
            lateinit var receive: DshMuxFrameHandler
            override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { receive = onFrame }
            override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                streams[streamId] = receive
                send(streamId, endpoint, payload)
            }
            override fun cancel(streamId: String) {
                if (streams.remove(streamId) != null) send(streamId, "cancel", JsonObject(emptyMap()))
            }
            override fun sendItem(streamId: String, value: JsonElement?) = error("no uplink")
            override fun endUplink(streamId: String) = error("no uplink")
            override suspend fun close(code: Int, reason: String) { streams.keys.toList().forEach(::cancel) }
        }

        override suspend fun close() {
            output.close()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            worker.join()
            assertEquals(0, process.exitValue())
        }
    }
}
