package io.github.kouzakiumi.dsh_pocket.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.view.KeyEvent as AndroidKey
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ChatComposerTest {
    @get:Rule val compose = createComposeRule()

    private val labels = ChatComposerLabels.from(L10n.of(L10nLocale.Zh))
    private val draft = TextFieldState()
    private val events = mutableListOf<String>()
    private lateinit var view: View

    @Test fun composerActionsScrollPastAPinnedControlAndKeepBusyPluginWidth() {
        val busy = mutableStateOf(false)
        compose.setContent {
            DshTheme(darkTheme = true) {
                ChatComposerActions(Modifier.width(216.dp), leading = { Text("权限") }) {
                    ChatComposerAction("后台任务", 0xe0a7) { events += "tasks" }
                    ChatComposerAction("子代理", 0xe0a3, enabled = false) { events += "agents" }
                    ChatComposerAction("插件", 0xe0a0, busy = busy.value) { events += "plugin" }
                }
            }
        }
        val leading = compose.onNodeWithText("权限")
        val anchor = leading.getUnclippedBoundsInRoot()
        compose.onNodeWithText("子代理").performScrollTo().assertIsNotEnabled()
        val plugin = compose.onNodeWithText("插件")
        plugin.performScrollTo().assertIsDisplayed().performClick()
        val bounds = plugin.getUnclippedBoundsInRoot()
        compose.runOnIdle { busy.value = true }
        plugin.assertIsNotEnabled()
        assertEquals(bounds, plugin.getUnclippedBoundsInRoot())
        assertEquals(anchor, leading.assertIsDisplayed().getUnclippedBoundsInRoot())
        assertEquals(listOf("plugin"), events)
    }

    @Test fun composerRendersPaperAndOutlinedThemePackStyles() {
        val pack = mutableStateOf<io.github.kouzakiumi.dsh_pocket.core.design.ThemePack?>(
            io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.PAPER,
        )
        compose.setContent {
            DshTheme(darkTheme = pack.value == io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR, themePack = pack.value) {
                ChatComposer(
                    draft = draft,
                    labels = labels,
                    onSend = {},
                    onStop = {},
                    quote = "context",
                    onRemoveQuote = { events += "quote" },
                    attachments = listOf(ChatComposerAttachment("a", "memo.txt")),
                    onRemoveAttachment = { events += it },
                )
            }
        }
        compose.onNodeWithTag(ChatComposerTags.Root).assertIsDisplayed()
        compose.runOnIdle { pack.value = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR }
        compose.onNodeWithTag(ChatComposerTags.Root).assertIsDisplayed()
        compose.onNodeWithContentDescription(labels.removeQuote).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription(labels.removeAttachment("memo.txt")).assertIsDisplayed().performClick()
        assertEquals(listOf("quote", "a"), events)
    }

    @Test fun plusPresentsCallAndGenerationAsIndependentTilesAndChecksOwnershipOnPick() {
        val open = mutableStateOf(true)
        var live = false
        compose.setContent {
            DshTheme(darkTheme = false) {
                val tray = rememberChatImageInput("session") { error("Unexpected attachment") }
                if (open.value) ChatAttachmentSheet(
                    L10n.of(L10nLocale.Zh), tray, includeFiles = true,
                    onDismiss = { open.value = false; events += "closed" },
                    onGenerate = { events += "generate" }, onCall = { events += "call" },
                    tools = { repeat(40) { Text("Tool $it") } },
                    current = { live },
                )
            }
        }
        compose.onNodeWithTag("chat-pick-images").assertIsEnabled()
        compose.onNodeWithTag("chat-take-photo").assertIsEnabled()
        compose.onNodeWithTag("chat-pick-files").assertIsEnabled()
        compose.onNodeWithTag("chat-generate").assertTextEquals("生成").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(events.isEmpty()); live = true }
        compose.onNodeWithText("Tool 39").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("chat-picker-close").assertIsDisplayed()
        compose.onNodeWithTag("chat-call-tile").assertTextEquals("语音通话").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("closed", "call"), events); open.value = true }
        compose.onNodeWithTag("chat-generate").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("closed", "call", "closed", "generate"), events) }
    }

    @Test fun plusRejectsAnOutdatedPluginAndOmitsUnnegotiatedChoices() {
        var available = false
        compose.setContent {
            DshTheme(darkTheme = false) {
                val tray = rememberChatImageInput("relay") { error("Unexpected attachment") }
                ChatAttachmentSheet(
                    L10n.of(L10nLocale.Zh), tray, includeFiles = false,
                    onDismiss = { events += "closed" },
                    pluginTools = listOf(ChatAttachmentTool("extension", "Tool", 0xe0a0,
                        available = { available }) { events += "plugin" }),
                    current = { true },
                )
            }
        }
        compose.onNodeWithTag("chat-pick-files").assertDoesNotExist()
        compose.onNodeWithTag("chat-generate").assertDoesNotExist()
        compose.onNodeWithTag("chat-call-tile").assertDoesNotExist()
        compose.onNodeWithTag("extension").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(events.isEmpty()); available = true }
        compose.onNodeWithTag("extension").performClick()
        compose.runOnIdle { assertEquals(listOf("closed", "plugin"), events) }
    }

    @Composable
    private fun Composer(
        state: TextFieldState = draft,
        status: ChatComposerStatus = ChatComposerStatus(),
        attachments: List<ChatComposerAttachment> = emptyList(),
        quote: String? = null,
        voice: ChatComposerVoice? = null,
        width: Int = 360,
        canAttach: Boolean = true,
        footer: (@Composable () -> Unit)? = null,
    ) {
        view = LocalView.current
        DshTheme(darkTheme = false) {
            Box(Modifier.width(width.dp)) {
                ChatComposer(
                    draft = state,
                    labels = labels,
                    onSend = { events += "send" },
                    onStop = { events += "stop" },
                    status = status,
                    attachments = attachments,
                    onRemoveAttachment = { events += "remove:$it" },
                    quote = quote,
                    onRemoveQuote = { events += "removeQuote" },
                    onPlus = if (canAttach) ({ events += "plus" }) else null,
                    voice = voice,
                    onSlashQuery = { events += "slash:$it" },
                    footer = footer,
                )
            }
        }
    }

    private fun field() = compose.onNodeWithTag(ChatComposerTags.Field)
    private fun primary() = compose.onNodeWithTag(ChatComposerTags.Primary)
    private fun plus() = compose.onNodeWithTag(ChatComposerTags.Plus)
    private fun fullscreen() = compose.onNodeWithTag(ChatComposerTags.Fullscreen)
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun focusedEditor(): View {
        // A focus event in the original window can precede the new dialog's IME
        // connection. Wait for the actual editor to own both, including on slow emulators.
        val editor = (field().fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view
        val ime = editor.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        compose.waitUntil(10_000) {
            compose.runOnUiThread { editor.isAttachedToWindow && editor.hasWindowFocus() && ime.isActive(editor) }
        }
        return editor
    }

    private fun dispatchKey(editor: View, code: Int, meta: Int = 0) {
        // Deliver to this window's actual AndroidComposeView. System-wide injection via
        // sendKeySync can be consumed by the emulator's soft keyboard before it reaches
        // either Compose route. Exercise both the pre-IME and forwarded key paths.
        val now = android.os.SystemClock.uptimeMillis()
        for (action in listOf(AndroidKey.ACTION_DOWN, AndroidKey.ACTION_UP)) {
            val key = AndroidKey(now, now, action, code, 0, meta)
            val consumed = editor.dispatchKeyEventPreIme(key) || editor.dispatchKeyEvent(key)
            if (action == AndroidKey.ACTION_DOWN) assertTrue("Editor did not handle key $code", consumed)
        }
    }

    private fun press(code: Int, meta: Int = 0) {
        val editor = focusedEditor()
        compose.runOnUiThread {
            // Tapping a word lets some keyboards reopen its composing region for
            // suggestions. These are shortcuts on committed text. A separate test
            // exercises Enter while the IME owns an active composition.
            if (draft.composition != null) {
                checkNotNull(editor.onCreateInputConnection(EditorInfo())).finishComposingText()
            }
            assertNull(draft.composition)
            dispatchKey(editor, code, meta)
        }
        compose.waitForIdle()
    }
    private fun focus() {
        field().performClick()
        field().assertIsFocused()
    }
    private fun text() = compose.runOnIdle { draft.text.toString() }
    private fun userEvents() = compose.runOnIdle { events.filterNot { it.startsWith("slash:") } }

    @Test fun sendKeepsTheDraftForTheCaller() {
        compose.setContent { Composer() }
        primary().assertIsNotEnabled()
        field().performTextInput("你好")
        primary().assertIsEnabled().assertContentDescriptionEquals(labels.send).performClick()
        assertEquals(listOf("send"), userEvents())
        assertEquals("你好", text())
    }

    @Test fun disconnectedComposerTypesButCannotSend() {
        compose.setContent { Composer(status = ChatComposerStatus(connected = false)) }
        compose.onNodeWithText(labels.connectToSend).assertExists()
        field().performTextInput("draft")
        primary().assertIsNotEnabled()
        assertEquals("draft", text())
    }

    @Test fun enterIsANewlineUnlessOptedIn() {
        compose.setContent { Composer() }
        focus()
        field().performTextInput("a")
        field().performKeyInput { pressKey(Key.Enter) }
        assertEquals("a\n", text())
        // Dispatch a single physical chord against committed text. The emulator's
        // IME may otherwise claim the modifier between separate injected events.
        press(AndroidKey.KEYCODE_ENTER, AndroidKey.META_CTRL_ON or AndroidKey.META_CTRL_LEFT_ON)
        assertEquals(listOf("send"), userEvents())
    }

    @Test fun hardwareEnterSendsAndShiftEnterBreaks() {
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalChatPreferences provides ChatPreferences(hardwareEnterSends = true),
            ) { Composer() }
        }
        focus()
        field().performTextInput("a")
        // Both physical presses target the same editor after its IME has committed "a".
        // An active composing region is expected to consume Enter without sending.
        press(AndroidKey.KEYCODE_ENTER)
        assertEquals(listOf("send"), userEvents())
        assertEquals("a", text())
        field().assertIsFocused()
        // Inject the physical combination as one key event with an explicit meta state.
        // This keeps the key-down/up pair together across IME and window focus changes.
        press(AndroidKey.KEYCODE_ENTER, AndroidKey.META_SHIFT_ON or AndroidKey.META_SHIFT_LEFT_ON)
        assertEquals(listOf("send"), userEvents())
        assertEquals("a\n", text())
    }

    @Test fun changingDraftDoesNotTurnAPressIntoStopOrSend() {
        compose.setContent { Composer(status = ChatComposerStatus(running = true)) }
        fun change(value: String) = compose.runOnIdle {
            draft.edit { replace(0, length, value) }
        }
        change("pending")
        val key = primary().assertContentDescriptionEquals(labels.send)
        val staleSend = checkNotNull(key.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        key.performTouchInput { down(center) }
        change("")
        primary().assertContentDescriptionEquals(labels.stop).performTouchInput { up() }
        compose.runOnIdle { assertTrue(!staleSend()) }
        assertTrue(userEvents().isEmpty())

        val staleStop = checkNotNull(primary().fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        primary().performTouchInput { down(center) }
        change("restored")
        primary().assertContentDescriptionEquals(labels.send).performTouchInput { up() }
        compose.runOnIdle { assertTrue(!staleStop()) }
        assertTrue(userEvents().isEmpty())
        assertEquals("restored", text())
        primary().performClick()
        assertEquals(listOf("send"), userEvents())
    }

    @Test fun runningStopsByKeyOrDoubleEscape() {
        compose.setContent { Composer(status = ChatComposerStatus(running = true)) }
        primary().assertContentDescriptionEquals(labels.stop).performClick()
        focus()
        field().performKeyInput {
            pressKey(Key.Escape)
            pressKey(Key.Escape)
        }
        assertEquals(listOf("stop", "stop"), userEvents())
    }

    @Test fun imeCompositionSurvivesAndDoesNotSend() {
        compose.setContent { Composer(status = ChatComposerStatus(hardwareEnterSends = true)) }
        focus()
        compose.waitForIdle()
        val editor = focusedEditor()
        compose.runOnUiThread {
            val connection = editor.onCreateInputConnection(EditorInfo())
            assertNotNull(connection)
            val input = connection!!
            // Keep the simulated IME sequence in one main-thread turn. The system IME can
            // otherwise finish composing over Binder while a test waits for idleness.
            assertTrue(input.setComposingText("nihao", 1))
            assertNotNull(draft.composition)
            assertEquals(TextRange(0, 5), draft.composition)
            dispatchKey(editor, AndroidKey.KEYCODE_ENTER)
            assertEquals(TextRange(0, 5), draft.composition)
            assertEquals("nihao", draft.text.toString())
            assertTrue("send" !in events)
            assertTrue(input.commitText("你好", 1))
            // Assert synchronously before AOSP LatinIME asynchronously re-marks the committed word over Binder.
            assertNull(draft.composition)
            assertTrue(draft.text.toString().startsWith("你好"))
        }
        compose.waitForIdle()
        assertTrue("send" !in userEvents())
        assertTrue(text().startsWith("你好"))
    }

    @Test fun selectionIsReplacedAndPasteInserts() {
        compose.setContent { Composer() }
        focus()
        field().performTextInput("old text")
        compose.runOnIdle { draft.edit { selection = TextRange(0, 3) } }
        field().performTextInput("new")
        assertEquals("new text", text())

        compose.runOnUiThread {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("test", "第一行\n第二行"))
        }
        compose.runOnIdle { draft.edit { selection = TextRange(0, length) } }
        field().performSemanticsAction(SemanticsActions.PasteText)
        assertEquals("第一行\n第二行", text())
    }

    @Test fun narrowComposerMovesKeysBelowAWrappedDraft() {
        compose.setContent { Composer(width = 260) }
        focus()
        field().performTextInput("hi")
        val oneLine = field().getUnclippedBoundsInRoot()
        assertTrue(oneLine.right <= primary().getUnclippedBoundsInRoot().left)

        field().performTextInput(" and a sentence long enough to wrap on a narrow phone screen")
        val wrapped = field().getUnclippedBoundsInRoot()
        assertTrue(wrapped.bottom <= primary().getUnclippedBoundsInRoot().top)
        assertTrue(wrapped.right - wrapped.left > oneLine.right - oneLine.left)
        field().assertIsFocused()
    }

    @Test fun shortWindowReservesTheActionRowWhenTheDraftWraps() {
        compose.setContent {
            Box(Modifier.heightIn(max = 160.dp)) { Composer(width = 260) }
        }
        field().performTextInput("line\n".repeat(12))
        val bounds = compose.onNodeWithTag(ChatComposerTags.Root).getUnclippedBoundsInRoot()
        val button = primary().getUnclippedBoundsInRoot()
        val input = field().getUnclippedBoundsInRoot()
        assertTrue(input.top >= bounds.top)
        assertTrue(input.bottom <= button.top)
        assertTrue(button.bottom <= bounds.bottom)
    }

    @Test fun phoneModelPickerOpensBetweenTheKeysAndStaysForWrappedDrafts() {
        lateinit var focusManager: FocusManager
        compose.setContent {
            focusManager = LocalFocusManager.current
            Composer(footer = { Text("model") })
        }
        val footer = compose.onNodeWithTag(ChatComposerTags.Footer)
        footer.assertDoesNotExist()
        focus()
        val model = footer.getUnclippedBoundsInRoot()
        assertTrue(plus().getUnclippedBoundsInRoot().right <= model.left)
        assertTrue(model.right <= primary().getUnclippedBoundsInRoot().left)
        assertTrue(field().getUnclippedBoundsInRoot().bottom <= model.top)
        field().assertIsFocused()
        compose.runOnIdle { focusManager.clearFocus() }
        // The footer disappears halfway through the original 280 ms transition.
        compose.mainClock.advanceTimeBy(320)
        footer.assertDoesNotExist()
        field().performTextInput("one\ntwo")
        compose.runOnIdle { focusManager.clearFocus() }
        compose.mainClock.advanceTimeBy(320)
        footer.assertExists()
        assertEquals("one\ntwo", text())
    }

    @Test fun releaseOnPlusExpandsTheSameDraftAndDonePreservesTheTrayAndSelection() {
        compose.setContent {
            Composer(quote = "keep", attachments = listOf(ChatComposerAttachment("1", "file.txt")))
        }
        field().performTextInput("原稿\nhello")
        compose.runOnIdle { draft.edit { selection = TextRange(0, 2) } }
        plus().performTouchInput { longClick() }
        fullscreen().assertExists()
        primary().assertDoesNotExist()
        field().assertIsFocused().performTextInput("修改")
        assertEquals("修改\nhello", text())
        compose.runOnIdle { draft.edit { selection = TextRange(3, 8) } }
        compose.onNodeWithTag(ChatComposerTags.Done).performClick()
        fullscreen().assertDoesNotExist()
        field().assertIsFocused()
        compose.runOnIdle { assertEquals(TextRange(3, 8), draft.selection) }
        compose.onNodeWithTag(ChatComposerTags.Quote).assertExists()
        compose.onNodeWithContentDescription(labels.removeAttachment("file.txt")).assertExists()
        assertTrue(userEvents().isEmpty())
    }

    @Test fun slidingAwayDisarmsTheHoldEvenIfTheFingerReturns() {
        compose.setContent { Composer() }
        field().performTextInput("keep")
        plus().performTouchInput {
            down(center)
            advanceEventTime(1_000)
            moveTo(center + Offset(width.toFloat(), 0f))
            moveTo(center)
            up()
        }
        fullscreen().assertDoesNotExist()
        assertEquals("keep", text())
        assertTrue(userEvents().isEmpty())
        plus().performClick()
        assertEquals(listOf("plus"), userEvents())
    }

    @Test fun fullscreenHidesSlashCommandsAndEscapeFoldsWithoutSendingOrStopping() {
        compose.setContent { Composer(status = ChatComposerStatus(running = true, hardwareEnterSends = true)) }
        field().performTextInput("/mo")
        plus().performSemanticsAction(SemanticsActions.OnLongClick)
        fullscreen().assertExists()
        compose.runOnIdle { assertEquals("slash:null", events.last()) }
        // The full-screen editor lives in a separate Android window. Dispatch through
        // the focused window so a test key cannot land on the activity underneath.
        compose.waitUntil(5_000) { !view.hasWindowFocus() }
        field().assertIsFocused()
        compose.runOnIdle {
            assertEquals("/mo", draft.text.toString())
            assertEquals(3, draft.selection.start)
            assertEquals(3, draft.selection.end)
        }
        press(AndroidKey.KEYCODE_ENTER)
        compose.waitUntil(5_000) { draft.text.toString() != "/mo" }
        assertEquals("/mo\n", text())
        press(AndroidKey.KEYCODE_ENTER, AndroidKey.META_CTRL_ON)
        compose.waitUntil(5_000) { draft.text.toString() != "/mo\n" }
        assertEquals("/mo\n\n", text())
        press(AndroidKey.KEYCODE_ESCAPE)
        compose.waitUntil(5_000) { view.hasWindowFocus() }
        fullscreen().assertDoesNotExist()
        compose.runOnIdle { assertEquals("slash:mo\n\n", events.last()) }
        assertTrue(userEvents().isEmpty())
        field().performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf("send"), userEvents())
    }

    @Test fun noAttachmentPickerStillAllowsLocalDraftingAndChangingOwnerClosesTheEditor() {
        val current = mutableStateOf(draft)
        compose.setContent {
            Composer(state = current.value, status = ChatComposerStatus(connected = false), canAttach = false)
        }
        plus().performSemanticsAction(SemanticsActions.OnLongClick)
        field().performTextInput("first")
        compose.runOnIdle { current.value = TextFieldState("second") }
        fullscreen().assertDoesNotExist()
        compose.onNodeWithText("second").assertExists()
        assertEquals("first", text())
        assertTrue(userEvents().isEmpty())
    }

    @Test fun draftSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        lateinit var state: TextFieldState
        restoration.setContent {
            state = rememberTextFieldState()
            Composer(state = state)
        }
        field().performTextInput("保留\n草稿")
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { assertEquals("保留\n草稿", state.text.toString()) }
    }

    @Test fun plusQuoteAttachmentAndSlashCallbacks() {
        compose.setContent {
            Composer(
                quote = "quoted",
                attachments = listOf(ChatComposerAttachment("1", "a.txt")),
            )
        }
        compose.onNodeWithTag(ChatComposerTags.Plus).performClick()
        compose.onNodeWithContentDescription(labels.removeQuote).performClick()
        compose.onNodeWithContentDescription(labels.removeAttachment("a.txt")).performClick()
        assertEquals(listOf("plus", "removeQuote", "remove:1"), userEvents())
        primary().assertIsEnabled()
        field().performTextInput("/mo")
        compose.runOnIdle { assertEquals("slash:mo", events.last()) }
        compose.runOnIdle { draft.applySlashCommand("model") }
        assertEquals("/model ", text())
    }

    @Test fun quoteChipMasksBothVisibleAndSpokenText() {
        val quote = "> **hello**\nsk-123456789012345678901234567890"
        val preview = "hello sk-12345••••••••"
        compose.setContent { Composer(quote = quote) }
        compose.onNodeWithText(preview).assertExists()
        compose.onNodeWithTag(ChatComposerTags.Quote).assertContentDescriptionEquals(labels.quote(preview))
        compose.onNodeWithText(quote).assertDoesNotExist()
    }

    @Test fun liveDictationIsOnlyAPreviewUntilTheRecognizerCommits() {
        val partial = mutableStateOf("interim words")
        compose.setContent {
            Composer(voice = voice(ComposerVoiceState.Listening).copy(partial = partial.value))
        }
        compose.onNodeWithText("interim words").assertExists()
        assertEquals("", text())
        compose.runOnIdle { partial.value = "" }
        compose.onNodeWithText("interim words").assertDoesNotExist()
        assertEquals("", text())
    }

    private fun voice(state: ComposerVoiceState) = ChatComposerVoice(
        state = state,
        onStart = { events += "voice:$it" },
        onRelease = { events += "release:$it" },
        onStop = { events += "voiceStop" },
        onCancel = { events += "voiceCancel" },
    )

    @Test fun holdingTheEmptyEditorWithAMicStillPastesWithoutStartingVoice() {
        compose.setContent { Composer(voice = voice(ComposerVoiceState.Idle)) }
        focus()
        compose.runOnUiThread {
            view.context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("test", "paste only"))
        }
        field().performTouchInput { longClick() }
        field().performSemanticsAction(SemanticsActions.PasteText)
        assertEquals("paste only", text())
        assertTrue(userEvents().isEmpty())
    }

    @Test fun newChatKeepsTapDictationWithoutHoldToSend() {
        compose.setContent { Composer(voice = voice(ComposerVoiceState.Idle).copy(holdToTalk = false)) }
        assertTrue(!primary().fetchSemanticsNode().config.contains(SemanticsActions.OnLongClick))
        primary().performClick()
        assertEquals(listOf("voice:false"), userEvents())
    }

    @Test fun micTapAndHold() {
        compose.setContent { Composer(voice = voice(ComposerVoiceState.Idle)) }
        primary().assertContentDescriptionEquals(labels.voiceInput).performClick()
        primary().performTouchInput { longClick() }
        assertEquals(listOf("voice:false", "voice:true", "release:false"), userEvents())
    }

    @Test fun liveDictationShowsPartialAndStatusWhenDraftIsNotEmpty() {
        val partial = mutableStateOf("")
        draft.edit { replace(0, length, "existing draft") }
        compose.setContent {
            Composer(voice = voice(ComposerVoiceState.Listening).copy(partial = partial.value))
        }
        compose.onNodeWithText(labels.listening).assertIsDisplayed()
        compose.runOnIdle { partial.value = "dictated more words" }
        compose.onNodeWithText("dictated more words").assertIsDisplayed()
        assertEquals("existing draft", text())
    }

    @Test fun dictationOffersStopAndCancel() {
        compose.setContent { Composer(voice = voice(ComposerVoiceState.Listening)) }
        compose.onNodeWithText(labels.listening).assertExists()
        primary().assertContentDescriptionEquals(labels.stopVoiceInput).performClick()
        compose.onNodeWithTag(ChatComposerTags.CancelVoice).performClick()
        assertEquals(listOf("voiceStop", "voiceCancel"), userEvents())
    }

    @Test fun autoApproveAndPermissionPillsMatchMetricsAndActions() {
        val s = L10n.of(L10nLocale.Zh)
        val compact = mutableStateOf(false)
        compose.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    ChatAutoApprovePill(s, onDisable = { events += "disable" })
                    ChatPermissionPill(
                        preset = if (compact.value) "auto" else "danger-full-access",
                        strings = s,
                        compact = compact.value,
                        onClick = { events += "permission" },
                    )
                }
            }
        }
        compose.onNodeWithTag("chat-revoke-approval")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(s.chatAutoApproveCommands)
            .assertHeightIsEqualTo(34.dp)
            .performClick()
        compose.onNodeWithTag("chat-permission-pill")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(s.nearbyPermissionPill(s.featuresPermissionFullAccess))
            .assertHeightIsEqualTo(34.dp)
            .performClick()
        compose.runOnIdle { compact.value = true }
        compose.onNodeWithTag("chat-permission-pill")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(s.nearbyPermissionPill(s.featuresPermissionAutoReview))
            .assertWidthIsEqualTo(34.dp)
            .assertHeightIsEqualTo(34.dp)
            .performClick()
        assertEquals(listOf("disable", "permission", "permission"), events)
    }

    @Test fun stripRiskChipsCollapseWordsAfterTimeoutAndStayClickable() {
        val s = L10n.of(L10nLocale.Zh)
        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                DshTheme(darkTheme = false) {
                    androidx.compose.foundation.layout.Row {
                        ChatStripAutoApproveChip(s, onDisable = { events += "disable" })
                        ChatStripPermissionChip("danger-full-access", s, onClick = { events += "permission" })
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val autoNode = compose.onNodeWithTag("chat-revoke-approval").assertIsDisplayed().assertHeightIsEqualTo(36.dp)
            val permNode = compose.onNodeWithTag("chat-permission-pill").assertIsDisplayed().assertHeightIsEqualTo(36.dp)
            val autoBefore = autoNode.getUnclippedBoundsInRoot().let { it.right - it.left }
            val permBefore = permNode.getUnclippedBoundsInRoot().let { it.right - it.left }
            compose.mainClock.advanceTimeBy(3100L)
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            val autoAfter = autoNode.assertIsDisplayed().getUnclippedBoundsInRoot().let { it.right - it.left }
            val permAfter = permNode.assertIsDisplayed().getUnclippedBoundsInRoot().let { it.right - it.left }
            assertTrue("auto chip should shrink after label timeout: $autoBefore -> $autoAfter", autoAfter < autoBefore)
            assertTrue("permission chip should shrink after label timeout: $permBefore -> $permAfter", permAfter < permBefore)
            autoNode.performClick()
            compose.mainClock.advanceTimeByFrame()
            permNode.performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle { assertEquals(listOf("disable", "permission"), events) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun generateCapsuleAndReadOnlyBarHandleActionsAndDisabledState() {
        val s = L10n.of(L10nLocale.Zh)
        val enabled = mutableStateOf(true)
        compose.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    ChatGenerateCapsule(
                        summary = "16:9 · 5s",
                        video = true,
                        strings = s,
                        enabled = enabled.value,
                        onOpen = { events += "open" },
                        onExit = { events += "exit" },
                    )
                    ChatReadOnlyBar(s.chatReadOnlySubagent)
                }
            }
        }
        compose.onNodeWithTag("generate-capsule")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(s.mediaModeLabel("16:9 · 5s"))
            .performClick()
        compose.onNodeWithTag("generate-exit")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(s.mediaModeExit)
            .performClick()
        compose.onNodeWithTag("chat-read-only-bar").assertIsDisplayed()
        compose.onNodeWithText(s.chatReadOnlySubagent).assertIsDisplayed()
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithTag("generate-capsule").assertIsNotEnabled()
        compose.onNodeWithTag("generate-exit").assertIsNotEnabled()
        assertEquals(listOf("open", "exit"), events)
    }
}
