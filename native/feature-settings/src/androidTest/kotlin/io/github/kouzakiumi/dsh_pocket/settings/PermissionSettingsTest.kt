package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

internal class PresetPageCarrier : DshCarrier {
    override val kind = "relay"
    val writes = CopyOnWriteArrayList<String>()
    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        val body = when (endpoint) {
            "settings/describe" -> """{"namespaces":[{"ns":"permission","revision":4,"value":{"defaultPreset":"read-only"}}]}"""
            "permissionPresets/catalog" -> """{"options":[{"value":"read-only"},{"value":"auto"}]}"""
            "session/projections" -> """{"values":{"permissions":{"currentValue":"read-only"}}}"""
            "agentPresets/list" -> """{"presets":[{"id":"standard","isDefault":true},{"id":"cordis"}]}"""
            "agentPresets/read" -> """{"agentPreset":"standard","content":"- id: tool-web\n  name: sample"}"""
            else -> { writes += endpoint; "{}" }
        }
        return DshRpcResult.Ok(Json.parseToJsonElement(body))
    }
    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected subscription")
}

class PermissionSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun sessionSheetUsesTheSameHoldAndForgetsItOnConversationReplacement() {
        val carrier = PresetPageCarrier()
        var session by mutableStateOf("first")
        rule.setContent {
            DshTheme(darkTheme = false) {
                key(session) {
                    val host = rememberPaneHost(carrier) { true }
                    SessionPermissionSheet(host, session, null, L10n.forTag("en"), {}, {})
                }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("permission-current-auto").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("permission-current-read-only").assertIsSelected()
        rule.onNodeWithTag("permission-current-auto").performScrollTo().performClick()
        rule.onNodeWithTag("permission-hold").performTouchInput { click() }
        rule.runOnIdle { session = "second" }
        rule.onNodeWithTag("permission-hold").assertDoesNotExist()
        assertTrue(carrier.writes.isEmpty())
    }

    @Test fun riskRequiresAHoldAndConsentDoesNotFollowAnotherSession() {
        val host = PresetPageCarrier()
        var session by mutableStateOf("one")
        rule.setContent {
            DshTheme(darkTheme = false) {
                PermissionSettings(host, session, L10n.forTag("en"), null, { true }, {}, {}, {})
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("permission-current-auto").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("permission-default-auto").assertDoesNotExist()
        rule.onNodeWithTag("permission-files").assertDoesNotExist()
        rule.onNodeWithTag("permission-current-auto").performClick()
        rule.onNodeWithTag("permission-hold").performTouchInput { click() }
        rule.runOnIdle { session = "two" }
        rule.onNodeWithTag("permission-hold").assertDoesNotExist()
        assertTrue(host.writes.isEmpty())
    }
}
