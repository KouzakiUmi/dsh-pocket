package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VoiceCallPageTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.of(L10nLocale.En)

    @Test fun callKeysCaptionsAndManualRequestUseTheOwningConversation() {
        var phase by mutableStateOf(CallPhase.Listening)
        var muted by mutableStateOf(false)
        var speaker by mutableStateOf(true)
        var last = ""
        rule.setContent {
            DshTheme(darkTheme = true) {
                VoiceCallPage(s, "Original chat", phase, null, muted, speaker, CallChoices(), 0L,
                    "Question", "Reply", null, true, { .4f }, { muted = !muted },
                    { last = "end" }, { speaker = !speaker }, { phase = CallPhase.Listening },
                    { last = "transcript" }, { last = "settings" }) {
                    Button(onClick = { last = "request" }) { Text("Review") }
                }
            }
        }
        rule.onNodeWithText("Original chat").assertIsDisplayed()
        rule.onNodeWithText(s.speechCallListening).assertExists()
        rule.onNodeWithTag("call-mute").performClick()
        rule.onNodeWithText(s.speechCallMuted).assertExists()
        rule.onNodeWithTag("call-speaker").performClick()
        rule.onNodeWithContentDescription(s.speechCallEarpiece).assertExists()
        rule.onNodeWithTag("call-captions").performClick()
        rule.runOnIdle { assertEquals("transcript", last) }
        rule.onNodeWithTag("call-backdrop").performClick()
        rule.runOnIdle { assertEquals("settings", last); phase = CallPhase.Speaking }
        rule.onNodeWithText(s.speechCallSpeaking).assertExists()
        rule.onNodeWithTag("call-light").performClick()
        rule.onNodeWithText("Review").performClick()
        rule.runOnIdle { assertEquals("request", last); assertEquals(CallPhase.Listening, phase) }
        rule.onNodeWithTag("call-hang-up").performClick()
        rule.runOnIdle { assertEquals("end", last) }
    }

    @Test fun liveTranscriptFollowsNewTurnsOnlyWhileReadingTheBottom() {
        val turns = List(40) { CallTurn("Question $it", "Answer $it") }.toMutableStateList()
        rule.setContent {
            DshTheme(darkTheme = true) { CallTranscript(s, turns) {} }
        }
        val rows = rule.onNodeWithTag("call-transcript-rows")
        rule.onNodeWithText("Answer 39").assertIsDisplayed()
        rows.performScrollToIndex(5)
        val anchor = rule.onNodeWithText("Question 5")
        val before = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        rule.runOnIdle { turns.add(CallTurn("Question 40")) }
        assertEquals(before, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        rule.runOnIdle { turns[40] = turns[40].copy(answer = "Answer 40") }
        assertEquals(before, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        rows.performScrollToIndex(40)
        rule.onNodeWithText("Answer 40").assertIsDisplayed()
        rule.runOnIdle { turns.add(CallTurn("Question 41", "Answer 41")) }
        rule.onNodeWithText("Answer 41").assertIsDisplayed()
    }

    @Test fun backgroundLossEndsTheCallHidesCaptionsAndDisablesAllControls() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                VoiceCallPage(s, "Chat", CallPhase.Ended, CallEnd.Background, false, true,
                    CallChoices(visual = "ring"), 0L, "private", "answer", null, true,
                    { 0f }, {}, {}, {}, {}, {}, {}, {})
            }
        }
        rule.onNodeWithText(s.speechCallEndBackground).assertIsDisplayed()
        rule.onNodeWithTag("call-captions").assertDoesNotExist()
        rule.onNodeWithTag("call-mute").assertIsNotEnabled()
        rule.onNodeWithTag("call-speaker").assertIsNotEnabled()
    }
}
