package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HttpWsCarrierTest {
    @Test(timeout = 10_000)
    fun pluginConfigRetriesATruncatedReadOnceAndNeverRetriesARefusalWithABrokenBody(): Unit = runBlocking {
        MockWebServer().use { server ->
            // Keep a broken response on the bound route even when localhost also resolves to ::1.
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            fun broken(code: Int) = MockResponse().setResponseCode(code)
                .setHeader("Content-Type", "application/json").setBody("""{"entries":[],"error":{"code":"failed"}}""")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
            server.enqueue(broken(200))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("[]"))
            server.enqueue(broken(401))
            server.enqueue(broken(403))
            val carrier = HttpWsCarrier("http://127.0.0.1:${server.port}/", "dsh-auth-test=fixture")
            try {
                suspend fun read() = readWhenReady({ true }) { carrier.pluginConfig() }
                assertEquals(Json.parseToJsonElement("[]"), read())
                for (code in listOf(401, 403)) {
                    val failure = runCatching { read() }.exceptionOrNull()
                    assertEquals(code, (failure as? DshHttpException)?.statusCode)
                }
                assertEquals(4, server.requestCount)
                repeat(4) {
                    val request = server.takeRequest()
                    assertEquals("GET", request.method)
                    assertEquals("/dsh-go/v1/plugin-config", request.path)
                }
            } finally { carrier.close() }
        }
    }

    @Test(timeout = 15_000) fun voiceScribeRechecksTheLivePluginAndOnlyWritesTheChosenSetting(): Unit = runBlocking {
        MockWebServer().use { server ->
            var inventory = """{"entryId":"include:voice","moduleName":"dsh-voice-scribe","enabled":true,"fiberPhase":"active"}"""
            var active = true
            var loseAfterInventory = false
            var rejectInventory = false
            val replies = LinkedBlockingQueue<MockResponse>()
            fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody(body)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/site/api/pluginInventory/list") {
                        if (loseAfterInventory) active = false
                        val id = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject.string("rpcId")
                        if (rejectInventory) return json("""{"type":"server-response","rpcId":"$id","result":{"ok":false,"error":{"message":"PRIVATE"}}}""")
                        return json("""{"type":"server-response","rpcId":"$id","result":{"ok":true,"value":{"entries":[$inventory]}}}""")
                    }
                    return replies.poll() ?: MockResponse().setResponseCode(400)
                }
            }
            server.start()
            val url = server.url("/site/").toString()
            val id = "include:voice"
            val anonymous = HttpWsCarrier(url)
            try {
                assertTrue(runCatching { anonymous.voiceScribeSettings(id) { true } }.isFailure)
                assertEquals(0, server.requestCount)
            } finally { anonymous.close() }
            val carrier = HttpWsCarrier(url, "dsh-auth-test=fixture")
            try {
                assertTrue(runCatching { carrier.voiceScribeSettings(id, "a", "b") { true } }.isFailure)
                assertTrue(runCatching { carrier.voiceScribeSettings(id, polishPrompt = "x".repeat(8001)) { true } }.isFailure)
                assertEquals(0, server.requestCount)
                replies.add(json("""{"ok":true,"value":{"language":"en"}}"""))
                replies.add(json("""{"ok":true}"""))
                replies.add(json("""{"ok":true}"""))
                assertEquals(JsonPrimitive("en"), carrier.voiceScribeSettings(id) { active }?.get("language"))
                carrier.voiceScribeSettings(id, language = " zh ") { active }
                carrier.voiceScribeSettings(id, polishPrompt = "") { active }
                for (patch in listOf(
                    """{"action":"get-settings"}""",
                    """{"action":"set-settings","patch":{"language":"zh"}}""",
                    """{"action":"set-settings","patch":{"polishPrompt":""}}""",
                )) {
                    assertEquals("/site/api/pluginInventory/list", server.takeRequest().path)
                    val post = server.takeRequest()
                    assertEquals("/site/voice-input", post.path)
                    assertEquals("POST", post.method)
                    assertEquals("dsh-auth-test=fixture", post.getHeader("Cookie"))
                    assertEquals(patch, post.body.readUtf8())
                }
                for (bad in listOf(
                    MockResponse().setResponseCode(307).setHeader("Location", "/other"),
                    MockResponse().setHeader("Content-Type", "text/plain").setBody("""{"ok":true}"""),
                    json("""{"ok":false,"error":"PRIVATE"}"""),
                    json("""{"ok":true}""" + " ".repeat(256 * 1024)),
                )) {
                    val before = server.requestCount
                    replies.add(bad)
                    val error = runCatching { carrier.voiceScribeSettings(id, language = "en") { active } }.exceptionOrNull()
                    assertTrue(error is DshProtocolException)
                    assertTrue("PRIVATE" !in error?.message.orEmpty())
                    assertEquals(before + 2, server.requestCount)
                }
                val before = server.requestCount
                rejectInventory = true
                val rejected = runCatching { carrier.voiceScribeSettings(id, language = "zh") { active } }.exceptionOrNull()
                assertTrue(rejected is DshProtocolException)
                assertTrue("PRIVATE" !in rejected?.message.orEmpty())
                rejectInventory = false
                loseAfterInventory = true
                assertTrue(runCatching { carrier.voiceScribeSettings(id, language = "en") { active } }.isFailure)
                loseAfterInventory = false
                active = true
                inventory = inventory.replace("active", "unloading")
                assertTrue(runCatching { carrier.voiceScribeSettings(id) { active } }.exceptionOrNull() is VoiceScribeInactive)
                inventory = inventory.replace("unloading", "active").replace("dsh-voice-scribe", "another")
                assertTrue(runCatching { carrier.voiceScribeSettings(id) { active } }.exceptionOrNull() is VoiceScribeInactive)
                assertEquals(before + 4, server.requestCount)
            } finally { carrier.close() }
        }
    }

    @Test(timeout = 10_000) fun voiceScribeReadRetriesStartingAnd503WithoutRetryingWrites(): Unit = runBlocking {
        MockWebServer().use { server ->
            val id = "include:voice"
            var phase = "starting"
            var calls = 0
            fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody(body)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    calls++
                    if (request.path == "/site/api/pluginInventory/list") {
                        val rpcId = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject.string("rpcId")
                        val p = phase
                        if (calls == 1) phase = "active"
                        return json("""{"type":"server-response","rpcId":"$rpcId","result":{"ok":true,"value":{"entries":[{"entryId":"$id","moduleName":"dsh-voice-scribe","enabled":true,"fiberPhase":"$p"}]}}}""")
                    }
                    return when (calls) {
                        3 -> MockResponse().setResponseCode(503)
                        else -> json("""{"ok":true,"value":{"language":"zh"}}""")
                    }
                }
            }
            server.start()
            val carrier = HttpWsCarrier(server.url("/site/").toString(), "dsh-auth-test=fixture")
            try {
                val settings = withContext(HostReadDelay { }) {
                    readWhenReady({ true }) { carrier.voiceScribeSettings(id) { true } }
                }
                assertEquals(JsonPrimitive("zh"), settings?.get("language"))
                assertEquals(5, server.requestCount)
                // Write path must not retry a transient 503. (Next inventory call bumps calls to 2, POST hits 3 -> 503.)
                calls = 1
                val writeError = runCatching {
                    withContext(HostReadDelay { }) {
                        readWhenReady({ true }) { carrier.voiceScribeSettings(id, language = "en") { true } }
                    }
                }.exceptionOrNull()
                assertTrue(writeError is DshProtocolException)
                assertEquals(7, server.requestCount)
            } finally { carrier.close() }
        }
    }

    @Test(timeout = 10_000) fun pluginConfigUsesTheAuthenticatedBridgeAndNeverReplaysAnUpdate(): Unit = runBlocking {
        MockWebServer().use { server ->
            fun json(body: String) = MockResponse().addHeader("Content-Type", "application/json; charset=utf-8").setBody(body)
            val id = "mcp-server/docs?a#b"
            val detail = """{"v":1,"entryId":"$id","revision":"r1","schema":{},"value":{"toolLoading":"eager"}}"""
            val update = Json.parseToJsonElement(
                """{"revision":"r1","ops":[{"op":"set","path":["toolLoading"],"value":"on-demand"}]}"""
            ).jsonObject
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(json("""{"v":1,"entries":[{"entryId":"$id"}]}"""))
            server.enqueue(json(detail))
            server.enqueue(json(detail.replace(id, "other")))
            server.enqueue(json("""{"error":{"code":"conflict","message":"PRIVATE"}}""").setResponseCode(409))
            server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
            server.enqueue(json(detail.replace("eager", "on-demand")))
            val carrier = HttpWsCarrier(server.url("/mount/").toString(), "dsh-auth-demo=fixture", "localhost:3210")
            try {
                for (bad in listOf(".", "..", " ", "x\ny", "x".repeat(513))) {
                    assertTrue(runCatching { carrier.pluginConfig(bad) }.exceptionOrNull() is IllegalArgumentException)
                }
                assertNull(carrier.pluginConfig())
                assertEquals(Json.parseToJsonElement("""[{"entryId":"$id"}]"""), carrier.pluginConfig())
                assertEquals(Json.parseToJsonElement(detail), carrier.pluginConfig(id))
                assertTrue(runCatching { carrier.pluginConfig(id) }.exceptionOrNull() is DshProtocolException)
                val conflict = runCatching { carrier.pluginConfig(id, update) }.exceptionOrNull()
                assertEquals("plugin-config/conflict", (conflict as DshRemoteException).code)
                assertTrue("PRIVATE" !in conflict.message)
                assertTrue(runCatching { carrier.pluginConfig(id, update) }.exceptionOrNull() is DshHttpException)
                assertEquals(6, server.requestCount)
                assertEquals(Json.parseToJsonElement(detail.replace("eager", "on-demand")), carrier.pluginConfig(id, update))
                repeat(7) { index ->
                    val request = server.takeRequest()
                    assertEquals(if (index < 4) "GET" else "POST", request.method)
                    assertEquals("localhost:3210", request.getHeader("Host"))
                    assertEquals("dsh-auth-demo=fixture", request.getHeader("Cookie"))
                    assertNull(request.getHeader("Origin"))
                    assertEquals("/mount/dsh-go/v1/plugin-config" + if (index < 2) "" else "/mcp-server%2Fdocs%3Fa%23b", request.path)
                    if (index >= 4) assertEquals(update.toString(), request.body.readUtf8())
                }
            } finally { carrier.close() }
        }
    }

    @Test(timeout = 10_000) fun executionSocketRejectsForwardsOtherPortsAndUnsignedLogins(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val port = server.port
            val base = "http://127.0.0.1:$port/"
            val credential = "dsh-auth-$port=test"
            val local = HttpWsCarrier(base, credential)
            val forwarded = HttpWsCarrier(base, credential, "127.0.0.1:3080")
            val manual = HttpWsCarrier(base)
            try {
                for ((candidate, target) in listOf(local to port + 1, forwarded to port, manual to port)) {
                    val error = runCatching { candidate.withExecHostChannel(target, { true }) { fail() } }.exceptionOrNull()
                    assertTrue(error is IllegalArgumentException)
                }
                assertTrue(runCatching { local.withExecHostChannel(port, { false }) { fail() } }
                    .exceptionOrNull() is DshClosedException)
                assertEquals(0, server.requestCount)
                server.enqueue(MockResponse().setResponseCode(403))
                val failed = runCatching { local.withExecHostChannel(port, { true }) { it.receive() } }.exceptionOrNull()
                assertEquals(403, (failed as DshHttpException).statusCode)
                val upgrade = server.takeRequest()
                assertEquals("/dsh-go/v1/exec-hosts/channel", upgrade.path)
                assertEquals(credential, upgrade.getHeader("Cookie"))
                assertNull(upgrade.getHeader("Origin"))
                assertEquals(1, server.requestCount)
            } finally {
                local.close()
                forwarded.close()
                manual.close()
            }
        }
    }

    @Test fun permanentDeletionChecksTheBridgeAndNeverReplaysAnInconclusiveWrite(): Unit = runBlocking {
        MockWebServer().use { server ->
            fun json(body: String) = MockResponse().addHeader("Content-Type", "application/json; charset=utf-8").setBody(body)
            val probe = """{"version":1,"supported":true}"""
            server.enqueue(MockResponse().addHeader("Content-Type", "text/html").setBody(probe))
            server.enqueue(json(probe))
            server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
            server.enqueue(json("""{"deleted":true,"sessionId":"other"}"""))
            server.enqueue(json("""{"deleted":true,"sessionId":"s"}"""))
            val carrier = HttpWsCarrier(server.url("/mount/").toString(), "dsh-auth-demo=fixture")
            try {
                assertEquals(false, carrier.supportsSessionDeletion())
                assertTrue(carrier.supportsSessionDeletion())
                assertTrue(runCatching { carrier.deleteSessionPermanently("a\nb") }.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching { carrier.deleteSessionPermanently("s") }.exceptionOrNull() is DshHttpException)
                assertEquals(3, server.requestCount)
                assertTrue(runCatching { carrier.deleteSessionPermanently("s") }.exceptionOrNull() is DshProtocolException)
                carrier.deleteSessionPermanently("s")
                repeat(2) {
                    val request = server.takeRequest()
                    assertEquals("GET", request.method)
                    assertEquals("/mount/dsh-go/v1/sessions/deletion", request.path)
                }
                repeat(3) {
                    val request = server.takeRequest()
                    assertEquals("POST", request.method)
                    assertEquals("dsh-auth-demo=fixture", request.getHeader("Cookie"))
                    assertEquals("/mount/dsh-go/v1/sessions/delete", request.path)
                    assertEquals("""{"sessionId":"s"}""", request.body.readUtf8())
                }
            } finally { carrier.close() }
        }
    }

    @Test fun botStreamPreservesMultilineEventsSkipsHeartbeatsAndRejectsRedirects(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(": ping\r\n\r\nevent: stream\ndata: {\"attemptId\":\"a\",\n" +
                "data: \"text\":\"片段\"}\n\ndata: {\"item\":{}}\n\nevent: stream\ndata: {}\n"))
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/bad"))
            val carrier = HttpWsCarrier(server.url("/mount/").toString(), "dsh-auth-demo=fixture", "localhost:3210")
            try {
                val events = mutableListOf<Pair<String, JsonObject>>()
                carrier.watchBotEvents { kind, data -> events.add(kind to data) }
                assertEquals(listOf("stream", "message"), events.map { it.first })
                assertEquals(JsonPrimitive("片段"), events.first().second["text"])
                val request = server.takeRequest()
                assertEquals("/mount/api/bot/feed", request.path)
                assertEquals("text/event-stream", request.getHeader("Accept"))
                assertEquals("dsh-auth-demo=fixture", request.getHeader("Cookie"))
                val error = runCatching { carrier.watchBots {} }.exceptionOrNull()
                assertEquals(302, (error as? DshHttpException)?.statusCode)
                assertEquals(2, server.requestCount)
            } finally { carrier.close() }
        }
    }

    @Test fun sessionZipUsesTheAuthenticatedMountAndNeverFollowsRedirects(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ZIP"))
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/elsewhere"))
            server.enqueue(MockResponse().setResponseCode(404).setBody("missing"))
            val carrier = HttpWsCarrier(server.url("/mount/").toString(), "dsh-auth-demo=fixture", "localhost:3210")
            try {
                val bytes = java.io.ByteArrayOutputStream()
                carrier.exportSessionLog("a/b&c", bytes)
                val first = server.takeRequest()
                assertEquals("GET", first.method)
                assertEquals("/mount/api/session.export", first.requestUrl?.encodedPath)
                assertEquals("a/b&c", first.requestUrl?.queryParameter("sessionId"))
                assertEquals("true", first.requestUrl?.queryParameter("includeDescendants"))
                assertEquals("dsh-auth-demo=fixture", first.getHeader("Cookie"))
                assertEquals("localhost:3210", first.getHeader("Host"))
                for (status in listOf(302, 404)) {
                    val error = runCatching { carrier.exportSessionLog("x", bytes) }.exceptionOrNull()
                    assertEquals(status, (error as? DshHttpException)?.statusCode)
                }
                assertEquals("ZIP", bytes.toString("UTF-8"))
                assertEquals(3, server.requestCount)
            } finally { carrier.close() }
        }
    }

    @Test fun releaseDiscoveryUsesTheLoginMountAndOnlyTrustsTheFirstBootGraph(): Unit = runBlocking {
        val graph = """{"entries":[{"id":"quoted \" } ["}],"release":{"version":"0.2.3-alpha.4"}}"""
        val boot = """<script>globalThis["__DSH_BOOT__"] = $graph;</script>"""
        assertEquals("0.2.3-alpha.4", WebBoot.release("self.__DSH_BOOT__ = {};" + boot)?.content)
        assertEquals("0.2.3-alpha.4", WebBoot.release("window ['__DSH_BOOT__'] = $graph")?.content)
        assertNull(WebBoot.release("""window.__DSH_BOOT__={"entries":[]};$boot"""))
        assertNull(WebBoot.release("""window.__DSH_BOOT__={"release":{"version":"bad"}}"""))
        assertNull(WebBoot.release("self.__DSH_BOOT__=getData()"))
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(boot))
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/other"))
            server.enqueue(MockResponse().setResponseCode(401).setBody(boot))
            server.enqueue(MockResponse().setBody(boot + " ".repeat(WebBoot.MAX_BYTES)))
            val carrier = HttpWsCarrier(server.url("/tenant").toString(), "dsh-auth-test=token", "localhost:3232")
            try {
                assertEquals("0.2.3-alpha.4", carrier.sessionRelease())
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("/tenant/", request.path)
                assertEquals("dsh-auth-test=token", request.getHeader("Cookie"))
                assertEquals("localhost:3232", request.getHeader("Host"))
                repeat(3) { assertNull(carrier.sessionRelease()) }
            } finally { carrier.close() }
            assertNull(carrier.sessionRelease())
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun timelineUsesThePluginMountAndChecksReceiptBeforeDispatch(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject
                    val id = body.string("rpcId")
                    val action = body["payload"]!!.jsonObject.string("action")
                    val receipt = buildJsonObject {
                        put("type", "server-response")
                        put("rpcId", if (action == "annotate") "stale" else id)
                        putJsonObject("result") {
                            put("ok", true)
                            putJsonObject("value") { put("action", "control") }
                        }
                    }
                    return MockResponse().setBody(receipt.toString())
                }
            }
            val carrier = HttpWsCarrier(server.url("/dsh/").toString(), "dsh-auth-test=token")
            try {
                fun edit(action: String) = buildJsonObject {
                    put("sessionId", "session-1")
                    put("action", action)
                }
                val control = edit("control")
                assertEquals("control", carrier.timelineEdit(control)?.string("action"))
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertEquals("/dsh/timeline/edit", request.path)
                assertEquals("dsh-auth-test=token", request.getHeader("Cookie"))
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                assertEquals("client-request", body.string("type"))
                assertEquals("edit", body.string("method"))
                assertEquals(control, body["payload"])
                for (action in listOf("priority", "annotate")) {
                    val error = runCatching { carrier.timelineEdit(edit(action)) }.exceptionOrNull()
                    assertTrue(error is DshProtocolException)
                    assertTrue(error!!.message.orEmpty().contains(if (action == "priority") "action" else "rpcId"))
                }
                assertEquals(3, server.requestCount)
            } finally { carrier.close() }
        }
    }

    @Test fun timelineMissingPluginIsDistinctFromAuthAndAmbiguousWriteFailures(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(404))
            val carrier = HttpWsCarrier(server.url("/").toString())
            val payload = buildJsonObject { put("sessionId", "s"); put("action", "delivery") }
            try {
                assertNull(carrier.timelineEdit(payload))
                for (status in listOf(401, 503)) {
                    val error = runCatching { carrier.timelineEdit(payload) }.exceptionOrNull()
                    assertEquals(status, (error as? DshHttpException)?.statusCode)
                }
            } finally { carrier.close() }
            assertTrue(runCatching { carrier.timelineEdit(payload) }.isFailure)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun unaryCallUsesDshEnvelopeAndHeaders() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject
                    val rpcId = body.string("rpcId")
                    val response = buildJsonObject {
                        put("type", "server-response")
                        put("rpcId", rpcId)
                        putJsonObject("result") {
                            put("ok", true)
                            put("value", buildJsonObject { put("accepted", true) })
                        }
                    }
                    return MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody(response.toString())
                }
            }
            val carrier = HttpWsCarrier(
                server.url("/mount/").toString(),
                cookie = "dsh-auth-test=token",
            )
            try {
                val result = carrier.call("session/list", buildJsonObject {
                    put("_request", buildJsonObject { put("limit", 1) })
                })
                assertTrue(result is DshRpcResult.Ok)
                assertEquals(true, (result as DshRpcResult.Ok).value?.jsonObject?.get("accepted")?.jsonPrimitive?.boolean)

                val request = server.takeRequest(5, TimeUnit.SECONDS)!!
                assertEquals("/mount/api/session/list", request.path)
                assertEquals("dsh-auth-test=token", request.getHeader("Cookie"))
                assertNull(request.getHeader("Origin"))
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                assertEquals("client-request", body.string("type"))
                assertEquals("session/list", body.string("method"))
                assertEquals("1", body["payload"]!!.jsonObject["args"]!!.jsonObject["_request"]
                    ?.jsonObject?.get("limit")?.jsonPrimitive?.content)
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun hostErrorIsReturnedWithoutThrowing() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""
                {"type":"server-response","rpcId":"invalid-request","result":{"ok":false,
                 "error":{"code":"gateway/arguments-invalid","message":"bad args",
                          "details":{"retryable":false}}}}
            """.trimIndent()))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                val result = carrier.call("session/list")
                assertTrue(result is DshRpcResult.Error)
                val error = (result as DshRpcResult.Error).error
                assertEquals("gateway/arguments-invalid", error.code)
                assertEquals("bad args", error.message)
                assertEquals(false, error.details?.get("retryable")?.jsonPrimitive?.boolean)
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun perCallTimeoutOverridesClientDefault() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse()
                .setBodyDelay(300, TimeUnit.MILLISECONDS)
                .setBody("""
                    {"type":"server-response","rpcId":"invalid-request","result":{"ok":false,
                     "error":{"code":"test/delayed","message":"delayed"}}}
                """.trimIndent()))
            val carrier = HttpWsCarrier(server.url("/").toString(), callTimeout = 50.milliseconds)
            try {
                val result = carrier.call("session/list", timeout = 3.seconds)
                assertTrue(result is DshRpcResult.Error)
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun http401IsATypedCarrierFailure() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                carrier.call("session/list")
                fail("expected DshHttpException")
            } catch (expected: DshHttpException) {
                assertEquals(401, expected.statusCode)
                assertEquals("unauthorized", expected.body)
            } finally {
                carrier.close()
            }
        }
    }

    @Test(timeout = 30_000) fun directoryRequiresSignInOnlyForHttpAuthenticationFailures(): Unit = runBlocking {
        MockWebServer().use { server ->
            val carrier = HttpWsCarrier(server.url("/").toString())
            val directory = SessionDirectory.from(carrier)
            try {
                val statuses = listOf(401, 403, 404, 429, 503)
                for (status in statuses) {
                    server.enqueue(MockResponse().setResponseCode(status).setBody("401 unauthorized"))
                    try {
                        directory.listSessions()
                        fail("expected HTTP $status")
                    } catch (failure: DshHttpException) {
                        assertEquals(status, failure.statusCode)
                        assertEquals(status == 401 || status == 403, failure.requiresSignIn)
                    }
                }
                assertEquals(statuses.size, server.requestCount)
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun redirectsAreNotFollowed() = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { secondary ->
                primary.enqueue(MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", secondary.url("/api/session/list").toString()))
                val carrier = HttpWsCarrier(primary.url("/").toString())
                try {
                    carrier.call("session/list")
                    fail("expected DshHttpException")
                } catch (expected: DshHttpException) {
                    assertEquals(302, expected.statusCode)
                } finally {
                    carrier.close()
                }
                assertEquals(0, secondary.requestCount)
            }
        }
    }

    @Test fun forwardedHostIsPreservedAndUnavailableWritesAreNotReplayed() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(500))
            val carrier = HttpWsCarrier(server.url("/mount").toString(), hostHeader = "host.example:8080")
            try {
                carrier.call("session/send")
                fail("expected service unavailable")
            } catch (error: DshHttpException) {
                assertEquals(503, error.statusCode)
                assertEquals(1, server.requestCount)
                val sent = server.takeRequest(5, TimeUnit.SECONDS)!!
                assertEquals("host.example:8080", sent.getHeader("Host"))
                assertEquals("/mount/api/session/send", sent.path)
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun rpcIdMismatchIsAProtocolFailure() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""
                {"type":"server-response","rpcId":"wrong","result":{"ok":true,"value":null}}
            """.trimIndent()))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                carrier.call("session/list")
                fail("expected DshProtocolException")
            } catch (_: DshProtocolException) {
                // Expected.
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun stringOkIsAProtocolFailure() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""
                {"type":"server-response","rpcId":"wrong","result":{"ok":"true","value":null}}
            """.trimIndent()))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                carrier.call("session/list")
                fail("expected DshProtocolException")
            } catch (_: DshProtocolException) {
                // Expected.
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun webSocketBuffersEarlyFramesAndSendsUplink() = runBlocking {
        MockWebServer().use { server ->
            val outbound = LinkedBlockingQueue<JsonObject>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"type":"item","streamId":"s1","value":{"n":1}}""")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    outbound.add(Json.parseToJsonElement(text).jsonObject)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }
            }))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                val link = carrier.openLink()
                val inbound = LinkedBlockingQueue<JsonObject>()
                val losses = LinkedBlockingQueue<Pair<DshCarrierLostException, Throwable?>>()
                link.start({ inbound.add(it) }, { failure, cause -> losses.add(failure to cause) })

                val early = inbound.poll(5, TimeUnit.SECONDS)!!
                assertEquals("item", early.string("type"))
                assertEquals("s1", early.string("streamId"))
                assertEquals(1, early["value"]!!.jsonObject["n"]!!.jsonPrimitive.content.toInt())

                link.open("s1", "session/follow", buildJsonObject {
                    put("args", buildJsonObject { put("sessionId", "s1") })
                })
                link.sendItem("s1", JsonPrimitive("uplink"))
                link.endUplink("s1")
                link.cancel("s1")

                val open = outbound.poll(5, TimeUnit.SECONDS)!!
                assertEquals("open", open.string("type"))
                assertEquals("session/follow", open.string("endpoint"))
                assertEquals("item", outbound.poll(5, TimeUnit.SECONDS)!!.string("type"))
                assertEquals("end", outbound.poll(5, TimeUnit.SECONDS)!!.string("type"))
                assertEquals("cancel", outbound.poll(5, TimeUnit.SECONDS)!!.string("type"))
                assertTrue(losses.isEmpty())
                link.close(1000, "done")
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun binaryFrameReportsProtocolLossOnce() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("not-json".encodeUtf8())
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }
            }))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                val link = carrier.openLink()
                val losses = LinkedBlockingQueue<Pair<DshCarrierLostException, Throwable?>>()
                link.start({}, { failure, cause -> losses.add(failure to cause) })
                val loss = losses.poll(5, TimeUnit.SECONDS)!!
                assertTrue(loss.second is DshProtocolException)
                assertNull(losses.poll(200, TimeUnit.MILLISECONDS))
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun webSocketHandshake401IsTyped() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                carrier.openLink()
                fail("expected DshHttpException")
            } catch (expected: DshHttpException) {
                assertEquals(401, expected.statusCode)
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun carrierCloseClosesOpenLinkWithoutReportingLoss() = runBlocking {
        MockWebServer().use { server ->
            val closeCodes = LinkedBlockingQueue<Int>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    closeCodes.add(code)
                    webSocket.close(code, reason)
                }
            }))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                val link = carrier.openLink()
                val losses = LinkedBlockingQueue<Pair<DshCarrierLostException, Throwable?>>()
                link.start({}, { failure, cause -> losses.add(failure to cause) })
                carrier.close()
                assertEquals(1001, closeCodes.poll(5, TimeUnit.SECONDS)!!.toInt())
                assertNull(losses.poll(200, TimeUnit.MILLISECONDS))
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun serverCloseIsAcknowledgedAndReportedOnce() = runBlocking {
        MockWebServer().use { server ->
            val peerCloseCodes = LinkedBlockingQueue<Int>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.close(1000, "server done")
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    peerCloseCodes.add(code)
                    webSocket.close(code, reason)
                }
            }))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                val link = carrier.openLink()
                val losses = LinkedBlockingQueue<Pair<DshCarrierLostException, Throwable?>>()
                link.start({}, { failure, cause -> losses.add(failure to cause) })
                val loss = losses.poll(5, TimeUnit.SECONDS)!!
                assertTrue(loss.first.message!!.contains("server done"))
                assertEquals(1000, peerCloseCodes.poll(5, TimeUnit.SECONDS)!!.toInt())
                assertNull(losses.poll(200, TimeUnit.MILLISECONDS))
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun invalidEndpointNeverReachesTheNetwork() = runBlocking {
        MockWebServer().use { server ->
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                try {
                    carrier.call("../session/list")
                    fail("expected IllegalArgumentException")
                } catch (_: IllegalArgumentException) {
                    // Expected.
                }
                assertEquals(0, server.requestCount)
            } finally {
                carrier.close()
            }
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull
}
