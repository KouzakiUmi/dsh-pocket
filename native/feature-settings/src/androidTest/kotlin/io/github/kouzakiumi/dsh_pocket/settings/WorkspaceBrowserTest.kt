package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test

class WorkspaceBrowserTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensOneTextPageAndReturnsToTheListing() {
        val carrier = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) =
                DshRpcResult.Ok(Json.parseToJsonElement(when (endpoint) {
                    "workspaceFiles/list" -> """{"entries":[{"name":"notes","type":"file"}]}"""
                    "workspaceFiles/read" -> """{"text":"example","lines":1,"eof":true}"""
                    else -> error(endpoint)
                }))
        }
        compose.setContent { DshTheme(darkTheme = false) { WorkspaceBrowser(carrier, "a", L10n.forTag("en")) {} } }
        fun waitFor(matcher: SemanticsMatcher) = compose.waitUntil(5_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor(hasTestTag("file-notes"))
        compose.onNodeWithTag("file-notes").performClick()
        waitFor(hasText("example"))
        compose.onNodeWithText("Next").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor(hasTestTag("file-notes"))
    }
}
