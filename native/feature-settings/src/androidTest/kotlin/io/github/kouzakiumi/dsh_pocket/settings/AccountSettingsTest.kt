package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class AccountSettingsTest {
    @get:Rule val rule = createComposeRule()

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
