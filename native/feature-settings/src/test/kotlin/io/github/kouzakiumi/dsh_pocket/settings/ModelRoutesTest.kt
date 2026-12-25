package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ModelRoutesTest {
    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private val routes = ModelRoutes(object : AgentChannel {
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            calls.add(op to args)
            return if (op == "channels") Json.parseToJsonElement(
                """{"channels":[{"id":"a","name":"Test","endpoints":{"openai":"https://example.org"},"models":["one"],"hasKey":true,"fits":["agent"]}],"targets":[{"backend":"agent"}]}"""
            ) else Json.parseToJsonElement("""{"channel":{"id":"a"}}""")
        }
    })

    @Test fun unchangedAddressOmitsSecretAndChecksReadback(): Unit = runBlocking {
        val old = routes.load().rows.single()
        routes.save(old, old.name, old.endpoints, old.models, "")
        assertEquals(listOf("channels", "channel-save", "channels"), calls.map { it.first })
        assertFalse("key" in calls[1].second)
        assertEquals("a", calls[1].second["channelId"]?.jsonPrimitive?.content)
    }

    @Test fun newOriginCannotInheritCredentialAndAssignmentNeverRetries(): Unit = runBlocking {
        val old = routes.load().rows.single()
        assertTrue(runCatching {
            routes.save(old, old.name, mapOf("openai" to "https://example.net"), old.models, "")
        }.isFailure)
        assertTrue(runCatching { routes.assign(old, "agent", true) }.exceptionOrNull() is DshProtocolException)
        assertEquals(listOf("channels", "channel-use", "channels"), calls.map { it.first })
        assertEquals(JsonPrimitive(false), calls[1].second["restartLive"])
    }
}
