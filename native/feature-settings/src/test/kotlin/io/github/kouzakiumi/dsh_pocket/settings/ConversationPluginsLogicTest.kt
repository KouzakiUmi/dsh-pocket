package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.parseHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class ConversationPluginsLogicTest {
    private fun MockWebServer.request() = checkNotNull(takeRequest(5, java.util.concurrent.TimeUnit.SECONDS))
    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject
    private val bundles = listOf(
        PluginBundle("tools", enabled = true, installed = true),
        PluginBundle("@acme/meter", enabled = true, installed = true),
        PluginBundle("disabled", installed = true),
        PluginBundle("builtin", enabled = true, installed = true, official = true),
    )
    private val contributions = """{"v":1,"plugins":[
        {"pkg":"tools","title":"Tools","contributes":{"panels":[
            {"id":"chat","placement":"chat.panel"},
            {"id":"detail","placement":"plugin"},
            {"id":"notReady","ready":false},
            {"id":"global","placement":["features"]},
            {"id":"tab","title":"Meter"},
            {"id":"fifth"}
        ]}},
        {"pkg":"disabled","contributes":{"panels":[{"id":"disabled"}]}},
        {"pkg":"builtin","contributes":{"panels":[{"id":"builtin"}]}},
        {"pkg":"unknown","contributes":{"panels":[{"id":"unknown"}]}},
        {"pkg":"@acme/meter","native":false,"contributes":{"panels":[{"id":"off"}]}}
    ]}"""
    private val inventory = """{"v":1,"routeGuard":true,"currentRev":"a","bootRev":"a","slots":{
        "conversation.session.header.utilities":[{"package":"disabled"},{"package":"tools"},{"package":"dsh-go-bridge"}],
        "conversation.input.right":[{"package":"@acme/meter"},{"package":"tools"}],
        "sidebar.right.pane.tab":[{"package":"tools","cell":"run"},{"package":"tools","cell":"run"}],
        "sidebar.right.pane.tab.title":[{"package":"tools","cell":"run","label":{"zh":"运行","en":"Run"}}],
        "conversation.view":[{"package":"@acme/meter","cell":"stats"},{"package":"tools","official":true}],
        "main":[{"package":"tools","cell":"all"}]
    }}"""

    @Test fun backendOptInIsPerContributionAndNeverGrantsLegacyWebSeats() {
        val manifest = json("""{"v":1,"plugins":[{"pkg":"tools","contributes":{
            "panels":[
                {"id":"legacy","placement":["session.tab","chat.panel","features"]},
                {"id":"all","backends":["*"],"placement":["chat.panel"]},
                {"id":"specific","backends":["acp:agy"],"placement":["session.tab","plugin"]},
                {"id":"invalid","backends":[]}
            ],
            "composer.actions":[
                {"id":"one","label":"DSH","backends":["dsh"]},
                {"id":"two","label":"Agent","backends":["external"]},
                {"id":"three","label":"Invalid","backends":"*"}
            ],
            "composer.strip":[{"id":"strip","text":"Meter","backends":["external"]}],
            "turn.note":[{"id":"notes","ready":true,"backends":["codex","dsh"]}]
        }}]}""")
        fun read(backend: String?) = conversationPluginsFrom(bundles, json(inventory), manifest, "en", backend = backend)
        val dsh = read(null)
        assertEquals(dsh, read("dsh"))
        assertEquals(listOf("legacy", "all"), dsh.panels.map { it.id })
        assertTrue(dsh.detail().panels.single().sessionScoped)
        assertTrue(dsh.web)
        assertEquals("one", dsh.actions.single().id)
        assertEquals("notes", dsh.turnNotes["tools"])
        val external = read("acp:agy")
        assertEquals(listOf("all", "specific"), external.panels.map { it.id })
        assertEquals("specific", external.detail().panels.single().id)
        assertFalse(external.pluginPanels.single().sessionScoped)
        assertFalse(external.web)
        assertTrue(external.turnNotes.isEmpty())
        assertEquals(listOf("two", "strip"), external.actions.map { it.id })
        val codex = read("codex")
        assertEquals("all", codex.panels.single().id)
        assertTrue(codex.detail().panels.isEmpty())
        assertEquals("notes", codex.turnNotes["tools"])
        assertEquals(0, read("AGENT").choices)
        assertEquals(0, read("*").choices)
        assertEquals(0, conversationPluginsFrom(bundles, json(inventory), json(contributions), "en", backend = "codex").choices)
    }

    @Test fun agentSidebarIncludesOnlyOptedInSessionPanelsEvenWhenTheRouterIsInstalled() {
        val installed = bundles + PluginBundle("dsh-unified-router", enabled = true, installed = true)
        val manifest = json("""{"v":1,"plugins":[
            {"pkg":"dsh-unified-router","contributes":{"panels":[
                {"id":"quota","placement":["chat.panel","session.tab","features"]}]}},
            {"pkg":"tools","contributes":{"panels":[
                {"id":"sidebar","placement":["chat.panel"],"backends":["external"]},
                {"id":"session","placement":["session.tab"],"backends":["codex"]},
                {"id":"global","placement":["features"],"backends":["*"]},
                {"id":"settings","placement":["plugin"],"backends":["*"]}]}},
            {"pkg":"@acme/meter","contributes":{"panels":[
                {"id":"both","placement":["chat.panel","session.tab"],"backends":["*"]},
                {"id":"disabled","ready":false,"backends":["codex"]},
                {"id":"other","backends":["acp:agy"]}]}}]}""")
        fun read(id: String) = conversationPluginsFrom(installed, json(inventory), manifest, "en", backend = id)
        val native = read("codex").agentPanels(PluginSeats())
        assertFalse(native.web)
        assertTrue(native.pluginPanels.isEmpty())
        assertEquals(listOf("sidebar", "session", "both"), native.panels.map { it.id })
        val reassigned = PluginSeats(mapOf(TAB to mapOf("tools" to "hidden", "@acme/meter" to "web")))
        assertEquals(listOf("sidebar", "both"), read("codex").agentPanels(reassigned).panels.map { it.id })
        assertEquals(listOf("sidebar", "both", "other"), read("acp:agy").agentPanels(PluginSeats()).panels.map { it.id })
        assertTrue(read("dsh").panels.any { it.id == "quota" })
    }

    @Test fun coldAgentSidebarRechecksEmptyAndPendingContributionsWithoutOpeningAView(): Unit = runBlocking {
        val carrier = PresetTestCarrier { endpoint, _ ->
            assertEquals(CarrierPluginSettingsGateway.EP_LIST_BUNDLES, endpoint)
            Json.parseToJsonElement("""[{"name":"tools","enabled":true,"installed":true}]""")
        }
        val host = PresetHost(carrier) { true }
        val scope = PaneScope(PresetOwnerKey(carrier), "private-session", "en", false, "ssh:1", null, "codex")
        val pending = """{"v":1,"plugins":[{"pkg":"tools","contributes":{"panels":[
            {"id":"quota","ready":false,"placement":"chat.panel","backends":["codex"]}]}}]}"""
        val ready = pending.replace("false", "true")
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
            for (first in listOf("""{"v":1,"plugins":[]}""", pending)) {
                server.enqueue(MockResponse().setBody(first))
                server.enqueue(MockResponse().setBody(ready))
                val panes = readPaneCatalog(scope, host, web, panelsOnly = true, initial = true) { null }
                assertEquals("quota", panes.agentPanels(PluginSeats()).panels.single().id)
                repeat(2) {
                    val read = server.request()
                    assertEquals("GET", read.method)
                    assertEquals("/dsh-go/v1/contributions", read.requestUrl?.encodedPath)
                    assertNull(read.requestUrl?.queryParameter("sessionId"))
                }
            }
            assertEquals(2, carrier.calls.size)
            assertEquals(4, server.requestCount)
            server.enqueue(MockResponse().setBody(pending))
            val retry = readPaneCatalog(scope, host, web, panelsOnly = true, initial = false) { null }
            assertTrue(retry.panels.isEmpty())
            assertEquals("quota", retry.pendingPanels.single().id)
            web.cachePanes(scope, 1L, true, retry)
            assertNull(web.cachedPanes(scope, 1L, true))
            // A local hide or another backend must not expose even an unready tab.
            server.enqueue(MockResponse().setBody(pending))
            val hidden = readPaneCatalog(scope, host, web, panelsOnly = true, initial = true) {
                """{"ssh:1|tools":["panels"]}"""
            }
            assertTrue(hidden.pendingPanels.isEmpty())
            server.enqueue(MockResponse().setBody(pending))
            val other = readPaneCatalog(scope.copy(backend = "claude"), host, web, true, true) { null }
            assertTrue(other.pendingPanels.isEmpty())
            assertFalse(other.awaitingCatalog)
            assertEquals(7, server.requestCount)
        }
    }

    @Test fun aPendingDshQuotaCannotHideReadyPanelsOrBecomeACachedEmptyDirectory(): Unit = runBlocking {
        val pkg = "dsh-unified-router"
        val carrier = PresetTestCarrier { _, _ ->
            Json.parseToJsonElement("""[{"name":"$pkg","enabled":true,"installed":true}]""")
        }
        val host = PresetHost(carrier) { true }
        val scope = PaneScope(PresetOwnerKey(carrier), "private-session", "en", false, "ssh:1", null)
        val pending = """{"v":1,"plugins":[{"pkg":"$pkg","contributes":{"panels":[
            {"id":"tools","placement":"chat.panel"},
            {"id":"quota","ready":false,"placement":["chat.panel","session.tab","features"]}]}}]}"""
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
            fun reply(manifest: String) {
                server.enqueue(MockResponse().setBody("""{"v":1}"""))
                server.enqueue(MockResponse().setBody(manifest))
            }
            reply(pending)
            reply(pending.replace("false", "true"))
            val partial = mutableListOf<ConversationPlugins>()
            val complete = readPaneCatalog(scope, host, web, panelsOnly = false, initial = true,
                interim = { partial.add(it) }) { null }
            val first = partial.single()
            assertEquals("tools", first.panels.single().id)
            assertEquals("quota", first.pendingPanels.single().id)
            assertNull(first.openedPanel(pkg, "quota", hasSession = true))
            assertEquals(listOf("tools", "quota"), complete.panels.map { it.id })
            val revision = pluginSurfaceRevision.longValue
            web.cachePanes(scope, revision, false, first)
            assertNull(web.cachedPanes(scope, revision, false))
            val directory = PluginHostDirectory()
            directory.publish(scope, web, true, revision, PluginHostCatalog(plugins = first))
            assertNull(directory.read(scope, web, true, revision))
            assertEquals(1, carrier.calls.size)
            assertEquals(4, server.requestCount)
            repeat(4) {
                val request = server.request()
                assertEquals("GET", request.method)
                assertNull(request.requestUrl?.queryParameter("sessionId"))
            }
            reply(pending)
            assertTrue(readPaneCatalog(scope, host, web, false, false) { null }.pendingPanels.isNotEmpty())
            reply("""{"v":1,"plugins":[]}""")
            assertTrue(readPaneCatalog(scope, host, web, false, true) { null }.panels.isEmpty())
            assertEquals(8, server.requestCount)
        }
    }

    @Test fun onlyAnAmbiguousContributions404NegotiatesAndAResourceErrorNeverMeansEmpty(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
            fun reply(status: Int, body: String) {
                server.enqueue(MockResponse().setResponseCode(status).setBody(body))
            }
            suspend fun read() = web.conversationPlugins(false, "en", bundles, backend = "codex") { true }
            reply(404, """{"error":{"code":"route-not-found"}}""")
            assertTrue(read().panels.isEmpty())
            for (body in listOf("""{"code":"not-found"}""", """{"error":{"code":"not-found"}}""")) {
                reply(404, body)
                assertEquals("not-found", (runCatching { read() }.exceptionOrNull() as? PluginFailure)?.code)
            }
            assertEquals(3, server.requestCount)
            repeat(3) { assertEquals("/dsh-go/v1/contributions", server.request().requestUrl?.encodedPath) }
            reply(404, "legacy")
            reply(200, """{"v":1,"bridge":"1","capabilities":[]}""")
            assertTrue(read().panels.isEmpty())
            reply(404, "unexpected")
            reply(200, """{"v":1,"bridge":"1","capabilities":["native-ui"]}""")
            assertTrue(runCatching { read() }.isFailure)
            reply(404, "unknown")
            reply(403, "refused")
            assertTrue(checkNotNull(runCatching { read() }.exceptionOrNull()).revokesPluginAccess())
            assertEquals(9, server.requestCount)
            repeat(3) {
                assertEquals("/dsh-go/v1/contributions", server.request().requestUrl?.encodedPath)
                assertEquals("/dsh-go/v1/capabilities", server.request().requestUrl?.encodedPath)
            }
        }
    }

    @Test fun emptyBundleRetryStopsWhenTheAgentSidebarIsRetired(): Unit = runBlocking {
        val carrier = PresetTestCarrier { _, _ -> Json.parseToJsonElement("[]") }
        val host = PresetHost(carrier) { true }
        val scope = PaneScope(PresetOwnerKey(carrier), "s", "en", true, "local:local", null, "codex")
        val web = PluginWebHost(1, "dsh-auth-test=fixture")
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { readPaneCatalog(scope, host, web, panelsOnly = true, initial = true) { null } }
        }
        assertEquals(1, carrier.calls.size)
        host.retire()
        assertTrue(pending.await().isFailure)
        assertEquals(1, carrier.calls.size)
        assertNull(web.cachedPanes(scope, pluginSurfaceRevision.longValue, true))
    }

    @Test fun staticViewsOnlyOfferPassiveStreamsAfterAProtectedCapabilityRead(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cookie = "dsh-auth-test=fixture"
            val remote = PluginWebHost(server.port, cookie, 4100)
            assertFalse(remote.supportsPanelStream(false) { false })
            assertEquals(0, server.requestCount)
            for (response in listOf(
                MockResponse().setResponseCode(404), MockResponse().setResponseCode(403),
                MockResponse().setBody("""{"v":1,"capabilities":["native-ui"]}"""),
                MockResponse().setBody("""{"v":2,"capabilities":["native-stream"]}"""),
                MockResponse().setBody("broken"),
            )) {
                server.enqueue(response)
                assertFalse(remote.supportsPanelStream(false) { true })
                val request = server.request()
                assertEquals("/dsh-go/v1/capabilities", request.path)
                assertEquals("127.0.0.1:4100", request.getHeader("Host"))
                assertEquals(cookie, request.getHeader("Cookie"))
            }
            val local = PluginWebHost(server.port, cookie)
            server.enqueue(MockResponse().setBody("""{"routeGuard":true}"""))
            assertFalse(local.supportsPanelStream(true) { true })
            assertNull(server.request().getHeader("Cookie"))
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("""{"v":1,"routeGuard":true}"""))
            server.enqueue(MockResponse().setBody("""{"v":1,"capabilities":["native-ui","native-stream"]}"""))
            assertTrue(local.supportsPanelStream(true) { true })
            assertNull(server.request().getHeader("Cookie"))
            assertEquals(cookie, server.request().getHeader("Cookie"))
            assertEquals("/dsh-go/v1/capabilities", server.request().path)
            assertEquals(9, server.requestCount)
        }
    }

    @Test fun recheckingAnOpenPanelNeverMovesItBetweenGlobalAndSessionScopes() {
        val entry = ConversationPanelEntry("tools", "quota", "Quota", "Tools", true, true, false, live = true)
        val global = entry.copy(sessionScoped = false)
        val both = ConversationPlugins(panels = listOf(entry), pluginPanels = listOf(global))
        assertEquals(entry, both.openedPanel("tools", "quota", true, true))
        assertEquals(global, both.openedPanel("tools", "quota", true, false))
        assertEquals(global, both.openedPanel("tools", "quota", false, false))
        assertNull(both.copy(panels = emptyList()).openedPanel("tools", "quota", true, true))
        assertNull(both.openedPanel("other", "quota", true, true))
    }

    @Test fun externalDiscoveryKeepsSessionPrivateUntilAnOptedInViewOpens(): Unit = runBlocking {
        val carrier = PresetTestCarrier { _, _ -> error("unexpected call") }
        val main = PaneScope(PresetOwnerKey(carrier), "session & 1", "en", false, null, "2.3.33")
        val external = main.copy(backend = "acp:agy")
        assertNotEquals(main, external)
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
            val manifest = """{"v":1,"plugins":[{"pkg":"tools","contributes":{"panels":[
                {"id":"unrelated"},{"id":"opted","backends":["external"],"placement":["chat.panel"]}]}}]}"""
            server.enqueue(MockResponse().setBody(manifest))
            val panes = web.conversationPlugins(false, "en", bundles, backend = external.backend) { true }
                .agentPanels(PluginSeats())
            val discovery = checkNotNull(server.request().requestUrl)
            assertEquals("/dsh-go/v1/contributions", discovery.encodedPath)
            assertEquals("panels,plugin", discovery.queryParameter("surfaces"))
            assertNull(discovery.queryParameter("sessionId"))
            assertNull(discovery.queryParameter("backend"))
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setBody(manifest))
            val all = web.conversationPlugins(false, "en", bundles, extensions = true, backend = external.backend) { true }
            val full = checkNotNull(server.request().requestUrl)
            assertEquals(discovery.encodedPath, full.encodedPath)
            assertNull(full.queryParameter("sessionId"))
            assertNull(full.queryParameter("backend"))
            assertEquals(panes.panels, all.panels)
            val panel = panes.panels.single()
            assertEquals("opted", panel.id)
            for (scoped in listOf(true, false)) {
                val entry = panel.copy(sessionScoped = scoped)
                server.enqueue(MockResponse().setBody("""{"v":1,"view":{"type":"text","text":"ok"}}"""))
                web.pluginView(external, entry) { true }
                val url = checkNotNull(server.request().requestUrl)
                assertEquals("/dsh-go/v1/views/tools/opted", url.encodedPath)
                assertEquals(external.backend, url.queryParameter("backend"))
                assertEquals(external.session.takeIf { scoped }, url.queryParameter("sessionId"))
                val target = external.target(entry)
                assertEquals(target, PluginSubscription("1", entry.pkg, entry.id, target).subscribe().nested("scope"))
                assertEquals(target, PluginInvocation(entry.pkg, entry.id, "panel", target, "en", "click").body().nested("scope"))
            }
        }
    }

    @Test fun quotaReadsLiveUpdatesAndActionsUseTheNewSessionAfterSwitchingChats(): Unit = runBlocking {
        val pkg = "dsh-unified-router"
        val manifest = json("""{"v":1,"plugins":[{"pkg":"$pkg","contributes":{"panels":[
            {"id":"quota","placement":["chat.panel","session.tab","features"],"live":true}
        ]}}]}""")
        val panels = conversationPluginsFrom(listOf(PluginBundle(pkg, enabled = true, installed = true)),
            null, manifest, "zh")
        val carrier = PresetTestCarrier { _, _ -> error("unexpected call") }
        val first = PaneScope(PresetOwnerKey(carrier), "first", "zh", false, null, null)
        val next = first.copy(session = "new & second")
        assertNotEquals(first, next)
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
            for ((scope, entry) in listOf(first to panels.panels.single(), next to panels.detail().panels.single())) {
                server.enqueue(MockResponse().setBody("""{"v":1,"view":{"type":"text","text":"quota"}}"""))
                web.pluginView(scope, entry) { true }
                val query = checkNotNull(server.request().requestUrl)
                assertEquals("/dsh-go/v1/views/$pkg/quota", query.encodedPath)
                assertEquals(listOf(scope.session), query.queryParameterValues("sessionId"))
                val target = scope.target(entry)
                val subscription = PluginSubscription("q", entry.pkg, entry.id, target).subscribe()
                assertEquals(scope.session, subscription.nested("scope").field("sessionId"))
                server.enqueue(MockResponse().setBody("{}"))
                web.pluginInvoke(false, PluginInvocation(pkg, entry.id, "panel", target, "zh", "follow")) { true }
                val invoke = server.request()
                assertEquals("/dsh-go/v1/invoke", invoke.path)
                assertEquals(scope.session, json(invoke.body.readUtf8()).nested("scope").field("sessionId"))
            }
        }
    }

    @Test fun panelIconsUseTheClosedManifestVocabularyThenTheMatchingPackagePicture() {
        val picture = "https://cdn.example.org/tools.png"
        val rows = bundles.map { if (it.name == "tools") it.copy(meta = PluginDisplayMeta(icon = picture)) else it }
        val manifest = json("""{"v":1,"plugins":[{"pkg":"tools","icon":"robot","contributes":{"panels":[
            {"id":"first","icon":"workflow","placement":["session.tab","plugin"]},
            {"id":"second","icon":"shield"}]} }]}""")
        val panes = conversationPluginsFrom(rows, json(inventory), manifest, "en")
        assertEquals(listOf("workflow", "robot"), panes.panels.map { it.icon })
        assertEquals("workflow", panes.pluginPanels.single().icon)
        assertEquals(picture, panes.pages.first().icon)
        assertNull(panes.pages.last().icon)
        assertEquals(picture, panes.globalPages.single().icon)
        assertTrue(conversationPluginsFrom(rows, null, json(contributions), "en").panels.all { it.icon == picture })
        assertEquals(0xe0a4, pluginGlyph("workflow"))
        assertEquals(0xe0c4, pluginGlyph("robot"))
        assertNull(pluginGlyph("shield"))
        assertNull(pluginGlyph("0xe0a4"))
    }

    @Test fun avatarFallbackKeepsTheWholeFirstCodePointAndSkipsThePackagePrefix() {
        assertEquals("🍃", pluginInitial("meter", " 🍃 budget"))
        assertEquals("M", pluginInitial("@org/dsh-plugin-meter", "@org/dsh-plugin-meter"))
        assertEquals("图", pluginInitial("@org/dsh-chart", "图表"))
        assertEquals("?", pluginInitial("", ""))
    }

    @Test fun sidePanelUsesEveryVisiblePlacementAndDetailsOnlyUseTheirOwnTabs() {
        val panes = conversationPluginsFrom(bundles, json(inventory), json(contributions), "zh")
        assertEquals(listOf("chat", "global", "tab"), panes.panels.map { it.id })
        assertEquals(listOf("tools", "@acme/meter"), panes.sources.map { it.name })
        assertEquals(listOf("run", "stats"), panes.pages.map { it.cell })
        assertEquals("运行", panes.pages.first().title)
        assertEquals("chat", panes.selected("removed")?.id)
        assertEquals("global", panes.selected("native|tools|global")?.id)
        assertFalse(panes.panels[1].sessionScoped)
        assertNull(panes.selected("plugins"))
        assertEquals(4, panes.choices)
        assertEquals(listOf("tab"), panes.detail().panels.map { it.id })
        assertTrue(panes.detail().sources.isEmpty())
        assertEquals(2, panes.detail().pages.size)
    }

    @Test fun noConversationTabsMeansViewsThenGlobalPagesAndNoGuessingFromInstalledBundles() {
        val pages = conversationPluginsFrom(bundles, json(inventory.replace("sidebar.right.pane.tab", "other")), null, "en")
        assertEquals(listOf("stats", "all"), pages.detail().pages.map { it.cell })
        assertTrue(pages.pages.last().global)
        assertEquals(0, conversationPluginsFrom(bundles, null, null, "en").choices)
        val chatOnly = ConversationPlugins(panels = listOf(ConversationPanelEntry("tools", "chat", "chat", "T", true, false, false)))
        assertEquals(0, chatOnly.detail().choices)
        assertEquals(0, conversationPluginsFrom(bundles, json(inventory.replace("\"currentRev\":\"a\"", "\"currentRev\":\"b\"")), null, "en").choices)
        assertEquals(setOf("tools"), hiddenConversationPanels("""{"ssh:1|tools":["panels"],"ssh:2|other":["panels"],
            "ssh:1|else":["composer.actions"]}""", "ssh:1"))
    }

    @Test fun appliesOnlyTheCurrentHostsSeatsAfterDeviceSwitchesAndBeforeChoosingGlobalFallback() {
        val raw = conversationPluginsFrom(bundles, json(inventory), json(contributions), "zh")
        val config = parseHostUiConfig("""{"version":1,"plugins":{"seats":{
            "sidebar.right.pane.tab":{"tools":"hidden"},
            "conversation.view":{"@acme/meter":"hidden"},
            "main":{"tools":"web","disabled":"island","builtin":"island"}
        }}}""", "ssh:one")
        val other = raw.arrangeSeats(config.pluginSeats("ssh:two"), true).detail()
        assertEquals(listOf("tab"), other.panels.map { it.id })
        assertEquals(listOf("stats"), other.pages.map { it.cell })
        val scope = config.pluginSeats("ssh:one")
        val active = raw.arrangeSeats(scope, true)
        assertEquals(raw.panels.map { it.id }, active.panels.map { it.id })
        assertTrue(active.detail().panels.isEmpty())
        val only = active.detail().pages.single()
        assertEquals("all", only.cell)
        assertTrue(only.global && only.webOnly)
        assertEquals(0, raw.arrangeSeats(scope, false).detail().choices)
        // With the native surface explicitly switched off, an eligible reported tab remains.
        val off = raw.copy(panels = emptyList()).arrangeSeats(PluginSeats(), true)
        assertEquals(listOf("run", "stats"), off.detail().pages.map { it.cell })
        val island = raw.arrangeSeats(PluginSeats(mapOf(TAB to mapOf("tools" to "island"))), true)
        assertTrue(island.detail().panels.isEmpty())
        assertFalse(island.detail().pages.first().webOnly)
    }

    @Test fun combinedChatIslandCannotResurfaceOneHiddenOrWebOnlyPartOfTheSamePackage() {
        val slots = """{"v":1,"slots":{
            "conversation.input.dock":[{"package":"tools","order":5},{"package":"@acme/meter","order":1}],
            "conversation.input.right":[{"package":"tools"}]
        }}"""
        val all = conversationPluginsFrom(bundles, json(slots), null, "en")
        assertTrue(all.arrangeSeats(PluginSeats(), true).embedChat)
        assertEquals(listOf("@acme/meter", "tools"), all.sources.map { it.name })
        for (mode in listOf("hidden", "web")) {
            val seats = PluginSeats(mapOf("conversation.input.right" to mapOf("tools" to mode)))
            val panes = all.arrangeSeats(seats, true)
            assertFalse(panes.embedChat)
            assertEquals(all.sources, panes.sources)
            val spec = PluginIsland("dsh-go.chat", "tools", "", "session", seats = seats,
                packages = all.sources.map { it.name }.toSet())
            assertFalse(spec.valid(json(slots)))
            assertTrue(spec.valid(json(slots.replace("input.right", "input.left"))))
            assertFalse(spec.valid(json(slots.replace("input.right", "input.left").replace("@acme/meter", "disabled"))))
        }
        val hidden = PluginSeats(mapOf("conversation.input.dock" to mapOf("@acme/meter" to "hidden")))
        assertEquals("tools", all.arrangeSeats(hidden, true).sources.single().name)
    }

    @Test fun readsBoundDisplayValuesWithoutRunningEffectsOrLeakingOtherData() {
        val panel = ConversationPanelEntry("@acme/meter", "usage", "Usage", "Tools", true, true, false)
        val response = json("""{"v":1,"pkg":"@acme/meter","id":"usage","view":{"type":"stack","children":[
            {"type":"metric","label":"count","value":{"$":"data.count"}},
            {"type":"text","text":{"$":"data.note"}},
            {"type":"keyValue","items":[{"label":"v","value":"2.0.0"}]},
            {"type":"actions","items":[{"label":"Run","action":"submit"}]}
        ]},"data":{"count":0,"note":"start","secret":"hidden"}}""")
        assertEquals(listOf(PanelLine("count", "0"), PanelLine("start"), PanelLine("v", "2.0.0"),
            PanelLine("", unsupported = true)), panel.lines(response))
        assertTrue(runCatching { panel.copy(id = "wrong").lines(response) }.isFailure)
        assertTrue(runCatching { panel.copy(id = "../escape").bridgePath() }.isFailure)
        assertTrue(runCatching { panel.copy(pkg = "other?x").bridgePath() }.isFailure)
        assertTrue(runCatching { panelQuery("en", json("""{"sessionId":"bad\nrequest"}""")) }.isFailure)
        assertEquals("2.3.25", panelQuery("en", version = "2.3.25-beta.1+2")["app"])
    }

    @Test fun documentDefaultsMissingIdentityToTheRequestedPanel() {
        val panel = ConversationPanelEntry("@acme/meter", "usage", "Usage", "Tools", true, true, false)
        val response = json("""{"v":1,"view":{"type":"text","text":"ok"},"data":{}}""")
        assertEquals("ok", panel.document(response).view.field("text"))
        assertEquals("ok", panel.lines(response).single().label)
        assertEquals(panel.document(response), panel.document(JsonObject(response + ("pkg" to JsonPrimitive(panel.pkg)))))
        assertEquals(panel.document(response), panel.document(JsonObject(response + ("id" to JsonPrimitive(panel.id)))))
        for (id in listOf(JsonPrimitive("other"), JsonPrimitive(""), JsonPrimitive(1))) {
            val wrong = JsonObject(response + ("id" to id))
            assertTrue(runCatching { panel.document(wrong) }.isFailure)
            assertTrue(runCatching { panel.lines(wrong) }.isFailure)
        }
        assertTrue(runCatching {
            panel.document(JsonObject(response + ("pkg" to JsonPrimitive("other"))))
        }.isFailure)
    }

    @Test fun coldAndStaleInventoryKeepNativeFeaturesBeforeAnyBrowserReport(): Unit = runBlocking {
        val strings = L10n.forTag("en")
        MockWebServer().use { server ->
            server.start()
            val host = PluginWebHost(server.port, "dsh-auth-fixture=test")
            for (table in listOf(
                """"occupancy":null,"slots":null""",
                """"bootRev":"old","occupancy":{"stale":true},"slots":{"main":[{"package":"tools","cell":"stale"}]}""",
                """"bootRev":"now","occupancy":{"stale":false},"slots":{}""",
            )) {
                server.enqueue(MockResponse().setResponseCode(401))
                server.enqueue(MockResponse().setBody("""{"v":1,"routeGuard":true,"currentRev":"now",$table}"""))
                server.enqueue(MockResponse().setBody(contributions))
                val result = host.conversationPlugins(true, "en", bundles) { true }
                assertEquals(if ("\"bootRev\":\"now\"" in table) null else "now", result.probeBoot)
                val catalog = PluginHostCatalog(bundles, result)
                assertFalse(catalog.afterProbe(null).failed)
                assertFalse(catalog.afterProbe("older").failed)
                assertEquals(result.probeBoot != null, catalog.afterProbe("now").failed)
                val row = catalog.rows(true, PluginSeats(), strings, web = false).single()
                assertEquals("global", row.panel?.id)
                assertFalse(checkNotNull(row.panel).sessionScoped)
                assertTrue(catalog.rows(true, PluginSeats(mapOf("main" to mapOf("tools" to "hidden"))), strings, false).isEmpty())
                assertEquals("/dsh-go/v1/inventory", server.request().path)
                assertEquals("/dsh-go/v1/inventory", server.request().path)
                assertEquals("/dsh-go/v1/contributions", server.request().requestUrl?.encodedPath)
            }
            assertEquals(9, server.requestCount)
        }
    }

    @Test(timeout = 10_000)
    fun aColdLocalCatalogueRechecksTheGuardAndNeverRetriesSignedRefusals(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cookie = "dsh-auth-test=fixture"
            val web = PluginWebHost(server.port, cookie)
            fun reply(status: Int, body: String = "") {
                server.enqueue(MockResponse().setResponseCode(status).setBody(body))
            }
            reply(404) // Local route not registered. No signed request may follow this response.
            reply(401)
            reply(200, inventory)
            reply(503)
            reply(403)
            reply(200, inventory)
            reply(200, contributions)
            assertEquals(4, web.conversationPlugins(true, "en", bundles) { true }.choices)
            assertEquals(listOf(null, null, cookie, cookie, null, cookie, cookie),
                List(7) { server.request().getHeader("Cookie") })
            reply(401)
            reply(403)
            assertTrue(runCatching { web.pluginInventory(true) { true } }.isFailure)
            assertEquals(9, server.requestCount)
        }
    }

    @Test fun localBridgeRequiresBothAnAnonymousDenialAndASignedGuardReport(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture")
            fun reply(status: Int, body: String = "") {
                server.enqueue(MockResponse().setResponseCode(status).setBody(body))
            }
            reply(200, inventory)
            assertTrue(runCatching { web.conversationPlugins(true, "en", bundles) { true } }.isFailure)
            assertNull(server.request().getHeader("Cookie"))
            reply(401)
            reply(200, """{"v":1,"routeGuard":false}""")
            assertTrue(runCatching { web.conversationPlugins(true, "en", bundles) { true } }.isFailure)
            assertNull(server.request().getHeader("Cookie"))
            assertEquals("dsh-auth-test=fixture", server.request().getHeader("Cookie"))
            reply(403)
            reply(200, inventory)
            reply(200, contributions)
            assertEquals(4, web.conversationPlugins(true, "en", bundles) { true }.choices)
            assertNull(server.request().getHeader("Cookie"))
            assertEquals("/dsh-go/v1/inventory", server.request().path)
            val request = server.request()
            assertEquals("/dsh-go/v1/contributions", request.requestUrl?.encodedPath)
            assertEquals("panels,plugin", request.requestUrl?.queryParameter("surfaces"))
            assertEquals("dsh-auth-test=fixture", request.getHeader("Cookie"))
            assertTrue(runCatching { web.conversationPlugins(true, "en", bundles) { false } }.isFailure)
            assertEquals(6, server.requestCount)
        }
    }

    @Test fun sshViewsPreserveForwardedAuthorityAndNeverSendTheSessionToAGlobalPanel(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
            val panel = ConversationPanelEntry("@acme/meter", "usage", "Usage", "Meter", false, false, true)
            repeat(2) { server.enqueue(MockResponse().setBody(
                """{"v":1,"pkg":"@acme/meter","id":"usage","view":{"type":"text","text":"current"}}""")) }
            web.conversationView(false, "zh", panel, "chat&other=1") { true }
            web.conversationView(false, "zh", panel.copy(sessionScoped = true), "chat&other=1") { true }
            val global = server.request()
            assertEquals("127.0.0.1:4100", global.getHeader("Host"))
            assertEquals("/dsh-go/v1/views/@acme/meter/usage", global.requestUrl?.encodedPath)
            assertNull(global.requestUrl?.queryParameter("sessionId"))
            val tab = server.request()
            assertEquals("chat&other=1", tab.requestUrl?.queryParameter("sessionId"))
            assertNull(tab.requestUrl?.queryParameter("other"))
        }
    }

    @Test fun ordinaryReadErrorsRetainOnlyTheCurrentAuthorizedDirectory() {
        val entry = ConversationPanelEntry("tools", "quota", "Quota", "Tools", true, true, false)
        val panes = ConversationPlugins(listOf(entry), revision = 12L)
        val loaded = PanelLoad(panes)
        val disconnected = java.io.EOFException()
        assertSame(panes, loaded.afterFailure(disconnected, 12L).panes)
        assertTrue(loaded.afterFailure(disconnected, 12L).failed)
        assertNull(loaded.afterFailure(disconnected, 13L).panes)
        val denied = loaded.afterFailure(PluginFailure("forbidden"), 12L)
        assertNull(denied.panes)
        assertEquals(PluginLoadFailure.Forbidden, denied.failure)
    }

    @Test fun catalogAndPanelCachesReuseEntriesAcrossSessionsAndRespectExtensionsFlag() {
        val carrier = PresetTestCarrier { _, _ -> error("unexpected call") }
        val scopeA = PaneScope(PresetOwnerKey(carrier), "session-a", "zh", false, "ssh:1", "2.3.44", "codex")
        val scopeB = scopeA.copy(session = "session-b")
        val web = PluginWebHost(4321, "dsh-auth-test=fixture", 4100)
        val entry = ConversationPanelEntry("@acme/meter", "usage", "Usage", "Meter", true, true, false)
        val full = ConversationPlugins(panels = listOf(entry))
        val slim = ConversationPlugins()
        web.cachePanes(scopeA, revision = 1L, panelsOnly = true, panes = slim)
        assertEquals(slim, web.cachedPanes(scopeB, revision = 1L, panelsOnly = true))
        assertNull(web.cachedPanes(scopeB, 1L, true, now = System.nanoTime() + 3_000_000_000L))
        assertNull(web.cachedPanes(scopeB, revision = 1L, panelsOnly = false))
        web.cachePanes(scopeA, revision = 1L, panelsOnly = false, panes = full)
        // A panels-only write must never downgrade a cached full catalog.
        web.cachePanes(scopeA, revision = 1L, panelsOnly = true, panes = slim)
        assertEquals(full, web.cachedPanes(scopeB, revision = 1L, panelsOnly = false))
        assertEquals(full, web.cachedPanes(scopeB, revision = 1L, panelsOnly = true))
        assertEquals(full, web.cachedPanes(scopeB, 1L, true, now = System.nanoTime() + 3_000_000_000L))
        assertNull(web.cachedPanes(scopeB, 1L, true, now = System.nanoTime() + 61_000_000_000L))
        assertNull(web.cachedPanes(scopeB, revision = 2L, panelsOnly = true))

        val doc = PluginDocument(json("""{"type":"text","text":"cached"}"""), json("{}"), null, live = false)
        val old = web.beginPanelRead(scopeA, entry, 1L)
        old(doc)
        assertEquals(doc, web.cachedPanel(scopeA, entry, 1L))
        assertNull(web.cachedPanel(scopeB, entry, 1L))
        val publish = web.beginPanelRead(scopeA, entry, 1L)
        // A slow retry starts with the last confirmed remote reading.
        assertSame(doc, web.cachedPanel(scopeA, entry, 1L))
        val latest = doc.copy(data = json("""{"quota":"75%"}"""), rev = "a")
        publish(latest)
        old(doc.copy(rev = "z"))
        old(null)
        assertSame(latest, web.cachedPanel(scopeA, entry, 1L))
        val global = entry.copy(sessionScoped = false)
        web.beginPanelRead(scopeA, global, 1L)(doc)
        assertEquals(doc, web.cachedPanel(scopeB, global, 1L))
        assertNull(web.cachedPanel(scopeB, global, 2L))
        val directory = PluginHostDirectory()
        val revision = pluginSurfaceRevision.longValue
        directory.publish(scopeA, web, true, revision, PluginHostCatalog(plugins = full))
        assertNotNull(directory.read(scopeA, web, true, revision))
        web.clearPanelAccess()
        assertNull(directory.read(scopeA, web, true, revision))
        publish(latest)
        assertNull(web.cachedPanes(scopeA, 1L, false))
        assertNull(web.cachedPanel(scopeA, entry, 1L))
        assertNull(web.cachedPanel(scopeB, global, 1L))
    }

    @Test(timeout = 10_000)
    fun returningToSshPluginsRecoversFromDroppedHeadersAndInterruptedContributions(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val cookie = "dsh-auth-test=fixture"
            val web = PluginWebHost(server.port, cookie, 4100)
            fun reply(body: String) { server.enqueue(MockResponse().setBody(body)) }
            reply(inventory)
            assertNotNull(web.pluginInventory(false) { true })
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            reply(inventory)
            reply(contributions)
            assertEquals(4, web.conversationPlugins(false, "en", bundles) { true }.choices)
            reply(inventory)
            server.enqueue(MockResponse().setBody(contributions)
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            reply(inventory)
            reply(contributions)
            assertEquals(4, web.conversationPlugins(false, "en", bundles) { true }.choices)
            val paths = listOf("inventory", "inventory", "inventory", "contributions",
                "inventory", "contributions", "inventory", "contributions")
            assertEquals(paths.size, server.requestCount)
            for (path in paths) {
                val request = server.request()
                assertEquals("GET", request.method)
                assertEquals("/dsh-go/v1/$path", request.requestUrl?.encodedPath)
                assertEquals("127.0.0.1:4100", request.getHeader("Host"))
                assertEquals(cookie, request.getHeader("Cookie"))
            }
            server.enqueue(MockResponse().setResponseCode(403))
            assertTrue(checkNotNull(runCatching { web.pluginInventory(false) { true } }.exceptionOrNull())
                .revokesPluginAccess())
            assertEquals(9, server.requestCount)
        }
    }

    @Test fun pluginViewRecoversOnceFromDroppedSocketWithoutRetryingInvokePost(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
            val carrier = PresetTestCarrier { _, _ -> error("unexpected call") }
            val scope = PaneScope(PresetOwnerKey(carrier), "session-1", "en", false, "ssh:1", "2.3.44")
            val panel = ConversationPanelEntry("@acme/meter", "usage", "Usage", "Meter", true, true, false)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(MockResponse().setBody("""{"v":1,"view":{"type":"text","text":"recovered"}}"""))
            val doc = web.pluginView(scope, panel) { true }
            assertEquals("recovered", doc.view.field("text"))
            assertEquals(2, server.requestCount)
            repeat(2) {
                val read = server.request()
                assertEquals("GET", read.method)
                assertEquals("/dsh-go/v1/views/@acme/meter/usage", read.requestUrl?.encodedPath)
                assertEquals(scope.session, read.requestUrl?.queryParameter("sessionId"))
            }

            // The host has accepted the command but drops its reply. Never send it again.
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(MockResponse().setBody("""{}"""))
            val call = PluginInvocation(panel.pkg, panel.id, "panel", scope.target(panel), "en", "run")
            val failure = runCatching { web.pluginInvoke(false, call) { true } }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertEquals(3, server.requestCount)
            val write = server.request()
            assertEquals("POST", write.method)
            assertEquals("/dsh-go/v1/invoke", write.path)
        }
    }

    @Test fun retryAfterZeroNeverReplaysPluginCommandsUploadsOrPickerCompletions(): Unit = runBlocking {
        suspend fun verifyOnce(path: String, send: suspend (PluginWebHost) -> Unit) {
            MockWebServer().use { server ->
                server.start()
                val web = PluginWebHost(server.port, "dsh-auth-test=fixture", 4100)
                // Leave a reusable socket in the read pool. A command must not gamble on
                // that socket still being open across a local or forwarded idle timeout.
                val carrier = PresetTestCarrier { _, _ -> error("unexpected call") }
                val scope = PaneScope(PresetOwnerKey(carrier), "session-1", "en", false, "ssh:1", "2.3.46")
                val panel = ConversationPanelEntry("@acme/meter", "usage", "Usage", "Meter", true, true, false)
                server.enqueue(MockResponse().setBody("""{"v":1,"view":{"type":"text","text":"ready"}}"""))
                assertEquals("ready", web.pluginView(scope, panel) { true }.view.field("text"))
                assertEquals("GET", server.request().method)
                server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
                server.enqueue(MockResponse().setBody("""{"v":1,"file":{"id":"second"}}"""))
                val failure = runCatching { send(web) }.exceptionOrNull()
                assertEquals(path, 2, server.requestCount)
                val request = server.request()
                assertEquals(path, 0, request.sequenceNumber)
                assertEquals("POST", request.method)
                assertEquals(path, request.requestUrl?.encodedPath)
                assertTrue(path, request.bodySize > 0)
                assertTrue(path, failure is IllegalStateException)
            }
        }
        val token = "A-Z_".repeat(8)
        val file = PluginUpload("usage.txt", "text/plain", "selected".encodeToByteArray())
        verifyOnce("/dsh-go/v1/invoke") { web ->
            val call = PluginInvocation("@acme/meter", "usage", "panel", pluginScope(null), "en", "run")
            web.pluginInvoke(false, call) { true }
        }
        verifyOnce("/dsh-go/v1/files/$token/upload") { web ->
            web.picked(false, token, "stream", null, file) { true }
        }
        verifyOnce("/dsh-go/v1/files/$token/complete") { web ->
            web.picked(false, token, "stream", "selected", null) { true }
        }
    }
}
