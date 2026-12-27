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

    private class Bridge : DshCarrier {
        override val kind = "fixture"
        private val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { it.resolve("runtime/tests/fixtures/native-hive.mjs").isFile }
        private val process = ProcessBuilder("node", "runtime/tests/fixtures/native-hive.mjs").directory(root)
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
