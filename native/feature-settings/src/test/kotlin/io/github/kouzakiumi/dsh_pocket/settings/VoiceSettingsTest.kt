package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSettingsTest {
    @Test fun selectingACloudProviderNeverEnablesLocalCapture() {
        val catalog = localVoiceCatalog(Json.parseToJsonElement("""
            {"providers":[
                {"id":"net","location":"cloud"},
                {"id":"unknown"},
                {"id":"local","location":"host-local","preparation":{"phase":"standby"}}
            ],"selection":{"providerId":"net"},"maxDurationSeconds":100,"maxAudioBytes":64044}
        """).jsonObject)
        assertFalse(catalog.usable)
        assertEquals(listOf("local"), catalog.providers.map { it.id })
        assertTrue(catalog.copy(selected = "local").usable)
        assertEquals(2, catalog.seconds)
    }

    @Test fun headerRequiresOptInAndEditsKeepOtherSettings() {
        assertFalse(callButtonEnabled(null))
        val json = """{"showInChatHeader":"true","pause":"patient","backdrop":"sea"}"""
        assertFalse(callButtonEnabled(json))
        val saved = editVoiceField(json, "showInChatHeader", JsonPrimitive(true))
        assertTrue(callButtonEnabled(saved))
        assertEquals("patient", callPause(saved))
        assertEquals(JsonPrimitive("sea"), Json.parseToJsonElement(saved).jsonObject["backdrop"])
    }

    @Test fun readingSkipsPrivateContentAndKeepsSurrogatePairsTogether() {
        val text = spokenText("""
            # hello [world](https://example.org/private)
            ~~~
            hidden
            ~~~
            | secret |
            sk-secret123456
            Hi 🌱!
        """.trimIndent())
        assertEquals("hello world\nHi 🌱!", text)
        val parts = speechChunks(text, 4).toList()
        assertTrue(parts.all { it.length <= 4 && !it.last().isHighSurrogate() })
        assertEquals(text, parts.joinToString(""))
    }
}
