package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSettingsTest {
    @Test fun voiceSummaryUsesTheSameModeAsTheEditorAndHidesAnUnselectedRelay() {
        val s = L10n.forTag("en")
        val selection = VoiceInputSelection()
        val current = Any()
        selection.select(current)
        assertEquals(s.voiceModeEngine, s.voiceModeLabel(selection.resolve("system", current)))
        assertNull(s.voiceModeLabel(selection.resolve("engine", Any())))
        assertEquals(s.voiceModeAuto, s.voiceModeLabel(selection.resolve(null, null)))
        assertEquals(s.voiceModeCloud, s.voiceModeLabel("cloud"))
        assertEquals(s.voiceModeSystem, s.voiceModeLabel("system"))
        assertEquals(s.voiceModeDeepseek, s.voiceModeLabel("deepseek"))
        assertNull(s.voiceModeLabel("unknown"))
    }

    @Test fun presetRequestsUseTheSelectedContractAndNeverInterpretSpeechAsJson() {
        val message = "note \"quoted\"\n{voice}"
        for (preset in SpeechPreset.entries) {
            val route = VoiceSpeechRoute(preset, style = "read slowly")
            val request = route.request(message, "fixture").build()
            val bytes = Buffer()
            checkNotNull(request.body).writeTo(bytes)
            val data = Json.parseToJsonElement(bytes.readUtf8()).jsonObject
            assertEquals(preset.endpoint, request.url.toString())
            assertEquals("Bearer fixture", request.header("Authorization"))
            assertEquals(if (preset == SpeechPreset.mimo) "fixture" else null, request.header("api-key"))
            val actual = when (preset) {
                SpeechPreset.mimo -> data.getValue("messages").jsonArray.last().jsonObject["content"]
                SpeechPreset.bailian -> data.getValue("input").jsonObject["text"]
                else -> data["input"]
            }
            assertEquals(message, actual?.jsonPrimitive?.content)
            if (preset == SpeechPreset.openai) assertEquals(JsonPrimitive("read slowly"), data["instructions"])
            if (preset == SpeechPreset.siliconflow) {
                assertEquals(JsonPrimitive("FunAudioLLM/CosyVoice2-0.5B:claire"), data["voice"])
            }
        }
    }

    @Test fun customRequestsKeepTheDestinationFixedAndRejectCredentialForwarding() {
        val route = VoiceSpeechRoute(null, url = "https://example.test/tts?input={text}", post = false)
        val text = "secret & spare?#"
        val request = route.request(text, "X-Api-Key: fixture").build()
        assertEquals("GET", request.method)
        assertEquals("fixture", request.header("x-api-key"))
        assertEquals(text, request.url.queryParameter("input"))
        assertEquals("https://example.test/tts", route.destination().toString())
        assertFalse(route.sameService(route.copy(url = route.url.replace("example", "other"))))
        assertFalse(route.sameService(route.copy(post = true)))
        assertFalse(route.validSecret("Host: other.test"))
        assertFalse(route.validSecret("X-Api-Key: foo\nX-API-KEY: bar"))
        assertFalse(route.validSecret("Content-Length: 8"))
        assertFalse(route.toString().contains("example.test"))
        for (url in listOf("http://example.test?q={text}", "https://{text}.example.test",
            "https://example.test/{text}", "https://user@example.test?q={text}", "https://example.test")) {
            assertFalse(route.copy(url = url).valid())
        }
        val post = VoiceSpeechRoute(null, url = "https://example.test/read")
        val bytes = Buffer()
        checkNotNull(post.request(text + "\n\"", "").build().body).writeTo(bytes)
        assertEquals(text + "\n\"", Json.parseToJsonElement(bytes.readUtf8()).jsonObject["text"]?.jsonPrimitive?.content)
    }

    @Test fun audioFieldSupportsArraysDataUrlsAndScopedDownloadsWithoutRealNetwork() = runBlocking {
        val route = VoiceSpeechRoute(null, url = "https://voice.test/tts", field = "result.0.audio")
        fun response(value: String) = """{"result":[{"audio":"$value"}]}""".toByteArray()
        assertEquals("hello", route.decode(response("data:audio/wav;base64,aGVsbG8=")) { error("no URL") }.decodeToString())
        assertEquals("clip", route.decode(response("https://voice.test/clip")) { "clip".toByteArray() }.decodeToString())
        var attempted = false
        for (url in listOf("https://other.test/clip", "http://voice.test/clip", "https://voice.test:444/clip")) {
            assertTrue(runCatching { route.decode(response(url)) { attempted = true; byteArrayOf(1) } }.isFailure)
        }
        assertFalse(attempted)
    }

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
