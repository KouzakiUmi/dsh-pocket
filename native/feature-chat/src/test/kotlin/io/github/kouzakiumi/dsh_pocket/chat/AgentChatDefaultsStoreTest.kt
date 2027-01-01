package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgyModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgyModelEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentChatDefaultsStoreTest {
    @Test fun modelPicksAndLearnedOptionsAreIsolatedWhileModeAndBusySendSurvive(): Unit = runBlocking {
        var saved = """{"model":"official","effort":"high","mode":"plan","busySend":"queue","custom":"preserve"}"""
        val store = AgentChatDefaultsStore("ssh.box", { saved }, { _, next -> saved = next; true }, Dispatchers.Unconfined)
        val work = AgentModelRoute.channel("work")
        val home = AgentModelRoute.channel("home")
        val id = "claude"
        val caps = AgentSessionCapabilities(
            models = listOf(AgentOption("shared", "Work only")),
            efforts = listOf(AgentOption("low", "Low")),
        )
        assertTrue(store.learn(id, caps, work))
        assertTrue(store.savePick(id, route = work, model = "shared", effort = "low"))
        val snapshot = store.newChat(id)
        assertEquals("plan", snapshot.mode)
        assertEquals("shared", snapshot.picks(work).model)
        assertEquals("low", snapshot.picks(work).effort)
        assertEquals("official", snapshot.picks(AgentModelRoute.Official).model)
        assertEquals("high", snapshot.picks(AgentModelRoute.Official).effort)
        for (route in listOf(home, AgentModelRoute.Unknown)) {
            val empty = store.load(id, route)
            assertEquals("plan", empty.mode)
            assertEquals("queue", empty.busySend)
            assertTrue(empty.models.isEmpty() && empty.efforts.isEmpty())
            assertNull(snapshot.picks(route).model)
            assertNull(snapshot.picks(route).effort)
        }
        val before = saved
        assertFalse(store.savePick(id, route = AgentModelRoute.Unknown, model = "unverified"))
        assertFalse(store.learn(id, caps, home) { false })
        assertEquals(before, saved)
        assertTrue(store.savePick(id, route = home, busySend = "steer", mode = "default", model = "home"))
        assertTrue(store.savePick(id, route = home, model = null))
        assertNull(store.load(id, home).model)
        val restored = store.load(id, work)
        assertEquals("shared", restored.model)
        assertEquals("low", restored.effort)
        assertEquals("Work only", restored.models.single().label)
        assertEquals("low", restored.efforts.single().id)
        assertEquals("steer", restored.busySend)
        assertEquals("default", restored.mode)
        assertTrue(saved.contains("preserve"))
        assertEquals("official", store.load(id).model)
    }

    @Test fun savePickAndLearnPreserveUnknownKeysAndAllowClearing(): Unit = runBlocking {
        val prefs = mutableMapOf("agent_defaults.ssh.box.acp:agy" to """{"customKey":"keep","mode":"plan"}""")
        val store = AgentChatDefaultsStore(
            hostKey = "ssh.box",
            readPref = { prefs[it] },
            writePref = { k, v -> prefs[k] = v; true },
            io = Dispatchers.Unconfined,
        )
        assertEquals("plan", store.load("acp:agy").mode)
        assertTrue(store.savePick("acp:agy", model = "gemini-4-neon", effort = "high"))
        val after = store.load("acp:agy")
        assertEquals("gemini-4-neon", after.model)
        assertEquals("high", after.effort)
        assertEquals("plan", after.mode)
        assertTrue(prefs.getValue("agent_defaults.ssh.box.acp:agy").contains("\"customKey\":\"keep\""))

        val caps = AgentSessionCapabilities(
            models = listOf(AgentOption("gemini-4-neon", "Gemini Neon")),
            modes = listOf(AgentOption("plan", "Plan")),
            efforts = listOf(AgentOption("high", "High")),
        )
        assertTrue(store.learn("acp:agy", caps))
        val learned = store.load("acp:agy")
        assertTrue(learned.learned)
        assertEquals("gemini-4-neon", learned.model)
        assertEquals(listOf("gemini-4-neon"), learned.models.map { it.id })

        assertTrue(store.savePick("acp:agy", model = null))
        assertNull(store.load("acp:agy").model)
        assertEquals("high", store.load("acp:agy").effort)
    }

    @Test fun newChatKeepsOpaquePairLabelsOnlyFromItsCapturedRoute(): Unit = runBlocking {
        var raw = "{}"
        val store = AgentChatDefaultsStore("ssh.box", { raw }, { _, next -> raw = next; true }, Dispatchers.Unconfined)
        val route = AgentModelRoute.channel("work")
        val pair = AgentOption("gemini-neon", "Orchestrator (Neon)")
        val id = "acp:agy"
        assertTrue(store.learn(id, AgentSessionCapabilities(models = listOf(pair)), route))
        assertTrue(store.savePick(id, model = pair.id, route = route))
        val snapshot = store.newChat(id)
        assertTrue(store.learn(id, AgentSessionCapabilities(models = listOf(pair.copy(label = "Generic"))), route))
        assertEquals(pair, snapshot.picks(route).models.single())
        assertTrue(snapshot.picks(AgentModelRoute.Official).models.isEmpty())
        assertTrue(snapshot.picks(AgentModelRoute.Unknown).models.isEmpty())
        assertTrue(isAgyOrchestrator(pair.id, pair.label))
        val ordinary = AgyModelEntry("gemini-neon-orchestrator2", "Neon")
        assertEquals(ordinary.id, agyOrchestratorChoices(AgyModelCatalog(listOf(ordinary)), "planner").single().id)
    }

    @Test fun orchestratorClearsStandaloneEffortOnlyOnSelectedRoute(): Unit = runBlocking {
        var saved = """{"model":"official","effort":"low"}"""
        val store = AgentChatDefaultsStore("ssh.box", { saved }, { _, next -> saved = next; true }, Dispatchers.Unconfined)
        val route = AgentModelRoute.channel("work")
        val id = "acp:agy"
        assertTrue(store.savePick(id, model = "gemini-4-neon", effort = "high", route = route))
        assertTrue(store.savePick(id, model = "gemini-pro-orchestrator-neon", effort = null, route = route))
        assertEquals("gemini-pro-orchestrator-neon", store.load(id, route).model)
        assertNull(store.newChat(id).picks(route).effort)
        assertEquals("official", store.load(id).model)
        assertEquals("low", store.load(id).effort)
    }

    @Test fun rolesKeepBareModelsAndUnknownCliSelectionsWithoutDuplicatingLabels() {
        val catalog = AgyModelCatalog(listOf(
            AgyModelEntry("gemini-carbon", "Carbon"),
            AgyModelEntry("gemini-4-argon", "Argon"),
            AgyModelEntry("gemini-4-hydrogen", "Hydrogen"),
            AgyModelEntry("gemini-neon-orchestrator", "Orchestrator"),
            AgyModelEntry("gemini-neon-pair", "Orchestrator (Neon)"),
        ))
        assertEquals(listOf("Carbon", "Argon"), agyOrchestratorChoices(catalog, "planner", " carbon ").map { it.label })
        assertEquals(listOf("custom", "gemini-4-hydrogen"),
            agyOrchestratorChoices(catalog, "executor", " custom ").map { it.id })
        assertEquals("custom", agyOrchestratorChoices(null, "executor", "custom").single().id)
    }

    @Test fun orchestratorChoicesFilterExpandAndRetainCustomCurrentValue() {
        val catalog = AgyModelCatalog(listOf(
            AgyModelEntry("gemini-pro-orchestrator-neon", "Orchestrator (Neon)"),
            AgyModelEntry("gemini-4-neon", "Gemini Neon", listOf("low", "high")),
            AgyModelEntry("gemini-helium", "Gemini Helium", listOf("medium")),
            AgyModelEntry("claude-opus-5-5", "Claude Opus", listOf("high")),
            AgyModelEntry("claude-sonnet-5-5", "Claude Sonnet", listOf("low")),
        ))
        val planners = agyOrchestratorChoices(catalog, "planner", "custom-planner")
        assertEquals(
            listOf("custom-planner", "gemini-4-neon-low", "gemini-4-neon-high", "claude-opus-5-5-high"),
            planners.map { it.id },
        )
        assertFalse(planners.any { it.id.contains("orchestrator") })
        assertEquals(3, agyOrchestratorChoices(catalog, "planner", "Gemini Neon (High)").size)
        val onlyExecutor = AgyModelCatalog(listOf(AgyModelEntry("gemini-helium", "Helium", listOf("high"))))
        assertTrue(agyOrchestratorChoices(onlyExecutor, "planner").isEmpty())
        assertTrue(agyOrchestratorChoices(catalog, "unknown").isEmpty())

        val executors = agyOrchestratorChoices(catalog, "executor", "")
        assertEquals(
            listOf("gemini-4-neon-low", "gemini-4-neon-high", "gemini-helium-medium", "claude-sonnet-5-5-low"),
            executors.map { it.id },
        )
    }

    @Test fun busySendRoundTripsClearsBumpsRevisionAndResolvesPrecedence(): Unit = runBlocking {
        val prefs = mutableMapOf<String, String>()
        val store = AgentChatDefaultsStore(
            hostKey = "ssh.box",
            readPref = { prefs[it] },
            writePref = { k, v -> prefs[k] = v; true },
            io = Dispatchers.Unconfined,
        )
        val before = AgentChatDefaultsStore.revision.value
        assertNull(store.load("acp:agy").busySend)
        assertFalse(store.savePick("acp:agy", busySend = "invalid"))
        assertTrue(store.savePick("acp:agy", busySend = "steer"))
        assertEquals("steer", store.load("acp:agy").busySend)
        assertTrue(AgentChatDefaultsStore.revision.value > before)
        // KEEP_DEFAULT_VALUE leaves busySend untouched.
        assertTrue(store.savePick("acp:agy", mode = "plan"))
        assertEquals("steer", store.load("acp:agy").busySend)
        // null clears busySend back to default.
        assertTrue(store.savePick("acp:agy", busySend = null))
        assertNull(store.load("acp:agy").busySend)

        // Precedence: per-Agent override > host setting > Claude/Codex steer vs ACP queue.
        assertTrue(resolveAgentBusySteer("acp:agy", perAgent = "steer", hostBusyEnter = "queue"))
        assertFalse(resolveAgentBusySteer("claude", perAgent = "queue", hostBusyEnter = "steer"))
        assertTrue(resolveAgentBusySteer("acp:agy", perAgent = null, hostBusyEnter = "steer"))
        assertFalse(resolveAgentBusySteer("claude", perAgent = null, hostBusyEnter = "queue"))
        assertTrue(resolveAgentBusySteer("claude", perAgent = null, hostBusyEnter = null))
        assertTrue(resolveAgentBusySteer("codex", perAgent = null, hostBusyEnter = null))
        assertFalse(resolveAgentBusySteer("acp:agy", perAgent = null, hostBusyEnter = null))
    }
}
