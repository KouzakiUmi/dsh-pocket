package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerTags
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAllowOnce
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSubmit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.riskFullAccessAction
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AgentScreenTest {
    @get:Rule val compose = createComposeRule()

    private val strings = L10n.of(L10nLocale.Zh)
    private val host = AgentTestHost()
    @After fun closeHost() = host.close()
    private val events = mutableListOf<String>()
    private var state by mutableStateOf(AgentUiState())

    private fun show(initial: AgentUiState) {
        state = initial
        compose.setContent {
            DshTheme(darkTheme = false) {
                AgentScreen(
                    state,
                    strings,
                    AgentScreenActions(
                        activity = host.controller.activity,
                        controls = AgentControlActions(
                            onRefresh = { events += "refresh" },
                            onModel = { events += "model:$it" },
                            onEffort = { events += "effort:$it" },
                            onMode = { mode, accepted -> events += "mode:$mode:$accepted" },
                        ),
                        onNew = { events += "new:$it" },
                        onHistory = { events += "history:$it" },
                        onSend = { text, _ -> events += "send:$text" },
                        onRespond = { id, decision, _ -> events += "respond:$id:${decision.wire}" },
                        onAnswer = { id, answers -> events += "answer:$id:${answers?.map { it.selected }}" },
                    ),
                )
            }
        }
    }

    private fun recorded() = compose.runOnIdle { events.toList() }
    private fun chat(timeline: AgentTimelineSnapshot = AgentTimelineSnapshot()) =
        AgentChat("claude", id = 1, key = "claude/s1", connection = AgentConnection.Connected, timeline = timeline)

    @Test fun backendsOfferWhatTheyCanDo() {
        show(
            AgentUiState(
                backends = listOf(
                    AgentBackendInfo("claude", "Claude Code", acp = false, installed = true, resumable = true),
                    AgentBackendInfo("codex", "Codex", acp = false, installed = true, auth = "missing"),
                ),
            ),
        )
        compose.onNodeWithTag(AgentTags.newChat("claude")).performClick()
        compose.onNodeWithTag(AgentTags.history("claude")).performClick()
        compose.onNodeWithTag(AgentTags.newChat("codex")).assertIsNotEnabled()
        assertEquals(listOf("new:claude", "history:claude"), recorded())
    }

    @Test fun permissionAndQuestionCardsReportTheChoice() {
        show(
            AgentUiState(
                chat = chat(
                    AgentTimelineSnapshot(
                        permissions = listOf(AgentPermissionRequest("r", "shell", "ls", emptyList())),
                        questions = listOf(
                            AgentQuestionRequest(
                                "q",
                                listOf(
                                    AgentQuestionItem(
                                        "Which?",
                                        null,
                                        null,
                                        listOf(AgentQuestionOption("A", null)),
                                        multiSelect = false,
                                    ),
                                ),
                                secret = false,
                                link = null,
                                allowsFreeText = false,
                            ),
                        ),
                    ),
                ),
            ),
        )
        compose.onNodeWithText(strings.chatAllowOnce).performScrollTo().performClick()
        compose.onNodeWithText(strings.chatSubmit).assertIsNotEnabled()
        compose.onNodeWithText("A").performScrollTo().performClick()
        compose.onNodeWithText(strings.chatSubmit).performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("respond:r:allow-once", "answer:q:[[A]]"), recorded())
    }

    @Test fun aBypassModeNeedsConfirmation() {
        show(
            AgentUiState(
                chat = chat().copy(
                    capabilities = AgentSessionCapabilities(
                        models = listOf(AgentOption("m1", "One"), AgentOption("m2", "Two")),
                        model = "m1",
                        modes = listOf(AgentOption("default", "Ask"), AgentOption("bypassPermissions", "Skip")),
                        mode = "default",
                    ),
                ),
            ),
        )
        compose.onNodeWithTag(AgentControlTags.Open).performClick()
        compose.onNodeWithTag(AgentControlTags.model("m2")).performScrollTo().performClick()
        compose.onNodeWithTag(AgentControlTags.mode("bypassPermissions")).performScrollTo().performClick()
        assertEquals(listOf("refresh", "model:m2"), recorded())
        compose.onNodeWithText(strings.riskFullAccessAction).performClick()
        assertEquals("mode:bypassPermissions:true", recorded().last())
    }

    @Test fun theDraftClearsOnlyOnceAccepted() {
        show(AgentUiState(chat = chat()))
        compose.onNodeWithTag(ChatComposerTags.Field).performTextInput("hello")
        compose.onNodeWithTag(ChatComposerTags.Primary).performClick()
        compose.onNodeWithText("hello").assertExists()
        compose.runOnIdle { state = state.copy(chat = state.chat!!.copy(acceptedCount = 1)) }
        compose.onNodeWithText("hello").assertDoesNotExist()
        assertEquals(listOf("send:hello"), recorded())
    }
}
