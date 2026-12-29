package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
