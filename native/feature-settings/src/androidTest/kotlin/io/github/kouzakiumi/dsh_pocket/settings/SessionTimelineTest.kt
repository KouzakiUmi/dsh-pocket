package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTimelineProjection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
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
