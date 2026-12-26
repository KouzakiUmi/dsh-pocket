package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSettingsTest {
    @Test fun temporaryRemoteInputOnlyBelongsToTheExplicitlySelectedLogin() {
        val selected = VoiceInputSelection()
        val original = String(charArrayOf('a'))
        val relogged = String(charArrayOf('a'))
        assertEquals("unselected", selected.resolve("engine", original))
        selected.select(original)
        assertEquals("engine", selected.resolve("system", original))
        assertEquals("system", selected.resolve("system", relogged))
        assertEquals("unselected", selected.resolve("engine", relogged))
        assertEquals("auto", selected.resolve(null, null))
        selected.select(null)
        assertFalse(selected.allows(original))
        assertEquals("engine", selected.resolve("engine", null))
    }

    @Test fun aSystemErrorCanOnlyRestartOnTheLocalEngineBeforeAResultOrRelease() {
        assertTrue(retryWithVoiceModel("auto", 5, true, ""))
        for (code in listOf(6, 7, 9)) assertFalse(retryWithVoiceModel("auto", code, true, ""))
        assertFalse(retryWithVoiceModel("auto", 5, true, "kept"))
        assertFalse(retryWithVoiceModel("auto", 5, false, ""))
        assertFalse(retryWithVoiceModel("system", 5, true, ""))
        assertFalse(retryWithVoiceModel("engine", 5, true, ""))
    }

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

    @Test fun savedKeysStayOnTheSameOperationOriginAndPath() {
        val profile = VoiceProfile(true, "https://speech.example/v1", "whisper-1")
        assertEquals("https://speech.example/v1/audio/transcriptions", profile.endpoint().toString())
        assertTrue(profile.sameService(profile.copy(base = "https://speech.example/v1/")))
        assertFalse(profile.sameService(profile.copy(input = false, voice = "alloy")))
        for (base in listOf("https://other.example/v1", "https://speech.example/v2", "https://speech.example:8443/v1")) {
            assertFalse(profile.sameService(profile.copy(base = base)))
        }
        for (base in listOf("http://speech.example", "https://user@speech.example/v1", "https://speech.example?key=value",
            "https://speech.example/v1/../v2", "https://speech.example/#fragment")) {
            assertFalse(profile.copy(base = base).valid())
        }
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
