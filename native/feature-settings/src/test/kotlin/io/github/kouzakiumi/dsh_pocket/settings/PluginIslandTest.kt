package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class PluginIslandTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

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
