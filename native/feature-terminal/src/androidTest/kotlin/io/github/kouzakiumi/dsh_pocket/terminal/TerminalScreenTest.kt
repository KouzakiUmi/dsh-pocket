package io.github.kouzakiumi.dsh_pocket.terminal

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsTerminalClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsTerminalTakeOver
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TerminalScreenTest {
    @get:Rule val compose = createComposeRule()

    private val strings = L10n.of(L10nLocale.Zh)
    private val events = mutableListOf<String>()
    private var accept = false

    private fun show(writable: Boolean = true) {
        val tab = TerminalTab("t", "bash", TerminalInfo("t", "bash"), TerminalPhase.LIVE, writable)
        val state = TerminalUiState(
            loading = false,
            tabs = listOf(tab),
            selected = "t",
            lines = listOf(TermLine(listOf(TermRun("$ ready", TermStyle())))),
        )
        compose.setContent {
            DshTheme(darkTheme = false) {
                TerminalScreen(
                    state,
                    strings,
                    TerminalScreenActions(
                        onClose = { events += "close:$it" },
                        onReconnect = { events += "reconnect" },
                        onInput = {
                            events += "input:$it"
                            accept
                        },
                        onKey = { events += "key:${it.name}" },
                    ),
                )
            }
        }
    }

    private fun recorded() = compose.runOnIdle { events.toList() }

    @Test fun refusedInputStaysInTheBoxAndKeysAreReported() {
        show()
        compose.onNodeWithText("$ ready").assertIsDisplayed()
        compose.onNodeWithTag(TerminalTags.Input).performTextInput("ls")
        compose.onNodeWithTag(TerminalTags.Send).performClick()
        compose.onNodeWithText("ls").assertIsDisplayed()
        compose.runOnIdle { accept = true }
        compose.onNodeWithTag(TerminalTags.Send).performClick()
        compose.onNodeWithText("ls").assertDoesNotExist()
        compose.onNodeWithTag(TerminalTags.key(TerminalKey.INTERRUPT)).performScrollTo().performClick()
        assertEquals(listOf("input:ls\r", "input:ls\r", "key:INTERRUPT"), recorded())
    }

    @Test fun closingAsksFirst() {
        show()
        compose.onNodeWithTag(TerminalTags.Close).performClick()
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertEquals(emptyList<String>(), recorded())
        compose.onNodeWithTag(TerminalTags.Close).performClick()
        compose.onNodeWithText(strings.botsTerminalClose).performClick()
        assertEquals(listOf("close:t"), recorded())
    }

    @Test fun aReadOnlyTerminalOffersToTakeOver() {
        show(writable = false)
        compose.onNodeWithTag(TerminalTags.Send).assertIsNotEnabled()
        compose.onNodeWithText(strings.botsTerminalTakeOver).performClick()
        assertEquals(listOf("reconnect"), recorded())
    }
}
