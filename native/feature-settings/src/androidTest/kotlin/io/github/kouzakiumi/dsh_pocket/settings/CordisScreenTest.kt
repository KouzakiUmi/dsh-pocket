package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CordisScreenTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.forTag("zh")
    private val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private var removed = false
    private var stopped = false
    private var failInventory = false
    private var failStop = false
    private val host = object : DshCarrier {
        override val kind = "fixture"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected subscription")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint to args
            val value = when (endpoint) {
                "session/list" -> """{"items":[{"sessionId":"owner","projections":{"values":{"title":"Origin"}}}]}"""
                "dynamicCordisRunner/inventory" -> {
                    if (failInventory) {
                        failInventory = false
                        error("unavailable")
                    }
                    if (removed) "[]" else {
                        val active = if (stopped) "null" else """{"pluginRunId":"A","packageId":"v1"}"""
                        """[{"agentId":"owner","pluginId":"sample","activeRun":$active,
                            "packages":[{"packageId":"v1"},{"packageId":"v2","name":"Calendar","hasHostHalf":true}],
                            "latestRun":{"pluginRunId":"B","packageId":"v2","status":"failed",
                                "error":{"phase":"host-apply","message":"fixture error"}}}]"""
                    }
                }
                "dynamicCordisRunner/stopFromPanel" -> {
                    if (failStop) {
                        failStop = false
                        error("rejected")
                    }
                    stopped = true
                    """{"ok":true}"""
                }
                "dynamicCordisRunner/undefineFromPanel" -> {
                    removed = true
                    """{"ok":true}"""
                }
                else -> error(endpoint)
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(value))
        }
    }

    private fun show(relay: Boolean = false) {
        rule.setContent {
            DshTheme(darkTheme = false) {
                CordisPage(host, "another-session", s, {}, { true }, host = null, local = true, relay = relay)
            }
        }
    }

    @Test fun relayDoesNotReachTheRunner() {
        show(relay = true)
        rule.onNodeWithText(s.featuresCordisUnavailable).assertExists()
        assertTrue(calls.isEmpty())
    }

    @Test fun retryDetailsAndStopStayOnTheOwningPlugin() {
        failInventory = true
        failStop = true
        show()
        rule.onNodeWithText(s.commonRetry).performClick()
        rule.onNodeWithText(s.featuresOtherChats).assertDoesNotExist()
        rule.onNodeWithText("Calendar").performClick()
        rule.onNodeWithText("Origin").assertExists()
        rule.onNodeWithText(s.catalogCordisVersionCount(2)).assertExists()
        rule.onNodeWithText(s.catalogCordisHostOnly).assertExists()
        rule.onNodeWithText("fixture error").assertDoesNotExist()
        rule.onNodeWithText(s.commonDetails).performScrollTo().performClick()
        rule.onNodeWithText("fixture error").assertExists()
        rule.onNodeWithText(s.commonStop).performScrollTo().performClick()
        rule.onNodeWithText(s.catalogCordisStopFailed).assertExists()
        rule.onNodeWithText(s.commonStop).performScrollTo().performClick()
        rule.onNodeWithText(s.commonStop).assertIsNotEnabled()
        val writes = calls.filter { it.first == CordisAction.Stop.endpoint }
        assertEquals(2, writes.size)
        assertTrue(writes.all { it.second["agentId"] == JsonPrimitive("owner") })
        rule.onNodeWithText(s.commonOpenInWeb).performScrollTo().performClick()
        rule.onNodeWithText(s.webHostUnavailable).assertExists()
        rule.onNodeWithText(s.commonBack).performClick()
        rule.onNodeWithText(s.commonStop).assertIsNotEnabled()
    }

    @Test fun removeRequiresConfirmationOfAllVersionsAndRefreshesTheList() {
        show()
        rule.onNodeWithText("Calendar").performClick()
        rule.onNodeWithText(s.catalogCordisRemove).performScrollTo().performClick()
        rule.onNodeWithText(s.catalogCordisRemoveVersions(2)).assertExists()
        rule.onNodeWithText(s.commonCancel).performClick()
        assertFalse(calls.any { it.first == CordisAction.Remove.endpoint })
        rule.onNodeWithText(s.catalogCordisRemove).performScrollTo().performClick()
        rule.onNode(hasAnyAncestor(hasTestTag("cordis-confirm")) and hasText(s.catalogCordisRemove)).performClick()
        rule.onNodeWithText(s.featuresCordisEmpty).assertExists()
        rule.onNodeWithText(s.catalogCordisRemoved).assertExists()
        val args = calls.single { it.first == CordisAction.Remove.endpoint }.second
        assertEquals(Json.parseToJsonElement("""{"agentId":"owner","pluginId":"sample"}"""), args)
    }
}
