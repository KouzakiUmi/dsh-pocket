package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelSheetTags
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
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
            if (endpoint == "models/catalog") return DshRpcResult.Ok(Json.parseToJsonElement(
                """{"default":{"provider":"p","model":"other"},"groups":[{"id":"p","models":[{"id":"other"}]}]}"""))
            writes.add(args)
            return DshRpcResult.Ok(buildJsonObject { put("ok", true) })
        }
    }

    @Test fun modelPickerWaitsForTheBotWriteAndShowsAnErrorInsideTheOpenSheet() {
        val client = BotClient(host) { true }
        val directory = SessionDirectory.from(host)
        val profile = BotProfile(state.addressFor("a", false)!!, state)
        val writable = mutableStateOf(true)
        val problem = mutableStateOf<String?>(null)
        var pending: (suspend (JsonObject) -> Unit)? = null
        compose.setContent {
            DshTheme(darkTheme = false) {
                BotDetails(client, directory, L10n.forTag("en"), profile, buildJsonObject { put("memory", false) },
                    0, writable.value, true, perform = { pending = it; writable.value = false; problem.value = null },
                    current = { true }, refresh = {}, open = {}, created = {}, deleted = {}, record = {},
                    saveError = problem.value)
            }
        }
        compose.onNodeWithTag("bot-model").performScrollTo().performClick()
        val choice = compose.onNodeWithTag(ChatModelSheetTags.modelRow("p", "other"))
        choice.assertIsNotSelected().performClick().assertIsNotEnabled()
        compose.runOnIdle {
            checkNotNull(pending)
            assertTrue(writes.isEmpty())
            problem.value = "Save failed"
            writable.value = true
        }
        compose.onNodeWithTag(ChatModelSheetTags.ActionError).assertIsDisplayed()
        choice.assertIsEnabled().performClick().assertIsNotEnabled()
        compose.runOnIdle { runBlocking { checkNotNull(pending)(state) } }
        compose.onNodeWithTag(ChatModelSheetTags.Sheet).assertDoesNotExist()
        assertEquals(Json.parseToJsonElement(
            """{"endpoint":"update-bot","payload":{"id":"a","model":"p/other","effort":""}}"""), writes.single())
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

    @Test fun roomApprovalRequiresAnExplicitLiveChoiceAndCannotBeReplayed() {
        val s = L10n.forTag("en")
        val client = BotClient(host) { true }
        val raw = """{"bots":[{"id":"a","name":"Ada"}],"rooms":[{"id":"r","members":["a","b"]}],
            "work":{"approvals":[{"id":"k","botId":"a","roomId":"r","sessionId":"child",
                "tool":"read_file","answerable":true,"reason":" Inspect project "}]}}"""
        val team = Json.parseToJsonElement(raw).jsonObject
        val changed = Json.parseToJsonElement(raw.replace("read_file", "bash")).jsonObject
        val room = checkNotNull(team.addressFor("r", true))
        val enabled = mutableStateOf(false)
        var pending: (suspend (JsonObject) -> Unit)? = null
        compose.setContent {
            DshTheme(darkTheme = false) {
                BotApprovals(client, room, team, s, enabled.value) { pending = it }
            }
        }
        compose.onNodeWithText(s.botsToolApprovalRead("Ada")).assertExists()
        compose.onNodeWithText("Inspect project").assertExists()
        compose.onNodeWithTag("bot-approval-allow").assertIsNotEnabled()
        compose.onNodeWithTag("bot-approval-reject").assertIsNotEnabled()
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithTag("bot-approval-allow").performClick()
        compose.runOnIdle {
            runBlocking { assertTrue(runCatching { checkNotNull(pending)(changed) }.isFailure) }
            assertTrue(writes.isEmpty())
        }
        compose.onNodeWithTag("bot-approval-reject").performClick()
        compose.runOnIdle {
            val reject = checkNotNull(pending)
            runBlocking {
                reject(team)
                assertTrue(runCatching { reject(team) }.isFailure)
            }
            assertEquals(Json.parseToJsonElement("""{"endpoint":"approval-answer","payload":{"id":"k","choice":"reject"}}"""),
                writes.single())
        }
        compose.onNodeWithTag("bot-approval-allow").assertIsNotEnabled()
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
