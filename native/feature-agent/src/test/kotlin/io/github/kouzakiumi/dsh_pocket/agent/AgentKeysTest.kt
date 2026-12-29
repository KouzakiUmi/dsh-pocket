package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AgentKeysTest {
    private val original = Json.parseToJsonElement("""{"backend":"codex","active":"openai","keys":[
        {"id":"openai","name":"OpenAI","keyTail":"1111","baseUrl":"https://api.openai.com/v1"},
        {"id":"team-a","name":"Team A","keyTail":"2222","baseUrl":"https://example.org/v1"}]}""").jsonObject

    private class Host(var data: JsonObject) : AgentChannel {
        val ops = mutableListOf<String>()
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            ops += op
            return data
        }
    }

    @Test fun newProfilesAvoidTheActualHostStorageIdsIncludingUnicodeAndEquivalentPunctuation() {
        val roster = AgentKeys(original)
        assertEquals("channel-acdf17f4", agentKeyId("团队"))
        assertEquals(agentKeyId("ガ"), agentKeyId("カ\u3099"))
        assertEquals("team-a", agentKeyId(" Team__A "))
        assertEquals("OpenAI 2", roster.newName(agentKeyPresets("codex").single()))
        assertFalse(roster.canSave(" OPENAI ", null))
        assertFalse(roster.canSave("team-a", null))
        assertFalse(roster.canSave("Team A", roster.activeRow))
        assertTrue(roster.canSave("OpenAI", roster.activeRow))
        assertTrue(roster.canSave("OpenAI 2", null))
        assertFalse(roster.canSave("x".repeat(129), null))
        val url = "https://user:pass@example.org:8443/PRIVATE?token=HIDDEN"
        assertFalse(roster.canSave(url, null))
        assertEquals("example.org:8443", agentCredentialLabel(url))
        assertNull(agentCredentialLabel("ssh://user:pass@example.org"))
        val row = AgentKeyRow("example", url, buildJsonObject { put("model", url) })
        assertEquals("example.org:8443", row.displayName)
        assertEquals("API Key", row.detail)
    }

    @Test fun duplicateOrChangedProfilesCannotReceiveASecretOrDeleteAnotherUsersKey() = runBlocking {
        val host = Host(original)
        val store = AgentKeyStore(host, "codex") { true }
        val first = store.load()
        suspend fun add(label: String) = store.save(first, label, "https://example.org/v1", "test", "", "")
        assertTrue(runCatching { add("team---a") }.isFailure)
        assertEquals(listOf("api-keys"), host.ops)
        host.data = Json.parseToJsonElement(original.toString().replace("2222", "3333")).jsonObject
        assertTrue(runCatching { add("personal") }.isFailure)
        assertTrue(runCatching { store.remove(first, first.rows.last()) }.isFailure)
        assertEquals(listOf("api-keys", "api-keys"), host.ops)
        val fresh = store.load()
        host.data = original
        assertTrue(runCatching { store.remove(fresh, fresh.rows.last()) }.isFailure)
        assertTrue(host.ops.all { it == "api-keys" })
    }

    @Test fun aWriteMustConfirmTheRequestedChangeAndNeverReusesTheOldSnapshot() = runBlocking {
        val host = Host(original)
        val store = AgentKeyStore(host, "codex") { true }
        val keys = store.load()
        assertTrue(runCatching { store.use(keys, keys.rows.last()) }.isFailure)
        assertTrue(runCatching { store.use(keys, null) }.isFailure)
        assertEquals(listOf("api-keys", "api-keys", "api-key-use"), host.ops)
        val reloaded = store.load()
        assertTrue(runCatching { store.remove(reloaded, reloaded.rows.last()) }.isFailure)
        assertTrue(runCatching { store.save(store.load(), "Backup", "https://example.org/v1", "test", "", "") }.isFailure)
        assertEquals(1, host.ops.count { it == "api-key-save" })
        host.data = Json.parseToJsonElement("""{"backend":"codex","active":"unknown","keys":[]}""").jsonObject
        assertTrue(runCatching { store.load() }.isFailure)
        host.data = Json.parseToJsonElement("""{"backend":"codex","active":42,"keys":[]}""").jsonObject
        assertTrue(runCatching { store.load() }.isFailure)
    }
}
