package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SessionProgressPageTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.of(L10nLocale.En)

    @Test fun theEmbeddedTabKeepsTheSessionBarAndUsesTheExistingReaderForUpdates() {
        val carrier = ProgressPageCarrier(watchAllowed = true)
        var progress by mutableStateOf(NativeChatProgress())
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionProgressPage(carrier, "s", s, onBack = {}, running = false, embedded = progress) { true }
            }
        }
        rule.onNodeWithTag("progress-goal").assertExists()
        rule.onNodeWithText(s.catalogPlanGoal).assertDoesNotExist()
        rule.onNodeWithContentDescription(s.commonBack).assertDoesNotExist()
        rule.runOnIdle {
            carrier.objective = null
            progress = progress.copy(planPending = true)
        }
        rule.onNodeWithTag("progress-goal").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, carrier.links) }
    }

    @Test fun showsPlansAndTodosAndOnlySavesAnEditedObjective() {
        val carrier = ProgressPageCarrier()
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionProgressPage(carrier, "s", s, onBack = {}, running = true, current = { true })
            }
        }
        rule.onNodeWithText(s.hubSessionPlanMode).assertIsDisplayed()
        rule.onNodeWithText(s.hubSessionTodos + " · 1/2").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("progress-goal").performScrollTo().performClick()
        rule.onNodeWithText(s.chatResumeGoal).assertIsDisplayed()
        rule.onNodeWithText(s.chatPauseGoal).assertDoesNotExist()
        rule.onNodeWithText(s.chatEditGoal).performClick()
        rule.onNodeWithText(s.commonSave).assertIsNotEnabled()
        val input = rule.onNodeWithTag("progress-objective")
        input.performTextReplacement("  ")
        rule.onNodeWithText(s.commonSave).assertIsNotEnabled()
        input.performTextReplacement("  revised  ")
        rule.onNodeWithText(s.commonSave).performClick()
        rule.onNodeWithText("revised").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf("goals/edit"), carrier.writes)
            assertEquals("revised", carrier.objective)
        }
    }

    @Test fun invalidatingAnOutgoingRouteDoesNotPopTheNextScreen() {
        val carrier = ProgressPageCarrier()
        var current by mutableStateOf(true)
        var pops = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionProgressPage(carrier, "s", s, onBack = { pops++ }, running = false) { current }
            }
        }
        rule.onNodeWithTag("progress-goal").assertIsDisplayed()
        rule.runOnIdle { current = false }
        rule.onNodeWithTag("progress-goal").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, pops) }
    }

    @Test fun clearingRequiresConfirmationAndHostReplacementDismissesIt() {
        val first = ProgressPageCarrier()
        val second = ProgressPageCarrier()
        var active by mutableStateOf(first)
        rule.setContent {
            val bound = active
            DshTheme(darkTheme = true) {
                SessionProgressPage(bound, "s", s, onBack = {}, running = false) { active === bound }
            }
        }
        fun open() {
            rule.onNodeWithTag("progress-goal").performClick()
            rule.onNodeWithText(s.chatClearGoal).performScrollTo().performClick()
            rule.onNodeWithText(s.chatClearGoalTitle).assertIsDisplayed()
        }
        open()
        rule.runOnIdle { active = second }
        rule.onNodeWithText(s.chatClearGoalTitle).assertDoesNotExist()
        open()
        rule.onNodeWithText(s.commonCancel).performClick()
        rule.runOnIdle {
            assertEquals(0, first.writes.size)
            assertEquals(0, second.writes.size)
        }
        open()
        rule.onNodeWithText(s.commonClear).performClick()
        rule.onNodeWithTag("progress-goal").assertDoesNotExist()
        rule.onNodeWithText(s.hubSessionPlanMode).assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf("goals/clear"), second.writes) }
    }
}

internal class ProgressPageCarrier(private val watchAllowed: Boolean = false) : DshCarrier {
    override val kind = "fixture"
    var objective: String? = "fix login"
    private var revision = 1
    val writes = mutableListOf<String>()
    val calls = mutableListOf<String>()

    private fun goal() = buildJsonObject {
        put("id", "goal")
        put("revision", revision)
        put("objective", objective)
        put("phase", "active")
        put("activation", "disarmed")
    }

    var links = 0
    override fun allowsEndpoint(endpoint: String) = watchAllowed || endpoint != "session/control"
    override suspend fun openLink(options: DshMuxOptions): DshMuxLink {
        links++
        error("Not supported")
    }

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        calls.add(endpoint)
        val value = when (endpoint) {
            "session/projections" -> buildJsonObject {
                put("asOfSeq", revision)
                putJsonObject("values") {
                    if (objective != null) putJsonObject("goal") { put("goal", goal()) }
                    putJsonObject("plan") { put("active", true) }
                    putJsonArray("todos") {
                        addJsonObject { put("content", "first"); put("status", "completed") }
                        addJsonObject { put("content", "second"); put("status", "in_progress") }
                    }
                }
            }
            "goals/get" -> goal()
            "goals/edit", "goals/clear" -> {
                assertEquals("s", args["agentId"]?.jsonPrimitive?.content)
                assertEquals("goal", args["ref"]?.jsonObject?.get("id")?.jsonPrimitive?.content)
                assertEquals(revision, args["ref"]?.jsonObject?.get("revision")?.jsonPrimitive?.int)
                writes.add(endpoint)
                revision++
                objective = args["request"]?.jsonObject?.get("objective")?.jsonPrimitive?.content
                if (objective != null) goal() else buildJsonObject { put("id", "goal"); put("revision", revision) }
            }
            else -> error(endpoint)
        }
        return DshRpcResult.Ok(value)
    }
}
