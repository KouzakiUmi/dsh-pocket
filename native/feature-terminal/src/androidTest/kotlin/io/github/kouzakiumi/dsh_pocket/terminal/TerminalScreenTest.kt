package io.github.kouzakiumi.dsh_pocket.terminal

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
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

    @Test fun longPressRenamesOnlyTheTargetAndDoesNotGiveItKeyboardControl() {
        val tabs = listOf(
            TerminalTab("one", "sh", TerminalInfo("one", "sh", cwd = "/home/app"), TerminalPhase.LIVE, true),
            TerminalTab("two", "logs", TerminalInfo("two", "logs"), TerminalPhase.LIVE, false),
        )
        compose.setContent {
            DshTheme(darkTheme = true) {
                TerminalScreen(TerminalUiState(loading = false, tabs = tabs, selected = "one"), strings,
                    TerminalScreenActions(onSelect = { events += "select:" + it }, onRename = { id, title ->
                        events += "rename:" + id + ":" + title
                        true
                    }))
            }
        }
        compose.onNodeWithText("app").assertIsDisplayed()
        compose.onNodeWithTag(TerminalTags.tab("two")).performTouchInput { longClick() }
        compose.onNodeWithTag("terminal-menu-keyboard").assertDoesNotExist()
        compose.onNodeWithTag("terminal-menu-paste").assertDoesNotExist()
        compose.onNodeWithTag("terminal-menu-rename").performClick()
        compose.onNodeWithTag("terminal-rename-title").performTextReplacement("build")
        compose.onNodeWithTag("terminal-rename-save").performClick()
        assertEquals(listOf("rename:two:build"), recorded())
        compose.onNodeWithTag(TerminalTags.tab("two")).performClick()
        assertEquals(listOf("rename:two:build", "select:two"), recorded())
    }

    @Test fun plusStartsImmediatelyWhileMoreOffersInstalledShellsAndInput() {
        val tab = TerminalTab("one", "sh", TerminalInfo("one", "sh"), TerminalPhase.LIVE, true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                TerminalScreen(TerminalUiState(loading = false, tabs = listOf(tab), selected = tab.id,
                    shells = listOf(TerminalShell("/bin/zsh", "zsh"))), strings,
                    TerminalScreenActions(onCreate = { events += it ?: "default" }, onLoadShells = { events += "read" }))
            }
        }
        compose.onNodeWithTag(TerminalTags.New).performClick()
        compose.onNodeWithTag("terminal-more").performClick()
        compose.onNodeWithTag("terminal-menu-keyboard").assertExists()
        compose.onNodeWithTag("terminal-menu-paste").assertExists()
        compose.onNodeWithTag("terminal-menu-shell").performScrollTo().performClick()
        compose.onNodeWithText("zsh").performClick()
        assertEquals(listOf("default", "read", "/bin/zsh"), recorded())
    }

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
