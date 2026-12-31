package io.github.kouzakiumi.dsh_pocket.terminal

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.font.FontFamily
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.FontConfig
import io.github.kouzakiumi.dsh_pocket.core.design.FontResolver
import io.github.kouzakiumi.dsh_pocket.core.design.MonoFontChoice
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.runBlocking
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
                            onFontSize = { state = state.copy(fontSize = it) },
                        ),
                    )
                }
            }
        }
    }

    private fun click(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test fun onlyExplicitActionsUseTheVisibleLoginLinkAndReconnectRetiresOldTaps() {
        val opened = mutableListOf<String>()
        val browser = object : UriHandler {
            override fun openUri(uri: String) { opened += uri }
        }
        val url = "https://github.com/login/device?client_id=test"
        state = state.copy(lines = listOf(TermLine(listOf(TermRun(url, TermStyle())))), cursor = null)
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides browser) {
                DshTheme(false) { TerminalScreen(state, strings, TerminalScreenActions()) }
            }
        }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("terminal-login-host").assertTextEquals("github.com")
        compose.runOnIdle { assertTrue(opened.isEmpty()) }
        compose.onNodeWithTag("terminal-login-copy").performClick()
        compose.runOnIdle {
            assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertTrue(opened.isEmpty())
        }
        val oldTap = checkNotNull(compose.onNodeWithTag("terminal-login-open").fetchSemanticsNode()
            .config[SemanticsActions.OnClick].action)
        compose.onNodeWithTag("terminal-login-open").performClick()
        compose.runOnIdle {
            assertEquals(listOf(url), opened)
            state = state.copy(generation = state.generation + 1, lines = emptyList())
        }
        compose.onNodeWithTag("terminal-login-link-bar").assertDoesNotExist()
        compose.runOnIdle { oldTap(); assertEquals(listOf(url), opened) }
    }

    @Test fun sameSizeThemeFontChangeRebuildsTheGridAndResizesWithoutClearingDraft() {
        var mono by mutableStateOf(MonoFontChoice.system)
        val families = mapOf(FontResolver.FAMILY_JETBRAINS_MONO to FontFamily.Serif)
        compose.setContent {
            DshTheme(false, fontConfig = FontConfig(monoFont = mono), fontFamilies = families) {
                TerminalScreen(state, strings, TerminalScreenActions(onResize = { cols, rows -> resizes += cols to rows }))
            }
        }
        compose.onNodeWithTag(TerminalTags.Input).performTextInput("draft")
        compose.mainClock.advanceTimeBy(300)
        val first = compose.runOnIdle { resizes.last() }
        compose.runOnIdle { mono = MonoFontChoice.jetBrains }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle {
            assertTrue(resizes.last().first < first.first)
            assertEquals(13.0, state.fontSize, 0.0)
        }
        compose.onNodeWithText("draft").assertExists()
    }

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
        compose.onNodeWithTag(TerminalTags.DirectMode).assertIsNotEnabled()
        click(TerminalTags.Copy)
        compose.runOnIdle {
            assertEquals("中ok", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertTrue(events.isEmpty())
        }
    }

    @Test fun longPressShowsBothHandlesAndCopyUsesTheFrozenSelection() {
        val line = "frozen snapshot"
        state = state.copy(lines = listOf(TermLine(listOf(TermRun(line, TermStyle())))), cursor = null)
        show()
        compose.onNodeWithText(line).performTouchInput { longClick() }
        compose.onNodeWithTag(TerminalTags.SelectionStart).assertIsDisplayed()
        compose.onNodeWithTag(TerminalTags.SelectionEnd).assertIsDisplayed().performTouchInput {
            down(center)
            moveTo(Offset(0f, centerY), 60L)
            moveTo(Offset(-width.toFloat(), centerY), 60L)
            up()
        }
        compose.runOnIdle { state = state.copy(lines = emptyList()) }
        click(TerminalTags.Copy)
        compose.onNodeWithTag(TerminalTags.SelectionEnd).assertDoesNotExist()
        compose.runOnIdle {
            val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            assertTrue(copied.isNotEmpty() && copied.length < line.length && line.startsWith(copied))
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
        click(TerminalTags.key(TerminalKey.F12))
        compose.runOnIdle { assertEquals(listOf("key:F12"), events); events.clear() }
        val mode = compose.onNodeWithTag(TerminalTags.DirectMode)
        mode.assertIsDisplayed().assertIsNotSelected().performClick()
        mode.assertIsSelected()
        compose.onNodeWithText(strings.terminalDirectHint).assertIsDisplayed()
        compose.onNodeWithTag(TerminalTags.Direct).performTextInput("你好")
        compose.onNodeWithText(strings.terminalLineMode).performClick()
        mode.assertIsNotSelected()
        compose.onNodeWithText("unsent").assertIsDisplayed()
        mode.performClick()
        compose.runOnIdle {
            assertEquals(listOf("input:你好"), events)
            state = state.copy(generation = state.generation + 1)
        }
        compose.onNodeWithTag(TerminalTags.Direct).assertDoesNotExist()
        compose.onNodeWithText("unsent").assertDoesNotExist()
    }

    @Test fun preferencesUseTheExistingFlutterNamesAndNumberEncoding(): Unit = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "terminal-test-" + java.util.UUID.randomUUID()
        try {
            val wire = FlutterSharedPrefsStore(app, file)
            assertTrue(wire.putString("terminal.shell", "/bin/zsh"))
            assertTrue(wire.putDouble("terminal.fontSize", 14.5))
            val first = TerminalPreferenceStore(wire)
            assertEquals("/bin/zsh", first.shell())
            assertEquals(14.5, requireNotNull(first.fontSize()), 0.0)
            first.rememberShell("/bin/bash")
            first.rememberSize(16.5)
            assertEquals("/bin/bash", wire.string("terminal.shell"))
            assertEquals(16.5, requireNotNull(wire.double("terminal.fontSize")), 0.0)
        } finally { app.deleteSharedPreferences(file) }
    }

    @Test fun pinchResizesInHalfPointsWithoutTypingOrTakingOver() {
        show()
        compose.mainClock.advanceTimeBy(250)
        val initial = compose.runOnIdle { resizes.last() }
        compose.onNodeWithTag(TerminalTags.Surface).performTouchInput {
            down(0, Offset(center.x * .6f, center.y))
            down(1, Offset(center.x * 1.4f, center.y))
            moveTo(0, Offset(center.x * .2f, center.y))
            moveTo(1, Offset(center.x * 1.8f, center.y))
            up(0)
            up(1)
        }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle {
            assertEquals(24.0, state.fontSize, 0.0)
            assertTrue(resizes.last().first < initial.first)
            assertTrue(events.isEmpty())
        }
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
