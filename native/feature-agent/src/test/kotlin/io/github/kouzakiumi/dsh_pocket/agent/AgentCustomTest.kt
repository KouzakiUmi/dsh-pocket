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
        assertEquals(15, customAgentPresets.size)
        assertEquals("traecli acp serve", customAgentPresets.first().second)
        assertEquals("goose acp", customAgentPresets.last().second)
    }

    @Test fun copilotUsesStdioAndRecognizesOnlyTheCurrentAndPriorPresetCommands() {
        val preset = customAgentPresets.single { it.first == "GitHub Copilot" }
        val words = agentWords(preset.second)
        assertEquals(listOf("copilot", "--acp", "--stdio"), words)
        assertTrue(isCopilotPreset(words))
        assertTrue(isCopilotPreset(agentWords("copilot  --acp")))
        assertFalse(isCopilotPreset(words + "--allow-all"))
        assertFalse(isCopilotPreset(listOf("other", "--acp", "--stdio")))
        assertFalse(isCopilotPreset(listOf("copilot", "login")))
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
