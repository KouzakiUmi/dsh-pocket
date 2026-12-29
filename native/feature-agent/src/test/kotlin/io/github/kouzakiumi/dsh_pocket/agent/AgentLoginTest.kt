package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentLoginTest {
    @Test
    fun aCustomServiceOnTheOfficialUrlKeepsItsOwnNameAndPiShowsTheFullModelList() {
        val keys = AgentKeys(Json.parseToJsonElement("""{"active":"a","keys":[
            {"id":"a","name":"Team","baseUrl":"https://api.openai.com/v1","keyTail":"masked1234"},
            {"id":"b","name":"OpenAI","baseUrl":"https://api.openai.com/v1/"},
            {"id":"c","name":"Endpoint","model":"first[1m], second, third[1m]"}]}""").jsonObject)
        val presets = agentKeyPresets("codex")
        assertNull(presets.initialPreset(keys.activeRow))
        assertEquals("OpenAI", presets.initialPreset(keys.rows[1])?.name)
        assertEquals("API Key …1234", keys.rows.first().detail)
        assertEquals("api.openai.com", keys.rows.first().endpointHost)
        assertNull(keys.rows.last().endpointHost)
        fun host(url: String) = AgentKeyRow("a", "Team", buildJsonObject { put("baseUrl", url) }).endpointHost
        assertEquals("example.org:8443", host("https://user:example@example.org:8443/private?token=hidden#value"))
        assertNull(host("file:///private"))
        assertNull(host("broken url"))
        assertEquals("API Key · first, second, third", keys.rows.last().detail)
        assertEquals("Team", agentKeyName(" Team ", "https://api.openai.com/v1", false))
        assertEquals("example.org", agentKeyName("", "https://example.org/v1", false))
    }

    @Test
    fun onlyAnUnambiguousActiveRowCanCompleteAKeyBasedChoice() {
        fun active(json: String) = AgentKeys(Json.parseToJsonElement(json).jsonObject).hasActiveKey()
        assertEquals(false, active("""{"keys":[{"id":"a"}]}"""))
        assertEquals(false, active("""{"active":"missing","keys":[{"id":"a"}]}"""))
        assertEquals(false, active("""{"active":"a","keys":[{"id":"a"},{"id":"a"}]}"""))
        assertEquals(true, active("""{"active":"a","keys":[{"id":"b"},{"id":"a"}]}"""))
    }

    @Test
    fun agyReconcilesAccountStatusWithoutStaleMissingPromptOrKeyShadowing() {
        val staleMissing = AgentBackendInfo(
            id = "acp:agy",
            label = "Antigravity",
            acp = true,
            installed = true,
            oauth = "missing",
            auth = "missing",
        )
        assertEquals("ok", agentKnownAccountAuth(staleMissing, checked = "ok"))
        assertEquals("ok", agentKnownAccountAuth(staleMissing.copy(oauth = "ok"), checked = "missing"))
        assertEquals("unknown", agentKnownAccountAuth(staleMissing, checked = "missing", justSignedIn = true))
        assertEquals("unknown", agentKnownAccountAuth(staleMissing, checked = "unknown"))
        assertEquals("missing", agentKnownAccountAuth(staleMissing))

        val withKey = AgentBackendInfo(
            id = "claude",
            label = "Claude",
            acp = false,
            installed = true,
            auth = "ok",
            apiKey = buildJsonObject { put("id", "k1") },
        )
        assertNull(agentKnownAccountAuth(withKey, keyActive = true))
        assertEquals("ok", agentKnownAccountAuth(withKey, checked = "ok", keyActive = true))
        assertEquals("missing", agentKnownAccountAuth(withKey, checked = "missing", keyActive = true))

        val kiroOauth = AgentBackendInfo(id = "acp:kiro", label = "Kiro", acp = true, installed = true, oauth = "ok")
        assertEquals("ok", agentKnownAccountAuth(kiroOauth))
        assertEquals("unknown", agentKnownAccountAuth(kiroOauth, checked = "unknown"))
        assertEquals("missing", agentKnownAccountAuth(kiroOauth.copy(oauth = "missing")))
        assertNull(agentKnownAccountAuth(kiroOauth.copy(oauth = "missing", cliConfigured = true)))
        assertEquals("ok", agentKnownAccountAuth(kiroOauth.copy(oauth = "missing", cliConfigured = true), checked = "ok"))
        val qwenOauth = AgentBackendInfo(id = "acp:qwen", label = "Qwen", acp = true, installed = true, oauth = "ok")
        assertEquals("ok", agentKnownAccountAuth(qwenOauth))
    }
}
