package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class VoiceSpeechEditorTest {
    @get:Rule val compose = createComposeRule()
    private val prefs = FlutterSharedPrefsStore(InstrumentationRegistry.getInstrumentation().targetContext,
        "test_voice_routes")
    private val secure = ConcurrentHashMap<String, String>()
    private val routes = SpeechRoutes(prefs, object : SecretStore {
        override suspend fun read(key: String) = secure[key]
        override suspend fun write(key: String, value: String) { secure[key] = value }
        override suspend fun delete(key: String) { secure.remove(key) }
        override suspend fun contains(key: String) = secure.containsKey(key)
        override suspend fun deleteAll() = error("unrelated credentials")
        override suspend fun readAll() = error("unrelated credentials")
    })
    @After fun clean() { prefs.clear() }
    private fun await(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun presetRequiresAConfirmedMigrationThenRemembersEachVoiceWithoutExposingKeys() {
        prefs.clear()
        val old = """{"source":"preset","preset":"openai","presetVoices":{"openai":"nova"},"follow":true}"""
        assertTrue(prefs.putString(OUTPUT_KEY, old))
        secure["speech_voice_preset_keys"] = """{"openai":"fixture-key"}"""
        runBlocking { assertTrue(runCatching { routes.selected(old) }.isFailure) }
        var visible by mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (visible) VoiceSpeechEditor(L10n.forTag("en"), routes, SpeechPreset.openai,
                    { true }, { fail("unexpected cancel") }, { visible = false })
            }
        }
        await("voice-preset-name")
        compose.onNodeWithTag("voice-preset-name").assertTextContains("nova")
        compose.onNodeWithText("fixture-key", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("voice-choice-echo").performScrollTo().performClick()
        compose.onNodeWithTag("voice-route-save").performClick()
        compose.waitUntil(5_000) { !visible }
        val selected = checkNotNull(prefs.string(OUTPUT_KEY))
        assertFalse(selected.contains("fixture-key"))
        assertTrue(selected.contains("\"follow\":true"))
        runBlocking {
            val route = checkNotNull(routes.selected(selected).route)
            assertEquals("echo", route.voice)
            assertEquals("fixture-key", routes.token(route))
            assertFalse(routes.editor(SpeechPreset.mimo).second)
        }
        compose.runOnIdle { visible = true }
        await("voice-preset-name")
        compose.onNodeWithTag("voice-preset-name").assertTextContains("echo")
        compose.onNodeWithText("fixture-key", substring = true).assertDoesNotExist()
    }

    @Test fun changingCustomEndpointCannotRetainOrReplayHeadersFromTheOldOne() = runBlocking {
        prefs.clear()
        val route = VoiceSpeechRoute(null, url = "https://old.example.test/speak")
        routes.save(route, "X-Key: fixture")
        val previous = checkNotNull(prefs.string(OUTPUT_KEY))
        val next = route.copy(url = "https://new.example.test/speak")
        assertTrue(runCatching { routes.save(next, null) }.isFailure)
        assertEquals("X-Key: fixture", routes.token(route))
        routes.save(next, "")
        assertTrue(runCatching { routes.token(route) }.isFailure)
        assertEquals("", routes.token(next))
        assertFalse(previous.contains("fixture"))
    }

    @Test fun presetEditorSeparatesSourceCredentialsAndVoiceGroups() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                VoiceSpeechEditor(L10n.forTag("en"), routes, SpeechPreset.openai, { true }, {}, {})
            }
        }
        await("voice-preset-name")
        for (tag in listOf("voice-group-source", "voice-group-credentials", "voice-group-voice")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("voice-preset-openai").assertExists()
        compose.onNodeWithTag("voice-route-key").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("voice-preset-name").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("voice-group-request").assertDoesNotExist()
    }

    @Test fun customEditorSeparatesServiceCredentialsAndRequestGroups() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                VoiceSpeechEditor(L10n.forTag("en"), routes, null, { true }, {}, {})
            }
        }
        await("voice-custom-url")
        for (tag in listOf("voice-group-service", "voice-group-credentials", "voice-group-request")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("voice-custom-body").assertExists()
        compose.onNodeWithTag("voice-custom-field").assertExists()
        compose.onNodeWithTag("voice-group-source").assertDoesNotExist()
    }
}
