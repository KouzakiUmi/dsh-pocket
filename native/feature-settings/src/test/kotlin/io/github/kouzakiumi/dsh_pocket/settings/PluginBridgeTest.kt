package io.github.kouzakiumi.dsh_pocket.settings

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PluginBridgeTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private val action = PluginInvocation(
        "@acme/meter", "usage", "panel", pluginScope(null), "zh", "save",
        json("""{"values":{"data.name":"me"}}"""), gesture = true,
    )

    @Test fun globalPanelHasNoSessionAndNoAccessToOtherContexts() {
        assertTrue(action.body().nested("scope").isEmpty())
        val wants = setOf("draft", "clipboard", "message")
        val composer = pluginContext("composer.tools", wants, "🎵".repeat(4097), "clip", "msg")
        assertEquals(setOf("draft", "clipboard"), composer.keys)
        assertEquals("🎵".repeat(4096), composer.field("draft"))
        assertEquals(setOf("message"), pluginContext("message.actions", wants, "d", "c", "m").keys)
        assertTrue(pluginContext("panel", wants, "d", "c", "m").isEmpty())
        assertTrue(pluginContext("composer.actions", emptySet(), "d", "c", "m").isEmpty())
        assertTrue(runCatching { action.copy(context = composer).body() }.isFailure)
        assertTrue(runCatching { action.copy(action = "../bad").body() }.isFailure)
        assertTrue(runCatching { action.copy(value = buildJsonObject { put("x", "🎵".repeat(1024)) }).body() }.isFailure)
    }

    @Test fun patchesCannotCrossSubscriptionsOrApplyOnTheWrongRevision() {
        val initial = json("""{"fields":{"title":"hi","delete":true},"list":[1,2]}""")
        val sub = PluginSubscription("s1", "meter", "usage", pluginScope("chat"), initial, "a")
        assertEquals("chat", sub.subscribe().nested("scope").field("sessionId"))
        assertEquals(PluginSubscription.Update.Ignore, sub.receive(json("""{"t":"end","sub":"s2"}""")))
        assertEquals(PluginSubscription.Update.Resubscribe,
            sub.receive(json("""{"t":"patch","sub":"s1","base":"wrong","merge":{"fields":null}}""")))
        assertEquals("a", sub.subscribe().field("rev"))
        assertEquals(initial, sub.data)
        assertEquals(PluginSubscription.Update.Data, sub.receive(json("""{"t":"patch","sub":"s1","base":"a",
            "rev":"b","merge":{"fields":{"delete":null,"x":1},"list":[9]}}""")))
        assertEquals(json("""{"fields":{"title":"hi","x":1},"list":[9]}"""), sub.data)
        assertEquals("b", sub.subscribe().field("rev"))
        assertEquals(PluginSubscription.Update.Stale, sub.receive(json("""{"t":"stale","sub":"s1"}""")))
        assertTrue(initial.nested("fields").flag("delete"))
    }

    @Test fun postsOnlyToTheGuardedBridgeAndNeverReplaysARedirect(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val host = PluginWebHost(server.port, "dsh-auth-test=fixture")
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(MockResponse().setBody("""{"routeGuard":true}"""))
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/wrong"))
            assertTrue(runCatching { host.pluginInvoke(true, action) { true } }.isFailure)
            assertEquals(3, server.requestCount)
            assertNull(server.takeRequest(2, TimeUnit.SECONDS)?.getHeader("Cookie"))
            assertEquals("/dsh-go/v1/inventory", server.takeRequest(2, TimeUnit.SECONDS)?.path)
            val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("POST", request.method)
            assertEquals("/dsh-go/v1/invoke", request.path)
            assertEquals("dsh-auth-test=fixture", request.getHeader("Cookie"))
            assertEquals(action.body(), json(request.body.readUtf8()))
            assertTrue(runCatching { host.pluginInvoke(true, action) { false } }.isFailure)
            assertEquals(3, server.requestCount)
        }
    }
}
