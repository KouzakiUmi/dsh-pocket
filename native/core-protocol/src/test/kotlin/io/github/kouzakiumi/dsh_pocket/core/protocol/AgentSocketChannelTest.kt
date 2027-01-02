package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AgentSocketChannelTest {
    @Test(timeout = 20_000) fun requestArgumentsCannotChangeTheOperation(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        try {
            val result = runCatching { channel.request("list", buildJsonObject { put("op", "close") }) }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            assertTrue(carrier.calls.isEmpty())
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun requestWrapsAgentCallAndUnwrapsResult(): Unit = runBlocking {
        val carrier = FakeCarrier()
        carrier.callHandler = { endpoint, args, _ ->
            assertEquals(CALL_ENDPOINT, endpoint)
            val request = args.jsonObject.getValue("request").jsonObject
            assertEquals("list", request.getValue("op").jsonPrimitive.content)
            assertEquals("agy", request.getValue("backend").jsonPrimitive.content)
            DshRpcResult.Ok(agentReply(result = JsonPrimitive("ready")))
        }
        val channel = AgentSocketChannel(carrier)
        try {
            val result = channel.request("list", buildJsonObject { put("backend", "agy") })
            assertEquals(JsonPrimitive("ready"), result)
            assertEquals(1, carrier.calls.size)
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun remoteErrorsUseAgentPrefixAndUnsupportedMapping(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        try {
            carrier.callHandler = { _, _, _ ->
                DshRpcResult.Error(DshRemoteException("METHOD_NOT_ALLOWED", "refused"))
            }
            try {
                channel.request("list", JsonObject(emptyMap()))
                fail("expected unsupported")
            } catch (expected: DshRemoteException) {
                assertEquals("agent-backends/unsupported", expected.code)
            }

            carrier.callHandler = { _, _, _ ->
                DshRpcResult.Ok(agentReply(errorCode = "bad-request", message = "bad args"))
            }
            try {
                channel.request("list", JsonObject(emptyMap()))
                fail("expected remote error")
            } catch (expected: DshRemoteException) {
                assertEquals("agent-backends/bad-request", expected.code)
                assertEquals("bad args", expected.message)
            }
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun startupErrorsSurviveBothEnvelopesOnlyForExplicitReads(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        var reads = 0
        try {
            carrier.callHandler = { _, _, _ ->
                when (++reads) {
                    1 -> DshRpcResult.Error(DshRemoteException("gateway/invocation-unavailable", "starting"))
                    2 -> DshRpcResult.Ok(agentReply(errorCode = "not-ready"))
                    else -> DshRpcResult.Ok(agentReply(result = JsonPrimitive("ready")))
                }
            }
            val result = readWhenReady({ true }) { channel.request("list", JsonObject(emptyMap())) }
            assertEquals(JsonPrimitive("ready"), result)
            assertEquals(3, reads)
            carrier.callHandler = { _, _, _ -> DshRpcResult.Error(DshRemoteException("unauthorized", "denied")) }
            val denied = runCatching {
                readWhenReady({ true }) { channel.request("capabilities", keyResult("s")) }
            }.exceptionOrNull()
            assertEquals("unauthorized", (denied as DshRemoteException).code)
            assertEquals(4, carrier.calls.size)
            carrier.callHandler = { _, _, _ ->
                DshRpcResult.Error(DshRemoteException("gateway/invocation-unavailable", "unavailable"))
            }
            val write = runCatching { channel.request("mode", keyResult("s")) }.exceptionOrNull()
            assertEquals("agent-backends/unsupported", (write as DshRemoteException).code)
            assertEquals(5, carrier.calls.size)
            val patchWrite = runCatching {
                channel.request("agy-settings", buildJsonObject { put("model", "m1") })
            }.exceptionOrNull()
            assertEquals("agent-backends/unsupported", (patchWrite as DshRemoteException).code)
            assertEquals(6, carrier.calls.size)
            for (readOp in listOf("channels", "agy-settings", "settings", "sessions", "inventory")) {
                val readErr = runCatching { channel.request(readOp, JsonObject(emptyMap())) }.exceptionOrNull()
                assertEquals("gateway/invocation-unavailable", (readErr as DshRemoteException).code)
            }
            assertEquals(11, carrier.calls.size)
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun attachReturnsSnapshotAndBuffersPushes(): Unit = runBlocking {
        val carrier = FakeCarrier()
        carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(result = keyResult("k"))) }
        val channel = AgentSocketChannel(carrier)
        try {
            val events = async(start = CoroutineStart.UNDISPATCHED) {
                channel.pushes.first { it is AgentPush.Events }
            }
            val closed = async(start = CoroutineStart.UNDISPATCHED) {
                channel.pushes.first { it is AgentPush.Closed }
            }
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                channel.request("open", buildJsonObject { put("backend", "agy") })
            }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            val snapshot = buildJsonObject {
                put("key", "k")
                putJsonArray("events") { add(JsonPrimitive("snapshot")) }
            }
            carrier.link.emit(stream.id, snapshot)
            carrier.link.emit(stream.id, buildJsonObject {
                put("op", "events")
                put("instanceId", "worker-1")
                putJsonObject("activeTurn") { put("turnToken", 17L) }
                put("key", "k")
                putJsonArray("events") { add(buildJsonObject { put("type", "delta") }) }
            })
            carrier.link.emit(stream.id, buildJsonObject {
                put("op", "closed")
                put("key", "k")
                put("reason", "ended")
            })

            assertEquals(snapshot, request.await())
            val push = events.await() as AgentPush.Events
            assertEquals("delta", push.events.single().getValue("type").jsonPrimitive.content)
            assertEquals("worker-1", push.turn?.agentString("instanceId"))
            assertEquals(17L, push.turn?.agentLong("turnToken"))
            assertEquals("ended", (closed.await() as AgentPush.Closed).reason)
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun channelRestartKeepsTheWatchUntilTheMatchingProcessCloses(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        val ops = AgentOperations(channel)
        val key = "codex/s"
        try {
            val opened = async(start = CoroutineStart.UNDISPATCHED) { ops.attach(key) }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            carrier.link.emit(stream.id, buildJsonObject {
                put("key", key)
                put("backendId", "codex")
                put("sessionId", "s")
                put("instanceId", "old")
            })
            opened.await()
            carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(errorCode = "busy")) }
            assertTrue(runCatching { ops.close(key) }.exceptionOrNull() is DshRemoteException)
            assertTrue(stream.id !in carrier.link.cancelled)
            val closed = async(start = CoroutineStart.UNDISPATCHED) {
                channel.pushes.first { it is AgentPush.Closed } as AgentPush.Closed
            }
            carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply()) }
            ops.close(key)
            assertTrue(stream.id !in carrier.link.cancelled)
            for (instance in listOf("unrelated", "old")) {
                carrier.link.emit(stream.id, buildJsonObject {
                    put("op", "closed")
                    put("key", key)
                    put("instanceId", instance)
                    put("reason", instance)
                })
            }
            assertEquals("old", withTimeout(2_000) { closed.await() }.reason)
            assertTrue(stream.id in carrier.link.cancelled)
            assertEquals(listOf("close", "close"), carrier.calls.map { it.op })
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun detachCancelsWatchAndReturnsEmptyObject(): Unit = runBlocking {
        val carrier = FakeCarrier()
        carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(result = keyResult("k"))) }
        val channel = AgentSocketChannel(carrier)
        try {
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                channel.request("open", JsonObject(emptyMap()))
            }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            carrier.link.emit(stream.id, buildJsonObject { put("key", "k") })
            request.await()

            val detached = channel.request("detach", buildJsonObject { put("key", "k") })
            assertEquals(JsonObject(emptyMap()), detached)
            assertTrue(stream.id in carrier.link.cancelled)
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun feedTrueOpenReturnsRawResultWithoutWatch(): Unit = runBlocking {
        val carrier = FakeCarrier()
        carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(result = keyResult("k"))) }
        val channel = AgentSocketChannel(carrier)
        try {
            val result = channel.request("open", buildJsonObject {
                put("backend", "agy")
                put("feed", true)
            })
            assertEquals(keyResult("k"), result)
            assertEquals(0, carrier.link.openedCount)
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun resumeRequestsOneLogAndDeliversHistoricalSwitchesOnlyInItsSnapshot(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        val identity = """"key":"agy/s","backendId":"agy","sessionId":"s","instanceId":"i""""
        carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(Json.parseToJsonElement("{$identity}"))) }
        try {
            val next = async(start = CoroutineStart.UNDISPATCHED) { channel.pushes.first() }
            val request = async(start = CoroutineStart.UNDISPATCHED) { AgentOperations(channel).resume("agy", "s") }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            val open = carrier.calls.single().args.getValue("request").jsonObject
            assertEquals(JsonPrimitive(true), open["feed"])
            assertEquals("resume", open.getValue("target").jsonObject.string("kind"))
            assertEquals(JsonPrimitive(true), stream.payload.getValue("args").jsonObject
                .getValue("request").jsonObject["replayChunks"])
            fun emit(json: String) = carrier.link.emit(stream.id, Json.parseToJsonElement(json).jsonObject)
            emit("""{"op":"attached",$identity,"capabilities":{"mode":"safe"},"replayMore":true,
                "events":[{"type":"user.message","text":"history"}]}""")
            emit("""{"op":"events",$identity,"replayMore":true,"events":[{"type":"mode.changed","mode":"old"}]}""")
            assertTrue(!request.isCompleted)
            emit("""{"op":"events",$identity,"replayMore":false,"events":[{"type":"commands.changed"}]}""")
            emit("""{"op":"events",$identity,"events":[{"type":"live"}]}""")
            val snapshot = request.await()
            assertEquals("safe", snapshot.capabilities.mode)
            assertEquals(listOf("user.message", "mode.changed", "commands.changed"), snapshot.events.map { it.string("type") })
            assertEquals("live", (next.await() as AgentPush.Events).events.single().string("type"))
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun retiredResumeUsesADistinctCommandAndWatchesOnlyItsConfirmedInstance(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        val identity = """{"key":"agy/s","backendId":"agy","sessionId":"s","cwd":"/work","instanceId":"new"}"""
        carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(Json.parseToJsonElement(identity))) }
        try {
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { AgentOperations(channel).resumeRetired("agy", "s", "/work", "old") }.exceptionOrNull()
            }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            val request = carrier.calls.single().args.getValue("request").jsonObject
            assertEquals("resume-retired", request.string("op"))
            assertEquals("old", request.string("instanceId"))
            assertEquals(JsonPrimitive(true), request["feed"])
            assertEquals("resume", request.getValue("target").jsonObject.string("kind"))
            carrier.link.emit(stream.id, Json.parseToJsonElement(identity.replace("new", "replacement")).jsonObject)
            val failure = result.await() as AgentWatchException
            assertEquals("new", failure.opened.instanceId)
            assertTrue(failure.cause is DshProtocolException)
            assertEquals(1, carrier.calls.size)
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 30_000) fun shippingBridgeReplaysOverFourMiBAndThenDeliversTheLiveDelta(): Unit = runBlocking {
        val fixture = "runtime/tests/fixtures/native-agent-replay.mjs"
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { it.resolve(fixture).isFile }
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        val process = ProcessBuilder("node", fixture).directory(root).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val live = async(start = CoroutineStart.UNDISPATCHED) { channel.pushes.first() }
            val pending = async(start = CoroutineStart.UNDISPATCHED) { AgentOperations(channel).attach("agy/large") }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            process.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(stream.payload.toString()) }
            process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine {
                carrier.link.emit(stream.id, Json.parseToJsonElement(it).jsonObject)
            }
            assertEquals(0, process.waitFor())
            val snapshot = pending.await()
            assertEquals("process1", snapshot.session.instanceId)
            assertEquals(listOf("session.ready", "tool.result", "mode.changed"), snapshot.events.map { it.string("type") })
            assertTrue(snapshot.events[1].string("text") == "历史🌟".repeat(440000))
            assertEquals("live", (live.await() as AgentPush.Events).events.single().string("text"))
        } finally {
            process.destroyForcibly()
            channel.close()
        }
    }

    @Test fun replayReassemblesUnicodeEventAndRejectsGapsAndTruncatedEvents() {
        val head = Json.parseToJsonElement("""{"key":"k","instanceId":"i","replayMore":true,"events":[]}""").jsonObject
        val event = buildJsonObject {
            put("type", "tool.result")
            put("text", "历史🌟" + "x".repeat(512 * 1024))
        }
        val wire = event.toString()
        val split = wire.indexOf("xxx")
        fun part(start: Int, text: String, done: Boolean, more: Boolean) = buildJsonObject {
            put("op", "events")
            put("key", "k")
            put("instanceId", "i")
            put("replayMore", more)
            putJsonArray("events") {}
            putJsonObject("replayFragment") {
                put("offset", start)
                put("text", text)
                put("done", done)
            }
        }
        fun started() = AgentReplay().apply {
            assertEquals(null, accept(head))
            assertEquals(null, accept(part(0, wire.take(split), done = false, more = true)))
        }
        val full = checkNotNull(started().accept(part(split, wire.drop(split), done = true, more = false)))
        assertEquals(event, full.getValue("events").jsonArray.single())
        for (bad in listOf(
            part(split + 1, "suffix", done = true, more = false),
            part(0, "repeated", done = false, more = true),
            part(split, "unfinished", done = false, more = false),
            part(split, "bad JSON", done = true, more = false),
        )) {
            assertTrue(runCatching { started().accept(bad) }.exceptionOrNull() is DshProtocolException)
        }
    }

    @Test(timeout = 20_000) fun wrongReplayInstanceCancelsOnlyThatWatchAndRetryStartsClean(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        try {
            val failed = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { AgentOperations(channel).attach("k") }.exceptionOrNull()
            }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            carrier.link.emit(stream.id, Json.parseToJsonElement(
                """{"op":"attached","key":"k","instanceId":"i","replayMore":true,"events":[{"type":"old"}]}""",
            ).jsonObject)
            carrier.link.emit(stream.id, Json.parseToJsonElement(
                """{"op":"events","key":"k","instanceId":"other","replayMore":false,"events":[]}""",
            ).jsonObject)
            assertTrue(failed.await() is DshProtocolException)
            assertTrue(stream.id in carrier.link.cancelled)
            assertTrue(!carrier.link.closed.isCompleted)
            val retry = async(start = CoroutineStart.UNDISPATCHED) { AgentOperations(channel).attach("k") }
            val again = carrier.link.awaitOpen(WATCH_ENDPOINT)
            carrier.link.emit(stream.id, keyResult("k"))
            carrier.link.emit(again.id, keyResult("k"))
            assertTrue(retry.await().events.isEmpty())
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun lostLinkEmitsDownAndFailsPendingAttach(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        try {
            val request = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { channel.request("attach", buildJsonObject { put("key", "k") }) }
            }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            val down = async(start = CoroutineStart.UNDISPATCHED) {
                channel.pushes.first { it is AgentPush.Down }
            }
            carrier.link.fail()
            assertEquals(AgentPush.Down, down.await())
            withTimeout(2_000) { carrier.link.closed.await() }
            try {
                request.await().getOrThrow()
                fail("expected lost attach")
            } catch (_: DshTransportException) {
                // Expected.
            }
            assertTrue(carrier.link.cancelled.contains(stream.id).not())
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun linkLossDuringReplayKeepsTheConfirmedOpenIdentityWithoutReplayingIt(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        val opened = Json.parseToJsonElement(
            """{"key":"agy/s","backendId":"agy","sessionId":"s","instanceId":"i"}""",
        ).jsonObject
        carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(opened)) }
        try {
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { AgentOperations(channel).create("agy") }.exceptionOrNull()
            }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            carrier.link.emit(stream.id, buildJsonObject {
                opened.forEach { (key, value) -> put(key, value) }
                put("op", "attached")
                put("replayMore", true)
                putJsonArray("events") {}
            })
            carrier.link.fail()
            val error = pending.await() as AgentWatchException
            assertEquals(AgentLiveSession.fromJson(opened), error.opened)
            assertTrue(error.cause is DshTransportException)
            assertEquals(listOf("open"), carrier.calls.map { it.op })
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun closeFailsPendingRequestWithoutReplay(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val started = CompletableDeferred<Unit>()
        carrier.callHandler = { _, _, _ ->
            started.complete(Unit)
            awaitCancellation()
        }
        val channel = AgentSocketChannel(carrier)
        val request = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { channel.request("list", JsonObject(emptyMap())) }
        }
        started.await()
        channel.close()
        try {
            request.await().getOrThrow()
            fail("expected closed")
        } catch (_: DshClosedException) {
            // Expected.
        }
        assertEquals(1, carrier.calls.size)
    }

    @Test(timeout = 20_000) fun timeoutDoesNotResendWrite(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val started = CompletableDeferred<Unit>()
        carrier.callHandler = { _, _, _ ->
            started.complete(Unit)
            delay(1_000)
            DshRpcResult.Ok(agentReply(result = JsonPrimitive("late")))
        }
        val channel = AgentSocketChannel(carrier)
        try {
            try {
                channel.request("send", JsonObject(emptyMap()), 100.milliseconds)
                fail("expected timeout")
            } catch (_: DshTransportException) {
                // Expected.
            }
            assertEquals(1, carrier.calls.size)
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun closeWakesPendingFeedHandshake(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { channel.link("pending", {}) }.exceptionOrNull()
        }
        val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
        channel.close()
        assertTrue(withTimeout(2_000) { pending.await() } is DshClosedException)
        assertEquals(listOf(stream.id), carrier.link.cancelled)
    }

    @Test(timeout = 20_000) fun framesDuringHandshakeDrainStayInOrder(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        try {
            val received = mutableListOf<String>()
            lateinit var id: String
            fun emit(vararg values: String) = carrier.link.emit(id, buildJsonObject {
                putJsonArray("frames") { values.forEach { add(JsonPrimitive(it)) } }
            })
            val pending = async(start = CoroutineStart.UNDISPATCHED) {
                channel.link("pending", { frame ->
                    received.add(frame.jsonPrimitive.content)
                    if (received.size == 1) emit("third")
                })
            }
            id = carrier.link.awaitOpen(WATCH_ENDPOINT).id
            carrier.link.emit(id, buildJsonObject { put("node", "host-1") })
            emit("first", "second")
            val feed = pending.await()!!
            emit("fourth")
            assertEquals(listOf("first", "second", "third", "fourth"), received)
            feed.close()
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun linkFeedDeliversFramesAndSendsBatches(): Unit = runBlocking {
        val carrier = FakeCarrier()
        carrier.callHandler = { _, _, _ -> DshRpcResult.Ok(agentReply(result = JsonObject(emptyMap()))) }
        val channel = AgentSocketChannel(carrier)
        try {
            val received = CopyOnWriteArrayList<JsonElement>()
            val linking = async(start = CoroutineStart.UNDISPATCHED) {
                channel.link("node-1", received::add)
            }
            val stream = carrier.link.awaitOpen(WATCH_ENDPOINT)
            assertEquals(Json.parseToJsonElement("""{"args":{"request":{"node":"node-1"}}}"""), stream.payload)
            carrier.link.emit(stream.id, buildJsonObject { put("node", "host-1") })
            val link = linking.await()!!
            assertEquals("host-1", link.host)
            carrier.link.emit(stream.id, buildJsonObject {
                putJsonArray("frames") { add(JsonPrimitive("inbound")) }
            })
            withTimeout(2_000) { while (received.isEmpty()) delay(10) }
            assertEquals(JsonPrimitive("inbound"), received.single())

            link.send(JsonPrimitive("outbound"))
            withTimeout(2_000) { while (carrier.calls.none { it.op == "frames" }) delay(10) }
            val call = carrier.calls.first { it.op == "frames" }
            assertEquals("node-1", call.args.jsonObject.getValue("request").jsonObject.getValue("node").jsonPrimitive.content)
            assertEquals("outbound", call.args.jsonObject.getValue("request").jsonObject.getValue("frames").jsonArray.single().jsonPrimitive.content)
            link.close()
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun imageDecodesBase64WithinBudget(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val bytes = byteArrayOf(1, 2, 3, 4)
        carrier.callHandler = { endpoint, args, _ ->
            assertEquals(IMAGE_ENDPOINT, endpoint)
            val request = args.jsonObject.getValue("request").jsonObject
            assertEquals("k", request.getValue("key").jsonPrimitive.content)
            assertEquals("img", request.getValue("id").jsonPrimitive.content)
            DshRpcResult.Ok(buildJsonObject {
                put("base64", Base64.getEncoder().encodeToString(bytes))
            })
        }
        val channel = AgentSocketChannel(carrier)
        try {
            assertArrayEquals(bytes, channel.image("k", "img"))
        } finally {
            channel.close()
        }
    }

    @Test(timeout = 20_000) fun closedChannelRejectsBeforeNetwork(): Unit = runBlocking {
        val carrier = FakeCarrier()
        val channel = AgentSocketChannel(carrier)
        channel.close()
        try {
            channel.request("list", JsonObject(emptyMap()))
            fail("expected closed")
        } catch (_: DshClosedException) {
            // Expected.
        }
        assertTrue(carrier.calls.isEmpty())
    }

    @Test(timeout = 20_000) fun mockWebServerCarriesOpenSnapshotAndPush(): Unit = runBlocking {
        MockWebServer().use { server ->
            val listener = object : WebSocketListener() {
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = Json.parseToJsonElement(text).jsonObject
                    if (frame.string("type") != "open") return
                    val streamId = frame.string("streamId").orEmpty()
                    if (frame.string("endpoint") != WATCH_ENDPOINT ||
                        frame["payload"] != Json.parseToJsonElement("""{"args":{"request":{"key":"k","replayChunks":true}}}""")) {
                        webSocket.close(1008, "expected payload.args.request.key")
                        return
                    }
                    webSocket.send(buildJsonObject {
                        put("type", "item")
                        put("streamId", streamId)
                        putJsonObject("value") {
                            put("key", "k")
                            putJsonArray("events") { add(JsonPrimitive("snapshot")) }
                        }
                    }.toString())
                    webSocket.send(buildJsonObject {
                        put("type", "item")
                        put("streamId", streamId)
                        putJsonObject("value") {
                            put("op", "events")
                            put("key", "k")
                            putJsonArray("events") { add(buildJsonObject { put("type", "delta") }) }
                        }
                    }.toString())
                    webSocket.send(buildJsonObject {
                        put("type", "item")
                        put("streamId", streamId)
                        putJsonObject("value") {
                            put("op", "closed")
                            put("key", "k")
                            put("reason", "ended")
                        }
                    }.toString())
                }
            }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/api/remote.mux") {
                        return MockResponse().withWebSocketUpgrade(listener)
                    }
                    val body = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject
                    val agentRequest = body.jsonObject.getValue("payload").jsonObject
                        .getValue("args").jsonObject.getValue("request").jsonObject
                    val result = if (agentRequest.string("op") == "open") keyResult("k") else JsonObject(emptyMap())
                    val response = buildJsonObject {
                        put("type", "server-response")
                        put("rpcId", body.string("rpcId"))
                        putJsonObject("result") {
                            put("ok", true)
                            put("value", agentReply(result = result))
                        }
                    }
                    return MockResponse().setHeader("Content-Type", "application/json").setBody(response.toString())
                }
            }
            val carrier = HttpWsCarrier(server.url("/").toString())
            val channel = AgentSocketChannel(carrier)
            try {
                val events = async(start = CoroutineStart.UNDISPATCHED) {
                    channel.pushes.first { it is AgentPush.Events }
                }
                val closed = async(start = CoroutineStart.UNDISPATCHED) {
                    channel.pushes.first { it is AgentPush.Closed }
                }
                val snapshot = channel.request("open", buildJsonObject { put("backend", "agy") })
                assertEquals("k", snapshot?.jsonObject?.string("key"))
                assertEquals("delta", (events.await() as AgentPush.Events).events.single().getValue("type").jsonPrimitive.content)
                assertEquals("ended", (closed.await() as AgentPush.Closed).reason)
            } finally {
                channel.close()
                carrier.close()
            }
        }
    }

    private fun agentReply(result: JsonElement? = null, errorCode: String? = null, message: String = ""): JsonObject =
        buildJsonObject {
            if (errorCode == null) {
                put("ok", true)
                put("result", result ?: JsonNull)
            } else {
                put("ok", false)
                putJsonObject("error") {
                    put("code", errorCode)
                    put("message", message)
                }
            }
        }

    private fun keyResult(key: String): JsonObject = buildJsonObject { put("key", key) }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private class Call(
        val endpoint: String,
        val args: JsonObject,
        val timeout: Duration?,
        val op: String,
    )

    private class FakeCarrier : DshCarrier {
        override val kind = "fake"
        val calls = CopyOnWriteArrayList<Call>()
        val link = FakeMuxLink()
        var callHandler: suspend (String, JsonObject, Duration?) -> DshRpcResult = { _, _, _ ->
            DshRpcResult.Ok(JsonPrimitive("ok"))
        }

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val request = args.getValue("request") as? JsonObject
            val op = request?.get("op")?.let { it as? JsonPrimitive }?.content.orEmpty()
            calls.add(Call(endpoint, args, timeout, op))
            return callHandler(endpoint, args, timeout)
        }

        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = link
    }

    private class FakeMuxLink : DshMuxLink {
        data class Opened(val id: String, val endpoint: String, val payload: JsonObject)
        private val opened = LinkedBlockingQueue<Opened>()
        private val cancellations = CopyOnWriteArrayList<String>()
        private var onFrame: DshMuxFrameHandler? = null
        private var onLost: DshMuxLossHandler? = null
        val cancelled: List<String> get() = cancellations
        val openedCount: Int get() = opened.size

        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
            this.onFrame = onFrame
            this.onLost = onLost
        }

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            opened.add(Opened(streamId, endpoint, payload))
        }

        override fun sendItem(streamId: String, value: JsonElement?) = Unit
        override fun endUplink(streamId: String) = Unit
        override fun cancel(streamId: String) {
            cancellations.add(streamId)
        }

        val closed = CompletableDeferred<Unit>()
        override suspend fun close(code: Int, reason: String) {
            closed.complete(Unit)
        }

        fun awaitOpen(endpoint: String): Opened {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (System.nanoTime() < deadline) {
                val next = opened.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (next.endpoint == endpoint) return next
            }
            error("missing open for $endpoint")
        }

        fun emit(streamId: String, value: JsonObject) {
            onFrame!!.invoke(buildJsonObject {
                put("type", "item")
                put("streamId", streamId)
                put("value", value)
            })
        }

        fun fail() {
            onLost?.invoke(DshCarrierLostException("lost"), null)
        }
    }

    private companion object {
        const val CALL_ENDPOINT = "agentBackends/call"
        const val WATCH_ENDPOINT = "agentBackends/watch"
        const val IMAGE_ENDPOINT = "agentBackends/image"
    }
}
