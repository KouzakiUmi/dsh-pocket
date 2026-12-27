package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.chat.ChatTimeline
import io.github.kouzakiumi.dsh_pocket.chat.buildChatTimelineLabels
import io.github.kouzakiumi.dsh_pocket.chat.LocalVisualReplyImmediate
import io.github.kouzakiumi.dsh_pocket.chat.visualReplyChip
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BotCardsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun inlineSingleChoiceRepliesOnceOnTapAndShowsTranslatedReplyText() {
        val s = L10n.forTag("en")
        val sample = """```dsh-ui
{"type":"stack","title":"Plan","children":[{"type":"options","id":"plan","options":[{"label":"Alpha"},{"label":"Beta"}]}]}
```"""
        val card = buildJsonObject { put("kind", "bot"); put("text", sample); put("id", "card") }
        val rows = botChatItems(listOf(card), false, JsonObject(emptyMap()), s)
        val answers = mutableListOf<String>()
        val active = mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVisualReplyImmediate provides true) {
                    ChatTimeline(rows, buildChatTimelineLabels(s),
                        visualOwner = if (active.value) rows.single() as AssistantChatItem else null,
                        onVisualDraft = { answers.add(it); active.value = false })
                }
            }
        }
        compose.onNodeWithText("Beta").performClick()
        compose.onNodeWithText("Alpha").assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals("Selected: Beta", visualReplyChip(answers.single(), s))
            assertEquals("Selected: Beta", visualReplyChip("[dsh-ui reply] Plan\n选择：Beta", s))
            assertNull(visualReplyChip("plain [dsh-ui reply]", s))
        }
    }

    @Test fun formAndTypedChoiceRequireExplicitSubmission() {
        val card = Json.parseToJsonElement("""{"id":"v","view":{"type":"stack","children":[
            {"type":"choice","id":"n","label":"Count","options":[{"label":"One","value":1},{"label":"Two","value":2}]},
            {"type":"form","id":"run","fields":[{"id":"body","label":"Body"}]}]}}""").jsonObject
        val answers = mutableListOf<JsonObject?>()
        val enabled = mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                BotViewCard(card, L10n.forTag("en"), enabled.value) { answers.add(it); enabled.value = false }
            }
        }
        compose.onNodeWithText("Two").performScrollTo().performClick()
        compose.onNodeWithTag("bot-view-field-body").performScrollTo().performTextInput("draft")
        compose.runOnIdle { assertTrue(answers.isEmpty()) }
        compose.onNodeWithTag("bot-view-submit").performScrollTo().performClick().assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals(Json.parseToJsonElement("""{"inputs":{"n":2},"fields":{"body":"draft"}}"""), answers.single())
        }
    }

    @Test fun unsupportedCardWaitsForExplicitWebOrDismissChoice() {
        val card = Json.parseToJsonElement("""{"view":{"type":"slider"}}""").jsonObject
        val answers = mutableListOf<JsonObject?>()
        var opens = 0
        compose.setContent {
            DshTheme(darkTheme = false) {
                BotViewCard(card, L10n.forTag("en"), true, { opens++ }) { answers.add(it) }
            }
        }
        compose.onNodeWithTag("bot-view-submit").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, opens) }
        compose.onNodeWithTag("bot-view-open-web").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(answers.isEmpty()); assertEquals(1, opens) }
        compose.onNodeWithTag("bot-view-skip").performClick()
        compose.runOnIdle { assertNull(answers.single()) }
    }
}
