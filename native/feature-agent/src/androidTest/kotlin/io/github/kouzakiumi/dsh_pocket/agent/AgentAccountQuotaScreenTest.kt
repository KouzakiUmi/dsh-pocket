package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AgentAccountQuotaScreenTest {
    @get:Rule val compose = createComposeRule()
    private val host = AgentTestHost()
    private val strings = L10n.of(L10nLocale.Zh)
    @After fun closeHost() = host.close()

    @Test fun quickUsageHasOneDestinationAndSlowQuotaDoesNotHideContextOrMoveTheSheet() {
        val controller = host.controller
        val pending = CompletableDeferred<String>()
        host.replies["open"] = { """{"key":"claude/s","backendId":"claude","sessionId":"s","instanceId":"attached",
            "capabilities":{"accountQuota":true,"context":true}}""" }
        host.replies["account-quota"] = { pending.await() }
        host.replies["context"] = { """{"used":12,"max":400}""" }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by controller.state.collectAsState()
                state.chat?.let { chat ->
                    if (chat.activity.panel == AgentPanel.Usage) AgentScreen(state, strings, controller.actions {})
                    else AgentUsagePanel(chat, strings, controller.activity) { controller.activity.open(chat, AgentPanel.Usage) }
                }
            }
        }
        compose.runOnIdle { controller.startNew("claude") }
        val details = compose.onNodeWithTag("agent-quota-open")
        compose.onNodeWithTag("agent-usage-open-full").assertDoesNotExist()
        compose.runOnIdle { assertTrue(host.requests.none { it.first in setOf("account-quota", "context") }) }
        details.performClick()
        // The tag on ModalBottomSheet is outside the offset applied by Material.
        // Use the actual body in screen space to catch a sheet floating at the top.
        val panel = compose.onNodeWithTag("agent-usage-body")
        val context = compose.onNodeWithText("3% · 12 / 400")
        context.assertExists()
        val before = panel.fetchSemanticsNode().boundsInRoot
        val contextBefore = context.fetchSemanticsNode().boundsInRoot
        val window = compose.onNode(isRoot() and hasAnyDescendant(hasTestTag("agent-usage-body")),
            useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("The sheet must stay anchored to the bottom ($before in $window)",
            before.bottom > window.bottom - window.height * .12f)
        compose.runOnIdle {
            pending.complete("""{"kind":"ok","buckets":[{"label":"Claude","windows":[
                {"name":"five_hour","utilization":0.31},{"name":"seven_day","utilization":0.12}]}]}""")
        }
        compose.onNodeWithTag("agent-quota-updated").assertExists()
        assertEquals(before, panel.fetchSemanticsNode().boundsInRoot)
        assertEquals(contextBefore, context.fetchSemanticsNode().boundsInRoot)
        context.assertExists()
        compose.runOnIdle {
            val chat = checkNotNull(controller.state.value.chat)
            controller.activity.open(chat, null)
        }
        context.assertExists()
        compose.onNodeWithTag("agent-quota-updated").assertExists()
        compose.runOnIdle {
            assertEquals(1, host.requests.count { it.first == "account-quota" })
            assertEquals(1, host.requests.count { it.first == "context" })
        }
    }

    @Test fun claudeSdkIsExperimentalAndUnavailableSnapshotsDoNotHideTheOriginalEventLimits() {
        host.replies["open"] = { """{"key":"claude/s","backendId":"claude","sessionId":"s","instanceId":"attached",
            "capabilities":{"accountQuota":true},"events":[{"type":"rate-limit",
            "info":{"windows":[{"name":"five_hour","utilization":0.4},{"name":"PRIVATE","utilization":0.2}]}}]}""" }
        host.replies["account-quota"] = { """{"kind":"unavailable"}""" }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by host.controller.state.collectAsState()
                AgentScreen(state, strings, host.controller.actions {})
            }
        }
        compose.runOnIdle { host.controller.startNew("claude") }
        compose.runOnIdle { assertTrue(host.requests.none { it.first == "account-quota" }) }
        compose.onNodeWithTag(AgentActivityTags.Usage).performScrollTo().performClick()
        compose.onNodeWithText(strings.activityQuotaClaudeSdk, substring = true).assertExists()
        compose.onNodeWithTag("agent-quota-status").assertTextContains(strings.activityQuotaUnavailable)
        compose.onNodeWithText(strings.activityQuotaSessionEvents).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
        val event = compose.onNodeWithText(strings.agentControlLimitUsed(strings.agentControlWindowFiveHour, "40%"))
        event.performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            host.replies["account-quota"] = { """{"kind":"ok","buckets":[{"label":"Claude Sonnet",
                "windows":[{"name":"seven_day","utilization":0.67}]}]}""" }
        }
        compose.onNodeWithTag("agent-quota-refresh").performScrollTo().performClick()
        compose.onNodeWithText("Claude Sonnet").assertExists()
        compose.onNodeWithText(strings.agentControlLimitUsed(strings.agentControlWindowWeekly, "67%")).assertExists()
        event.assertExists()
        compose.runOnIdle {
            assertEquals(2, host.requests.count { it.first == "account-quota" })
            assertTrue(host.requests.none { it.first == "submit" })
        }
    }

    @Test fun agyQuickPanelNeverQueriesAndNarrowDetailsShowRemainingCountsWithoutInventingPercentages() {
        val controller = host.controller
        host.replies["open"] = { """{"key":"acp:agy/s","backendId":"acp:agy","sessionId":"s","instanceId":"attached",
            "capabilities":{"accountQuota":true}}""" }
        host.replies["account-quota"] = { """{"kind":"ok","buckets":[
            {"label":"Gemini","windows":[{"name":"five_hour","remainingAmount":0,"resetsAt":1800000000000}]},
            {"label":"Claude / GPT","windows":[{"name":"seven_day","remainingAmount":1234567},
            {"name":"five_hour","utilization":0.25}]}]}""" }
        compose.setContent {
            DshTheme(darkTheme = true) {
                val state by controller.state.collectAsState()
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                    Box(Modifier.width(216.dp)) {
                        state.chat?.let { chat ->
                            if (chat.activity.panel == AgentPanel.Usage) AgentUsagePanel(chat, strings, controller.activity)
                            else AgentUsagePanel(chat, strings, controller.activity) {
                                controller.activity.open(chat, AgentPanel.Usage)
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle { controller.startNew("acp:agy") }
        compose.onNodeWithTag("agent-quota-open").assertExists()
        compose.runOnIdle { assertTrue(host.requests.none { it.first == "account-quota" }) }
        compose.onNodeWithTag("agent-quota-open").performScrollTo().performClick()
        fun readable(text: String) {
            val node = compose.onNodeWithText(text, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
            assertTrue(text, (0 until layout.lineCount).all {
                !layout.isLineEllipsized(it) && layout.getLineRight(it) - layout.getLineLeft(it) <= bounds.width + 1f &&
                    layout.getLineBottom(it) <= bounds.height + 1f
            })
        }
        readable("Antigravity CLI · ${strings.activityQuotaTitle}")
        readable(strings.activityQuotaRemainingCount(strings.agentControlWindowFiveHour, "0"))
        compose.onNodeWithText(strings.agentControlLimitResets(""), substring = true).assertExists()
        readable("Claude / GPT")
        readable(strings.activityQuotaRemainingCount(strings.agentControlWindowWeekly, "1234567"))
        readable(strings.agentControlLimitUsed(strings.agentControlWindowFiveHour, "25%"))
        compose.onNodeWithText(strings.agentControlLimitUsed(strings.agentControlWindowFiveHour, "0%")).assertDoesNotExist()
        compose.onNodeWithText(strings.engineAccountBalance, substring = true).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, host.requests.count { it.first == "account-quota" })
            assertTrue(host.requests.none { it.first == "submit" })
        }
    }

    @Test fun quotaIsRequestedOnlyInUsageAndAnApiOrDeniedReplyRemovesTheEarlierReading() {
        host.replies["open"] = { """{"key":"codex/s","backendId":"codex","sessionId":"s","instanceId":"attached",
            "capabilities":{"accountQuota":true},"events":[{"type":"context.usage","used":25,"max":100}]}""" }
        host.replies["account-quota"] = { """{"kind":"ok","buckets":[{"label":"codex",
            "windows":[{"name":"five_hour","utilization":0.7,"resetsAt":1800000000000}]}]}""" }
        compose.setContent {
            DshTheme(darkTheme = false) {
                val state by host.controller.state.collectAsState()
                AgentScreen(state, strings, host.controller.actions {})
            }
        }
        compose.runOnIdle { host.controller.startNew("codex") }
        compose.runOnIdle { assertTrue(host.requests.none { it.first == "account-quota" }) }
        compose.onNodeWithTag(AgentActivityTags.Usage).performScrollTo().performClick()
        val window = compose.onNodeWithText(strings.agentControlLimitUsed(strings.agentControlWindowFiveHour, "70%"))
        window.performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("25% · 25 / 100").assertExists()
        val pending = CompletableDeferred<String>()
        compose.runOnIdle {
            assertEquals("attached", host.requests.single { it.first == "account-quota" }.second.text("instanceId"))
            host.replies["account-quota"] = { pending.await() }
        }
        val refresh = compose.onNodeWithTag("agent-quota-refresh")
        refresh.performScrollTo().performClick()
        refresh.assertIsNotEnabled()
        window.assertExists()
        compose.onNodeWithTag("agent-quota-updated").assertExists()
        compose.runOnIdle { pending.complete("""{"kind":"denied"}""") }
        window.assertDoesNotExist()
        compose.onNodeWithTag("agent-quota-updated").assertDoesNotExist()
        val status = compose.onNodeWithTag("agent-quota-status")
        status.assertTextContains(strings.activityQuotaPermissionDenied)
        compose.runOnIdle { host.replies["account-quota"] = { """{"kind":"api"}""" } }
        refresh.performScrollTo().performClick()
        status.assertTextContains("API Key", substring = true)
        refresh.assertDoesNotExist()
        window.assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(3, host.requests.count { it.first == "account-quota" })
            assertTrue(host.requests.none { it.first == "submit" })
        }
    }
}
