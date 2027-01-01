package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.io.EOFException
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SessionDirectoryTest {
    @Test fun startupBackoffIsBoundedAndChecksOwnershipAfterEveryPause() {
        val waits = mutableListOf<Long>()
        runBlocking(HostReadDelay { waits.add(it) }) {
            var calls = 0
            val failure = runCatching {
                readWhenReady({ true }) {
                    readWhenReady<Unit>({ true }) {
                        if (++calls == 1) throw DshTransportException("connect", java.net.ConnectException())
                        throw DshHttpException(503, "starting")
                    }
                }
            }.exceptionOrNull()
            assertTrue(failure is DshHttpException)
            assertEquals(5, calls)
            assertEquals(listOf(250L, 750L, 1_500L, 2_500L), waits)
        }
        var current = true
        runBlocking(HostReadDelay { current = false }) {
            var calls = 0
            val failure = runCatching {
                readWhenReady<Unit>({ current }) {
                    calls++
                    throw DshRemoteException("gateway/not-ready", "starting")
                }
            }.exceptionOrNull()
            assertTrue(failure is DshClosedException)
            assertEquals(1, calls)
        }
    }

    @Test fun startupNeverWaitsForPermanentFailures(): Unit = runBlocking(HostReadDelay { fail("unexpected wait") }) {
        for (error in listOf(
            DshClosedException(), DshCarrierRefusedException("unsupported", "denied"),
            DshHttpException(401, "login"), DshHttpException(403, "denied"), DshHttpException(404, "absent"),
            DshRemoteException("gateway/lookup-not-found", "absent"),
            DshRemoteException("gateway/method-not-found", "absent"),
            DshRemoteException("METHOD_NOT_ALLOWED", "denied"),
            DshTransportException("wrapped", DshClosedException()),
            DshTransportException("wrapped", DshHttpException(403, "denied")),
        )) {
            var calls = 0
            val failure = runCatching { readWhenReady<Unit>({ true }) { calls++; throw error } }.exceptionOrNull()
            assertEquals(error.javaClass, failure?.javaClass)
            assertEquals(1, calls)
        }
    }

    @Test(timeout = 5_000) fun streamedSearchContinuesWithAllSeenIdsAndRejectsRepeatedPages(): Unit = runBlocking {
        val carrier = WorkspaceFeedTest.FakeCarrier()
        val first = async { carrier.searchSessionWindow("needle") }
        val link = carrier.awaitLink()
        val open = link.awaitOpen()
        assertEquals("session/searchStream", open.endpoint)
        assertEquals(Json.parseToJsonElement("""{"args":{"request":{"query":"needle","archived":"include"}}}"""), open.payload)
        val hits = Json.parseToJsonElement("""{"type":"matches","items":[{"sessionId":"a"},{"sessionId":"b"}]}""")
        link.item(open.streamId, hits)
        link.item(open.streamId, hits)
        val done = Json.parseToJsonElement("""{"type":"done","hasMore":true}""")
        link.item(open.streamId, done)
        val page = first.await()
        assertEquals(listOf("a", "b"), page.items.map { it.sessionId })
        assertTrue(page.canLoadMore)
        assertEquals(listOf(open.streamId), link.cancelled)
        val next = async { carrier.searchSessionWindow("needle", page.items.map { it.sessionId }) }
        val second = carrier.awaitLink()
        val continuation = second.awaitOpen()
        assertEquals(Json.parseToJsonElement("""{"args":{"request":{"query":"needle","archived":"include",
            "continuation":true,"expanded":true,"seen":["a","b"]}}}"""), continuation.payload)
        second.item(continuation.streamId, hits)
        second.item(continuation.streamId, done)
        assertEquals(SessionSearchPage(emptyList(), false), next.await())
        assertEquals(0, carrier.calls)
    }

    @Test(timeout = 5_000) fun missingDoneIsNotAnEmptyResultAndNeverFallsBackToTheFirstPage(): Unit = runBlocking {
        val carrier = WorkspaceFeedTest.FakeCarrier()
        val request = async { runCatching { carrier.searchSessionWindow("needle", listOf("a")) }.exceptionOrNull() }
        val link = carrier.awaitLink()
        link.end(link.awaitOpen().streamId)
        assertTrue(request.await() is DshProtocolException)
        assertEquals(0, carrier.calls)
    }

    private data class RecordedCall(val endpoint: String, val args: JsonObject)

    private class FakeRpc(
        private val handler: suspend (String, JsonObject) -> JsonElement? = { _, _ -> JsonNull },
    ) : SessionRpc {
        val calls = mutableListOf<RecordedCall>()
        val endpoints: List<String> get() = calls.map { it.endpoint }

        override suspend fun call(endpoint: String, args: JsonObject): JsonElement? {
            calls.add(RecordedCall(endpoint, args))
            return handler(endpoint, args)
        }
    }

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    private fun requestArgs(vararg pairs: Pair<String, JsonElement>): JsonObject = buildJsonObject {
        putJsonObject("request") {
            for ((key, value) in pairs) put(key, value)
        }
    }

    @Test
    fun listSessionsSendsExactRequestAndParsesRows(): Unit = runBlocking {
        val response = json(
            """
            {
              "items": [
                {
                  "sessionId": "session-1",
                  "updatedAt": 1792696241905,
                  "running": false,
                  "blank": true,
                  "agentAvailable": true,
                  "cwd": "/tmp/dsh-home/ws",
                  "parentSessionId": "session-parent",
                  "origin": "subagent",
                  "customFutureField": {"keep": true},
                  "projections": {
                    "kind": "sequenced",
                    "asOfSeq": 2,
                    "values": {
                      "title": "Project session",
                      "agentPreset": "standard",
                      "conversationContinuation": 7,
                      "permissions": {"currentValue": "workspace-write"},
                      "modelSelection": {
                        "lastUsed": {"provider": "old-provider", "model": "old-model"},
                        "next": {"provider": "provider", "model": "model", "reasoningEffort": "high"}
                      },
                      "sessionListMetadata": {"blank": false},
                      "tokenUsage": {"outputTokens": 3},
                      "imageLimits": {"maxImagesPerMessage": 20}
                    }
                  }
                }
              ]
            }
            """.trimIndent(),
        )
        val rpc = FakeRpc { _, _ -> response }
        val directory = SessionDirectory(rpc)

        val rows = directory.listSessions()

        assertEquals(listOf("session/list"), rpc.endpoints)
        assertEquals(
            buildJsonObject {
                putJsonObject("_request") {}
            },
            rpc.calls.single().args,
        )
        assertEquals(1, rows.size)
        val row = rows.single()
        assertEquals("session-1", row.sessionId)
        assertEquals(Instant.ofEpochMilli(1792696241905L), row.updatedAt)
        assertFalse(row.running)
        assertTrue(row.blank)
        assertTrue(row.agentAvailable)
        assertEquals("/tmp/dsh-home/ws", row.cwd)
        assertEquals("session-parent", row.parentSessionId)
        assertEquals("subagent", row.origin)
        assertTrue(row.isSubagent)
        assertEquals("Project session", row.title)
        assertEquals("sequenced", row.projectionsKind)
        assertEquals("sequenced", row.projections.kind)
        assertEquals(2, row.projections.asOfSeq)
        assertEquals("standard", row.projections.agentPreset)
        assertEquals("workspace-write", row.projections.permissionPreset)
        assertEquals(7, row.projections.conversationContinuation)
        assertEquals(false, row.projections.blank)
        assertEquals("model", row.projections.nextModel?.model)
        assertEquals("high", row.projections.nextModel?.reasoningEffort)
        assertEquals("old-model", row.projections.lastUsedModel?.model)
        assertEquals(3, row.projections.tokenUsage?.get("outputTokens")?.toString()?.toInt())
        assertEquals(20, row.projections.imageLimits?.get("maxImagesPerMessage")?.toString()?.toInt())
        assertEquals(true, row.raw["customFutureField"]?.toString()?.contains("keep"))
    }

    @Test
    fun createSessionOmitsAbsentFieldsAndSendsAllPresentFieldsExactly(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ ->
            json("""{"sessionId":"session-created","agentPreset":"standard"}""")
        }
        val directory = SessionDirectory(rpc)

        val bare = directory.createSession()
        assertEquals("session-created", bare.sessionId)
        assertEquals("standard", bare.agentPreset)
        assertEquals(requestArgs(), rpc.calls[0].args)

        directory.createSession(
            cwd = "/tmp/project",
            workspaceId = "workspace-1",
            agentPreset = "reviewer",
            sessionId = "session-existing",
        )
        assertEquals(
            requestArgs(
                "workspaceId" to kotlinx.serialization.json.JsonPrimitive("workspace-1"),
                "cwd" to kotlinx.serialization.json.JsonPrimitive("/tmp/project"),
                "sessionId" to kotlinx.serialization.json.JsonPrimitive("session-existing"),
                "agentPreset" to kotlinx.serialization.json.JsonPrimitive("reviewer"),
            ),
            rpc.calls[1].args,
        )
        assertEquals(listOf("session/create", "session/create"), rpc.endpoints)
    }

    @Test
    fun archiveAndUnarchiveSendExactRequestsAndReturnCompleteSets(): Unit = runBlocking {
        val rpc = FakeRpc { endpoint, _ ->
            when (endpoint) {
                "workspace/archiveSession" -> json("""{"archivedSessionIds":["s2","s1"]}""")
                "workspace/unarchiveSession" -> json("""{"archivedSessionIds":["s2"]}""")
                else -> throw AssertionError("unexpected endpoint $endpoint")
            }
        }
        val directory = SessionDirectory(rpc)

        assertEquals(listOf("s2", "s1"), directory.archiveSession("s1", stopActivity = true))
        assertEquals(
            requestArgs(
                "sessionId" to kotlinx.serialization.json.JsonPrimitive("s1"),
                "stopActivity" to kotlinx.serialization.json.JsonPrimitive(true),
            ),
            rpc.calls[0].args,
        )

        assertEquals(listOf("s2"), directory.unarchiveSession("s1"))
        assertEquals(
            requestArgs("sessionId" to kotlinx.serialization.json.JsonPrimitive("s1")),
            rpc.calls[1].args,
        )
        assertEquals(listOf("workspace/archiveSession", "workspace/unarchiveSession"), rpc.endpoints)
    }

    @Test
    fun archiveOmissionAndSetParsingKeepDartWireShape(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ -> json("""{"archivedSessionIds":[]}""") }
        val directory = SessionDirectory(rpc)

        assertEquals(emptyList<String>(), directory.archiveSession("s1"))

        assertEquals(
            requestArgs("sessionId" to kotlinx.serialization.json.JsonPrimitive("s1")),
            rpc.calls.single().args,
        )
    }

    @Test
    fun archiveStopActivityFalseIsExplicitlySent(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ -> json("""{"archivedSessionIds":["s1"]}""") }
        val directory = SessionDirectory(rpc)

        assertEquals(listOf("s1"), directory.archiveSession("s1", stopActivity = false))

        assertEquals(
            requestArgs(
                "sessionId" to kotlinx.serialization.json.JsonPrimitive("s1"),
                "stopActivity" to kotlinx.serialization.json.JsonPrimitive(false),
            ),
            rpc.calls.single().args,
        )
    }

    @Test
    fun renameSessionSendsExactRequestAndUsesReturnedOrRequestedTitle(): Unit = runBlocking {
        val responses = ArrayDeque(
            listOf(
                json("""{"title":"normalized title"}"""),
                json("""{}"""),
            ),
        )
        val rpc = FakeRpc { _, _ -> responses.removeFirst() }
        val directory = SessionDirectory(rpc)

        assertEquals("normalized title", directory.renameSession("s1", "requested"))
        assertEquals(
            requestArgs(
                "sessionId" to kotlinx.serialization.json.JsonPrimitive("s1"),
                "title" to kotlinx.serialization.json.JsonPrimitive("requested"),
            ),
            rpc.calls[0].args,
        )
        assertEquals("fallback", directory.renameSession("s1", "fallback"))
        assertEquals(listOf("session/rename", "session/rename"), rpc.endpoints)
    }

    @Test
    fun sessionSearchSendsExactQueryAndParsesRankedHits(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ ->
            json(
                """
                {
                  "items": [
                    {"sessionId": "s-best", "snippet": "best match"},
                    {"sessionId": "s-next", "snippet": "next match"}
                  ],
                  "hasMore": true
                }
                """.trimIndent(),
            )
        }
        val directory = SessionDirectory(rpc)

        val page = directory.searchSessionsPage("needle")
        assertTrue(page.hasMore)
        assertEquals(2, page.items.size)
        assertEquals("s-best", page.items[0].sessionId)
        assertEquals("best match", page.items[0].snippet)
        assertEquals("s-next", page.items[1].sessionId)
        assertEquals(
            requestArgs("query" to kotlinx.serialization.json.JsonPrimitive("needle")),
            rpc.calls[0].args,
        )

        val hits = directory.searchSessions("needle")
        assertEquals(page.items, hits)
        assertEquals(listOf("session/search", "session/search"), rpc.endpoints)
    }

    @Test
    fun projectionsReadbackParsesEffectiveModelAndUnknownSessionIsNull(): Unit = runBlocking {
        val projectionResponse = json(
            """
            {
              "asOfSeq": 4,
              "values": {
                "title": "readback",
                "modelSelection": {
                  "lastUsed": {"provider": "p-last", "model": "m-last"},
                  "next": null
                },
                "sessionListMetadata": {"blank": false}
              }
            }
            """.trimIndent(),
        )
        var calls = 0
        val rpc = FakeRpc { _, _ ->
            calls++
            if (calls == 1) projectionResponse else null
        }
        val directory = SessionDirectory(rpc)

        val projections = directory.projections("session-1")!!
        assertEquals("readback", projections.title)
        assertEquals("m-last", projections.nextModel?.model)
        assertEquals("p-last", projections.nextModel?.provider)
        assertNull(directory.projections("missing"))
        assertEquals(2, rpc.calls.size)
        assertEquals(
            requestArgs("sessionId" to kotlinx.serialization.json.JsonPrimitive("session-1")),
            rpc.calls[0].args,
        )
        assertEquals(
            requestArgs("sessionId" to kotlinx.serialization.json.JsonPrimitive("missing")),
            rpc.calls[1].args,
        )
    }

    @Test
    fun readModelSelectionUsesProjectionsEndpointWithoutInventingReadback(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ ->
            json(
                """
                {"asOfSeq": 9, "values": {"modelSelection": {
                  "lastUsed": {"provider": "p", "model": "m", "reasoningEffort": "low"}
                }}}
                """.trimIndent(),
            )
        }
        val directory = SessionDirectory(rpc)

        val selection = directory.readModelSelection("session-1")

        assertEquals("p", selection?.provider)
        assertEquals("m", selection?.model)
        assertEquals("low", selection?.reasoningEffort)
        assertEquals(listOf("session/projections"), rpc.endpoints)
        assertEquals(
            requestArgs("sessionId" to kotlinx.serialization.json.JsonPrimitive("session-1")),
            rpc.calls.single().args,
        )
    }

    @Test fun auxiliaryCatalogDistinguishesOlderHostsAndRejectsUnrelatedSettingsTargets() {
        assertEquals(null, ModelCatalog.fromJson(json("{}")).auxiliarySlots)
        val catalog = ModelCatalog.fromJson(json("""{"auxiliaryAutomatic":"primary","auxiliarySlots":[
            {"id":"title","settingsNs":"auxiliary-model-title","notice":"sessionLog","defaultEffort":"lowest"},
            {"id":"other","settingsNs":"agent-team"}]}"""))
        assertEquals(true, catalog.auxiliaryUsesPrimary)
        assertEquals("auxiliary", catalog.auxiliarySlots?.single()?.defaultModel)
        assertEquals("lowest", catalog.auxiliarySlots?.single()?.defaultEffort)
        assertEquals("sessionLog", catalog.auxiliarySlots?.single()?.notice)
    }

    @Test
    fun listModelsUsesCurrentCatalogEndpointAndParsesCatalog(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ ->
            json(
                """
                {
                  "default": {"provider": "deepseek-official", "model": "deepseek-flash"},
                  "routableProviders": ["deepseek-official", "pi-ai"],
                  "groups": [
                    {
                      "id": "deepseek-official",
                      "name": "DeepSeek",
                      "models": [
                        {
                          "id": "deepseek-flash",
                          "name": "DeepSeek Flash",
                          "description": "fast",
                          "reasoning": {
                            "efforts": [
                              {"id": "off", "name": "Off", "description": "no reasoning"},
                              {"id": "high", "name": "High"}
                            ],
                            "minimum": {"effort": "low", "maxTokens": 4096, "adaptive": true},
                            "defaultEffort": "high"
                          }
                        },
                        {"id": "deepseek-v4-pro", "name": "DeepSeek Pro"}
                      ]
                    }
                  ],
                  "failures": [
                    {"id": "pi-ai", "name": "Pi AI", "message": "missing key"}
                  ]
                }
                """.trimIndent(),
            )
        }
        val directory = SessionDirectory(rpc)

        val catalog = directory.listModels()

        assertEquals(listOf("models/catalog"), rpc.endpoints)
        assertEquals(JsonObject(emptyMap()), rpc.calls.single().args)
        assertEquals("deepseek-official", catalog.defaultSelection?.provider)
        assertEquals("deepseek-flash", catalog.defaultSelection?.model)
        assertEquals(listOf("deepseek-official", "pi-ai"), catalog.routableProviders)
        assertEquals(1, catalog.groups.size)
        assertEquals("DeepSeek", catalog.groups.single().name)
        assertEquals(2, catalog.models.size)
        val flash = catalog.models.first()
        assertEquals("deepseek-official", flash.provider)
        assertEquals("deepseek-flash", flash.id)
        assertEquals("fast", flash.description)
        assertEquals(listOf("off", "high"), flash.efforts.map { it.id })
        assertEquals("no reasoning", flash.efforts.first().description)
        assertEquals("low", flash.minimumReasoning?.effort)
        assertEquals(4096, flash.minimumReasoning?.maxTokens)
        assertEquals(true, flash.minimumReasoning?.adaptive)
        assertEquals("high", flash.defaultEffort)
        assertEquals("DeepSeek Pro", catalog.models[1].name)
        assertEquals("pi-ai", catalog.failures.single().provider)
        assertEquals("missing key", catalog.failures.single().message)
    }

    @Test(timeout = 15_000)
    fun firstCatalogAfterIdleSocketEofReconnectsOnceWithinTheSameLogin(): Unit = runBlocking {
        MockWebServer().use { server ->
            val calls = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    // Simulate a Host that closes the established socket before responding.
                    if (calls.incrementAndGet() == 2) {
                        return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    }
                    val id = JSONObject(request.body.clone().readUtf8()).getString("rpcId")
                    val catalog = """{"groups":[{"id":"local","models":[{"id":"one"}]}]}"""
                    return MockResponse().setBody(
                        """{"type":"server-response","rpcId":"$id","result":{"ok":true,"value":$catalog}}""",
                    )
                }
            }
            val carrier = HttpWsCarrier(server.url("/").toString(), "dsh-auth-test=fixture")
            try {
                val directory = SessionDirectory.from(carrier)
                repeat(2) { assertEquals("one", directory.listModels().models.single().id) }
                assertEquals(3, server.requestCount)
                val requests = List(3) { server.takeRequest() }
                assertEquals(listOf(0, 1, 0), requests.map { it.sequenceNumber })
                val ids = requests.map {
                    assertEquals("/api/models/catalog", it.path)
                    assertEquals("dsh-auth-test=fixture", it.getHeader("Cookie"))
                    val payload = JSONObject(it.body.readUtf8())
                    assertEquals(0, payload.getJSONObject("payload").getJSONObject("args").length())
                    payload.getString("rpcId")
                }
                assertEquals(3, ids.distinct().size)
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun interruptedSessionListCanRecoverWithoutReplayingASessionChange(): Unit = runBlocking {
        var requests = 0
        val socket = java.net.SocketException("recvfrom failed: ECONNRESET (Connection reset by peer)")
        val rpc = FakeRpc { _, _ ->
            if (++requests != 2) throw DshTransportException("idle", socket)
            json("""{"items":[]}""")
        }
        val directory = SessionDirectory(rpc)
        assertTrue(directory.listSessions().isEmpty())
        assertTrue(runCatching { directory.archiveSession("s") }.isFailure)
        assertEquals(listOf("session/list", "session/list", "workspace/archiveSession"), rpc.endpoints)
    }

    @Test(timeout = 15_000)
    fun idleProjectionReconnectsOnceAndAConfirmationNeverReplaysTheSelection(): Unit = runBlocking {
        MockWebServer().use { server ->
            val calls = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (calls.incrementAndGet() in setOf(2, 5)) {
                        return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    }
                    val id = JSONObject(request.body.clone().readUtf8()).getString("rpcId")
                    val choice = """{"provider":"p","model":"one"}"""
                    val value = when (request.path) {
                        "/api/models/catalog" -> """{"groups":[{"id":"p","models":[{"id":"one"}]}]}"""
                        "/api/session/selectModel" -> """{"selected":$choice}"""
                        else -> """{"values":{"modelSelection":{"next":$choice}}}"""
                    }
                    return MockResponse().setBody(
                        """{"type":"server-response","rpcId":"$id","result":{"ok":true,"value":$value}}""",
                    )
                }
            }
            val carrier = HttpWsCarrier(server.url("/").toString(), "dsh-auth-test=fixture")
            try {
                val directory = SessionDirectory.from(carrier)
                assertEquals("one", directory.listModels().models.single().id)
                assertEquals("one", directory.readModelSelection("s")?.model)
                directory.setModelResult("s", "p", "one")
                assertEquals("one", directory.readModelSelection("s")?.model)
                assertEquals(6, server.requestCount)
                val requests = List(6) { server.takeRequest() }
                assertEquals(listOf("models/catalog", "session/projections", "session/projections",
                    "session/selectModel", "session/projections", "session/projections"),
                    requests.map { it.path?.removePrefix("/api/") })
                assertEquals(6, requests.map {
                    assertEquals("dsh-auth-test=fixture", it.getHeader("Cookie"))
                    JSONObject(it.body.readUtf8()).getString("rpcId")
                }.distinct().size)
            } finally { carrier.close() }
        }
    }

    @Test fun projectionRecoverySharesOneBudgetAndStopsOnRetiredLoginOrRefusal(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ -> throw EOFException() }
        val failure = runCatching { readWhenReady({ true }) { SessionDirectory(rpc).readModelSelection("s") } }
        assertTrue(failure.exceptionOrNull() is EOFException)
        assertEquals(listOf("session/projections", "session/projections"), rpc.endpoints)
        assertEquals(rpc.calls.first().args, rpc.calls.last().args)
        var current = true
        val retired = FakeRpc { _, _ -> current = false; throw EOFException() }
        assertTrue(runCatching { readWhenReady({ current }) { SessionDirectory(retired).readModelSelection("s") } }.isFailure)
        assertEquals(1, retired.calls.size)
        for (error in listOf(DshHttpException(403, "denied"), RetiredSessionOperation(), DshProtocolException("malformed"))) {
            val refused = FakeRpc { _, _ -> throw error }
            assertSame(error, runCatching { SessionDirectory(refused).readModelSelection("s") }.exceptionOrNull())
            assertEquals(1, refused.calls.size)
        }
    }

    @Test(timeout = 10_000) fun knownRejectionWithAnInterruptedBodyIsNeverRetried(): Unit = runBlocking {
        MockWebServer().use { server ->
            // Keep a broken response on the bound route even when localhost also resolves to ::1.
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(MockResponse().setResponseCode(403).setBody("incomplete")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            server.enqueue(MockResponse().setResponseCode(500))
            val carrier = HttpWsCarrier("http://127.0.0.1:${server.port}/")
            try {
                val error = runCatching { SessionDirectory.from(carrier).listModels() }.exceptionOrNull()
                assertEquals(403, (error as? DshHttpException)?.statusCode)
                assertEquals(1, server.requestCount)
            } finally { carrier.close() }
        }
    }

    @Test
    fun onlyInterruptedCatalogReadsMayRetryAndNeverMoreThanOnce(): Unit = runBlocking {
        val interrupted = DshTransportException("models/catalog", IOException("unexpected end of stream on /127.0.0.1:3080"))
        val recovered = DshTransportException("models/catalog", interrupted)
        for (failure in listOf(interrupted, recovered, EOFException(), java.net.ProtocolException("unexpected end of stream"))) {
            val rpc = FakeRpc { _, _ -> throw failure }
            val directory = SessionDirectory(rpc)
            assertSame(failure, runCatching { directory.listModels() }.exceptionOrNull())
            assertEquals(listOf("models/catalog", "models/catalog"), rpc.endpoints)
            assertSame(failure, runCatching { directory.setModelResult("s", "p", "m") }.exceptionOrNull())
            assertEquals(listOf("models/catalog", "models/catalog", "session/selectModel"), rpc.endpoints)
        }
        for (failure in listOf(
            DshHttpException(401, "unauthorized"), DshRemoteException("denied", "unexpected end of stream"),
            DshProtocolException("rpcId mismatch"), RetiredSessionOperation(),
            DshTransportException("timeout", java.net.SocketTimeoutException()),
            DshTransportException("transport", DshHttpException(403, "unexpected end of stream")),
        )) {
            val rpc = FakeRpc { _, _ -> throw failure }
            assertSame(failure, runCatching { SessionDirectory(rpc).listModels() }.exceptionOrNull())
            assertEquals(listOf("models/catalog"), rpc.endpoints)
        }
    }

    @Test
    fun modelCatalogFailureDoesNotRetryLegacyEndpoint(): Unit = runBlocking {
        val failure = DshRemoteException("remote/method-not-found", "models/catalog is unavailable")
        val rpc = FakeRpc { _, _ -> throw failure }
        val directory = SessionDirectory(rpc)

        try {
            directory.listModels()
            fail("expected the catalog failure")
        } catch (error: DshRemoteException) {
            assertSame(failure, error)
        }
        assertEquals(listOf("models/catalog"), rpc.endpoints)
    }

    @Test
    fun setModelResultSendsExactRequestAndParsesNormalizedSelectionAndDefaultSave(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ ->
            json(
                """
                {
                  "selected": {"provider": "p", "model": "normalized", "reasoningEffort": "medium"},
                  "defaultSave": {"status": "saved"}
                }
                """.trimIndent(),
            )
        }
        val directory = SessionDirectory(rpc)

        val result = directory.setModelResult(
            "session-1",
            provider = "p",
            model = "m",
            reasoningEffort = "high",
        )

        assertEquals("normalized", result.selected.model)
        assertEquals("medium", result.selected.reasoningEffort)
        assertEquals(true, result.selectedReported)
        assertEquals(ModelDefaultSaveStatus.SAVED, result.defaultSave?.status)
        assertNull(result.defaultSave?.code)
        assertEquals(
            requestArgs(
                "sessionId" to kotlinx.serialization.json.JsonPrimitive("session-1"),
                "provider" to kotlinx.serialization.json.JsonPrimitive("p"),
                "model" to kotlinx.serialization.json.JsonPrimitive("m"),
                "reasoningEffort" to kotlinx.serialization.json.JsonPrimitive("high"),
            ),
            rpc.calls.single().args,
        )

        val plain = directory.setModel("session-1", provider = "p", model = "m")
        assertEquals("normalized", plain.model)
        assertEquals(2, rpc.calls.size)
    }

    @Test
    fun malformedOrLegacySelectionAcknowledgementsFallBackWithoutPretendingSaved(): Unit = runBlocking {
        val responses = ArrayDeque(
            listOf(
                json("""{"defaultSave":{"status":"failed","code":"settings/default-save-failed"}}"""),
                json("""{"selected":{},"defaultSave":{"status":"future-state"}}"""),
                json("""{"selected":{"provider":"p","model":"accepted"},"defaultSave":{}}"""),
                json("""{"selected":{"provider":"p","model":"accepted"},"defaultSave":true}"""),
            ),
        )
        val rpc = FakeRpc { _, _ -> responses.removeFirst() }
        val directory = SessionDirectory(rpc)

        val missing = directory.setModelResult("s", provider = "p", model = "requested")
        assertEquals("requested", missing.selected.model)
        assertEquals(false, missing.selectedReported)
        assertEquals(ModelDefaultSaveStatus.FAILED, missing.defaultSave?.status)
        assertEquals("settings/default-save-failed", missing.defaultSave?.code)

        val malformed = directory.setModelResult("s", provider = "p", model = "requested")
        assertEquals("requested", malformed.selected.model)
        assertEquals(false, malformed.selectedReported)
        assertEquals(ModelDefaultSaveStatus.UNKNOWN, malformed.defaultSave?.status)

        val unknown = directory.setModelResult("s", provider = "p", model = "requested")
        assertEquals("accepted", unknown.selected.model)
        assertEquals(ModelDefaultSaveStatus.UNKNOWN, unknown.defaultSave?.status)

        val legacy = directory.setModelResult("s", provider = "p", model = "requested")
        assertEquals("accepted", legacy.selected.model)
        assertEquals(true, legacy.selectedReported)
        assertNull(legacy.defaultSave)
    }

    @Test
    fun workspaceWritesUseExactRequestWrappersAndParseResults(): Unit = runBlocking {
        val workspaceJson = """
            {
              "workspaceId": "w1",
              "path": "/srv/project",
              "title": "Project",
              "sessionIds": ["s1", "s2"],
              "createdAt": "2026-10-24T05:54:09.208Z",
              "updatedAt": "2026-10-24T05:54:09.212Z"
            }
        """.trimIndent()
        val rpc = FakeRpc { endpoint, _ ->
            when (endpoint) {
                "workspace/create" -> json("""{"workspace":$workspaceJson,"created":true}""")
                "workspace/rename" -> json("""{"workspace":$workspaceJson}""")
                "workspace/delete" -> json("""{"deleted":true}""")
                "workspace/insertBefore" -> json("""{"workspaceIds":["w1","w2"]}""")
                "workspace/pinSession" -> json("""{"pinnedSessionIds":["s2","s1"]}""")
                "workspace/unpinSession" -> json("""{"pinnedSessionIds":[]}""")
                else -> throw AssertionError("unexpected endpoint $endpoint")
            }
        }
        val directory = SessionDirectory(rpc)

        val created = directory.createWorkspace("/srv/project")
        assertTrue(created.created)
        assertEquals("w1", created.workspace.workspaceId)
        assertEquals("/srv/project", created.workspace.path)
        assertEquals("Project", created.workspace.title)
        assertEquals(listOf("s1", "s2"), created.workspace.sessionIds)
        assertEquals(Instant.parse("2026-10-24T05:54:09.208Z"), created.workspace.createdAt)
        assertEquals(Instant.parse("2026-10-24T05:54:09.212Z"), created.workspace.updatedAt)
        assertEquals(
            requestArgs("path" to kotlinx.serialization.json.JsonPrimitive("/srv/project")),
            rpc.calls[0].args,
        )

        val renamed = directory.renameWorkspace("w1", "Project")
        assertEquals("w1", renamed.workspaceId)
        assertEquals(
            requestArgs(
                "workspaceId" to kotlinx.serialization.json.JsonPrimitive("w1"),
                "title" to kotlinx.serialization.json.JsonPrimitive("Project"),
            ),
            rpc.calls[1].args,
        )

        directory.deleteWorkspace("w1")
        assertEquals(
            requestArgs("workspaceId" to kotlinx.serialization.json.JsonPrimitive("w1")),
            rpc.calls[2].args,
        )

        assertEquals(listOf("w1", "w2"), directory.moveWorkspace("w1", beforeId = "w2"))
        assertEquals(
            requestArgs(
                "workspaceId" to kotlinx.serialization.json.JsonPrimitive("w1"),
                "beforeWorkspaceId" to kotlinx.serialization.json.JsonPrimitive("w2"),
            ),
            rpc.calls[3].args,
        )
        assertEquals(listOf("w1", "w2"), directory.moveWorkspace("w1"))
        assertEquals(
            requestArgs("workspaceId" to kotlinx.serialization.json.JsonPrimitive("w1")),
            rpc.calls[4].args,
        )

        assertEquals(listOf("s2", "s1"), directory.pinSession("s2"))
        assertEquals(
            requestArgs("sessionId" to kotlinx.serialization.json.JsonPrimitive("s2")),
            rpc.calls[5].args,
        )
        assertEquals(emptyList<String>(), directory.unpinSession("s2"))
        assertEquals(
            requestArgs("sessionId" to kotlinx.serialization.json.JsonPrimitive("s2")),
            rpc.calls[6].args,
        )

        assertEquals(
            listOf(
                "workspace/create",
                "workspace/rename",
                "workspace/delete",
                "workspace/insertBefore",
                "workspace/insertBefore",
                "workspace/pinSession",
                "workspace/unpinSession",
            ),
            rpc.endpoints,
        )
    }

    @Test
    fun remoteFailuresPropagateUnchangedAfterExactlyOneCall(): Unit = runBlocking {
        val failure = DshRemoteException(
            "session/model-unavailable",
            "Select an available model before sending a message.",
            buildJsonObject { put("model", "missing") },
        )
        val rpc = FakeRpc { _, _ -> throw failure }
        val directory = SessionDirectory(rpc)

        try {
            directory.setModel("s", provider = "p", model = "missing")
            fail("expected the remote failure")
        } catch (error: DshRemoteException) {
            assertSame(failure, error)
        }
        assertEquals(listOf("session/selectModel"), rpc.endpoints)
    }

    @Test
    fun malformedEssentialResultsFailClosed(): Unit = runBlocking {
        assertThrows(DshProtocolException::class.java) {
            runBlocking {
                SessionDirectory(FakeRpc { _, _ -> json("""{"agentPreset":"standard"}""") }).createSession()
            }
        }
        assertThrows(DshProtocolException::class.java) {
            runBlocking {
                SessionDirectory(FakeRpc { _, _ -> json("""{"items":{}}""") }).listSessions()
            }
        }
        assertThrows(DshProtocolException::class.java) {
            runBlocking {
                SessionDirectory(FakeRpc { _, _ -> json("""{"archivedSessionIds":"bad"}""") }).archiveSession("s")
            }
        }
        assertThrows(DshProtocolException::class.java) {
            runBlocking {
                SessionDirectory(FakeRpc { _, _ -> json("""{"workspace":{"title":"missing id"}}""") }).createWorkspace("/tmp/x")
            }
        }
        assertThrows(DshProtocolException::class.java) {
            runBlocking {
                SessionDirectory(FakeRpc { _, _ -> json("""["not-object"]""") }).listModels()
            }
        }
    }

    @Test
    fun invalidInputsThrowBeforeAnyRpc(): Unit = runBlocking {
        val rpc = FakeRpc()
        val directory = SessionDirectory(rpc)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.archiveSession(" ") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.projections("") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.setModel("s", provider = " ", model = "m") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.setModel("s", provider = "p", model = "") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.createSession(cwd = " ") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.createWorkspace("") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.renameWorkspace("w", " ") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.moveWorkspace("w", beforeId = "") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { directory.renameSession("s", " ") }
        }
        assertTrue(rpc.calls.isEmpty())
    }

    @Test
    fun projectionWithValueUsesJsonNullAndDoesNotRewriteOlderSequence() {
        val original = SessionProjections(
            3,
            JsonObject(
                mapOf(
                    "title" to kotlinx.serialization.json.JsonPrimitive("old"),
                ),
            ),
            kind = "sequenced",
        )

        assertSame(original, original.withValue("title", kotlinx.serialization.json.JsonPrimitive("new"), 2))
        val merged = original.withValue("goal", null, 4)
        assertEquals(4, merged.asOfSeq)
        assertEquals("sequenced", merged.kind)
        assertEquals("old", merged.title)
        assertTrue(merged.values["goal"] is JsonNull)
    }
}
