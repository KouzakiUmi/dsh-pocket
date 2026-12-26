package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTimelineProjection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SessionTimelineTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.of(L10nLocale.En)
    private val payload = Json.parseToJsonElement("""
        {"activeTreeId":"t","trees":[{"id":"t","title":"Original plan","tasks":[
          {"id":"parent","title":"Setup","done":[0,1],"status":"active"},
          {"id":"build","title":"Build","parent":"parent","done":[1,2],"status":"active","details":"Build details"},
          {"id":"publish","title":"Release","done":[0,1],"status":"pending"}]}],
         "reports":[{"id":"daily","start":60000,"end":180000,"level":1,"children":["minute"],"toolCount":2,
          "summary":{"progress":["Fixed login"],"uncertainties":["Check device"],"userActions":["Review patch"]}},
          {"id":"minute","level":0,"start":60000,"end":120000,"summary":{"progress":["Narrow update"]}}],
         "annotations":[{"id":"note","target":{"kind":"task","tree":"t","task":"build"},
          "text":"Explain","createdAt":30000,"reply":{"text":"Answered here","createdAt":50000}}]}
    """).jsonObject
    private var progress by mutableStateOf(NativeChatProgress(timeline = NativeTimelineProjection(5, payload)))

    private fun show() {
        rule.setContent { DshTheme(darkTheme = false) { TimelinePill(s, progress, stacked = false) } }
    }

    @Test fun currentLeafOpensThePlanAndAControlClearDismissesTheSheet() {
        show()
        rule.onNodeWithContentDescription(s.chatTimelineSemantics("Build", "25%")).performClick()
        rule.onNodeWithText("Original plan").assertIsDisplayed()
        rule.onNodeWithTag("timeline-plan-actions").assertDoesNotExist()
        rule.onNodeWithTag("timeline-task-parent").performScrollTo().performClick()
        rule.onNodeWithTag("timeline-task-build").assertDoesNotExist()
        rule.onNodeWithTag("timeline-task-parent").performClick()
        rule.onNodeWithTag("timeline-task-build").performScrollTo().performTouchInput { longClick() }
        rule.onNodeWithTag("timeline-detail").assertIsDisplayed()
        rule.onNodeWithText("Build details").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription(s.commonBack).performClick()
        rule.onNodeWithTag("timeline-tree").assertIsDisplayed()
        rule.runOnIdle { progress = NativeChatProgress(planActive = true, timeline = NativeTimelineProjection(6, null)) }
        rule.onNodeWithTag("timeline-sheet").assertDoesNotExist()
        rule.onNodeWithTag("timeline-pill").assertDoesNotExist()
    }

    private fun showEditable(): List<JsonObject> {
        val requests = mutableListOf<JsonObject>()
        val editor = TimelineEditor("session", { true }, { requests.add(it); null }) { error("unexpected prompt") }
        rule.setContent {
            val scope = rememberCoroutineScope()
            val controls = remember { TimelineControls(editor, scope) }
            CompositionLocalProvider(LocalTimelineControls provides controls) {
                DshTheme(darkTheme = false) { TimelinePill(s, progress, stacked = false) }
            }
        }
        rule.onNodeWithTag("timeline-pill").performClick()
        return requests
    }

    @Test fun taskPriorityTargetsTheLeafAndDoesNotSendAChatPrompt() {
        val requests = showEditable()
        rule.onNodeWithTag("timeline-task-build").performScrollTo().performClick()
        rule.onNodeWithText(s.chatTimelinePriority).performScrollTo().performClick()
        rule.onNodeWithText("P0").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals("priority", requests.single()["action"].presetString())
            assertEquals("build", requests.single()["task"].presetString())
            assertEquals("P0", requests.single()["priority"].presetString())
        }
    }

    @Test fun editablePlanDiscussionTrimsTextAndDisplaysUnavailableWithoutSending() {
        val requests = showEditable()
        rule.onNodeWithTag("timeline-plan-actions").performClick()
        rule.onNodeWithText(s.chatTimelinePausePlan).assertIsDisplayed()
        rule.onNodeWithText(s.chatTimelineDiscuss).performClick()
        rule.onNodeWithText(s.chatTimelineNoteSend).assertIsNotEnabled()
        rule.onNodeWithTag("timeline-note").performTextReplacement("   review   ")
        rule.onNodeWithText(s.chatTimelineNoteSend).performScrollTo().performClick()
        rule.onNodeWithText(s.chatTimelineUnavailable).assertIsDisplayed()
        rule.runOnIdle {
            assertEquals("review", requests.single()["text"].presetString())
            assertEquals("t", requests.single().getValue("target").jsonObject["tree"].presetString())
        }
    }

    @Test fun rollupAndDiscussionOpenInFullAndBackKeepsTheSelectedTab() {
        show()
        rule.onNodeWithTag("timeline-pill").performClick()
        rule.onNodeWithTag("timeline-chronicle").performClick()
        rule.onNodeWithTag("timeline-report-daily").performScrollTo().performClick()
        rule.onNodeWithText("Fixed login").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(s.chatTimelineChildReports).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(s.chatTimelineCalls(0L)).performScrollTo().performClick()
        rule.onNodeWithText("Narrow update").performScrollTo().assertIsDisplayed()
        repeat(2) { rule.onNodeWithContentDescription(s.commonBack).performClick() }
        rule.onNodeWithTag("timeline-journal").assertIsDisplayed()
        rule.onNodeWithText("Explain").performScrollTo().performClick()
        rule.onNodeWithText("Answered here").assertIsDisplayed()
        rule.onNodeWithText("Build").performClick()
        rule.onNodeWithText("Build details").performScrollTo().assertIsDisplayed()
    }
}
