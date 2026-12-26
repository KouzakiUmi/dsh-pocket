package io.github.kouzakiumi.dsh_pocket.phoneui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class PhoneOperatorModelsTest {
    @Test fun savedKeyIsValidOnlyForTheConfirmedRoute() {
        // Same fixture as DeviceProviderKeys.save. No live vault, server or device.
        val binding = Json.parseToJsonElement("""{
            "endpoint":"https://example.test/v1/messages","api":"anthropic-messages","keyRef":"CUSTOM_TEAM_API_KEY",
            "digest":"66e7c82b49bb291dd09c8e020448311c4a7bb96aeb5c5db769f66812b13a50b5",
            "headersDigest":"92a46125b8f9711f9337ada2a4fc6e10f6d49c91cab868f93a0ea4fcf15255b6"
        }""").jsonObject
        val profile = """{"baseURL":"https://example.test/v1","api":"anthropic-messages",
            "apiKeyEnv":"CUSTOM_TEAM_API_KEY","headers":{"Z":"last","X-Label":"Beta"}}"""
        fun target(source: String, key: String = "fixture-key") =
            OperatorTarget.custom(Json.parseToJsonElement(source).jsonObject, key, binding)
        assertEquals("https://example.test/v1/messages", target(profile)?.endpoint)
        assertNull(target(profile.replace("example.test", "elsewhere.test")))
        assertNull(target(profile.replace("Beta", "Changed")))
        assertNull(target(profile.replace("CUSTOM_TEAM_API_KEY", "OTHER_API_KEY")))
        assertNull(target(profile, "unbound-key"))
        assertNull(OperatorTarget.official(JsonObject(emptyMap()), absent = false, stored = "fixture-key"))
    }
}
