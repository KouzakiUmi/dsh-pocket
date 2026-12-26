package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BotDetailsPageTest {
    @get:Rule val compose = createComposeRule()
    private val state = Json.parseToJsonElement("""{"bots":[{"id":"a","name":"Ada","sessionId":"p"}]}""").jsonObject
    private val writes = mutableListOf<JsonObject>()
    private val host = object : DshCarrier {
        override val kind = "fixture"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            writes.add(args)
            return DshRpcResult.Ok(buildJsonObject { put("ok", true) })
        }
    }

    private fun show(readOnly: Boolean) {
        val client = BotClient(host) { true }
        val hello = buildJsonObject {
            put("memory", false)
            if (readOnly) put("readOnly", "locked")
        }
        val profile = BotProfile(state.addressFor("a", false)!!, state)
        val directory = SessionDirectory.from(host)
        compose.setContent {
            DshTheme(darkTheme = false) {
                BotDetails(client, directory, L10n.forTag("en"), profile, hello, 0, !readOnly, true,
                    perform = { error("no confirmation") }, current = { true }, refresh = {}, open = {},
                    created = {}, deleted = {}, record = {})
            }
        }
    }

    @Test fun duplicateAndDeleteRequireSeparateConfirmation() {
        show(false)
        compose.onNodeWithTag("duplicate-bot-row").performScrollTo().performClick()
        compose.onNodeWithTag("duplicate-bot-confirm").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("bot-delete").performScrollTo().performClick()
        compose.onNodeWithTag("bot-delete-confirm").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(0, writes.size) }
    }

    @Test fun lockedProfileKeepsTheRecordAndWorkingDirectoryReadable() {
        show(true)
        compose.onNodeWithTag("bot-working-folder").performScrollTo().assertHasClickAction()
        compose.onNodeWithTag("bot-full-record").performScrollTo().assertHasClickAction()
        compose.onNodeWithTag("bot-delete").assertDoesNotExist()
        compose.onNodeWithTag("bot-name").assertHasNoClickAction()
        compose.runOnIdle { assertEquals(0, writes.size) }
    }
}
