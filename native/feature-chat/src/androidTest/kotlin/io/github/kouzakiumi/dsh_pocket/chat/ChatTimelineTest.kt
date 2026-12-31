package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityOutput
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityStepArguments
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityStepError
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityStepResult
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentCustomCopyCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCopy
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatBackgroundTaskMessage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatBackgroundTaskNotice
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSaveToPhotos
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQuote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveLookAskFocus
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatWaitingBackToBottom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.nativeReaderLive
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.plugInputIncrease
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiSubmitted
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.FileAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImagePart
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeBackgroundTask
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandAction
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandNotice
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.TextPart
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatTimelineTest {
    @get:Rule
    val rule = createComposeRule()

    @Test fun turnDividerRendersBetweenAssistantAndUserOnlyWhenEnabledByThemePack() {
        val s = L10n.forTag("en")
        val items = listOf(
            UserChatItem(1, 0L, "First", emptyList(), emptyList()),
            AssistantChatItem("a1", "Answer", "", seq = 2),
            UserChatItem(3, 0L, "Second", emptyList(), emptyList()),
        )
        var pack by mutableStateOf<io.github.kouzakiumi.dsh_pocket.core.design.ThemePack?>(null)
        rule.setContent {
            DshTheme(darkTheme = pack == io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR, themePack = pack) {
                ChatTimeline(items, buildChatTimelineLabels(s))
            }
        }
        rule.onAllNodesWithTag("chat-turn-divider").assertCountEquals(0)
        rule.runOnIdle { pack = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.PAPER }
        rule.onAllNodesWithTag("chat-turn-divider").assertCountEquals(1)
        rule.runOnIdle { pack = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR }
        rule.onAllNodesWithTag("chat-turn-divider").assertCountEquals(1)
    }

    @Test fun backgroundJobInboxIsCollapsedMaskedAndPlainAndAReplacementNeverInheritsExpansion() {
        val strings = L10n.forTag("en")
        val secret = "sk-abcdef12345678901234567890"
        val raw = "[job](https://example.test) $secret"
        var task by mutableStateOf(NativeBackgroundTask("job", "req", "notice", raw))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(emptyList(), buildChatTimelineLabels(strings), backgroundTasks = listOf(task),
                    onLink = { error("No links in job output") }, onVisualDraft = { error("No reply to jobs") })
            }
        }
        rule.onNodeWithText(strings.chatBackgroundTaskNotice).assertExists()
        rule.onNodeWithText("[job]", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("chat-background-task").performClick()
        rule.onNodeWithText("[job](https://example.test) sk-abcde••••••••").assertIsDisplayed()
        rule.onNodeWithText(secret, substring = true).assertDoesNotExist()
        rule.runOnIdle { task = task.copy(text = "replacement") }
        rule.onNodeWithText("replacement").assertDoesNotExist()
        rule.onNodeWithTag("chat-background-task").performClick()
        rule.onNodeWithText("replacement").assertIsDisplayed()
        rule.runOnIdle { task = task.copy(requestId = "other") }
        rule.onNodeWithText("replacement").assertDoesNotExist()
        rule.runOnIdle { task = task.copy(form = "message", text = "") }
        rule.onNodeWithText(strings.chatBackgroundTaskMessage).assertExists()
        rule.onNodeWithTag("chat-background-task").assertIsNotEnabled()
    }

    @Test fun restoredSubmissionLocksOnlyItsFormAndDoesNotEnableAnotherSend() {
        val s = L10n.forTag("en")
        val body = """{"type":"stack","title":"Trip","children":[
          {"type":"form","children":[{"type":"stepper","label":"Days","value":2}]},
          {"type":"stepper","label":"Local","value":1}]}"""
        val view = AssistantChatItem("a1", "~~~dsh-ui\n$body\n~~~", "", seq = 1)
        val reply = UserChatItem(2, 0L, "[dsh-ui reply] Trip\n提交：Days=2", emptyList(), emptyList())
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(view, reply), buildChatTimelineLabels(s), visualOwner = view,
                    onVisualDraft = { error("No reply to a historical message") })
            }
        }
        rule.onNodeWithText(s.viewUiSubmitted).assertExists()
        rule.onNodeWithTag("dsh-ui-form-submit").assertDoesNotExist()
        rule.onNodeWithContentDescription(s.plugInputIncrease("Days")).assertIsNotEnabled()
        rule.onNodeWithContentDescription(s.plugInputIncrease("Local")).assertIsEnabled().performClick()
        rule.onNodeWithContentDescription(s.plugInputIncrease("Days")).assertIsNotEnabled()
    }

    @Test fun settledPeerTalkOpensInPlaceWithBothSpeakersAndNoHostGlue() {
        val rows = listOf(
            ToolChatItem("q", "peers_send", """{"to":"codex","message":"Which branch?"}""", ToolStatus.SUCCEEDED,
                resultParts = listOf(TextPart("a1 is with Codex (codex/1). Call wait if you need it now."))),
            ToolChatItem("a", "peers_wait", "{}", ToolStatus.SUCCEEDED,
                resultParts = listOf(TextPart("codex/1 answered a1:\n\nUse main"))),
        )
        rule.setContent {
            DshTheme(darkTheme = true) { ChatTimeline(rows, buildChatTimelineLabels(L10n.forTag("en"))) }
        }
        rule.onNodeWithText("Which branch?").assertDoesNotExist()
        rule.onNodeWithTag("peer-talk-toggle").performClick()
        rule.onNodeWithText("Which branch?").assertExists()
        rule.onNodeWithText("Use main").assertExists()
        rule.onNodeWithText("Call wait", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("peer-talk-toggle").performClick()
        rule.onNodeWithText("Which branch?").assertDoesNotExist()
    }

    @Test fun restoredPeerCardHidesProtocolAndUnfoldsRoomNewsOnlyOnTap() {
        val source = "a2 from Codex Agent (codex/1), another agent working for the same person:\n\n" +
            "Check the lock\n\nWhat you say last in this turn goes back as the answer; one line.\n\n" +
            "Said in room/r1 since you last looked:\n- agy: Done [all of it: read room/r1]"
        val item = UserChatItem(9, 1L, source, emptyList(), emptyList(), requestId = "restored")
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(item), buildChatTimelineLabels(L10n.forTag("en")), onEdit = { error("peer edit") })
            }
        }
        rule.onNodeWithTag("peer-delivery").assertExists()
        rule.onNodeWithText("Codex").assertExists()
        rule.onNodeWithText("Check the lock").assertExists()
        rule.onNodeWithText("What you say last", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Done", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("peer-context").performClick()
        rule.onNodeWithText("Antigravity: Done").assertExists()
        rule.onNodeWithTag("peer-context").performClick()
        rule.onNodeWithText("Antigravity: Done").assertDoesNotExist()
    }

    @Test fun runningCommandBecomesOneLocalizedInlineResult() {
        val command = mutableStateOf(SessionCommandNotice("host", "plan", " off", seq = 7))
        rule.setContent {
            DshTheme(darkTheme = false) {
                val notice = command.value
                ChatTimeline(listOf(NoticeChatItem(7, "command", notice.line, command = notice)),
                    buildChatTimelineLabels(L10n.forTag("zh")))
            }
        }
        rule.onNodeWithTag("chat-command-running").assertExists()
        rule.onNodeWithText("/plan off").assertExists()
        rule.runOnIdle { command.value = command.value.copy(done = true, text = "Plan mode off.") }
        rule.onNodeWithTag("chat-command-running").assertDoesNotExist()
        rule.onNodeWithText("已退出计划模式").assertExists()
        rule.onNodeWithText("Plan mode off.").assertDoesNotExist()
        rule.runOnIdle { command.value = command.value.copy(success = false, text = "Plugin says done.") }
        rule.onNodeWithText("Plugin says done.").assertExists()
    }

    @Test fun trackedCompactionShowsProgressAndOnlyCancelsViaItsOwnAction() {
        var taps = 0
        var cancelling by mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = false) {
                val notice = SessionCommandNotice("compact-1", "compact", tracked = true,
                    text = if (cancelling) "Waiting for the host" else "In progress",
                    action = if (cancelling) null else SessionCommandAction("Cancel") { taps++; cancelling = true })
                ChatTimeline(listOf(NoticeChatItem(-1, "command", notice.line, command = notice)),
                    buildChatTimelineLabels(L10n.forTag("en")))
            }
        }
        rule.onNodeWithText("In progress").assertExists()
        rule.runOnIdle { assertEquals(0, taps) }
        rule.onNodeWithTag("chat-command-action").performClick()
        rule.onNodeWithText("Waiting for the host").assertExists()
        rule.onNodeWithTag("chat-command-running").assertExists()
        rule.onNodeWithTag("chat-command-action").assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, taps) }
    }

    @Test fun errorCodeAndRawTextOnlyShowOnExplicitDisclosure() {
        val failure = io.github.kouzakiumi.dsh_pocket.nativeclient.LlmFailure("403 service detail", "AUTH")
        val item = NoticeChatItem(1, "error", failure.message, failure)
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(item), buildChatTimelineLabels(L10n.forTag("en")))
            }
        }
        rule.onNodeWithText("403 service detail", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Credentials unavailable or permission denied").performClick()
        rule.onNodeWithText("AUTH\n403 service detail").assertExists()
        rule.onNodeWithText("Credentials unavailable or permission denied").performClick()
        rule.onNodeWithText("403 service detail", substring = true).assertDoesNotExist()
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    @Test fun readerQuotesTheDisplayedRowAndClosesForAnApprovalOrChangedOwner() {
        val strings = L10n.forTag("en")
        val reply = AssistantChatItem("a2", "Shown answer", "reasoning", seq = 2)
        var owner by mutableStateOf("one")
        var waiting by mutableStateOf<String?>(null)
        val quotes = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(reply), buildChatTimelineLabels(strings), onQuote = { quotes.add(it) },
                    reader = ChatReaderSource(owner, false, waiting) { true })
            }
        }
        // Inspect the actual reader Dialog. The system active accessibility window
        // can still be the closing Compose menu or the IME at this point.
        fun readerViews(): Sequence<View> = android.view.inspector.WindowInspector.getGlobalWindowViews()
            .asSequence().filterIsInstance<ViewGroup>().filter { it.isShown && it.isAttachedToWindow }
            .flatMap { it.descendants }.filter { it.isShown }
        fun shown() = rule.runOnUiThread {
            val views = readerViews().filterIsInstance<TextView>().map { it.text.toString() }.toList()
            views.any { strings.nativeReaderLive in it } && views.any { reply.text in it }
        }
        fun open() {
            rule.onNodeWithTag("chat_item-a2-more").performClick()
            rule.onNodeWithTag("chat_item-a2-reader").performScrollTo().performClick()
            try {
                rule.waitUntil(5_000) { shown() }
            } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
                val contents = rule.runOnUiThread {
                    readerViews().filterIsInstance<TextView>().map { it.text.toString().take(80) }.toList()
                }
                throw AssertionError("Synthetic reader visible text $contents", timeout)
            }
        }
        open()
        rule.waitUntil(5_000) {
            rule.runOnUiThread {
                readerViews().firstOrNull { it.isClickable && it.contentDescription == strings.chatQuote }
                    ?.performClick() == true
            }
        }
        rule.waitUntil(5_000) { !shown() }
        rule.runOnIdle { assertEquals(listOf(reply.text), quotes) }
        open()
        rule.runOnIdle { waiting = "pending" }
        rule.waitUntil(5_000) { !shown() }
        rule.runOnIdle { waiting = null }
        open()
        rule.runOnIdle { owner = "two" }
        rule.waitUntil(5_000) { !shown() }
        rule.runOnIdle { assertEquals(1, quotes.size) }
    }

    @Test fun generationShowsTheDescriptionAndLocalizedParametersOnlyForValidRequests() {
        val good = UserChatItem(1, 0, "〔生成图像 · 1:1 · 2 张 · Light〈one/v1〉〕\ncat", emptyList(), emptyList())
        val bad = UserChatItem(2, 0, "〔生成视频 · 2 张〕\ndog", emptyList(), emptyList())
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(good, bad), buildChatTimelineLabels(L10n.forTag("en")))
            }
        }
        rule.onNodeWithText("cat").assertExists()
        rule.onNodeWithText("Image · 1:1 · 2 images").assertExists()
        rule.onNodeWithText("Light〈one/v1〉", substring = true).assertDoesNotExist()
        rule.onNodeWithText(bad.text).assertExists()
    }

    @Test fun storedPicturesOpenAtTappedIndexRetainOriginalBytesAndRetireWithTheReader() {
        val s = L10n.forTag("en")
        val source = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val loader: suspend (ImageAttachment) -> ByteArray = {
            if (it.attachmentId != "second") error("Unavailable image")
            source
        }
        val host = mutableStateOf<suspend (ImageAttachment) -> ByteArray>(loader)
        val rows = listOf(UserChatItem(seq = 1, time = 0, text = "message",
            images = listOf(ImageAttachment("first", "image/png"), ImageAttachment("second", "image/png")),
            files = listOf(FileAttachment(name = "notes.txt"))))
        var saved: ChatPicture? = null
        var shared: ChatPicture? = null
        val actions = object : VisualImageActions {
            override fun deliver(save: Boolean, capture: suspend () -> androidx.compose.ui.graphics.ImageBitmap) =
                error("Must save original bytes")
            override fun original(save: Boolean, picture: ChatPicture) {
                if (save) saved = picture else shared = picture
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVisualImageActions provides actions) {
                    ChatTimeline(rows, buildChatTimelineLabels(s), loadImage = host.value)
                }
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("attachment-thumb-1").fetchSemanticsNodes().any {
                it.config.contains(SemanticsActions.OnLongClick)
            }
        }
        // Exercise the thumbnail action, independently of the row's own held
        // gesture and the reader's initial scroll-to-bottom animation.
        rule.onNodeWithTag("attachment-thumb-1").performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("attachment-action-share").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("attachment-gallery").assertDoesNotExist()
        rule.onNodeWithTag("attachment-action-share").performClick()
        rule.runOnIdle { assertTrue(shared?.original === source) }
        rule.onNodeWithTag("attachment-thumb-1").performScrollTo().performClick()
        rule.onNodeWithText("2 / 2").assertIsDisplayed()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("attachment-picture-1").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(s.chatSaveToPhotos).performClick()
        rule.runOnIdle {
            assertTrue(saved?.original === source)
            host.value = { source }
        }
        rule.onNodeWithTag("attachment-gallery").assertDoesNotExist()
    }

    @Test fun draggingAnEnlargedPicturePansUntilDoubleTapResetsPageSwiping() {
        val bytes = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(12, 12, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val images = listOf(ChatPictureSource("a.png") { bytes }, ChatPictureSource("b.png") { bytes })
        var dismissed = false
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatPictureGallery(images, 1, L10n.forTag("en")) { dismissed = true }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("attachment-picture-1").fetchSemanticsNodes().isNotEmpty() }
        val surface = rule.onNodeWithTag("attachment-gallery")
        surface.performTouchInput { doubleClick() }
        surface.performTouchInput { swipeRight() }
        rule.onNodeWithText("2 / 2").assertIsDisplayed()
        surface.performTouchInput { doubleClick() }
        surface.performTouchInput { swipeRight() }
        rule.onNodeWithText("1 / 2").assertIsDisplayed()
        rule.runOnIdle { assertFalse(dismissed) }
    }

    @Test fun teamTaskTogglesFromHistoricalStatusToOriginalReceipt() {
        val task = ToolChatItem("team", "team_task_get", """{"task_id":"t1"}""", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("""{"id":"t1","subject":"Review","revision":7,"status":"deleted"}""")))
        rule.setContent {
            DshTheme(darkTheme = false) { ChatTimeline(listOf(task), buildChatTimelineLabels(L10n.forTag("en"))) }
        }
        rule.onNodeWithText("Review · Deleted").assertExists()
        rule.onNodeWithTag("chat_item-tteam-tool").performClick()
        rule.onNodeWithText("Revision · 7", substring = true).assertExists()
        rule.onNodeWithTag("chat_item-tteam-plan-wire").performScrollTo().performClick()
        rule.onNodeWithText("\"revision\":7", substring = true).assertExists()
    }

    @Test fun standaloneImageReadAndFoldedToolThumbnailsOpenTheirOriginalAttachments() {
        fun tool(id: String, name: String, image: String) =
            ToolChatItem(id, name, "{}", ToolStatus.SUCCEEDED, resultParts = listOf(ImagePart(ImageAttachment(image, "image/png"))))
        val opened = mutableListOf<String>()
        val loaded = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val one = tool("read", "read_image", "first")
        var rows by mutableStateOf(listOf(one))
        val load: suspend (ImageAttachment) -> ByteArray = { loaded.add(it.attachmentId); byteArrayOf() }
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(rows, buildChatTimelineLabels(L10n.forTag("en")), loadImage = load,
                    onImageAttachment = { opened.add(it.attachmentId) })
            }
        }
        rule.onNodeWithTag("attachment-thumb-0").performClick()
        rule.runOnIdle {
            rows = listOf(one, tool("a", "capture", "first"), tool("b", "capture", "second"),
                tool("c", "capture", "third"), tool("d", "capture", "fourth"))
        }
        rule.onNodeWithTag("attachment-thumb-0").assertDoesNotExist()
        rule.onNodeWithTag("chat-tool-image-1").performClick()
        rule.onNodeWithTag("chat-tool-image-2").assertExists()
        rule.onNodeWithTag("chat-tool-image-3").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(listOf("first", "second"), opened)
            assertFalse(loaded.contains("fourth"))
        }
    }

    @Test fun toolCardArrivingAfterDispatchOpensAndManualFoldsOutliveUpdates() {
        fun tool(raw: String?) = ToolChatItem("forecast", "weather", "{}", if (raw == null) ToolStatus.RUNNING else ToolStatus.SUCCEEDED,
            meta = raw?.let { mapOf("dsh-go/view" to it) }, resultParts = listOf(TextPart("raw details")))
        var current by mutableStateOf(tool(null))
        val render: (Any) -> ChatPluginToolCard? = { raw ->
            if (raw == "bad") null else ChatPluginToolCard("Tokyo") { androidx.compose.material3.Text("Forecast " + raw) }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatPluginToolCard provides render) {
                    ChatTimeline(listOf(current), buildChatTimelineLabels(L10n.forTag("en")))
                }
            }
        }
        rule.onNodeWithTag("chat_item-tforecast-tool-details").assertDoesNotExist()
        rule.runOnIdle { current = tool("21°") }
        rule.onNodeWithText("Forecast 21°").assertIsDisplayed()
        rule.onNodeWithText("raw details").assertDoesNotExist()
        rule.onNodeWithTag("chat_item-tforecast-tool-details").performClick()
        rule.onNodeWithText("raw details").assertExists()
        rule.onNodeWithTag("chat_item-tforecast-tool").performClick()
        rule.runOnIdle { current = tool("22°") }
        rule.onNodeWithText("Tokyo").assertExists()
        rule.onNodeWithText("Forecast 22°").assertDoesNotExist()
        rule.runOnIdle { current = tool("bad") }
        rule.onNodeWithTag("chat_item-tforecast-tool").performClick()
        rule.onNodeWithText("raw details").assertExists()
    }

    @Test fun aSavedQuestionAnswerShowsMaskedContentWithoutOpeningRawDetails() {
        val secret = "sk-" + "12345678".repeat(4)
        val question = ToolChatItem("q", "ask_user_question",
            """{"questions":[{"id":"a","question":"Choice?"}]}""", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("""{"answers":[{"id":"a","selected":["$secret"]}]}""")))
        rule.setContent {
            DshTheme(darkTheme = false) { ChatTimeline(listOf(question), buildChatTimelineLabels(L10n.forTag("en"))) }
        }
        rule.onNodeWithTag("chat-question-receipt").assertIsDisplayed()
        rule.onNodeWithText("Choice?").assertExists()
        rule.onNodeWithText(chatMaskedText(secret)).assertExists()
        rule.onNodeWithText(secret, substring = true).assertDoesNotExist()
    }

    @Test fun expandedReadShowsNumberedLiteralCodeAndRetainsTheOriginalToolText() {
        val text = "42: # literal\n43:   print(42)"
        val read = ToolChatItem("src", "read", """{"file_path":"file.py"}""", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart(text)))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(read), buildChatTimelineLabels(L10n.of(L10nLocale.Zh)))
            }
        }
        rule.onNodeWithTag("chat_item-tsrc-tool").performClick()
        rule.onNodeWithText("python").assertExists()
        rule.onNodeWithText("42  # literal\n43    print(42)").assertExists()
        rule.onNodeWithTag("markdown_code_copy").assertExists()
        rule.onNodeWithText(text).assertDoesNotExist()
        rule.onNodeWithTag("chat_item-tsrc-code-wire").performScrollTo().performClick()
        rule.onNodeWithText(text).assertExists()
    }

    @Test fun commandRowsSeparateTheFullMultilineInputFromItsOutputAndErrors() {
        val s = L10n.forTag("zh")
        val args = """{"command":"cd /root/alpha\nprintf 'ok'\nls -1 src","description":"检查项目结构"}"""
        val items = listOf(
            ToolChatItem("a", "bash", args, ToolStatus.SUCCEEDED,
                resultParts = listOf(TextPart("\u001b[32mapp\u001b[0m\ncore\nsettings"))),
            ToolChatItem("b", "exec_command", """{"cmd":"git status --short --branch"}""", ToolStatus.FAILED,
                resultParts = listOf(TextPart("fatal: no repository"))),
        )
        rule.setContent { DshTheme(darkTheme = true) { ChatTimeline(items, buildChatTimelineLabels(s)) } }
        val first = rule.onNodeWithTag("chat_item-ta-tool")
        rule.onNodeWithText("ls -1 src").assertDoesNotExist()
        first.performClick()
        rule.onNodeWithText("检查项目结构").assertExists()
        rule.onNodeWithText(args).assertDoesNotExist()
        rule.onNodeWithText(s.chatCommand).assertExists()
        rule.onNodeWithText("cd /root/alpha").assertExists()
        rule.onNodeWithText("printf 'ok'").assertExists()
        rule.onNodeWithText("ls -1 src").assertExists()
        rule.onNodeWithContentDescription(s.agentCustomCopyCommand).assertExists()
        rule.onNodeWithText(s.activityOutput).assertExists()
        rule.onNodeWithText("app").assertExists()
        rule.onNodeWithContentDescription(s.commonCopy + " · " + s.activityOutput).assertExists()
        first.performScrollTo().performClick()
        rule.onNodeWithTag("chat_item-tb-tool").performScrollTo().performClick()
        rule.onNodeWithText("git status --short --branch").assertExists()
        rule.onNodeWithText(s.activityStepError).assertExists()
        rule.onNodeWithText("fatal: no repository").assertExists()
    }

    @Test fun commandOutputShowsDiffRowsAndLiteralAnsiTextInsteadOfMarkdown() {
        val patch = "@@ -4 +4 @@\n-old\n+new"
        val output = "\u001b[31m# heading\u001b[0m"
        val items = listOf(
            ToolChatItem("patch", "bash", "{}", ToolStatus.SUCCEEDED, resultParts = listOf(TextPart(patch))),
            ToolChatItem("log", "bash", "{}", ToolStatus.SUCCEEDED, resultParts = listOf(TextPart(output))),
        )
        rule.setContent { DshTheme(darkTheme = false) { ChatTimeline(items, labels()) } }
        rule.onNodeWithTag("chat_item-tpatch-tool").performClick()
        rule.onNodeWithTag("markdown_code_diff").assertExists()
        rule.onNodeWithText(patch).assertExists()
        rule.onNodeWithTag("chat_item-tlog-tool").performScrollTo().performClick()
        rule.onNodeWithText("# heading").assertExists()
        rule.onNodeWithText(output).assertDoesNotExist()
    }

    @Test fun aReadKeepsBothToolAndCodeControlsReachableWhileScrolling() {
        val text = (1..80).joinToString("\n") { "val value$it = $it" }
        val read = ToolChatItem("long", "read", """{"file_path":"src/Long.kt"}""", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart(text)))
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(listOf(read), buildChatTimelineLabels(L10n.forTag("en")), Modifier.height(300.dp),
                    state = timeline, contentPadding = PaddingValues(top = 12.dp))
            }
        }
        val tool = rule.onNodeWithTag("chat_item-tlong-tool")
        val code = rule.onNodeWithTag("markdown_code_toggle")
        tool.performClick()
        code.performClick()
        val viewport = rule.onNodeWithTag(TIMELINE_TAG).fetchSemanticsNode()
        val density = viewport.layoutInfo.density
        rule.runOnIdle {
            timeline.onUserScroll()
            timeline.listState.requestScrollToItem(0, with(density) { 360.dp.roundToPx() })
        }
        val toolBounds = tool.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val codeBounds = code.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.boundsInRoot.top + with(density) { 12.dp.toPx() }, toolBounds.top, 1f)
        assertTrue(codeBounds.top >= toolBounds.bottom - 1f)
        code.performTouchInput { click(center) }
        rule.onNodeWithText("val value80 =", substring = true).assertDoesNotExist()
        code.assertIsDisplayed()
        tool.performTouchInput { click(center) }
        code.assertDoesNotExist()
    }

    @Test fun expandedCommandYieldsToTheFollowingToolAtTheEndOfItsOutput() {
        val output = (1..50).joinToString("\n") { "long command output line number " + it }
        val items = listOf(
            UserChatItem(1, 0, "run", emptyList(), emptyList()),
            ToolChatItem("long", "bash", "{}", ToolStatus.SUCCEEDED, resultParts = listOf(TextPart(output))),
            ToolChatItem("next", "read", "{}", ToolStatus.SUCCEEDED),
        ) + (3..14).map { UserChatItem(it, 0, "prompt " + it, emptyList(), emptyList()) }
        val taps = mutableListOf<String>()
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(items, labels(), Modifier.height(220.dp), state = timeline,
                    contentPadding = PaddingValues(0.dp), onTool = { taps.add(it.callId) })
            }
        }
        val list = rule.onNodeWithTag(TIMELINE_TAG)
        list.performScrollToIndex(0)
        val title = rule.onNodeWithTag("chat_item-tlong-tool")
        title.performClick()
        val viewport = list.fetchSemanticsNode().boundsInRoot
        val height = title.fetchSemanticsNode().boundsInRoot.height.toInt()
        val size = rule.runOnIdle { timeline.listState.layoutInfo.visibleItemsInfo.single { it.key == "tlong" }.size }
        assertTrue(size > viewport.height)
        rule.runOnIdle { timeline.listState.requestScrollToItem(1, size / 2) }
        assertEquals(viewport.top, title.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
        rule.runOnIdle { timeline.listState.requestScrollToItem(1, size - height / 2) }
        val next = rule.onNodeWithTag("chat_item-tnext-tool")
        val edge = next.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        assertEquals(viewport.top + height / 2, edge, 1f)
        assertEquals(edge, title.fetchSemanticsNode().boundsInRoot.bottom, 1f)
        next.performTouchInput { click(center) }
        assertEquals(listOf("long", "next"), taps)
    }

    @Test fun sharedChromeKeepsTheWallpaperClearBehindTheWholeHeaderDuringShortAndLongScrolls() {
        lateinit var timeline: ChatTimelineState
        var hidden by mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = true, blurEnabled = false) {
                timeline = rememberChatTimelineState()
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(wallpaper = true)) {
                    ChatChromeFrame(
                        timelineState = timeline, veiled = false, hideHeader = hidden, sessionKey = "thread",
                        modifier = Modifier.height(240.dp).background(Color.Blue).testTag("transparent-chrome"),
                        header = { Box(Modifier.fillMaxWidth().height(64.dp)) },
                        bottom = {},
                    ) { padding ->
                        LazyColumn(Modifier.fillMaxSize(), state = timeline.listState, contentPadding = padding) {
                            items(6) { Box(Modifier.fillMaxWidth().height(160.dp).background(Color.Red)) }
                        }
                    }
                }
            }
        }
        val frame = rule.onNodeWithTag("transparent-chrome")
        val density = frame.fetchSemanticsNode().layoutInfo.density
        fun checkColors(header: Color) {
            val pixels = frame.captureToImage().toPixelMap()
            val x = pixels.width / 2
            assertEquals(header.toArgb(), pixels[x, with(density) { 62.dp.roundToPx() }].toArgb())
            assertEquals(Color.Red.toArgb(), pixels[x, with(density) { 100.dp.roundToPx() }].toArgb())
        }
        rule.runOnIdle { timeline.listState.requestScrollToItem(0, with(density) { 16.dp.roundToPx() }) }
        checkColors(Color.Blue)
        rule.runOnIdle { timeline.listState.requestScrollToItem(1) }
        checkColors(Color.Blue)
        rule.runOnIdle { hidden = true }
        checkColors(Color.Red)
    }

    @Test fun aTallExpandedDockMasksMessagesToItsMeasuredEdge() {
        rule.setContent {
            DshTheme(darkTheme = true, blurEnabled = false) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(wallpaper = true)) {
                    ChatChromeFrame(
                        timelineState = rememberChatTimelineState(), veiled = true, hideHeader = true, sessionKey = "thread",
                        modifier = Modifier.height(240.dp).background(Color.Blue).testTag("expanded-dock"),
                        header = {}, bottom = { Box(Modifier.fillMaxWidth().height(192.dp)) },
                    ) { Box(Modifier.fillMaxSize().background(Color.Red)) }
                }
            }
        }
        val frame = rule.onNodeWithTag("expanded-dock")
        val density = frame.fetchSemanticsNode().layoutInfo.density
        val pixels = frame.captureToImage().toPixelMap()
        with(density) {
            assertEquals(Color.Red.toArgb(), pixels[pixels.width / 2, 15.dp.roundToPx()].toArgb())
            assertEquals(Color.Blue.toArgb(), pixels[pixels.width / 2, 72.dp.roundToPx()].toArgb())
        }
    }

    @Test fun lateToolCardSlidesBehindTheRealHeaderWithoutPaintingOverTheBackdrop() {
        fun command(done: Boolean) = ToolChatItem("cmd", "bash", "{}",
            if (done) ToolStatus.SUCCEEDED else ToolStatus.RUNNING,
            meta = if (done) mapOf("dsh-go/view" to "result") else null)
        var current by mutableStateOf(command(false))
        val render: (Any) -> ChatPluginToolCard? = {
            ChatPluginToolCard("Result") { Box(Modifier.fillMaxWidth().height(480.dp).background(Color.Cyan)) }
        }
        val taps = mutableListOf<String>()
        val next = ToolChatItem("next", "read", "{}", ToolStatus.SUCCEEDED)
        val tail = (1..12).map { UserChatItem(it, 0, "prompt " + it, emptyList(), emptyList()) }
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = true) {
                timeline = rememberChatTimelineState()
                CompositionLocalProvider(LocalChatPluginToolCard provides render) {
                    ChatTimeline(listOf(current, next) + tail, labels(),
                        Modifier.height(240.dp).background(Color.Magenta), state = timeline,
                        contentPadding = PaddingValues(top = 16.dp), onTool = { taps.add(it.callId) })
                }
            }
        }
        val list = rule.onNodeWithTag(TIMELINE_TAG)
        list.performScrollToIndex(0)
        val viewport = list.fetchSemanticsNode()
        val density = viewport.layoutInfo.density
        val header = rule.onNodeWithTag("chat_item-tcmd-tool")
        // Android performClick injects a touch. Its RenderThread ripple can still tint the
        // transparent header during capture. Exercise physical hit targets after sampling.
        header.performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { current = command(true) }
        rule.onNodeWithTag("chat_item-tcmd-tool-details").assertExists()
        rule.runOnIdle { timeline.listState.requestScrollToItem(0, with(density) { 128.dp.roundToPx() }) }
        val title = header.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val top = viewport.boundsInRoot.top
        assertEquals(top + with(density) { 16.dp.toPx() }, title.top, 1f)
        val pixels = list.captureToImage().toPixelMap()
        // Sample the empty space between the 24 dp icon and its text, then the card below it.
        val x = (title.left - viewport.boundsInRoot.left).toInt() + with(density) { 28.dp.roundToPx() }
        val bottom = (title.bottom - top).toInt()
        assertEquals(Color.Magenta.toArgb(), pixels[x, (title.center.y - top).toInt()].toArgb())
        assertEquals(Color.Magenta.toArgb(), pixels[x, bottom - 1].toArgb())
        assertEquals(Color.Cyan.toArgb(), pixels[x, bottom + 4].toArgb())
        // Advance by one physical pixel. The real hit target stays pinned and its entire
        // lower edge still shows the backdrop while the result card moves underneath.
        rule.runOnIdle { timeline.listState.requestScrollToItem(0, with(density) { 128.dp.roundToPx() } + 1) }
        assertEquals(title, header.fetchSemanticsNode().boundsInRoot)
        val shifted = list.captureToImage().toPixelMap()
        for (column in x - 1..x + 1) {
            assertEquals(Color.Magenta.toArgb(), shifted[column, bottom - 1].toArgb())
            assertEquals(Color.Cyan.toArgb(), shifted[column, bottom + 4].toArgb())
        }
        header.performTouchInput { click(center) }
        header.assertIsDisplayed()
        rule.onNodeWithTag("chat_item-tcmd-tool-details").assertDoesNotExist()
        rule.onNodeWithTag("chat_item-tnext-tool").performTouchInput { click(center) }
        assertEquals(listOf("cmd", "cmd", "next"), taps)
    }

    @Test fun expandedToolRunKeepsItsCollapseActionOnlyInsideItsOwnRows() = checkDisclosurePin(false)

    @Test fun expandedProcessOwnsThePinWhileAnInnerToolRunScrolls() = checkDisclosurePin(true)

    private fun checkDisclosurePin(foldTurn: Boolean) {
        val items = (1..18).map { ToolChatItem("cmd" + it, "bash", "{}", ToolStatus.SUCCEEDED, seq = it + 1) } +
            AssistantChatItem("answer", "Finished", "", seq = 20, isFinalAnswer = true) +
            ToolChatItem("next", "read", "{}", ToolStatus.SUCCEEDED, seq = 22) +
            (23..38).map { UserChatItem(it, 0, "prompt " + it, emptyList(), emptyList()) }
        val turns = sessionTurnsOf(listOf(SessionTraceEvent(Kind.Start, 1, 1, 1),
            SessionTraceEvent(Kind.End, 21, 100, 1, reason = "completed")))
        val layout = ChatTurnLayout(items, turns, running = false, foldCompletedTurns = foldTurn)
        val taps = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatTurnLayout provides layout) {
                    ChatTimeline(items, labels(), Modifier.height(240.dp), contentPadding = PaddingValues(top = 16.dp),
                        onTool = { taps.add(it.callId) })
                }
            }
        }
        val list = rule.onNodeWithTag(TIMELINE_TAG)
        val group = rule.onNodeWithTag("chat-disclosure-fold:tools:tcmd1")
        val title = if (foldTurn) rule.onNodeWithTag("chat-disclosure-fold:turn:1:tcmd1") else group
        list.performScrollToIndex(0)
        if (foldTurn) title.performClick()
        group.performClick()
        list.performScrollToIndex(9)
        val viewport = list.fetchSemanticsNode()
        val top = viewport.boundsInRoot.top + with(viewport.layoutInfo.density) { 16.dp.toPx() }
        assertEquals(top, title.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
        list.performScrollToIndex(if (foldTurn) 20 else 19)
        title.assertDoesNotExist()
        rule.onNodeWithTag("chat_item-tnext-tool").performTouchInput { click(center) }
        assertEquals(listOf("next"), taps)
        list.performScrollToIndex(9)
        title.performTouchInput { click(center) }
        title.assertIsDisplayed()
        rule.onNodeWithTag("chat_item-tcmd1-tool").assertDoesNotExist()
        rule.onNodeWithTag("chat_item-answer").assertIsDisplayed()
    }

    @Test fun foldedToolsExpandInTheSameLazyListAndTheNextPromptUsesItsVisiblePosition() {
        val items = (1..3).map { ToolChatItem("cmd" + it, "bash", "{}", ToolStatus.SUCCEEDED, seq = it + 1) } +
            AssistantChatItem("answer", "answer", "reasoning", seq = 5) +
            (7..38).map { UserChatItem(it, 0, "prompt " + it, emptyList(), emptyList()) }
        val turns = sessionTurnsOf(listOf(SessionTraceEvent(Kind.Start, 1, 1, 1),
            SessionTraceEvent(Kind.End, 6, 100, 1, reason = "completed")))
        val layout = ChatTurnLayout(items, turns, running = false, foldCompletedTurns = true)
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                CompositionLocalProvider(LocalChatTurnLayout provides layout) {
                    ChatTimeline(items, labels(), Modifier.height(320.dp), state = timeline)
                }
            }
        }
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(0)
        rule.onNodeWithTag("chat_item-answer-thinking").assertDoesNotExist()
        rule.onNodeWithTag("chat-disclosure-fold:turn:1:tcmd1").performClick()
        rule.onNodeWithTag("chat-disclosure-fold:tools:tcmd1").performClick()
        rule.onNodeWithTag("chat_item-tcmd1-tool").assertIsDisplayed()
        rule.onNodeWithTag("chat-disclosure-fold:turn:1:tcmd1").performClick()
        rule.runOnIdle {
            timeline.onUserScroll()
            CoroutineScope(Dispatchers.Main).launch { timeline.scrollToSourceItem(10) }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            val top = timeline.listState.firstVisibleItemIndex
            assertEquals(8, top)
            assertEquals("u13", timeline.listState.layoutInfo.visibleItemsInfo.first { it.index == top }.key)
        }
    }

    @Test fun compactFooterRetainsSpokenPluginNotesAndOpensItsOwnTurn() {
        val s = L10n.forTag("en")
        val rows = listOf(AssistantChatItem("footer", "answer", "", seq = 3, turn = 9))
        val turns = sessionTurnsOf(listOf(SessionTraceEvent(Kind.Start, 2, 0, 9),
            SessionTraceEvent(Kind.Reply, 3, 400, 9, 1), SessionTraceEvent(Kind.End, 4, 500, 9)))
        var selected = -1
        val footer = ChatTurnFootnotes(completedTurnRows(rows, turns), true,
            { listOf("A note only for turn $it" to "warn") }, { selected = it })
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (selected < 0) ChatTimeline(rows, buildChatTimelineLabels(s), turnFootnotes = footer)
            }
        }
        rule.onNodeWithContentDescription("A note only for turn 9", substring = true).performClick()
        rule.runOnIdle { assertEquals(9, selected) }
    }

    @Test fun trajectoryJumpExpandsTheRequestedTurnEvenWhenNewerOnesArePresent() {
        val s = L10n.forTag("en")
        val events = (1..20).flatMap { turn ->
            listOf(SessionTraceEvent(Kind.Start, turn * 4, 0, turn),
                SessionTraceEvent(Kind.Reply, turn * 4 + 1, 10, turn, 1),
                SessionTraceEvent(Kind.End, turn * 4 + 2, 20, turn))
        }
        val turns = sessionTurnsOf(events)
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionTrajectory(turns, emptyList(), s, false, false, {}, {}, initialTurn = 7)
            }
        }
        rule.onNodeWithTag("session-span-29").assertIsDisplayed()
        rule.onNodeWithTag("session-span-81").assertDoesNotExist()
    }

    @Test fun longHistoryKeepsOnlyVisibleRowsAndOpensTheLastChunkBeyondOneMiB() {
        val text = "a".repeat(1024 * 1025) + "final marker"
        val rows = (1..2000).map { index ->
            UserChatItem(seq = index, time = 0, text = "row $index", images = emptyList(), files = emptyList())
        } + AssistantChatItem(id = "long", text = text, reasoning = "", seq = 2001)
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(items = rows, labels = labels(), state = timeline)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("message-show-full").performScrollTo().performClick()
        rule.onNodeWithTag("message-full-text").performScrollToIndex(1025)
        rule.onNodeWithText("final marker").assertIsDisplayed()
        rule.onNodeWithTag("message-close").performClick()
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(1000)
        rule.onNodeWithText("row 1001").assertIsDisplayed()
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(0)
        rule.onNodeWithText("row 1").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(2001, timeline.listState.layoutInfo.totalItemsCount)
            assertTrue(timeline.listState.layoutInfo.visibleItemsInfo.size < 100)
        }
    }

    @Test fun rendersMessageTypesAndInvokesCallbacks() {
        var edits = 0
        var forks = 0
        var quotes = 0
        var tools = 0
        var notices = 0
        var images = 0
        var files = 0
        val items = listOf(
            UserChatItem(
                seq = 1,
                time = 0,
                text = "question",
                images = listOf(ImageAttachment(attachmentId = "img", mediaType = "image/png")),
                files = listOf(FileAttachment(name = "a.txt", bytes = 12)),
            ),
            AssistantChatItem(id = "a2", text = "answer", reasoning = "thinking", seq = 2),
            ToolChatItem(callId = "c3", name = "bash", arguments = """{"command":"pwd"}""", status = ToolStatus.SUCCEEDED),
            NoticeChatItem(seq = 4, kind = "retry", text = "notice"),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(
                    items = items,
                    labels = labels(),
                    onEdit = { edits++ },
                    onFork = { forks++ },
                    onQuote = { quotes++ },
                    onTool = { tools++ },
                    onNotice = { notices++ },
                    onImageAttachment = { images++ },
                    onFileAttachment = { files++ },
                )
            }
        }

        rule.onNodeWithText("question").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Image").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("File").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("answer").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("thinking").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("bash").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("notice").performScrollTo().assertIsDisplayed()

        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-u1-bubble").performScrollTo().performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-u1-edit").performScrollTo().performClick()
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-a2-fork").performScrollTo().performClick()
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-u1-bubble").performScrollTo().performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-u1-quote").performScrollTo().performClick()
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-tc3-tool").performScrollTo().performClick()
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-n4-notice").performScrollTo().performClick()
        rule.onNodeWithText("Image").performScrollTo().performClick()
        rule.onNodeWithText("File").performScrollTo().performClick()

        assertEquals(1, edits)
        assertEquals(1, forks)
        assertEquals(1, quotes)
        assertEquals(1, tools)
        assertEquals(1, notices)
        assertEquals(1, images)
        assertEquals(1, files)
    }

    @Test fun longPressQuotesTheSelectedWordWithoutWritingTheSystemClipboard() {
        val text = "one selected two"
        val strings = L10n.forTag("en")
        var quote = ""
        var writes = 0
        val toolbar = object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                val commands = dataProvider.data().components.filterIsInstance<TextContextMenuItem>()
                assertTrue(commands.any { it.key == "chat.read" })
                assertTrue(commands.any { it.key == "chat.share" })
                commands.single { it.key == "chat.quote" }.onClick(object : TextContextMenuSession {
                    override fun close() {}
                })
            }
        }
        rule.setContent {
            val original = LocalClipboard.current
            val clipboard = object : Clipboard by original {
                override suspend fun setClipEntry(clipEntry: ClipEntry?) { writes++ }
            }
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides toolbar,
                    LocalClipboard provides clipboard) {
                    ChatTimeline(listOf(UserChatItem(1, 1, text, emptyList(), emptyList())),
                        buildChatTimelineLabels(strings), onQuote = { quote = it },
                        replyMenu = ChatReplyMenu(onShare = {}, onRead = { _, _ -> }, onReadSelection = {}))
                }
            }
        }
        rule.onNodeWithText(text, useUnmergedTree = true).performTouchInput { longClick(center) }
        rule.waitUntil(5_000) { quote.isNotEmpty() }
        rule.runOnIdle {
            assertEquals("selected", quote)
            assertEquals(0, writes)
        }
    }

    @Test fun moreMenuUsesTheSameReplyForShareAndSpeechAndKeepsSourceOnlyForPlugins() {
        val body = "~~~dsh-ui\n" + """{"type":"metric","label":"Total","value":"7"}""" + "\n~~~"
        val reply = AssistantChatItem("a2", body, "", seq = 2, messageId = "host-answer")
        var quoted = ""
        var spoken = ""
        var shared = ""
        var plugin = ""
        val action = ChatMessageAction("Inspect", "Example", "inspect", false) { _, source -> plugin = source }
        val actions = ChatReplyMenu(onShare = { shared = it.key }, onRead = { _, passage -> spoken = passage })
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatMessageActions provides listOf(action)) {
                    ChatTimeline(listOf(reply), buildChatTimelineLabels(L10n.forTag("en")),
                        onQuote = { quoted = it }, replyMenu = actions)
                }
            }
        }
        for (tag in listOf("chat_item-a2-quote", "chat_item-a2-menu-read",
            "chat_item-a2-menu-share", "message-action-inspect")) {
            rule.onNodeWithTag("chat_item-a2-more").performClick()
            rule.onNodeWithTag(tag).performScrollTo().performClick()
        }
        rule.runOnIdle {
            assertEquals("[View] Total=7", spoken)
            assertEquals(spoken, quoted)
            assertEquals("a2", shared)
            assertEquals(body, plugin)
        }
    }

    @Test fun pluginActsOnTheHostMessageIdAndOnlyTheSelectedPassage() {
        val events = mutableListOf<Pair<String, String>>()
        val action = ChatMessageAction("Translate", "Example", "translate", false) { id, body -> events.add(id to body) }
        val user = UserChatItem(1, 1, "first", emptyList(), emptyList(), messageId = "host-user")
        val reply = AssistantChatItem("a2", "answer", "", seq = 2, messageId = "host-answer")
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalChatMessageActions provides listOf(action)) {
                    ChatTimeline(listOf(user, reply), buildChatTimelineLabels(L10n.of(L10nLocale.En)))
                }
            }
        }
        rule.onNodeWithTag("chat_item-u1-bubble").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithTag("message-action-translate").performScrollTo().performClick()
        rule.onNodeWithTag("chat_item-a2-more").performClick()
        rule.onNodeWithTag("chat_item-a2-select").performClick()
        rule.onNodeWithTag("message-action-translate").assertDoesNotExist()
        rule.onNodeWithTag("chat_item-a2-selection").performSemanticsAction(SemanticsActions.SetSelection) { it(1, 4, false) }
        rule.onNodeWithTag("message-action-translate").performClick()
        rule.runOnIdle { assertEquals(listOf("host-user" to "first", "host-answer" to "nsw"), events) }
    }

    @Test fun verifiedToolAndSettlementOpenTheKnownChildAndAnUnknownIdOnlyExpands() {
        val call = ToolChatItem("launch", "subagent", "{}", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("started subagent worker")))
        val notice = NoticeChatItem(9, "subagent-settled", "Finished", senderSessionId = "worker")
        val visits = mutableListOf<String>()
        var known by mutableStateOf(true)
        rule.setContent {
            DshTheme(darkTheme = false) {
                val children = ChatChildOpener(if (known) setOf("worker") else emptySet()) { visits += it; true }
                CompositionLocalProvider(LocalChatChildren provides children) {
                    ChatTimeline(listOf(call, notice), buildChatTimelineLabels(L10n.forTag("en")))
                }
            }
        }
        rule.onNodeWithTag("chat_item-tlaunch-tool").performClick()
        rule.onNodeWithTag("chat_item-n9-recover").performClick()
        rule.runOnIdle { known = false }
        rule.onNodeWithTag("chat_item-n9-recover").assertDoesNotExist()
        rule.onNodeWithTag("chat_item-tlaunch-tool").performClick()
        rule.onNodeWithText("started subagent worker").assertExists()
        rule.runOnIdle { assertEquals(listOf("worker", "worker"), visits) }
    }

    @Test fun eligibleReplyOpensSecondLookAndOnlyConfirmComposesAnInstructionForSelectedPeers() {
        val s = L10n.forTag("en")
        val question = UserChatItem(1, 0, "question", emptyList(), emptyList())
        val reply = AssistantChatItem("a2", "answer", "", seq = 2)
        val people = listOf(SecondLookAgent("codex", "Codex"), SecondLookAgent("claude", "Claude"))
        val actions = ChatReplyActions(setOf(2), 2, false, {}, emptyMap(), emptyMap())
        val prompts = mutableListOf<String>()
        var open by mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatReplyActions provides actions,
                    LocalChatSecondLook provides ChatSecondLook { open = it === reply }) {
                    ChatTimeline(listOf(question, reply), buildChatTimelineLabels(s))
                }
                if (open) SecondLookSheet(people, s, { open = false }) { prompts += it; open = false }
            }
        }
        rule.onNodeWithTag("chat_item-a2-more").performClick()
        rule.onNodeWithTag("chat_item-a2-menu-second-look").performScrollTo().performClick()
        rule.onNodeWithTag("second-look-codex").performClick()
        rule.onNodeWithTag("second-look-confirm").assertIsNotEnabled()
        rule.onNodeWithTag("second-look-claude").performClick()
        rule.onNodeWithTag("second-look-focus").performTextInput("  checks  ")
        rule.runOnIdle { assertTrue(prompts.isEmpty()) }
        rule.onNodeWithTag("second-look-confirm").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf(s.hiveLookAskFocus("Claude", "checks")), prompts) }
    }

    @Test fun regenerateIsAvailableOnTheReplyAndItsMenuAndVersionArrowsChooseTheTarget() {
        val question = UserChatItem(1, 0, "question", emptyList(), emptyList())
        val reply = AssistantChatItem("a2", "answer", "", seq = 2)
        var selected = -1
        var count = 0
        val pager = ChatVersionPager(0, 2) { selected = it }
        val actions = ChatReplyActions(setOf(2), 2, false, { count++ }, emptyMap(), mapOf(2 to pager))
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalChatReplyActions provides actions) {
                    ChatTimeline(listOf(question, reply), buildChatTimelineLabels(L10n.of(L10nLocale.En)))
                }
            }
        }
        rule.onNodeWithTag("chat_item-u1-version-next").assertDoesNotExist()
        rule.onNodeWithTag("chat_item-a2-version-next").performClick()
        rule.onNodeWithTag("chat_item-a2-regenerate").performClick()
        rule.onNodeWithTag("chat_item-a2-more").performClick()
        rule.onNodeWithTag("chat_item-a2-menu-regenerate").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(1, selected)
            assertEquals(2, count)
        }
    }

    @Test fun quotedPromptUsesItsOwnBodyAndTappingMessagesSwitchesTheTimestamp() {
        val question = UserChatItem(1, 1_700_000_000_000L, "> prior\n\nask again", emptyList(), emptyList())
        val reply = AssistantChatItem("a2", "answer", "", seq = 2, time = 1_700_000_060_000L, model = "test-model")
        var quote: String? = null
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(question, reply), buildChatTimelineLabels(L10n.of(L10nLocale.En)), onQuote = { quote = it })
            }
        }
        val bubble = rule.onNodeWithTag("chat_item-u1-bubble")
        val row = rule.onNodeWithTag("chat_item-u1")
        assertTrue(bubble.fetchSemanticsNode().boundsInRoot.left > row.fetchSemanticsNode().boundsInRoot.left)
        rule.onNodeWithText("prior").assertIsDisplayed()
        rule.onNodeWithText("ask again").assertIsDisplayed()
        rule.onNodeWithTag("chat-message-stamp").assertDoesNotExist()
        bubble.performClick()
        rule.onNodeWithTag("chat-message-stamp").assertIsDisplayed()
        rule.onNodeWithTag("chat_item-a2-reply").performClick()
        rule.onNodeWithTag("chat-message-stamp").assertIsDisplayed()
        rule.onNodeWithText("test-model", substring = true).assertIsDisplayed()
        bubble.performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithTag("chat_item-u1-quote").performClick()
        assertEquals("ask again", quote)
        rule.onNodeWithTag("chat_item-a2-more").performClick()
        rule.onNodeWithTag("chat_item-a2-select").performClick()
        rule.onNodeWithTag("chat_item-a2-selection").performSemanticsAction(SemanticsActions.SetSelection) {
            it(1, 4, false)
        }
        rule.onNodeWithTag("chat_item-a2-quote-selection").performClick()
        assertEquals("nsw", quote)
    }

    @Test fun untouchedThinkingPreviewFoldsOnReplyAndActionsWaitForStreamEnd() {
        val thought = "first detail\nlast detail"
        var item by mutableStateOf(AssistantChatItem("a1", "", thought, streaming = true))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(item), buildChatTimelineLabels(L10n.of(L10nLocale.En)), onFork = {})
            }
        }
        rule.onNodeWithText("last detail", substring = true).assertIsDisplayed()
        rule.runOnIdle { item = AssistantChatItem("a1", "reply", thought, streaming = true) }
        rule.onNodeWithText("last detail", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("chat_item-a1-more").assertDoesNotExist()
        rule.onNodeWithTag("chat_item-a1-fork").assertDoesNotExist()
        rule.runOnIdle { item = AssistantChatItem("a1", "reply", thought, seq = 1) }
        rule.onNodeWithText("last detail", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("chat_item-a1-copy").assertIsDisplayed()
        rule.onNodeWithTag("chat_item-a1-fork").assertIsDisplayed()
        rule.onNodeWithTag("chat_item-a1-thinking").performClick()
        rule.onNodeWithText("last detail", substring = true).assertIsDisplayed()
    }

    @Test fun aLongReplyGrowingPastTheReaderLimitKeepsTheVisiblePieceAndOneActionBar() {
        var body by mutableStateOf("line\n".repeat(245))
        var streaming by mutableStateOf(true)
        lateinit var timeline: ChatTimelineState
        var fork: String? = null
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(listOf(AssistantChatItem("answer", body, "", seq = 2, streaming = streaming)), labels(),
                    Modifier.height(280.dp), state = timeline, onFork = { fork = it.text })
            }
        }
        rule.runOnIdle { timeline.listState.requestScrollToItem(1, 27) }
        rule.runOnIdle {
            assertFalse(timeline.pinned)
            body += "next\n".repeat(450)
        }
        rule.runOnIdle {
            assertEquals(1, timeline.listState.firstVisibleItemIndex)
            assertEquals(27, timeline.listState.firstVisibleItemScrollOffset)
            assertEquals(0, timeline.unreadRows)
            assertTrue(timeline.listState.layoutInfo.totalItemsCount > 5)
            assertTrue(timeline.listState.layoutInfo.visibleItemsInfo.size < 5)
            streaming = false
        }
        val last = rule.runOnIdle { timeline.listState.layoutInfo.totalItemsCount - 1 }
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(last)
        rule.onNodeWithTag("chat_item-answer-fork").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(body, fork) }
    }

    @Test fun historyHeaderScrollsWithRowsAndPrependPreservesTheFirstRealMessageTop() {
        var start by mutableStateOf(21)
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                val rows = (start..80).map { UserChatItem(it, 0, "row $it", emptyList(), emptyList()) }
                ChatTimeline(rows, labels(), Modifier.height(360.dp), state = timeline, historyHeader = {
                    androidx.compose.material3.Text("Load older", Modifier.height(56.dp))
                })
            }
        }
        val height = rule.runOnIdle { timeline.listState.layoutInfo.viewportSize.height }
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(0)
        rule.onNodeWithText("Load older").assertIsDisplayed()
        val top = rule.runOnIdle {
            assertFalse(timeline.pinned)
            assertEquals(height, timeline.listState.layoutInfo.viewportSize.height)
            timeline.listState.layoutInfo.visibleItemsInfo.single { it.key == "u21" }.offset
        }
        rule.runOnIdle { start = 1 }
        rule.runOnIdle {
            assertEquals(top, timeline.listState.layoutInfo.visibleItemsInfo.single { it.key == "u21" }.offset)
            assertEquals(height, timeline.listState.layoutInfo.viewportSize.height)
            assertFalse(timeline.pinned)
            assertEquals(0, timeline.unreadRows)
        }
    }

    @Test fun aLargeHistoryPageOutsideTheLazyKeyWindowPreservesTheScrolledMessage() {
        var start by mutableStateOf(301)
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                val rows = (start..340).map { UserChatItem(it, 0, "row $it", emptyList(), emptyList()) }
                ChatTimeline(rows, labels(), Modifier.height(320.dp), state = timeline)
            }
        }
        rule.runOnIdle { timeline.listState.requestScrollToItem(6, 17) }
        rule.runOnIdle {
            assertFalse(timeline.pinned)
            start = 1
        }
        rule.runOnIdle {
            assertEquals(306, timeline.listState.firstVisibleItemIndex)
            assertEquals(17, timeline.listState.firstVisibleItemScrollOffset)
            assertEquals(0, timeline.unreadRows)
            assertFalse(timeline.pinned)
        }
    }

    @Test fun historyArrivingUnderAFingerDoesNotMoveTheReadingRowWhenTheHeaderDisappears() {
        var start by mutableStateOf(151)
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                val rows = (start..181).map { UserChatItem(it, 0, "row $it", emptyList(), emptyList()) }
                ChatTimeline(rows, labels(), Modifier.height(320.dp), state = timeline,
                    historyHeader = if (start == 1) null else ({
                        androidx.compose.material3.Text("Load older", Modifier.height(56.dp))
                    }))
            }
        }
        fun top() = timeline.listState.layoutInfo.visibleItemsInfo.single { it.key == "u151" }.offset
        val list = rule.onNodeWithTag(TIMELINE_TAG)
        list.performScrollToIndex(0)
        val original = rule.runOnIdle { top() }
        list.performTouchInput { down(center) }
        rule.runOnIdle {
            assertTrue(timeline.touching)
            start = 1
        }
        rule.runOnIdle { assertEquals(original, top()) }
        list.performTouchInput { up() }
        rule.runOnIdle {
            assertEquals(181, timeline.listState.layoutInfo.totalItemsCount)
            assertEquals(original, top())
            assertFalse(timeline.pinned)
            assertFalse(timeline.hasNewContent)
        }
    }

    @Test fun aTemporarilyShortReplyDoesNotTakeBackTheReadersScrollPosition() {
        var body by mutableStateOf("line\n".repeat(90))
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(listOf(AssistantChatItem("a", body, "", streaming = true)), labels(),
                    Modifier.height(280.dp), state = timeline)
            }
        }
        rule.runOnIdle { timeline.listState.requestScrollToItem(0, 50) }
        rule.runOnIdle { assertFalse(timeline.pinned); body = "short" }
        rule.runOnIdle {
            assertFalse(timeline.listState.canScrollForward)
            assertFalse(timeline.pinned)
            body = "new line\n".repeat(90)
        }
        rule.runOnIdle {
            assertTrue(timeline.listState.canScrollForward)
            assertEquals(0, timeline.listState.firstVisibleItemScrollOffset)
            assertFalse(timeline.pinned)
            assertTrue(timeline.showJump)
        }
    }

    @Test fun appendingMarkdownBelowALongReplyPreservesTheSecondPageAndCodeActions() {
        var body by mutableStateOf("line\n".repeat(125))
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(listOf(AssistantChatItem("a", body, "", streaming = true)), labels(),
                    Modifier.height(280.dp), state = timeline)
            }
        }
        rule.runOnIdle { timeline.listState.requestScrollToItem(1, 37) }
        rule.runOnIdle {
            assertFalse(timeline.pinned)
            body += "~~~kotlin\nval value = 1\n~~~"
        }
        rule.runOnIdle {
            assertEquals(1, timeline.listState.firstVisibleItemIndex)
            assertEquals(37, timeline.listState.firstVisibleItemScrollOffset)
            assertFalse(timeline.pinned)
            assertTrue(timeline.hasNewContent)
            assertEquals(0, timeline.unreadRows)
        }
        rule.onNodeWithTag("markdown_code_copy").performScrollTo().assertIsDisplayed()
    }

    @Test fun appendingToLongFencedCodeKeepsItsFormattedBlockAndReadingOffset() {
        var body by mutableStateOf("~~~kotlin\n" + "val setting = 1234567890\n".repeat(100))
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(listOf(AssistantChatItem("a", body, "", streaming = true)), labels(),
                    Modifier.height(280.dp), state = timeline)
            }
        }
        rule.runOnIdle { timeline.listState.requestScrollToItem(0, 16) }
        repeat(4) {
            rule.runOnIdle { assertFalse(timeline.pinned); body += "val more = $it\n" }
            rule.onNodeWithTag("markdown_code_copy").assertExists()
        }
        rule.runOnIdle {
            assertEquals(16, timeline.listState.firstVisibleItemScrollOffset)
            assertTrue(timeline.hasNewContent)
        }
    }

    @Test fun viewportShrinkAndGrowingReplyFollowUnlessAReaderIsHoldingOrScrolling() {
        val history = (1..30).map { UserChatItem(it, 0, "line $it", emptyList(), emptyList()) }
        var last by mutableStateOf("short")
        var height by mutableStateOf(320.dp)
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(history + AssistantChatItem("a31", last, "", streaming = true), labels(),
                    modifier = Modifier.height(height), state = timeline)
            }
        }
        rule.runOnIdle { height = 180.dp }
        rule.runOnIdle {
            assertFalse(timeline.listState.canScrollForward)
            assertTrue(timeline.pinned)
            timeline.touching = true
            last = "growing\n".repeat(24)
        }
        rule.runOnIdle {
            assertTrue(timeline.listState.canScrollForward)
            timeline.touching = false
        }
        rule.runOnIdle {
            assertFalse(timeline.listState.canScrollForward)
            assertTrue(timeline.pinned)
        }
        rule.onNodeWithTag(TIMELINE_TAG).performScrollToIndex(10)
        rule.runOnIdle {
            assertFalse(timeline.pinned)
            last += "more\n".repeat(40)
            height = 240.dp
        }
        rule.runOnIdle {
            assertFalse(timeline.pinned)
            assertEquals(10, timeline.listState.firstVisibleItemIndex)
        }
    }

    @Test fun fortyThreeFilesFoldThenPageInlineAndKeepTheCollapseTargetPinned() {
        val tool = ToolChatItem("many", "apply_patch", "{}", ToolStatus.SUCCEEDED,
            meta = mapOf("diffs" to (1..43).map { mapOf("path" to "src/change-$it.kt", "oldText" to "a", "newText" to "b") }))
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = true, themePack = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR) {
                timeline = rememberChatTimelineState()
                ChatTimeline(listOf(tool), buildChatTimelineLabels(L10n.forTag("en")), Modifier.height(310.dp),
                    state = timeline)
            }
        }
        val toggle = rule.onNodeWithTag("chat_item-tmany-changes-toggle")
        val more = rule.onNodeWithTag("chat_item-tmany-more-files")
        rule.onNodeWithText("change-1.kt").assertDoesNotExist()
        toggle.performClick()
        rule.onNodeWithText("change-3.kt").assertExists()
        rule.onNodeWithText("change-4.kt").assertDoesNotExist()
        repeat(4) { more.performScrollTo().performClick() }
        more.assertDoesNotExist()
        rule.onNodeWithText("change-43.kt").performScrollTo().assertIsDisplayed()
        toggle.assertIsDisplayed().performTouchInput { click(center) }
        rule.onNodeWithText("change-43.kt").assertDoesNotExist()
        toggle.assertIsDisplayed()
    }

    @Test fun changeCardKeepsEveryFileInThePagerAndUsesTheTappedStartIndex() {
        val rows = (1..43).map { ChatFileChange("edit-$it.kt", 1, 2, false, false) }
        var selected: ChatDiffSelection? = null
        rule.setContent {
            DshTheme(darkTheme = false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalDiffSelection provides { selected = it }) {
                    FileChangeCard("list", rows, buildChatTimelineLabels(L10n.forTag("en")), null)
                }
            }
        }
        rule.onNodeWithText("edit-1.kt").assertDoesNotExist()
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-list-changes-toggle").performClick()
        rule.onNodeWithText("edit-4.kt").assertDoesNotExist()
        rule.onNodeWithText("edit-3.kt").performClick()
        rule.runOnIdle {
            assertEquals(rows, selected?.files)
            assertEquals(2, selected?.index)
        }
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-list-view-changes").performClick()
        rule.runOnIdle { assertEquals(0, selected?.index) }
    }

    @Test fun rendersFileChangeCardAndInvokesCallback() {
        var opened: ChatFileChange? = null
        val change = chatFileChanges(
            ToolChatItem(
                callId = "edit",
                name = "edit",
                arguments = """{"file_path":"src/Main.kt","old_string":"a","new_string":"b"}""",
                status = ToolStatus.SUCCEEDED,
            ),
        ).single()
        val item = ToolChatItem(
            callId = "edit",
            name = "edit",
            arguments = """{"file_path":"src/Main.kt","old_string":"a","new_string":"b"}""",
            status = ToolStatus.SUCCEEDED,
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(items = listOf(item), labels = labels(), onFileChange = { opened = it })
            }
        }
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-tedit-file-0-${change.path.hashCode()}").assertIsDisplayed().performClick()
        assertEquals(change.path, opened?.path)
    }

    @Test fun mediaPreviewRequiresATapAndUsesTheRelativePath() {
        var opened: String? = null
        val media = mapOf("kind" to "video", "status" to "done", "items" to listOf(mapOf("path" to "/work/out/movie.mp4")))
        val item = ToolChatItem("clip", "get_media_result", "{}", ToolStatus.SUCCEEDED, meta = mapOf("dsh-go/media" to media))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(item), labels(), workspaceCwd = "/work", onWorkspaceFile = { opened = it })
            }
        }
        val button = rule.onNodeWithText("out/movie.mp4").assertIsDisplayed()
        assertEquals(null, opened)
        button.performClick()
        assertEquals("out/movie.mp4", opened)
    }

    @Test fun streamingUpdateKeepsStableKeyAndFollowsBottom() {
        val items = mutableStateOf(
            (1..30).map { index ->
                AssistantChatItem(id = "a$index", text = "tail $index", reasoning = "", seq = index)
            },
        )
        lateinit var timelineState: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timelineState = rememberChatTimelineState()
                ChatTimeline(items = items.value, labels = labels(), state = timelineState)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("tail 30").assertIsDisplayed()
        assertTrue(timelineState.pinned)

        rule.runOnIdle {
            items.value = items.value.dropLast(1) + AssistantChatItem(
                id = "a30",
                text = "tail updated",
                reasoning = "",
                seq = 30,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-a30").assertIsDisplayed()
        rule.onNodeWithText("tail updated").assertIsDisplayed()
        assertTrue(timelineState.pinned)
    }

    @Test fun readingHistoryShowsAStreamingDotThenTheNewRowCountUntilReturningToTheTail() {
        val source = (1..40).map { AssistantChatItem("a$it", "row $it", "", seq = it) }
        var visible by mutableStateOf(source)
        var approvals by mutableStateOf(0)
        lateinit var timeline: ChatTimelineState
        val s = L10n.of(L10nLocale.En)
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                androidx.compose.foundation.layout.Box(Modifier.height(360.dp)) {
                    ChatTimeline(items = visible, labels = labels(), state = timeline)
                    if (!timeline.pinned) ChatJumpToBottom(timeline, s, approvals,
                        Modifier.align(androidx.compose.ui.Alignment.BottomEnd))
                }
            }
        }
        rule.runOnIdle { timeline.listState.requestScrollToItem(4) }
        rule.waitUntil { !timeline.pinned }
        rule.runOnIdle { visible = listOf(AssistantChatItem("older", "earlier", "")) + source }
        rule.runOnIdle { assertFalse(timeline.hasNewContent) }
        rule.runOnIdle { visible = visible.dropLast(1) + AssistantChatItem("a40", "writing", "", seq = 40) }
        rule.onNodeWithTag("chat-unread-dot").assertIsDisplayed()
        rule.runOnIdle { visible = visible + AssistantChatItem("a41", "new", "", seq = 41) }
        rule.onNodeWithTag("chat-unread-count").assertIsDisplayed()
        rule.runOnIdle { visible = visible.dropLast(1) + AssistantChatItem("a41", "continued", "", seq = 41) }
        rule.runOnIdle {
            assertEquals(1, timeline.unreadRows)
            visible = visible + (42..141).map { AssistantChatItem("a$it", "burst $it", "", seq = it) }
        }
        rule.onNodeWithText("99+").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(101, timeline.unreadRows)
            approvals = 1
        }
        rule.onNodeWithTag("chat-unread-count").assertDoesNotExist()
        rule.onNodeWithContentDescription(s.chatWaitingBackToBottom(1L)).assertExists()
        rule.onNodeWithTag(ChatScreenTags.JumpToBottom).performClick()
        rule.waitUntil { timeline.pinned }
        rule.runOnIdle {
            assertEquals(0, timeline.unreadRows)
            assertFalse(timeline.hasNewContent)
        }
    }

    @Test fun draggingHistoryDismissesTheKeyboardOnceButPullingPastTheEdgeDoesNot() {
        val rows = (1..80).map { UserChatItem(it, 0, "row $it", emptyList(), emptyList()) }
        var hidden = 0
        val keyboard = object : SoftwareKeyboardController {
            override fun show() = Unit
            override fun hide() { hidden++ }
        }
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                    ChatTimeline(rows, labels(), Modifier.height(320.dp), state = timeline)
                }
            }
        }
        val list = rule.onNodeWithTag(TIMELINE_TAG)
        list.performScrollToIndex(40)
        rule.runOnIdle {
            assertFalse(timeline.pinned)
            assertEquals(0, hidden)
        }
        list.performTouchInput { swipeDown() }
        rule.runOnIdle {
            assertTrue(timeline.listState.firstVisibleItemIndex < 40)
            assertEquals(1, hidden)
        }
        list.performScrollToIndex(0)
        list.performTouchInput { swipeDown() }
        rule.runOnIdle {
            assertEquals(0, timeline.listState.firstVisibleItemIndex)
            assertEquals(0, timeline.listState.firstVisibleItemScrollOffset)
            assertEquals(1, hidden)
        }
    }

    @Test fun streamingWaitsForEveryFingerAndResumesAfterTheLastRelease() {
        var text by mutableStateOf("line\n".repeat(18))
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(motion = ChatMotion(fluid = true))) {
                    timeline = rememberChatTimelineState()
                    ChatTimeline(listOf(AssistantChatItem("a", text, "", streaming = true)), labels(),
                        Modifier.height(280.dp), state = timeline)
                }
            }
        }
        val list = rule.onNodeWithTag(TIMELINE_TAG)
        val offset = rule.runOnIdle { timeline.listState.firstVisibleItemScrollOffset }
        val before = rule.runOnIdle { timeline.userScrollGeneration }
        list.performTouchInput {
            down(0, center)
            down(1, center.copy(x = center.x + 20f))
            up(0)
        }
        rule.runOnIdle {
            assertTrue(timeline.touching)
            assertTrue(timeline.userScrollGeneration > before)
            text += "another\n"
        }
        rule.runOnIdle {
            assertTrue(timeline.listState.canScrollForward)
            assertEquals(offset, timeline.listState.firstVisibleItemScrollOffset)
            text += "last\n"
        }
        rule.runOnIdle { assertEquals(offset, timeline.listState.firstVisibleItemScrollOffset) }
        list.performTouchInput { up(1) }
        rule.runOnIdle {
            assertFalse(timeline.touching)
            assertFalse(timeline.listState.canScrollForward)
            assertTrue(timeline.pinned)
        }
    }

    @Test fun userDragUnpinsUntilReaderReturnsToBottom() {
        val items = (1..40).map { index ->
            UserChatItem(seq = index, time = 0, text = "row $index", images = emptyList(), files = emptyList())
        }
        lateinit var timelineState: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timelineState = rememberChatTimelineState()
                ChatTimeline(items = items, labels = labels(), state = timelineState)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(TIMELINE_TAG).performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertFalse(timelineState.pinned)

        var attempts = 0
        while (timelineState.listState.canScrollForward && attempts < 10) {
            rule.onNodeWithTag(TIMELINE_TAG).performTouchInput { swipeUp() }
            rule.waitForIdle()
            attempts++
        }
        assertFalse(timelineState.listState.canScrollForward)
        assertTrue(timelineState.pinned)
    }

    @Test fun prependRestoresAnchorWithScrollOffsetSign() {
        val items = (1..40).map { index ->
            AssistantChatItem(id = "a$index", text = "row $index", reasoning = "", seq = index)
        }
        var visible by mutableStateOf(items)
        lateinit var timelineState: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timelineState = rememberChatTimelineState()
                ChatTimeline(items = visible, labels = labels(), modifier = Modifier.height(280.dp), state = timelineState)
            }
        }
        rule.runOnIdle {
            assertTrue(timelineState.listState.firstVisibleItemIndex > 10)
            timelineState.listState.requestScrollToItem(index = 10, scrollOffset = 16)
        }
        rule.runOnIdle {
            val list = timelineState.listState
            assertEquals(10, list.firstVisibleItemIndex)
            assertEquals(16, list.firstVisibleItemScrollOffset)
            assertEquals("a11", list.layoutInfo.visibleItemsInfo.single { it.index == 10 }.key)
            assertFalse(timelineState.pinned)
            visible = (0..4).map { AssistantChatItem(id = "a$it", text = "row $it", reasoning = "", seq = it) } + items
        }
        rule.runOnIdle {
            val list = timelineState.listState
            assertEquals(15, list.firstVisibleItemIndex)
            assertEquals(16, list.firstVisibleItemScrollOffset)
            assertEquals("a11", list.layoutInfo.visibleItemsInfo.single { it.index == 15 }.key)
            assertFalse(timelineState.pinned)
        }
    }

    @Test fun programmaticHistoryScrollUnpins() {
        val items = (1..40).map { AssistantChatItem(id = "a$it", text = "row $it", reasoning = "", seq = it) }
        lateinit var timelineState: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timelineState = rememberChatTimelineState()
                ChatTimeline(items = items, labels = labels(), modifier = Modifier.height(280.dp), state = timelineState)
            }
        }
        rule.runOnIdle {
            assertTrue(timelineState.listState.firstVisibleItemIndex > 10)
            timelineState.listState.requestScrollToItem(index = 10, scrollOffset = 16)
        }
        rule.runOnIdle {
            val list = timelineState.listState
            assertEquals(10, list.firstVisibleItemIndex)
            assertEquals(16, list.firstVisibleItemScrollOffset)
            assertEquals("a11", list.layoutInfo.visibleItemsInfo.single { it.index == 10 }.key)
            assertFalse(timelineState.pinned)
        }
    }

    @Test fun emptyReloadPinsReplacementSession() {
        var visible by mutableStateOf(emptyList<AssistantChatItem>())
        lateinit var timelineState: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timelineState = rememberChatTimelineState()
                ChatTimeline(items = visible, labels = labels(), modifier = Modifier.height(280.dp), state = timelineState)
            }
        }
        rule.runOnIdle {
            visible = (1..30).map { AssistantChatItem(id = "old$it", text = "old $it", reasoning = "", seq = it) }
        }
        rule.runOnIdle {
            assertTrue(timelineState.listState.canScrollBackward)
            assertFalse(timelineState.listState.canScrollForward)
        }
        rule.onNodeWithTag(TIMELINE_TAG).performTouchInput { swipeDown() }
        rule.runOnIdle {
            assertTrue(timelineState.listState.canScrollForward)
            assertFalse(timelineState.pinned)
        }

        rule.runOnIdle { visible = emptyList() }
        rule.waitForIdle()
        rule.runOnIdle {
            visible = (1..10).map { AssistantChatItem(id = "new$it", text = "new $it", reasoning = "", seq = it) }
        }
        rule.waitForIdle()
        rule.onNodeWithText("new 10").assertIsDisplayed()
        assertTrue(timelineState.pinned)
    }

    @Test fun initialPinningReachesEndOfTallLastRow() {
        val tall = (1..200).joinToString("\n") { "line $it" }
        val items = listOf(
            AssistantChatItem(id = "a1", text = "short", reasoning = "", seq = 1),
            UserChatItem(seq = 2, time = 0, text = tall, images = emptyList(), files = emptyList()),
        )
        lateinit var timelineState: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timelineState = rememberChatTimelineState()
                ChatTimeline(items = items, labels = labels(), state = timelineState)
            }
        }
        rule.waitForIdle()
        assertFalse(timelineState.listState.canScrollForward)
        assertTrue(timelineState.pinned)
    }

    @Test fun pinnedTallReplyKeepsFollowingWhenItsTailIsSubcomposedAgain() {
        val tall = (1..80).joinToString("\n") { "line $it" }
        var tail by mutableStateOf(tall)
        lateinit var timelineState: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timelineState = rememberChatTimelineState()
                val items = listOf(
                    UserChatItem(1, 0, "A question", emptyList(), emptyList()),
                    AssistantChatItem("reply", tail, "", seq = 2, streaming = true),
                )
                ChatTimeline(items, labels(), modifier = Modifier.height(200.dp), state = timelineState)
            }
        }
        rule.runOnIdle {
            assertFalse(timelineState.listState.canScrollForward)
            tail += "\n\n" + (81..120).joinToString("\n") { "- line $it" }
        }
        rule.runOnIdle {
            assertTrue(timelineState.pinned)
            assertFalse(timelineState.listState.canScrollForward)
        }
    }

    @Test fun themePackRoleTagsAndDividerShowForTerminalNoirAndHideForDefault() {
        val items = listOf(
            AssistantChatItem(id = "a1", text = "First reply", reasoning = "", seq = 1),
            UserChatItem(seq = 2, time = 0, text = "Follow-up", images = emptyList(), files = emptyList()),
        )
        var pack by mutableStateOf<io.github.kouzakiumi.dsh_pocket.core.design.ThemePack?>(
            io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR,
        )
        rule.setContent {
            DshTheme(darkTheme = true, themePack = pack) {
                ChatTimeline(items = items, labels = labels())
            }
        }
        rule.onNodeWithTag("chat-role-tag-assistant").assertIsDisplayed()
        rule.onNodeWithTag("chat-role-tag-user").assertIsDisplayed()
        rule.onNodeWithTag("chat-turn-divider").assertIsDisplayed()
        rule.onNodeWithText("dsh >").assertIsDisplayed()
        rule.onNodeWithText("you $").assertIsDisplayed()

        rule.runOnIdle { pack = null }
        rule.onNodeWithTag("chat-role-tag-assistant").assertDoesNotExist()
        rule.onNodeWithTag("chat-role-tag-user").assertDoesNotExist()
        rule.onNodeWithTag("chat-turn-divider").assertDoesNotExist()
    }

    @Test fun sakuraCardAssistantSurfaceRendersWithThemePackContrastAndReplyTypography() {
        val items = listOf(
            AssistantChatItem(id = "a1", text = "Card reply body", reasoning = "", seq = 1),
        )
        rule.setContent {
            DshTheme(darkTheme = true, themePack = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.SAKURA_CARD) {
                ChatTimeline(items = items, labels = labels())
            }
        }
        rule.onNodeWithText("Card reply body").assertIsDisplayed()
    }

    @Test fun expandingActiveStreamingThinkingStaysPinnedAndFollowsNewTokens() {
        var reasoning by mutableStateOf((1..24).joinToString("\n") { "thought step $it" })
        lateinit var timeline: ChatTimelineState
        rule.setContent {
            DshTheme(darkTheme = false) {
                timeline = rememberChatTimelineState()
                ChatTimeline(
                    items = listOf(AssistantChatItem("a1", "", reasoning, streaming = true)),
                    labels = labels(),
                    modifier = Modifier.height(240.dp),
                    state = timeline,
                )
            }
        }
        rule.onNodeWithTag("chat_item-a1-thinking").performClick()
        rule.runOnIdle {
            assertTrue(timeline.pinned)
            assertFalse(timeline.listState.canScrollForward)
            reasoning += "\nfinal thought token"
        }
        rule.onNodeWithText("final thought token", substring = true).assertIsDisplayed()
        rule.runOnIdle {
            assertTrue(timeline.pinned)
            assertFalse(timeline.listState.canScrollForward)
        }
    }

    @Test fun manuallyExpandedThinkingSurvivesReplyAndStreamEndUntilCollapsed() {
        val thought = "first detail\nlast detail"
        var item by mutableStateOf(AssistantChatItem("a1", "", thought, streaming = true))
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(item), buildChatTimelineLabels(L10n.forTag("en")))
            }
        }
        rule.onNodeWithTag("chat_item-a1-thinking").performClick()
        rule.runOnIdle { item = AssistantChatItem("a1", "reply", thought, streaming = true) }
        rule.onNodeWithText("last detail", substring = true).assertIsDisplayed()
        rule.runOnIdle { item = AssistantChatItem("a1", "reply", thought, seq = 1) }
        rule.onNodeWithText("last detail", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("chat_item-a1-thinking").performClick()
        rule.onNodeWithText("last detail", substring = true).assertDoesNotExist()
    }

    @Test fun nonCommandToolFormatsAndMasksBothArgumentsAndResult() {
        val s = L10n.forTag("en")
        val secret = "sk-" + "12345678".repeat(4)
        val mcp = ToolChatItem(
            "docs",
            "mcp__docs__lookup",
            """{"topic":"themes","token":"$secret"}""",
            ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("""{"ok":true,"token":"$secret"}""")),
        )
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatTimeline(listOf(mcp), buildChatTimelineLabels(s))
            }
        }

        rule.onNodeWithTag("chat_item-tdocs-tool").performClick()
        rule.onNodeWithText(s.activityStepArguments).assertExists()
        rule.onNodeWithText(s.activityStepResult).assertExists()
        rule.onNodeWithContentDescription(s.commonCopy + " · " + s.activityStepArguments).assertExists()
        rule.onNodeWithContentDescription(s.commonCopy + " · " + s.activityStepResult).assertExists()
        rule.onNodeWithText(secret, substring = true).assertDoesNotExist()
        rule.onNodeWithText("  \"topic\": \"themes\",").assertExists()
        rule.onNodeWithText("  \"ok\": true,").assertExists()
        rule.onAllNodesWithText("  \"token\": \"${chatMaskedText(secret)}\"").assertCountEquals(2)
    }

    @Test fun multiFileChangeCardStartsCollapsedEvenForSmallFileCounts() {
        val rows = (1..3).map { ChatFileChange("edit-$it.kt", 1, 1, false, false) }
        rule.setContent {
            DshTheme(darkTheme = false) {
                FileChangeCard("small", rows, buildChatTimelineLabels(L10n.forTag("en")), null)
            }
        }
        rule.onNodeWithText("edit-1.kt").assertDoesNotExist()
        rule.onNodeWithTag("$TIMELINE_ITEM_TAG-small-changes-toggle").performClick()
        rule.onNodeWithText("edit-1.kt").assertIsDisplayed()
    }

    private fun labels(): ChatTimelineLabels = ChatTimelineLabels(
        fork = "Fork",
        edit = "Edit",
        quote = "Quote",
        thinking = "Thinking",
        tool = "Tool",
        notice = "Notice",
        process = "Process",
        changedFiles = "Changed files",
        created = "Created",
        modified = "Modified",
        deleted = "Deleted",
        image = "Image",
        file = "File",
        attachment = "Attachment",
        streaming = "Streaming",
        expand = "Expand",
        collapse = "Collapse",
        toolStatus = ToolStatus.values().associateWith { it.name },
    )
}
