package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VoiceScribeSettingsTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.forTag("zh")

    private class Fake : ScribeTransport {
        var saved = ScribeData("", "", listOf(ScribeProvider("api.groq.com", "whisper", true)), "voice/hot.txt", 3, "")
        var reject = true
        val writes = mutableListOf<Pair<ScribeField, String>>()
        override suspend fun read(current: () -> Boolean) = saved
        override suspend fun write(field: ScribeField, value: String, current: () -> Boolean) {
            check(!reject) { "PRIVATE" }
            writes += field to value
            saved = saved.changed(field, value)
        }
    }

    @Test fun onlyLanguageAndPromptAreEditableAndRetryUsesTheSameDraft() {
        val api = Fake()
        val controller = ScribeController(api) { true }
        rule.setContent { DshTheme(darkTheme = true) { VoiceScribePage(controller, s, true, false) {} } }
        rule.onNodeWithTag("scribe-language").performClick()
        rule.onNodeWithTag("engine.input").performTextReplacement(" zh ")
        rule.onNodeWithTag("engine.apply").performClick()
        rule.onNodeWithTag("engine.editor.error").assertExists()
        rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
        rule.runOnIdle { api.reject = false }
        rule.onNodeWithTag("engine.apply").performClick()
        rule.onNodeWithTag("engine.input").assertDoesNotExist()
        rule.onNodeWithTag("scribe-polishPrompt").performClick()
        rule.onNodeWithTag("engine.input").performTextReplacement("Keep words.\n保留原意。")
        rule.onNodeWithTag("engine.apply").performClick()
        rule.onNodeWithTag("scribe-polishPrompt").performClick()
        rule.onNodeWithTag("engine.reset").performClick()
        rule.onNodeWithText(s.commonConfirm).performClick()
        rule.runOnIdle {
            assertEquals(listOf(ScribeField.Language to "zh", ScribeField.Prompt to "Keep words.\n保留原意。",
                ScribeField.Prompt to ""), api.writes)
        }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s.voiceScribeHotwordRules(3)))
        rule.onNodeWithText(s.voiceScribeHotwordRules(3)).assertHasNoClickAction()
        rule.onNodeWithText("api.groq.com · " + s.voiceScribeKeySet).assertHasNoClickAction()
    }

    @Test fun theEditorCannotOutliveItsHostEvenIfTheHostReturns() {
        val api = Fake()
        val active = mutableStateOf(true)
        val controller = ScribeController(api) { active.value }
        rule.setContent { DshTheme(darkTheme = false) { VoiceScribePage(controller, s, active.value, false) {} } }
        rule.onNodeWithTag("scribe-language").performClick()
        rule.onNodeWithTag("engine.input").performTextInput("changed")
        rule.runOnIdle { active.value = false }
        rule.onNodeWithText(s.voiceScribeHostChanged).assertExists()
        rule.onNodeWithTag("engine.apply").assertDoesNotExist()
        rule.runOnIdle { active.value = true }
        rule.onNodeWithText(s.voiceScribeHostChanged).assertExists()
        rule.runOnIdle { assertEquals(0, api.writes.size) }
    }

    @Test fun relayExplainsTheUnavailableTransport() {
        lateinit var back: OnBackPressedDispatcher
        var exits = 0
        rule.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            DshTheme(darkTheme = false) { VoiceScribePage(null, s, true, true) { exits++ } }
        }
        rule.onNodeWithText(s.webRelayUnavailable).assertExists()
        rule.onNodeWithTag("scribe-refresh").assertDoesNotExist()
        rule.onNodeWithTag("scribe-language").assertDoesNotExist()
        rule.runOnIdle {
            back.onBackPressed()
            assertEquals(1, exits)
        }
    }
}
