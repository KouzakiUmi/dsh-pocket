package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class PluginIslandTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun readyPageSurvivesAnOptionalUnauthorizedAssetButNotDocumentOrBridgeFailure() {
        assertFalse(fatalPluginHttpError(false, 401, "/assets/icon.png", mountedPageIsland = true))
        assertTrue(fatalPluginHttpError(false, 401, "/assets/icon.png", mountedPageIsland = false))
        assertTrue(fatalPluginHttpError(false, 401, "/dsh-go/v1/inventory", mountedPageIsland = true))
        assertTrue(fatalPluginHttpError(false, 401, "/api/login", mountedPageIsland = true))
        assertTrue(fatalPluginHttpError(true, 401, "/", mountedPageIsland = true))
        assertTrue(fatalPluginHttpError(true, 500, "/", mountedPageIsland = true))
    }

    @Test fun onlySettingsAndTheHiddenProbeRefuseAutomaticWorkspaceWrites() {
        val settings = listOf(SETTINGS_SECTION, SETTINGS_TAB, GENERAL_ITEM, DETAIL_SECTION) + configSlots
        val embedded = settings.map { PluginIsland(it, "example", "cell", null) } +
            PluginIsland("probe", "", "", null, probeBoot = "v1")
        for (page in embedded) {
            assertTrue(page.blocksWorkspaceBootstrap("POST", "/api/workspace/initializeDefault"))
            assertTrue(page.blocksWorkspaceBootstrap("POST", "/api/session/create"))
            assertFalse(page.blocksWorkspaceBootstrap("GET", "/api/session/create"))
            assertFalse(page.blocksWorkspaceBootstrap("POST", "/api/session/created"))
            assertFalse(page.blocksWorkspaceBootstrap("POST", "/api/unified-router"))
            assertFalse(page.blocksWorkspaceBootstrap("POST", "/api/settings/mutate"))
            assertFalse(page.blocksWorkspaceBootstrap("POST", "/dsh-go/v1/occupancy"))
            assertFalse(page.copy(session = "explicit").blocksWorkspaceBootstrap("POST", "/api/session/create"))
        }
        for (slot in listOf(OVERLAY, CORDIS, "sidebar.right.pane.tab", SIDEBAR_FOOTER, "dsh-go.chat", "unknown")) {
            assertFalse(PluginIsland(slot, "example", "cell", null)
                .blocksWorkspaceBootstrap("POST", "/api/session/create"))
        }
    }

    @Test fun probeRequiresTheSameColdBootAndNoSessionOrNavigationTarget() {
        val cold = json("""{"v":1,"currentRev":"new","slots":null,"occupancy":null}""")
        val probe = PluginIsland("probe", "", "", null, probeBoot = cold.seatProbeBoot())
        assertTrue(probe.valid(cold))
        assertTrue(probe.valid(json("""{"v":1,"currentRev":"new","bootRev":"old","slots":{}}""")))
        assertFalse(probe.valid(json("""{"v":1,"currentRev":"new","bootRev":"new","slots":{}}""")))
        assertFalse(probe.valid(json("""{"v":1,"currentRev":"another","slots":null}""")))
        assertFalse(probe.copy(session = "private").valid(cold))
        assertTrue(probe.target().isEmpty())
        assertTrue(runCatching { probe.openTarget() }.isFailure)
        assertFalse(probe.accepts(json("""{"t":"ready","slot":"probe","load":2}"""), 2))
        assertTrue(probe.accepts(json("""{"t":"ready","slot":"probe","load":2,"probe":true}"""), 2))
    }

    @Test fun overlaysStayOptInUntilThisHostIsReadyAndRespectEveryExplicitSeatMode() {
        val prefs = updatedOverlays(updatedOverlays(null, "local:local", "a", true), "ssh:one", "a", false)
        val saved = overlaySettings(prefs, "local:local")
        assertFalse(PluginSeats().overlayEnabled("a", saved, false))
        assertTrue(PluginSeats().overlayEnabled("a", saved, true))
        assertFalse(PluginSeats().overlayEnabled("a", overlaySettings(prefs, "ssh:one"), true))
        assertFalse(PluginSeats().overlayEnabled("a", overlaySettings(prefs, "ssh:two"), true))
        assertTrue(overlaySettings("corrupt", "ssh:two").isEmpty())
        fun seats(mode: String) = PluginSeats(mapOf(OVERLAY to mapOf("a" to mode)))
        for (mode in listOf("web", "hidden", "native")) assertFalse(seats(mode).overlayEnabled("a", saved, true))
        assertTrue(seats("island").overlayEnabled("a", emptyMap(), true))
    }

    @Test fun overlaysNeedAnEnabledDeclaredOccupantAndCannotTakeUnknownOrStaleRegions() {
        val bundles = listOf(PluginBundle("tools", enabled = true, installed = true))
        val raw = """{"v":1,"slots":{"shell.overlay":[
            {"package":"tools","cell":"bar"},{"package":"tools","cell":"bar"},
            {"package":"other","cell":"missing"},{"package":"tools","cell":"inferred","inferred":true},
            {"package":"tools","cell":"official","official":true},{"package":"tools","cell":""}
        ]}}"""
        val spec = conversationPluginsFrom(bundles, json(raw), null, "en").overlays.single()
        assertEquals("bar", spec.cell)
        assertEquals("#dsh-go-island=shell.overlay", spec.fragment)
        assertTrue(spec.valid(json(raw)))
        assertFalse(spec.valid(json(raw.replace("bar", "gone"))))
        assertTrue(spec.target().isEmpty())
        assertTrue(runCatching { spec.copy(session = "leak").target() }.isFailure)
        val hit = json("""{"rects":[[1,2,3,4],[2,3,0,5]]}""").overlayRects()!!.single()
        assertEquals(4f, hit.right, 0f)
        assertEquals(6f, hit.bottom, 0f)
        assertNull(json("""{"rects":[[0,"0",3,4]]}""").overlayRects())
        assertNull(json("""{"rects":[[0,0,3,4],[0]]}""").overlayRects())
        val tooMany = List(17) { "[0,0,1,1]" }.joinToString(",")
        assertNull(json("""{"rects":[$tooMany]}""").overlayRects())
        assertEquals(1, pluginViewLimit(true, 12L shl 30))
        assertEquals(1, pluginViewLimit(false, 4L shl 30))
        assertEquals(2, pluginViewLimit(false, 6L shl 30))
        assertEquals(3, pluginViewLimit(false, 10L shl 30))
    }

    @Test fun sessionAndTabTargetsPreserveTheExactRegisteredIdsAndNeverExposeAGlobalSession() {
        val page = ConversationWebPage("conversation.view", "meter", "snap", "Status", listOf("状态", "Status"))
        val view = page.island("same&other=2")
        assertEquals(json("""{"session":"same&other=2","then":{"view":{"id":"snap","names":["状态","Status"]}}}"""),
            view.target())
        val tab = page.copy(slot = "sidebar.right.pane.tab", cell = "a b#/c").island("chat")
        assertEquals("#dsh-go-tab=a%20b%23%2Fc", tab.fragment)
        val global = page.copy(slot = "main").island("private")
        assertNull(global.target().field("session"))
        assertTrue(runCatching { global.copy(session = "private").target() }.isFailure)
        assertTrue(runCatching { view.copy(slot = "arbitrary.route").target() }.isFailure)
        assertTrue(runCatching { view.copy(session = "").target() }.isFailure)
    }

    @Test fun staleAndReassignedSlotsCannotBecomeVisible() {
        val view = PluginIsland("conversation.view", "meter", "snap", "s")
        val raw = """{"v":1,"bootRev":"a","currentRev":"a","slots":{"conversation.view":[{"package":"meter","cell":"snap"}]}}"""
        assertTrue(view.valid(json(raw)))
        assertFalse(view.valid(json(raw.replace("meter", "other"))))
        assertFalse(view.valid(json(raw.replace("bootRev\":\"a", "bootRev\":\"b"))))
        val ready = json("""{"t":"ready","slot":"conversation.view","cell":"snap","load":4}""")
        assertTrue(view.accepts(ready, 4))
        assertFalse(view.accepts(ready, 5))
        assertFalse(view.copy(cell = "wrong").accepts(ready, 4))
    }

    @Test fun cordisRequiresMatchingDynamicOwnerAndVersionInTheOwningSession() {
        val plugin = checkNotNull(CordisPlugin.parse(json("""{"pluginId":"todo","agentId":"mine",
            "packages":[{"packageId":"version","hasClientHalf":true}]}""")))
        val inventory = """{"v":1,"slots":{"tool.view.cordis":[{"package":"dyn/todo","cell":"todo.version"}]}}"""
        assertNull(plugin.island(json(inventory.replace("dyn/todo", "dyn/other"))))
        assertNull(plugin.island(json(inventory.replace("todo.version", "todo.outdated"))))
        val spec = checkNotNull(plugin.island(json(inventory)))
        assertEquals(json("""{"session":"mine"}"""), spec.target())
        val regular = json(inventory.replace("dyn/todo", "todo"))
        fun seat(mode: String) = PluginSeats(mapOf(CORDIS to mapOf("todo" to mode)))
        assertEquals("todo", plugin.island(regular, seat("island"))?.pkg)
        for (mode in listOf("hidden", "web", "native")) assertNull(plugin.island(regular, seat(mode)))
    }
}
