package io.github.kouzakiumi.dsh_pocket.settings

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PluginBridgeTest {
    @Test fun mermaidPinsTheReleaseAndRendersOnlyEncodedSourceInAnInertImage() {
        assertEquals(listOf(
            "https://cdn.jsdelivr.net/npm/mermaid@11.4.1/dist/mermaid.min.js",
            "https://unpkg.com/mermaid@11.4.1/dist/mermaid.min.js",
        ), mermaidUrls)
        assertFalse(verifiedMermaid("not the library".toByteArray()))
        assertFalse(verifiedMermaid(ByteArray(2_571_900)))
        val page = mermaidPage(0xff123456.toInt())
        for (policy in listOf("default-src 'none'", "script-src 'none'", "connect-src 'none'",
            "img-src data:", "form-action 'none'", "frame-src 'none'", "base-uri 'none'")) {
            assertTrue(policy in page)
        }
        assertFalse("https://" in page)
        val input = "</script><img src='https://example.invalid'>\n图表"
        val render = mermaidRender(input, true)
        assertTrue(java.util.Base64.getEncoder().encodeToString(input.toByteArray()) in render)
        assertTrue("securityLevel:'strict'" in render)
        assertTrue("theme:'dark'" in render)
        assertTrue("document.createElement('img')" in render)
        for (unsafe in listOf("</script>", "https://", "innerHTML", "bindFunctions", "Dsh.")) {
            assertFalse(unsafe in render)
        }
    }

    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun firstDeclarationProbesThePlatformAndReloadsReadyActionsWithoutAnotherResume(): Unit = runBlocking {
        var probes = 0
        val previous = PluginWebHost.views
        PluginWebHost.views = object : PluginWebViews {
            override fun setDark(webView: android.webkit.WebView, dark: Boolean) = Unit
            override fun setTextZoom(webView: android.webkit.WebView, percent: Int) = Unit
            override fun guard(webView: android.webkit.WebView, onGone: (Boolean) -> Unit) = Unit
            override fun destroy(webView: android.webkit.WebView) = Unit
            override val pluginMedia: PluginMediaHost get() {
                probes++
                return object : PluginMediaHost {
                    override val available = true
                    override val microphone = false
                    override fun activate(activity: android.app.Activity, owner: String, pluginTitle: String, topDp: Float,
                        event: (String, String?, Boolean) -> Unit): PluginMediaDevice? = error("unexpected activation")
                }
            }
        }
        try {
            val disabled = json("""{"v":1,"plugins":[{"pkg":"other","capabilities":["voice"]},
                {"pkg":"tools","capabilities":["micro"],"native":false}]}""")
            assertTrue(pluginFeatures(disabled, setOf("tools")).isEmpty())
            assertEquals(0, probes)
            MockWebServer().use { server ->
                server.start()
                val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
                val bundles = listOf(PluginBundle("tools", enabled = true, installed = true))
                server.enqueue(MockResponse().setBody("""{"v":1}"""))
                for (ready in listOf(false, true)) {
                    server.enqueue(MockResponse().setBody("""{"v":1,"plugins":[{"pkg":"tools",
                        "capabilities":["voice","audio"], "contributes":{"composer.actions":[
                        {"id":"read","label":"Read","ready":$ready,"requires":["audio"]},
                        {"id":"mic","label":"Listen","ready":true,"requires":["voice"]}]}}]}"""))
                }
                val result = web.conversationPlugins(false, "en", bundles, extensions = true) { true }
                assertEquals("read", result.actions.single().id)
                assertEquals(1, probes)
                assertEquals("/dsh-go/v1/inventory", server.takeRequest(2, TimeUnit.SECONDS)?.path)
                assertNull(server.takeRequest(2, TimeUnit.SECONDS)?.requestUrl?.queryParameter("features"))
                assertEquals("audio,micro,overlay", server.takeRequest(2, TimeUnit.SECONDS)?.requestUrl?.queryParameter("features"))
            }
        } finally { PluginWebHost.views = previous }
    }

    @Test fun mediaIsRestrictedToTheAuthenticatedClipRouteWithoutRedirectsOrUnknownTypes(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val host = PluginWebHost(server.port, "dsh-auth-test=fixture", 4321)
            val file = java.io.File.createTempFile("test-clip", ".ogg")
            try {
                val effect = PluginMediaEffect("audio", "play", "player", "a&b", "read", "key")
                suspend fun load() = host.pluginClip(false, "@acme/meter", effect, file) { true }
                server.enqueue(MockResponse().setBody("clip").setHeader("Content-Type", "audio/ogg; charset=binary"))
                assertEquals("audio/ogg", load())
                assertEquals("clip", file.readText())
                val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                val url = checkNotNull(request.requestUrl)
                assertEquals("/dsh-go/v1/media/@acme/meter/read", url.encodedPath)
                assertEquals("a&b", url.queryParameter("lease"))
                assertEquals("key", url.queryParameter("key"))
                assertEquals("127.0.0.1:4321", request.getHeader("Host"))
                assertEquals("dsh-auth-test=fixture", request.getHeader("Cookie"))
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/not-a-clip"))
                server.enqueue(MockResponse().setBody("html").setHeader("Content-Type", "text/html"))
                server.enqueue(MockResponse().setBody("").setHeader("Content-Type", "audio/wav"))
                repeat(3) { assertTrue(runCatching { load() }.isFailure) }
                assertTrue(runCatching { host.pluginClip(false, "other", effect, file) { false } }.isFailure)
                assertEquals(4, server.requestCount)
            } finally { file.delete() }
        }
    }

    @Test fun microCaptionRejectsReplayedEpochsOversizedLinesAndForeignFields() {
        val channel = PluginMicroChannel("meter", "caption", pluginScope("session"))
        assertEquals("session", channel.subscribe("m1").nested("scope").field("sessionId"))
        fun update(rev: String, data: String) = channel.receive(json("""{"t":"micro.data","sub":"m1",
            "rev":"$rev","data":$data}"""))
        val first = "0000000000000000.1"
        val next = "0000000000000000.2"
        val newEpoch = "0000000000000001.3"
        val line = """{"text":"Read","progress":0.5}"""
        assertEquals("Read", update(first, line)?.field("text"))
        assertNull(update(first, line))
        assertNull(update(newEpoch, line))
        assertNull(update(next, """{"progress":"0.5"}"""))
        assertNull(update(next, """{"progress":1.1}"""))
        assertNull(update(next, """{"text":"data","action":"read"}"""))
        assertNull(update(next, buildJsonObject { put("text", "🎵".repeat(241)) }.toString()))
        assertEquals(json(line), update(next, line))
        channel.subscribe("m1")
        assertEquals(json(line), update(newEpoch, line))
    }

    @Test fun selectedBytesHonorUnknownSizesAndOwnerRevocation(): Unit = runBlocking {
        fun budget() = object : PluginFileBudget {
            override fun metadata(sizes: List<Long?>) = Unit
            override fun chunkSize(handle: String): Int = 2
            override fun accept(handle: String, bytes: Int) = Unit
        }
        val sample = "test".toByteArray()
        assertArrayEquals(sample, pluginFileBytes(sample.inputStream(), "a", 4, budget()) { true })
        assertTrue(runCatching { pluginFileBytes(sample.inputStream(), "b", 3, budget()) { true } }.isFailure)
        var checks = 0
        assertTrue(runCatching { pluginFileBytes(sample.inputStream(), "b", 4, budget()) { ++checks == 1 } }.isFailure)
        assertEquals("file.png", pluginFilename("/private/else\\file.png\n"))
        assertEquals("file", pluginFilename(".."))
        assertEquals(127, pluginFilename("x".repeat(127) + "😀").length)
    }

    @Test fun fileUploadCarriesOnlySelectedBytesAndCompletionIsStatusOnly(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val host = PluginWebHost(server.port, "dsh-auth-test=fixture")
            val token = "A-Z_".repeat(8)
            val file = PluginUpload("name & 1.txt", "text/plain", "selected bytes".toByteArray())
            for (result in listOf("""{"v":1,"file":{"id":"private"}}""", """{"effects":[{"toast":"ok"}]}""")) {
                server.enqueue(MockResponse().setResponseCode(403))
                server.enqueue(MockResponse().setBody("""{"routeGuard":true}"""))
                server.enqueue(MockResponse().setBody(result))
            }
            host.picked(true, token, "original", null, file) { true }
            host.picked(true, token, "original", "selected", null) { true }
            for (op in listOf("upload", "complete")) {
                repeat(2) { server.takeRequest(2, TimeUnit.SECONDS) }
                val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                val url = checkNotNull(request.requestUrl)
                assertEquals("/dsh-go/v1/files/$token/$op", url.encodedPath)
                assertEquals("original", url.queryParameter("stream"))
                assertEquals("dsh-auth-test=fixture", request.getHeader("Cookie"))
                if (op == "upload") {
                    assertEquals(file.name, url.queryParameter("name"))
                    assertEquals(file.type, url.queryParameter("mediaType"))
                    assertArrayEquals(file.bytes, request.body.readByteArray())
                } else {
                    assertEquals(setOf("stream"), url.queryParameterNames)
                    assertEquals("""{"status":"selected"}""", request.body.readUtf8())
                }
            }
            assertTrue(runCatching { host.picked(true, token, "old", null, file) { false } }.isFailure)
            assertEquals(6, server.requestCount)
        }
    }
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
