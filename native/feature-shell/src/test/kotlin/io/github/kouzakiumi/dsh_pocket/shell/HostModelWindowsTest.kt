package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.PersonalWindow
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test

class HostModelWindowsTest {
    private val base = PersonalWindow(1000000, true)

    private suspend fun read(
        provider: String = "trae", row: String = "", params: String = "{}", quick: Boolean = true,
        info: PersonalWindow = base,
    ): PersonalWindow {
        val route = checkNotNull(RouterModelRoute.forProvider(provider))
        return route.read(provider, "m", info) { method, payload ->
            assertEquals(JsonPrimitive(provider), payload["provider"])
            val response = if (method == "model.params") {
                """{"params":{"m":$params},"contextQuickWrite":$quick}"""
            } else {
                assertEquals(JsonPrimitive(true), payload["snapshot"])
                """{"models":[{"id":"m","contextWindow":1000000,"params":$params $row}]}"""
            }
            Json.parseToJsonElement(response).jsonObject
        }
    }

    private val max = """, "maxModeCapable":true,"regularContextWindow":256000,"maxModeContextWindow":1000000"""

    @Test fun explicitMaxIgnoresOldWindowAndPatchesOnlyOneField(): Unit = runBlocking {
        val inherited = read(row = max, params = """{"contextWindow":256000,"maxTokens":8192}""")
        assertTrue(inherited.inherited)
        assertEquals("max", inherited.current)
        assertEquals(listOf(256000, 1000000), inherited.choices.map { it.tokens })
        val written = read(row = max, params = """{"maxMode":true}""")
        assertFalse(written.inherited)
        assertNotEquals(inherited.revision, written.revision)
        assertEquals(Json.parseToJsonElement(
            """{"provider":"trae","modelId":"m","field":"maxMode","params":{"maxMode":false}}"""),
            RouterModelRoute.PACK.patch("trae", "m", written, "regular"))
    }

    @Test fun staleAndSharedOrInconsistentRoutesAreInformationOnly(): Unit = runBlocking {
        for (bad in listOf("stale", "disabled", "dead")) {
            assertEquals(base, read(row = """$max,"$bad":true"""))
        }
        assertEquals(base, read(row = max, quick = false))
        assertEquals(base, read(row = max, params = """{"maxMode":false}"""))
        assertEquals(base, read(row = max.replace("256000", "1000000")))
        assertEquals(base, read(provider = "raccoon", row = max))
        assertEquals(base, read(provider = "minimax-code"))
        assertEquals(base, read(provider = "qodercn", row = """, "contextOptions":[200000,"1000000"]"""))
        assertEquals(base, read(provider = "qodercn", params = """{"contextWindow":200000}"""))
        assertNull(RouterModelRoute.forProvider("unknown"))
    }

    @Test fun declaredSizesStayNumericAndOutputReserveExcludesUnsafeOptions(): Unit = runBlocking {
        for (provider in listOf("minimax-code", "sensenova-token-plan", "workbuddy", "agnes")) {
            val view = read(provider, """, "contextOptions":[200000,1000000,400000,400000]""",
                params = """{"maxTokens":200000,"contextWindow":380000}""", info = PersonalWindow(380000))
            assertEquals(listOf("400000", "1000000"), view.choices.map { it.id })
            assertFalse(view.choices.any(view::selected))
            val patch = checkNotNull(RouterModelRoute.forProvider(provider)).patch(provider, "m", view, "1000000")
            assertEquals(Json.parseToJsonElement(
                """{"provider":"$provider","modelId":"m","params":{"contextWindow":1000000}}"""), patch)
        }
    }

    /** Exercise the actual authenticated carrier with both protocols and read back the effective route. */
    private class Router(private val provider: String = "qodercn") : Dispatcher() {
        @Volatile var saved: Int? = 1000000
        @Volatile var quick = true
        @Volatile var ignore = false
        @Volatile var retire = false
        @Volatile var active = true
        val writes = CopyOnWriteArrayList<JsonObject>()
        override fun dispatch(request: RecordedRequest): MockResponse {
            val envelope = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            val id = envelope.getValue("rpcId")
            val method = envelope.getValue("method").jsonPrimitive.content
            val call = envelope.getValue("payload").jsonObject
            val args = call["args"] ?: call["payload"]
            if (request.path != "/site/api/$method" || request.getHeader("Cookie") != "dsh-auth-test=fixture" ||
                args?.jsonObject?.get("provider") != JsonPrimitive(provider)) return MockResponse().setResponseCode(401)
            val size = saved ?: 1000000
            val result = when (method) {
                "appAuth/modelWindow" -> {
                    if (call.keys != setOf("args")) return MockResponse().setResponseCode(400)
                    """{"provider":"$provider","model":"m","tokens":$size,"image":true}"""
                }
                "unified-router" -> when (call.getValue("method").jsonPrimitive.content) {
                    "model.list" -> """{"models":[{"id":"m","contextWindow":1000000}]}"""
                    "model.params" -> {
                        if (retire) active = false
                        """{"contextQuickWrite":$quick,"params":{"m":{"contextWindow":$saved}}}"""
                    }
                    "model.setParams" -> {
                        val update = call.getValue("payload").jsonObject
                        writes.add(update)
                        if (!ignore) saved = update.getValue("params").jsonObject.getValue("contextWindow").jsonPrimitive.intOrNull
                        "{}"
                    }
                    else -> return MockResponse().setResponseCode(400)
                }
                else -> return MockResponse().setResponseCode(400)
            }
            return MockResponse().setBody("""{"type":"server-response","rpcId":$id,"result":{"ok":true,"value":$result}}""")
        }
    }

