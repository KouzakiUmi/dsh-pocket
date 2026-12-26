package io.github.kouzakiumi.dsh_pocket.terminal

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class TerminalInteractionTest {
    @get:Rule val compose = createComposeRule()

    private val strings = L10n.of(L10nLocale.En)
    private val tab = TerminalTab("t", "sh", TerminalInfo("t", "sh"), TerminalPhase.LIVE, true)
    private var state by mutableStateOf(
        TerminalUiState(
            loading = false,
            selected = tab.id,
            tabs = listOf(tab),
            lines = listOf(
                TermLine(listOf(TermRun("中", TermStyle(), 2)), wraps = true),
                TermLine(listOf(TermRun("ok", TermStyle()))),
            ),
            cursor = TerminalCursor(1, 2),
        ),
    )
    private var width by mutableStateOf(1f)
    private val events = mutableListOf<String>()
    private val resizes = mutableListOf<Pair<Int, Int>>()

    private val clipboard: ClipboardManager
        get() = checkNotNull(
            InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(ClipboardManager::class.java),
        )

    private fun show() {
        compose.setContent {
            DshTheme(darkTheme = false) {
                Box(Modifier.fillMaxWidth(width).fillMaxHeight()) {
                    TerminalScreen(
                        state, strings,
                        TerminalScreenActions(
                            onInput = { events += "input:$it"; true },
                            onPaste = { events += "paste:$it"; true },
                            onKey = { events += "key:${it.name}" },
                            onResize = { cols, rows -> resizes += cols to rows },
                        ),
                    )
                }
            }
        }
    }

    private fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test fun reviewIsSingleUseAndCannotSurviveReconnectingToTheSameTab() {
        show()
        compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("test", "a\nb")) }
        click(TerminalTags.Paste)
        compose.onNodeWithTag(TerminalTags.Review).assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(events.isEmpty())
            state = state.copy(generation = state.generation + 1)
        }
        compose.onNodeWithTag(TerminalTags.Review).assertDoesNotExist()
        click(TerminalTags.Paste)
        compose.onNodeWithText(strings.commonCancel).performClick()
        compose.runOnIdle { assertTrue(events.isEmpty()) }
        click(TerminalTags.Paste)
        compose.onNodeWithTag(TerminalTags.Confirm).performClick()
        compose.runOnIdle { assertEquals(listOf("paste:a\nb"), events) }
    }

    @Test fun readOnlyStillCopiesLogicalLinesButCannotSendOrPaste() {
        state = state.copy(tabs = listOf(tab.copy(writable = false)))
        show()
        compose.onNodeWithTag(TerminalTags.Input).assertIsNotEnabled()
        compose.onNodeWithTag(TerminalTags.Paste).assertIsNotEnabled()
        click(TerminalTags.Copy)
        compose.runOnIdle {
            assertEquals("中ok", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertTrue(events.isEmpty())
        }
    }

    @Test fun hardwareAndOneShotModifiersUseTheSameKeyBarEncoding() {
        show()
        compose.onNodeWithTag(TerminalTags.Surface).performKeyInput {
            pressKey(Key.Escape)
            withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionLeft) }
        }
        click(TerminalTags.Ctrl)
        click(TerminalTags.key(TerminalKey.LEFT))
        click(TerminalTags.key(TerminalKey.LEFT))
        click(TerminalTags.key(TerminalKey.F12))
        compose.runOnIdle {
            assertEquals(
                listOf("key:ESCAPE", "input:\u001b[1;5D", "input:\u001b[1;5D", "key:LEFT", "key:F12"),
                events,
            )
        }
    }

    @Test fun directCommitsDoNotAppendEnterAndDraftDoesNotCrossControlGrants() {
        show()
        compose.onNodeWithTag(TerminalTags.Input).performTextInput("unsent")
        compose.onNodeWithText(strings.botsTerminalShowKeyboard).performScrollTo().performClick()
        compose.onNodeWithTag(TerminalTags.Direct).performTextInput("你好")
        compose.runOnIdle {
            assertEquals(listOf("input:你好"), events)
            state = state.copy(generation = state.generation + 1)
        }
        compose.onNodeWithTag(TerminalTags.Direct).assertDoesNotExist()
        compose.onNodeWithText("unsent").assertDoesNotExist()
    }

    @Test fun cursorAndResizeFollowTheVisibleGrid() {
        show()
        compose.onNodeWithTag(TerminalTags.Cursor).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(250)
        val first = compose.runOnIdle { resizes.last() }
        compose.runOnIdle {
            state = state.copy(cursor = null)
            width = 0.8f
        }
        compose.onNodeWithTag(TerminalTags.Cursor).assertDoesNotExist()
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle {
            val last = resizes.last()
            assertTrue(last.first in 2 until first.first)
            assertTrue(last.second > 0)
            assertTrue(events.isEmpty())
        }
    }
}
