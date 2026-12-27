package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonBack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonInProgress
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonStop
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresJobsEndedCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresJobStopTitle
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class JobsPageTest {
    @get:Rule val rule = createComposeRule()
    private val strings = L10n.of(L10nLocale.En)

    @Test fun embeddedOutputReturnsToTheSameListWithoutASecondJobWatch() {
        val host = JobsPageCarrier()
        rule.setContent {
            DshTheme(darkTheme = false) {
                val jobs = rememberSessionJobs(host, "s", strings) { true }
                SessionJobsTab(jobs, strings, onBack = { error("Closed the detail") }, embedded = true)
            }
        }
        rule.onNodeWithContentDescription(strings.commonBack).assertDoesNotExist()
        rule.onNodeWithText("watch build").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("ready").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(strings.commonBack).performClick()
        rule.onNodeWithText("watch build").assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf("job/list", "job/follow"), host.streams) }
    }

    @Test fun renderLiveAndEndedJobsFollowOutputAndStopOnlyAfterConfirmation() {
        val host = JobsPageCarrier()
        rule.setContent {
            DshTheme(darkTheme = false) { JobsPage(host, "s", strings, onBack = {}, current = { true }) }
        }
        rule.onNodeWithText(strings.commonInProgress).assertIsDisplayed()
        rule.onNodeWithText(strings.featuresJobsEndedCount(1)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("watch build").performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("ready").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("job-stop").performClick()
        rule.onNodeWithText(strings.featuresJobStopTitle).assertIsDisplayed()
        rule.onNodeWithText(strings.commonCancel).performClick()
        rule.runOnIdle { assertEquals(0, host.calls.size) }
        rule.onNodeWithTag("job-stop").performClick()
        rule.onNodeWithText(strings.commonStop).performClick()
        rule.runOnIdle {
            assertEquals(listOf(Json.parseToJsonElement("""{"request":{"sessionId":"s","jobId":"j"}}""")), host.calls)
        }
        rule.onNodeWithTag("job-stop").assertIsNotEnabled()
    }

    @Test fun outgoingRouteCannotPopThePageBehindIt() {
        val carrier = JobsPageCarrier()
        var current by mutableStateOf(true)
        var pops = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                JobsPage(carrier, "s", strings, onBack = { pops++ }) { current }
            }
        }
        rule.onNodeWithText("watch build").performClick()
        rule.onNodeWithTag("job-stop").performClick()
        rule.runOnIdle { current = false }
        rule.onNodeWithText(strings.featuresJobStopTitle).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(0, pops)
            assertEquals(0, carrier.calls.size)
        }
    }

    @Test fun replacingTheHostWithTheSameSessionIdDropsThePendingConfirmation() {
        val first = JobsPageCarrier()
        val second = JobsPageCarrier()
        var carrier by mutableStateOf(first)
        rule.setContent {
            val bound = carrier
            DshTheme(darkTheme = true) {
                JobsPage(bound, "s", strings, onBack = {}, current = { bound === carrier })
            }
        }
        rule.onNodeWithText("watch build").performClick()
        rule.onNodeWithTag("job-stop").performClick()
        rule.onNodeWithText(strings.featuresJobStopTitle).assertIsDisplayed()
        rule.runOnIdle { carrier = second }
        rule.onNodeWithText(strings.featuresJobStopTitle).assertDoesNotExist()
        rule.onNodeWithTag("jobs-page").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(0, first.calls.size)
            assertEquals(0, second.calls.size)
        }
    }
}

private class JobsPageCarrier : DshCarrier {
    val calls = mutableListOf<JsonObject>()
    val streams = mutableListOf<String>()
    override val kind = "fixture"

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        assertEquals("job/kill", endpoint)
        calls.add(args)
        return DshRpcResult.Ok(buildJsonObject { put("outcome", "requested") })
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
        private lateinit var deliver: DshMuxFrameHandler
        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { deliver = onFrame }
        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            streams.add(endpoint)
            val current = buildJsonObject {
                put("id", "j")
                put("label", "watch build")
                put("status", "running")
            }
            fun item(value: JsonElement) {
                deliver(buildJsonObject {
                    put("streamId", streamId)
                    put("type", "item")
                    put("value", value)
                })
            }
            when (endpoint) {
                "job/list" -> item(buildJsonObject {
                    putJsonArray("jobs") {
                        add(current)
                        addJsonObject { put("id", "older"); put("status", "completed") }
                    }
                })
                "job/follow" -> {
                    item(buildJsonObject { put("type", "opened"); put("job", current) })
                    item(Json.parseToJsonElement("""{"type":"output","chunks":[{"text":"ready\n"}]}"""))
                }
                else -> error(endpoint)
            }
        }
        override fun sendItem(streamId: String, value: JsonElement?) = error("No uplink")
        override fun endUplink(streamId: String) = error("No uplink")
        override fun cancel(streamId: String) {}
        override suspend fun close(code: Int, reason: String) {}
    }
}
