package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AccountSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun switchingLanguagesDoesNotStartAnotherAttemptOrLoseTheLocalConfirmation() {
        val events = mutableListOf<Boolean>()
        val language = mutableStateOf("en")
        val host = object : DshCarrier {
            override val kind = "http"
            @Volatile var phase = 0
            @Volatile var starts = 0
            override fun allowsEndpoint(endpoint: String) = endpoint != "account/watch"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val pending = """{"status":"signed-out","attempt":{"id":"one","phase":"waiting-browser"}}"""
                val reply = when (endpoint) {
                    "account/startSignIn" -> { starts++; phase = 1; pending }
                    "account/getState" -> when (phase) {
                        1 -> pending
                        2 -> """{"status":"credential-stored","attempt":{"id":"one","phase":"succeeded"}}"""
                        else -> """{"status":"signed-out"}"""
                    }
                    "account/getProfile" -> """{"status":"ready","value":{"id":"1","name":"River"}}"""
                    "account/getBalance" -> """{"status":"ready","value":[]}"""
                    "models/initializeDefaultModel" -> "{}"
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                AccountSettings(host, "http://127.0.0.1:4000", L10n.forTag(language.value),
                    { true }, {}, {}, {}, onAccountSetup = { events.add(it) })
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("account-sign-in").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("account-sign-in").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("account-reopen").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { language.value = "zh" }
        rule.runOnIdle { assertFalse(true in events); host.phase = 2 }
        rule.onNodeWithTag("account-refresh").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("River").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("account-refresh").performClick()
        rule.runOnIdle {
            assertEquals(1, host.starts)
            assertEquals(1, events.count { it })
            host.phase = 0
        }
        rule.onNodeWithTag("account-refresh").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("account-sign-in").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { assertFalse(events.last()) }
    }

    @Test fun runningTasksRequireConfirmationAndAnUntrustedTopUpLinkIsDisabled() {
        val strings = L10n.forTag("en")
        val host = object : DshCarrier {
            override val kind = "http"
            @Volatile var signedOut = false
            override fun allowsEndpoint(endpoint: String) = endpoint != "account/watch"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val reply = when (endpoint) {
                    "account/getState" -> """{"status":"credential-stored","links":{"topUpUrl":"https://bad.invalid/top_up"}}"""
                    "account/getProfile" -> """{"status":"ready","value":{"id":"1","name":"River"}}"""
                    "account/getBalance" -> """{"status":"ready","value":[{"currency":"USD","balance":"5"}]}"""
                    "account/hasRunningAccountTasks" -> "true"
                    "account/signOut" -> { signedOut = true; """{"status":"signed-out"}""" }
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                AccountSettings(host, "http://127.0.0.1:4000", strings, { true }, {}, {}, {})
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("River").fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("account-top-up"))
        rule.onNodeWithTag("account-top-up").assertIsNotEnabled()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("account-sign-out"))
        rule.onNodeWithTag("account-sign-out").performClick()
        rule.onNodeWithText(strings.engineAccountSignOutBusy).assertExists()
        rule.onNodeWithText(strings.commonCancel).performClick()
        rule.runOnIdle { assertFalse(host.signedOut) }
    }
}
