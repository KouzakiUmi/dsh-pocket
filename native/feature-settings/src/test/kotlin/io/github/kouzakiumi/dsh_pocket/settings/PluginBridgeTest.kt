package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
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

    private class Peer : WebSocket {
        lateinit var listener: WebSocketListener
        val sent = mutableListOf<JsonObject>()
        var closed = false
        val subscribed = CompletableDeferred<String>()
        fun frame(raw: String) = listener.onMessage(this, raw)
        override fun request(): Request = error("no network")
        override fun queueSize() = 0L
        override fun send(bytes: ByteString) = error("text only")
        override fun close(code: Int, reason: String?): Boolean { closed = true; return true }
        override fun cancel() = Unit
        override fun send(text: String): Boolean {
            val body = Json.parseToJsonElement(text).jsonObject
            sent.add(body)
            if (body.field("t") == "hello") frame("""{"t":"welcome","v":1,"conn":"this-login"}""")
            if (body.field("t") == "sub") subscribed.complete(checkNotNull(body.field("sub")))
            return true
        }
    }

    @Test fun anOpenStaticQuotaFollowsTheRegisteredRevisionWithoutSubscribingToTheOldView(): Unit = runBlocking {
        val peer = Peer()
        var connects = 0
        val stream = PluginStream("en", this) { events, _ -> connects++; peer.apply { listener = events } }
        val pkg = "dsh-unified-router"
        val bundles = listOf(PluginBundle(pkg, enabled = true, installed = true))
        fun catalog(live: Boolean) = conversationPluginsFrom(bundles, null, json(
            """{"v":1,"plugins":[{"pkg":"$pkg","contributes":{"panels":[{"id":"quota","title":"Quota",
            "placement":["chat.panel","session.tab","features"],"live":$live}]}}]}"""), "en")
        val original = catalog(false).panels.single()
        val first = original.document(json("""{"v":1,"view":{},"rev":"d0","data":{"balance":1}}"""))
        assertEquals(PanelFeed.Static, first.panelFeed(original.live, requestedLive = false))
        val ready = CompletableDeferred<Unit>()
        val observer = launch { stream.observeCatalog({ true }) { ready.complete(Unit) } }
        try {
            withTimeout(3000L) {
                ready.await()
                assertEquals(listOf("hello"), peer.sent.map { it.field("t") })
                val revision = pluginSurfaceRevision.longValue
                peer.frame("""{"t":"changed"}""")
                while (pluginSurfaceRevision.longValue == revision) delay(5)
                val panel = checkNotNull(catalog(true).openedPanel(pkg, original.id, true, original.sessionScoped))
                assertEquals(PanelFeed.Refresh, first.panelFeed(panel.live, requestedLive = false))
                assertEquals(PanelFeed.Live, first.panelFeed(panel.live, requestedLive = true))
                val fresh = panel.document(json("""{"v":1,"view":{},"live":true,"rev":"d1","data":{"balance":12}}"""))
                assertEquals(PanelFeed.Live, fresh.panelFeed(panel.live, requestedLive = true))
                val changed = CompletableDeferred<JsonElement>()
                val watch = launch {
                    stream.watch(PluginFeed(pkg, panel.id, pluginScope("old-session"), fresh.data, fresh.rev), { true },
                        onData = { changed.complete(it) }, onStale = { fail("unexpected stale quota") })
                }
                try {
                    val sid = peer.subscribed.await()
                    val sub = peer.sent.single { it.field("t") == "sub" }
                    assertEquals("d1", sub.field("rev"))
                    assertEquals(pluginScope("old-session"), sub["scope"])
                    assertEquals(1, connects)
                    peer.frame("""{"t":"patch","sub":"$sid","base":"d1","rev":"d2","merge":{"balance":99}}""")
                    assertEquals(json("""{"balance":99}"""), changed.await())
                    assertEquals(1, peer.sent.count { it.field("t") == "sub" })
                } finally { watch.cancelAndJoin() }
                assertEquals("unsub", peer.sent.last().field("t"))
                assertFalse(peer.closed)
            }
        } finally { observer.cancelAndJoin() }
        assertTrue(peer.closed)
    }

    @Test fun aStaticPanelRechecksTheDirectoryAfterReconnectButNeverReplaysASubscription(): Unit = runBlocking {
        val peers = mutableListOf<Peer>()
        val stream = PluginStream("en", this) { events, _ ->
            Peer().also { it.listener = events; peers.add(it) }
        }
        val revision = pluginSurfaceRevision.longValue
        var welcomes = 0
        val observer = launch { stream.observeCatalog({ true }) { welcomes++ } }
        try {
            withTimeout(5000L) {
                while (welcomes == 0) delay(5)
                val first = peers.single()
                first.listener.onClosed(first, 1000, "closed")
                while (welcomes < 2) delay(5)
                assertTrue(first.closed)
                assertEquals(2, peers.size)
                assertEquals(revision, pluginSurfaceRevision.longValue)
                peers.forEach { assertEquals(listOf("hello"), it.sent.map { body -> body.field("t") }) }
            }
        } finally { observer.cancelAndJoin() }
        assertTrue(peers.last().closed)
        stream.observeCatalog({ false }) { fail("retired owner") }
        assertEquals(2, peers.size)
    }

    @Test fun reconnectSyncAndForegroundResumeKeepTheLastServerPatchWithoutReplayingData(): Unit = runBlocking {
        val peers = mutableListOf<Peer>()
        val stream = PluginStream("en", this) { listener, _ ->
            Peer().also { it.listener = listener; peers.add(it) }
        }
        val target = pluginScope("main-session")
        val feed = PluginFeed("dsh-unified-router", "quota", target, json("""{"balance":10}"""), "a")
        val received = mutableListOf<JsonElement>()
        var synced = 0
        var offline = false
        fun observe() = launch {
            stream.watch(feed, { true }, onData = { received.add(it) }, onStale = { fail("unexpected stale") },
                onLost = { offline = true }, onSynced = { offline = false; synced++ })
        }
        suspend fun peer(index: Int): Peer {
            while (peers.size <= index) delay(5)
            return peers[index].also { it.subscribed.await() }
        }
        var watch = observe()
        try {
            withTimeout(10_000) {
                val first = peer(0)
                val sid = first.subscribed.await()
                first.frame("""{"t":"patch","sub":"$sid","base":"a","rev":"b","merge":{"balance":42}}""")
                while (received.isEmpty()) delay(5)
                first.listener.onClosed(first, 1000, "offline")
                val second = peer(1)
                assertTrue(offline)
                assertEquals(sid, second.subscribed.await())
                assertEquals("b", second.sent.single { it.field("t") == "sub" }.field("rev"))
                second.frame("""{"t":"sync","sub":"other","rev":"b"}""")
                second.frame("""{"t":"sync","sub":"$sid","rev":"a"}""")
                second.frame("""{"t":"sync","sub":"$sid"}""")
                second.frame("""{"t":"sync","sub":"$sid","rev":"b"}""")
                while (synced == 0) delay(5)
                assertFalse(offline)
                assertEquals(listOf(json("""{"balance":42}""")), received)
                watch.cancelAndJoin()
                watch = observe()
                val foreground = peer(2)
                val next = foreground.subscribed.await()
                assertNotEquals(sid, next)
                val request = foreground.sent.single { it.field("t") == "sub" }
                assertEquals("b", request.field("rev"))
                assertEquals(target, request.nested("scope"))
                foreground.frame("""{"t":"data","sub":"$sid","rev":"old","data":null}""")
                foreground.frame("""{"t":"patch","sub":"$next","base":"b","rev":"c","merge":{"unit":"USD"}}""")
                while (received.size < 2) delay(5)
                assertEquals(json("""{"balance":42,"unit":"USD"}"""), received.last())
                assertEquals(1, synced)
                assertEquals(1, foreground.sent.count { it.field("t") == "sub" })
            }
        } finally { watch.cancelAndJoin() }
    }

    @Test(timeout = 6_000)
    fun aRefusedUpgradeRetiresTheSubscriptionAndDoesNotPostTheWaitingAction(): Unit = runBlocking {
        val peer = Peer()
        val feed = PluginFeed("tools", "quota", pluginScope("s"), json("""{"quota":75}"""), "v1")
        val response = okhttp3.Response.Builder()
            .request(Request.Builder().url("http://127.0.0.1/").build())
            .protocol(okhttp3.Protocol.HTTP_1_1).code(403).message("Forbidden").build()
        var attempts = 0
        val denials = mutableListOf<PluginLoadFailure>()
        val stream = PluginStream("en", this, onDenied = { denials.add(it) }) { listener, _ ->
            attempts++
            peer.listener = listener
            listener.onFailure(peer, java.io.IOException("upgrade denied"), response)
            peer
        }
        val refused = CompletableDeferred<String>()
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            stream.watch(feed, { true }, onData = { fail("unexpected data") }, onStale = { fail("not stale") },
                onEnd = { refused.complete(it) })
        }
        var posts = 0
        try {
            val failure = runCatching {
                stream.invoke({ true }, { posts++; json("{}") }, { _, _ -> }, { error("unexpected pending") })
            }.exceptionOrNull()
            assertTrue(failure is PluginFailure)
            assertEquals("forbidden", refused.await())
            assertEquals(listOf(PluginLoadFailure.Forbidden), denials)
            assertEquals(1, attempts)
            assertEquals(0, posts)
            assertNull(feed.rev)
            assertEquals(JsonNull, feed.data)
        } finally { watch.cancelAndJoin() }
    }

    @Test fun streamKeepsTheAcknowledgementWhileDoneRacesItAndCancelsOnlyOnce(): Unit = runBlocking {
        val peer = Peer()
        val stream = PluginStream("en", this) { events, _ -> peer.apply { listener = events } }
        val ack = json("""{"effects":[{"toast":"now"}],"pending":{"id":"first"}}""")
        val done = json("""{"t":"done","pending":"first","effects":[{"copy":"later"}]}""")
        val reply = withTimeout(3000L) {
            stream.invoke({ true }, post = { conn ->
                assertEquals("this-login", conn)
                peer.frame(done.toString())
                ack
            }, acknowledge = { _, body -> assertEquals(ack, body) }, pending = { {} })
        }
        assertEquals(done, reply)
        val cancelled = runCatching {
            stream.invoke({ true }, post = { json("""{"pending":{"id":"second"}}""") },
                acknowledge = { _, _ -> }, pending = { work -> work.cancel(); {} })
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals(listOf("second"), peer.sent.filter { it.field("t") == "cancel" }.map { it.field("pending") })
    }

    @Test fun staleEndAndDisconnectReachOnlyTheCurrentWatch(): Unit = runBlocking {
        for (event in listOf("stale", "end", "lost")) {
            val peer = Peer()
            val stream = PluginStream("en", this) { events, _ -> peer.apply { listener = events } }
            val state = PluginPanelState().apply { loaded(generation) }
            val read = state.generation
            val notified = CompletableDeferred<Unit>()
            val observing = launch {
                stream.watch(PluginFeed("tools", "panel", pluginScope("s")), { state.generation == read },
                    onData = { fail("old frame") }, onStale = { state.refresh(); notified.complete(Unit) },
                    onLost = { state.fail(read, "no-stream"); notified.complete(Unit) },
                    onEnd = { state.fail(read, it); notified.complete(Unit) })
            }
            try {
                withTimeout(3000L) {
                    val sub = peer.subscribed.await()
                    if (event == "lost") peer.listener.onClosed(peer, 1000, "closed")
                    else {
                        peer.frame("""{"t":"$event","sub":"$sub","reason":"limit"}""")
                        peer.frame("""{"t":"data","sub":"$sub","data":"obsolete"}""")
                    }
                    notified.await()
                }
                assertFalse(state.ready)
                assertEquals(when (event) { "end" -> "limit"; "lost" -> "no-stream"; else -> null }, state.failure)
            } finally { observing.cancelAndJoin() }
        }
    }

    @Test fun acknowledgementRunsOrdinaryThenFilesThenMediaAndDoneInheritsOnlyItsGesture(): Unit = runBlocking {
        val effects = """[{"type":"audio","op":"stop","instance":"read","lease":"one"},
            {"type":"pickFile","request":"${"a".repeat(32)}","action":"selected","maxFiles":1,"maxBytes":512,"maxTotalBytes":512},
            {"type":"command","name":"plan"},{"type":"insert","text":"draft"},
            {"type":"patch","id":"meter","data":{"count":1}},{"type":"refresh","id":"meter"}]"""
        val ack = json("""{"v":1,"pending":{"id":"work"},"effects":$effects}""")
        val done = json("""{"t":"done","pending":"work","effects":$effects}""")
        val seen = mutableListOf<String>()
        suspend fun deliver(window: PluginAcknowledgement, reply: JsonObject): List<String> {
            seen.clear()
            window.dispatch(reply, { seen.add(it.type) }, { seen.add("file:" + it.single().request.first()) },
                { seen.add("media:" + it.single().op) })
            return seen.toList()
        }
        val fresh = PluginAcknowledgement(true, 100L, 3_000_000_100L)
        assertEquals(listOf("command", "insert", "patch", "refresh", "file:a", "media:stop"), deliver(fresh, ack))
        assertEquals(listOf("insert", "patch"), deliver(fresh, done))
        for (expired in listOf(PluginAcknowledgement(true, 100L, 3_000_000_101L),
            PluginAcknowledgement(false, 100L, 101L), PluginAcknowledgement(false, null, 101L))) {
            assertFalse(expired.authorised)
            assertEquals(listOf("patch"), deliver(expired, done))
        }
    }

    @Test fun pendingIsSingleUseAndPreservesEarlyDoneCancelVoidDisconnectAndTimeout(): Unit = runBlocking {
        val sent = mutableListOf<JsonObject>()
        fun work() = PluginPending(json("""{"id":"pid","timeoutMs":1000,"label":"Working on file 123"}""")) { sent.add(it) }
        val early = work()
        assertEquals("Working on file ", early.label)
        early.receive(json("""{"t":"done","pending":"other"}"""))
        assertTrue(early.active)
        val done = json("""{"t":"done","pending":"pid","issues":[{"code":"bad-effect","message":"private"}]}""")
        early.receive(done)
        early.receive(json("""{"t":"void","pending":"pid","reason":"error"}"""))
        assertEquals(listOf("bad-effect"), early.await(System.nanoTime() + 10_000_000_000L).pluginIssues())
        early.cancel()
        assertTrue(sent.isEmpty())
        val cancelled = work()
        repeat(2) { cancelled.cancel() }
        cancelled.receive(done)
        assertTrue(runCatching { cancelled.await() }.exceptionOrNull() is CancellationException)
        assertEquals(json("""{"t":"cancel","pending":"pid"}"""), sent.single())
        for (reason in listOf("cancelled", "timeout", "error")) {
            val pending = work()
            pending.receive(json("""{"t":"void","pending":"pid","reason":"$reason"}"""))
            assertEquals(reason, (runCatching { pending.await() }.exceptionOrNull() as PluginFailure).code)
        }
        val lost = work()
        lost.disconnect()
        assertEquals("no-stream", (runCatching { lost.await() }.exceptionOrNull() as PluginFailure).code)
        val expired = work()
        val error = runCatching { expired.await(System.nanoTime() + 10_000_000_000L) }.exceptionOrNull()
        assertEquals("timeout", (error as PluginFailure).code)
    }

    @Test fun bridgeIssuesUseLocalMessagesAndHttpErrorsKeepTheirReason(): Unit = runBlocking {
        val strings = L10n.forTag("en")
        val panel = ConversationPanelEntry("tools", "meter", "Meter", "Tools", true, true, false)
        val doc = panel.document(json("""{"v":1,"view":{},"issues":[{"code":"too-many","message":"private"}]}"""))
        assertEquals(strings.plugslotsCodeTooMany, strings.pluginIssue(doc.issues.single()))
        val catalog = conversationPluginsFrom(listOf(PluginBundle("tools", enabled = true, installed = true)), null,
            json("""{"v":1,"plugins":[{"pkg":"tools","native":false,"issues":[{"code":"no-handler"}]}]}"""), "en")
        assertEquals(listOf("no-handler"), catalog.issues["tools"])
        assertEquals(strings.plugslotsCodeOther, strings.pluginIssue("private"))
        MockWebServer().use { server ->
            server.start()
            val host = PluginWebHost(server.port, "dsh-auth-fixture=test", 4100)
            server.enqueue(MockResponse().setResponseCode(429).setBody(
                """{"v":1,"error":{"code":"too-many-pending","message":"private"}}"""))
            val problem = runCatching { host.pluginInvoke(false, action) { true } }.exceptionOrNull() as PluginFailure
            assertEquals(strings.plugslotsCodeTooManyPending, strings.pluginIssue(problem.code))
            assertEquals(1, server.requestCount)
        }
    }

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
            val dshOnly = json("""{"v":1,"plugins":[{"pkg":"tools","capabilities":["audio"],
                "contributes":{"panels":[{"id":"quota","placement":["chat.panel"]}]}}]}""")
            assertTrue(pluginFeatures(dshOnly, setOf("tools"), backend = "codex").isEmpty())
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

    @Test fun scopedViewsSubscriptionsAndInvocationsUseTheSameBoundedTarget() {
        val scope = pluginScope("session", "message", "turn", "acp:agy", callId = "call", path = "dir/a.txt",
            artifactId = "artifact", hunk = "line", cwd = "/work")
        val expected = json("""{"sessionId":"session","messageId":"message","turnId":"turn","backend":"acp:agy",
            "callId":"call","path":"dir/a.txt","artifactId":"artifact","hunk":"line","cwd":"/work"}""")
        assertEquals(expected, scope)
        val query = panelQuery("en", scope)
        for ((key, value) in expected) assertEquals(value.presetString(), query[key])
        assertEquals(scope, action.copy(scope = scope).body().nested("scope"))
        assertEquals(scope, PluginSubscription("1", action.pkg, action.id, scope).subscribe().nested("scope"))
        assertFalse(validPluginSession("a".repeat(257), "dsh"))
        assertFalse(validPluginSession("s", "acp:any\nthing"))
        assertTrue(validPluginSession("a".repeat(256), "acp:agy"))
        assertTrue(runCatching { pluginScope("s", hunk = "a".repeat(65)) }.isFailure)
        assertTrue(runCatching { pluginScope("s", path = "a".repeat(513)) }.isFailure)
        for (bad in listOf("""{"backend":"*"}""", """{"sessionId":1}""", """{"sessionId":""}""",
            """{"backend":"Codex"}""", """{"features":"audio"}""")) {
            val invalid = json(bad)
            assertTrue(runCatching { panelQuery("en", invalid) }.isFailure)
            assertTrue(runCatching { action.copy(scope = invalid).body() }.isFailure)
            assertTrue(runCatching { PluginSubscription("1", action.pkg, action.id, invalid).subscribe() }.isFailure)
        }
    }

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
        val empty = PluginSubscription("s1", "meter", "usage", pluginScope("chat"))
        assertEquals(PluginSubscription.Update.Ignore, empty.receive(json("""{"t":"sync","sub":"s1"}""")))
        assertEquals(PluginSubscription.Update.Ignore, sub.receive(json("""{"t":"sync","sub":"s1","rev":"b"}""")))
        assertEquals(PluginSubscription.Update.Sync, sub.receive(json("""{"t":"sync","sub":"s1","rev":"a"}""")))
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
