package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test

class ChannelSettingsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun newChannelNeedsAKeyAndCancelClearsIt() {
        val routes = ModelRoutes(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                check(op == "channels")
                return buildJsonObject { putJsonArray("channels") {} }
            }
        })
        compose.setContent { DshTheme(darkTheme = false) { ModelRouteList(routes, L10n.forTag("en")) {} } }
        compose.onNodeWithTag("channel-add").performClick()
        compose.onNodeWithTag("channel-secret").performScrollTo().performTextInput("fixture")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("channel-add").performClick()
        compose.onNodeWithTag("channel-secret").assert(hasText("fixture").not())
    }
}