    @Test(timeout = 10000) fun remoteWorkBuddyUsesConfirmedWindowWithoutProbingPluginWriteCapabilities(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = Router("workbuddy")
            val carrier = HttpWsCarrier(server.url("/site/").toString(), "dsh-auth-test=fixture")
            try {
                val extras = HostModelExtras(carrier, false, { true }, { false })
                assertEquals(base, extras.readWindow("workbuddy", "m"))
                assertEquals(1, server.requestCount)
                assertEquals("/site/api/appAuth/modelWindow", server.takeRequest().path)
            } finally {
                carrier.close()
            }
        }
    }

    @Test(timeout = 30000) fun scopedWriteMustBeExplicitlyConfirmedAndRecheckLoginAndCapability(): Unit = runBlocking {
        MockWebServer().use { server ->
            val router = Router()
            server.dispatcher = router
            val carrier = HttpWsCarrier(server.url("/site/").toString(), "dsh-auth-test=fixture")
            try {
                val extras = HostModelExtras(carrier, true, { router.active }, { false })
                val shown = extras.readWindow("qodercn", "m")
                assertEquals(listOf(200000, 400000, 1000000), shown.capacities.map { it.tokens })
                assertEquals(true, shown.image)
                assertTrue(shown.selected(shown.choices.last()))
                assertTrue(router.writes.isEmpty())
                router.ignore = true
                assertTrue(runCatching { extras.chooseWindow("qodercn", "m", shown, "default") }.isFailure)
                assertEquals(1, router.writes.size)
                router.ignore = false
                val restored = extras.chooseWindow("qodercn", "m", shown, "default")
                assertEquals("default", restored.current)
                assertEquals(Json.parseToJsonElement(
                    """{"provider":"qodercn","modelId":"m","contextOnly":true,"params":{"contextWindow":null}}"""),
                    router.writes.last())
                val next = extras.chooseWindow("qodercn", "m", restored, "400000")
                assertEquals(400000, next.tokens)
                assertTrue(runCatching { extras.chooseWindow("qodercn", "m", shown, "200000") }.isFailure)
                router.quick = false
                assertTrue(runCatching { extras.chooseWindow("qodercn", "m", next, "200000") }.isFailure)
                router.quick = true
                router.retire = true
                assertTrue(runCatching { extras.chooseWindow("qodercn", "m", next, "200000") }.isFailure)
                assertFalse(router.active)
                assertEquals(3, router.writes.size)
            } finally {
                carrier.close()
            }
        }
    }

    @Test(timeout = 20000) fun routerRejectsUnknownOperationsRedirectsAndMismatchedReplies(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/other"))
            server.enqueue(MockResponse().setBody(
                """{"type":"server-response","rpcId":"different","result":{"ok":true,"value":{}}}"""))
            val carrier = HttpWsCarrier(server.url("/site/").toString(), "dsh-auth-test=fixture", "127.0.0.1:3080")
            val input = buildJsonObject { put("provider", "trae") }
            try {
                assertTrue(runCatching { carrier.modelWindowRequest("other", input) }.isFailure)
                assertEquals(0, server.requestCount)
                for (attempt in 1..2) {
                    assertTrue(runCatching { carrier.modelWindowRequest("model.params", input) }.isFailure)
                    assertEquals(attempt, server.requestCount)
                    val request = server.takeRequest()
                    assertEquals("/site/api/unified-router", request.path)
                    assertEquals("127.0.0.1:3080", request.getHeader("Host"))
                    assertNull(request.getHeader("Origin"))
                    assertEquals(Json.parseToJsonElement("""{"method":"model.params","payload":{"provider":"trae"}}"""),
                        Json.parseToJsonElement(request.body.readUtf8()).jsonObject["payload"])
                }
            } finally {
                carrier.close()
            }
        }
    }
}
