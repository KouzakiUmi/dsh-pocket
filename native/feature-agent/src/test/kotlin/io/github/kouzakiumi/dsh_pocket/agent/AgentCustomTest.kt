package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AgentCustomTest {
    private val row = Json.parseToJsonElement("""{"id":"acp:custom-old","label":"Existing","command":"tool","args":["--acp"]}""")
    private val response = buildJsonObject { put("agents", JsonArray(listOf(row))) }
    private class Fake(val reply: suspend (String, JsonObject) -> JsonElement) : AgentChannel {
        val calls = mutableListOf<String>()
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            calls += op
            return reply(op, args)
        }
    }

    @Test fun quotedPathsEmptyArgumentsAndAdjacentFragmentsRoundTripWithoutShellExpansion() {
        val words = listOf("C:\\Program Files\\Example\\agent.exe", "acp", "", "a b", "it's \"ok\"", ";echo")
        assertEquals(words, agentWords(agentCommand(words)))
        assertEquals(listOf("tool", "--dir=two words", "", "\\path"),
            agentWords(""" tool  --dir="two words" '' \path """))
        assertEquals(17, customAgentPresets.size)
        assertEquals("traecli acp serve", customAgentPresets.first().second)
        assertEquals("goose acp", customAgentPresets.last().second)
    }

    @Test fun copilotUsesStdioAndRecognizesOnlyTheCurrentAndPriorPresetCommands() {
        val preset = customAgentPresets.single { it.first == "GitHub Copilot" }
        val words = agentWords(preset.second)
        assertEquals(listOf("copilot", "--acp", "--stdio"), words)
        assertEquals(GuidedAgent.Copilot, GuidedAgent.identify(words))
        assertEquals(GuidedAgent.Copilot, GuidedAgent.identify(agentWords("copilot  --acp")))
        assertNull(GuidedAgent.identify(words + "--allow-all"))
        assertNull(GuidedAgent.identify(listOf("other", "--acp", "--stdio")))
        assertNull(GuidedAgent.identify(listOf("copilot", "login")))
    }

    @Test fun freeModelShortcutsMatchOnlyVerifiedStdioInvocations() {
        val cases = mapOf(
            GuidedAgent.Autohand to listOf("autohand", "--acp"),
            GuidedAgent.Junie to listOf("junie", "--acp=true"),
        )
        for ((agent, argv) in cases) {
            assertEquals(agent.preset, customAgentPresets.single { agent.matches(agentWords(it.second)) })
            assertEquals(argv, agentWords(agent.preset.second))
            assertEquals(agent, GuidedAgent.identify(argv))
            assertNull(GuidedAgent.identify(argv + "--allow-all"))
            assertNull(GuidedAgent.identify(listOf(argv.first(), "--login")))
        }
        assertEquals(GuidedAgent.Autohand, GuidedAgent.identify(agentWords("autohand --mode acp")))
        assertEquals(GuidedAgent.Junie, GuidedAgent.identify(agentWords("junie --acp true")))
        assertNull(GuidedAgent.identify(agentWords("junie --acp=false")))
        assertFalse(customAgentPresets.any { it.second.startsWith("freebuff ") })
    }

    @Test fun onlyTheCurrentRosterCanRemoveItsOriginalRow() = runBlocking {
        var active = true
        val channel = Fake { op, args ->
            if (op == "custom-agents") response else {
                assertEquals(buildJsonObject { put("backend", "acp:custom-old") }, args)
                JsonObject(emptyMap())
            }
        }
        val store = CustomAgentStore(channel) { active }
        val old = store.list()
        val current = store.list()
        assertTrue(runCatching { store.remove(old, old.entries.single()) }.isFailure)
        assertTrue(runCatching { store.remove(current, old.entries.single()) }.isFailure)
        active = false
        assertTrue(runCatching { store.add(current, "X", listOf("tool")) }.isFailure)
        active = true
        store.remove(current, current.entries.single())
        assertFalse(store.owns(current))
        assertEquals(listOf("custom-agents", "custom-agents", "custom-agent-remove"), channel.calls)
    }

    @Test fun lostWriteAcknowledgementIsNotRepeatedAndANewListInvalidatesOldReads() = runBlocking {
        val late = CompletableDeferred<JsonElement>()
        var wait = true
        val channel = Fake { op, args ->
            if (op == "custom-agents") {
                if (wait) late.await() else response
            } else {
                val agent = args.getValue("agent").jsonObject
                assertEquals(JsonPrimitive("Example"), agent["label"])
                assertEquals(JsonPrimitive("agent"), agent["command"])
                assertEquals(JsonArray(listOf(JsonPrimitive("a b"))), agent["args"])
                error("lost")
            }
        }
        val store = CustomAgentStore(channel) { true }
        val first = async(start = CoroutineStart.UNDISPATCHED) { runCatching { store.list() } }
        wait = false
        val selected = store.list()
        late.complete(response)
        assertTrue(first.await().isFailure)
        assertTrue(runCatching { store.add(selected, " Example ", listOf("agent", "a b")) }.isFailure)
        assertEquals(listOf("custom-agents", "custom-agents", "custom-agent-add"), channel.calls)
    }

    @Test fun malformedOrAmbiguousRosterCannotTargetAnInstalledBackend() = runBlocking {
        for (unsafe in listOf(
            JsonArray(listOf(row, row)),
            JsonArray(listOf(JsonObject(row.jsonObject + ("id" to JsonPrimitive("claude"))))),
            JsonArray(listOf(JsonObject(row.jsonObject + ("args" to JsonPrimitive("a"))))),
        )) {
            val channel = Fake { _, _ -> buildJsonObject { put("agents", unsafe) } }
            val store = CustomAgentStore(channel) { true }
            assertTrue(runCatching { store.list() }.isFailure)
            assertEquals(listOf("custom-agents"), channel.calls)
        }
    }
}
