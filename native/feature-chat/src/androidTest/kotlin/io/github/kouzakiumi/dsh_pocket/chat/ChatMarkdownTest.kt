package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.view.descendants
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeAssistantStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeColorOverrides
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeComponentSpec
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePaletteSpec
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeTypographySpec
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatMarkdownTest {

    @get:Rule
    val rule = createComposeRule()

    @Test fun longFencesPreviewOnFirstLoadAndLiveFencesStayOpenThroughClosure() {
        val body = (1..48).joinToString("\n") { "val value$it = $it" }
        val source = mutableStateOf("~~~kt\n$body\n~~~")
        val live = mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = true, themePack = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR) {
                androidx.compose.runtime.key(live.value) {
                    ChatMarkdown(source.value, labels = ChatMarkdownLabels.fromL10n(L10n.forTag("en")))
                }
            }
        }
        val toggle = rule.onNodeWithTag("markdown_code_toggle")
        rule.onNodeWithText("val value5 =", substring = true).assertExists()
        rule.onNodeWithText("val value48 =", substring = true).assertDoesNotExist()
        toggle.performClick()
        rule.onNodeWithText("val value48 =", substring = true).assertExists()
        toggle.performClick()
        rule.onNodeWithText("val value1 =", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("markdown_code_copy").assertIsDisplayed()
        rule.runOnIdle { live.value = true; source.value = "~~~kt\nval value1 = 1" }
        rule.runOnIdle { source.value = "~~~kt\n$body" }
        rule.onNodeWithText("val value48 =", substring = true).assertExists()
        rule.runOnIdle { source.value += "\n~~~" }
        rule.onNodeWithText("val value48 =", substring = true).assertExists()
    }

    @Test fun replyInkFollowsThemeSwitchWithoutLeakingIntoOtherMarkdown() {
        val dark = mutableStateOf(false)
        val lightInk = 0xFF422066.toInt()
        val darkInk = 0xFFCDEFA1.toInt()
        val pack = ThemePack(
            id = "reply-ink", name = "Reply ink",
            palette = ThemePaletteSpec(
                light = ThemeColorOverrides(onAssistantBubble = lightInk, onSurface = 0xFF101010.toInt()),
                dark = ThemeColorOverrides(onAssistantBubble = darkInk, onSurface = 0xFFEFEFEF.toInt()),
            ),
            typography = ThemeTypographySpec(headingScale = 1.35),
            components = ThemeComponentSpec(assistantStyle = ThemeAssistantStyle.card),
        )
        rule.setContent {
            DshTheme(darkTheme = dark.value, themePack = pack) {
                Column {
                    AssistantSurface(Modifier) {
                        Column {
                            ChatMarkdown("# Heading\n\nReply", selectable = false)
                            Text("Plain slice")
                        }
                    }
                    ChatMarkdown("File", selectable = false)
                }
            }
        }
        fun style(text: String) = mutableListOf<TextLayoutResult>().also { layouts ->
            rule.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        }.single().layoutInput.style
        assertEquals(Color(lightInk), style("Reply").color)
        assertEquals(Color(lightInk), style("Plain slice").color)
        assertEquals(Color(0xFF101010), style("File").color)
        val heading = style("Heading")
        assertTrue(heading.lineHeight.value > heading.fontSize.value)
        rule.runOnIdle { dark.value = true }
        assertEquals(Color(darkInk), style("Reply").color)
        assertEquals(Color(darkInk), style("Plain slice").color)
        assertEquals(Color(0xFFEFEFEF), style("File").color)
    }

    @Test fun themedHeadingsBulletsAndCodeBlocksRenderAcrossBuiltInPacks() {
        val sample = "## Title\n\n- Alpha\n- Beta\n\n```kotlin\nval x = 1\n```"
        val pack = mutableStateOf<io.github.kouzakiumi.dsh_pocket.core.design.ThemePack?>(
            io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.PAPER,
        )
        rule.setContent {
            DshTheme(darkTheme = pack.value == io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR, themePack = pack.value) {
                ChatMarkdown(sample, visualStrings = L10n.forTag("en"))
            }
        }
        rule.onNodeWithText("Title").assertIsDisplayed()
        rule.onNodeWithText("Alpha").assertIsDisplayed()
        rule.onNodeWithTag("markdown_code_block").assertIsDisplayed()
        rule.runOnIdle { pack.value = io.github.kouzakiumi.dsh_pocket.core.design.ThemePack.TERMINAL_NOIR }
        rule.onNodeWithText("Title").assertIsDisplayed()
        rule.onNodeWithText("Beta").assertIsDisplayed()
        rule.onNodeWithTag("markdown_code_block").assertIsDisplayed()
    }

    @Test fun miniAppReportsErrorsAndOnlyRequestsADraftOnExplicitAction() {
        val strings = L10n.forTag("en")
        var draft = ""
        val source = "<title>Small test</title><h1>Hello</h1><script>console.error('sample error')</script>"
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown("~~~dsh-app\n$source\n~~~", visualStrings = strings, onVisualDraft = { draft = it })
            }
        }
        rule.onNodeWithText("Small test").assertExists()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("chat-app-viewport").fetchSemanticsNodes().size == 1
        }
        try {
            rule.waitUntil(15_000) {
                rule.onAllNodesWithText(strings.viewAppErrors(1)).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            val browser = rule.runOnUiThread {
                android.view.inspector.WindowInspector.getGlobalWindowViews().filterIsInstance<android.view.ViewGroup>()
                    .asSequence().flatMap { it.descendants }.filterIsInstance<android.webkit.WebView>()
                    .map { "title=" + it.title + ", progress=" + it.progress + ", visible=" + it.isShown }.toList()
            }
            throw AssertionError("Synthetic mini app $browser " + rule.onRoot().printToString(), timeout)
        }
        rule.onNodeWithText(strings.viewAppFullscreen).performClick()
        rule.onNodeWithContentDescription(strings.commonClose).performClick()
        rule.onNodeWithText(strings.viewAppSource).performClick()
        rule.onNodeWithText(strings.chatPreview).performClick()
        rule.onNodeWithText(strings.viewAppErrors(1)).performClick()
        rule.onNodeWithText("sample error").assertExists()
        assertEquals("", draft)
        rule.onNodeWithText(strings.viewAppFix).performClick()
        rule.runOnIdle { assertEquals(strings.viewAppFixMessage("Small test", "sample error"), draft) }
    }

    @Test fun plainHtmlWaitsForPreviewAndIncompleteAppCannotRun() {
        val strings = L10n.forTag("en")
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown("~~~html\n<h1>Page</h1>\n~~~\n\n~~~dsh-app\n<h1>Stopped</h1>", visualStrings = strings)
            }
        }
        rule.onNodeWithText(strings.chatPreview).assertExists()
        rule.onNodeWithText(strings.viewAppIncomplete).assertExists()
        rule.onNodeWithTag("chat-app-viewport").assertDoesNotExist()
    }

    @Test fun adjustingABoundStepChangesTheDependentMetricWithoutSendingUntilSubmission() {
        val s = L10n.forTag("zh")
        val actions = mutableListOf<String>()
        val raw = """{"type":"form","title":"预算","data":{"n":2},"children":[
            {"type":"metric","label":"合计","value":{"=":"5000*n","digits":0,"prefix":"¥"}},
            {"type":"stepper","bind":"n","label":"数量","min":1,"max":9}]}"""
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown("~~~dsh-ui\n$raw\n~~~", visualStrings = s, onVisualDraft = { actions += it })
            }
        }
        rule.onNodeWithText("¥10,000").assertExists()
        rule.onNodeWithContentDescription(s.plugInputIncrease("数量")).performClick()
        rule.onNodeWithText("¥15,000").assertExists()
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        rule.onNodeWithTag("dsh-ui-form-submit").performClick()
        rule.runOnIdle { assertEquals(listOf("[dsh-ui reply] 预算\n提交：数量=3"), actions) }
    }

    @Test fun functionPlotReusesFullscreenFigureAndReadsTheSelectedAbscissa() {
        val strings = L10n.forTag("en")
        val json = """{"type":"plot","x":[-2,2],"fn":[{"fn":"x^2+1","name":"f"}]}"""
        rule.setContent {
            DshTheme(darkTheme = false) { ChatMarkdown("~~~dsh-ui\n$json\n~~~", visualStrings = strings) }
        }
        rule.onNodeWithTag("dsh-ui-plot").assertExists()
        rule.onNodeWithContentDescription(strings.viewFullOpen).performClick()
        val plot = rule.onNode(hasTestTag("dsh-ui-plot") and hasAnyAncestor(hasTestTag("dsh-ui-fullscreen")))
        plot.performTouchInput { click() }
        rule.onNodeWithTag("dsh-ui-readout").assertTextContains("f = 1", substring = true)
        // A rapid tap elsewhere must sample a different point, not reset the viewport.
        plot.performTouchInput { click(center * .25f) }
        rule.onNodeWithTag("dsh-ui-readout").assertTextContains("f = 3", substring = true)
        plot.performTouchInput { doubleClick() }
        rule.onNodeWithTag("dsh-ui-readout").assertDoesNotExist()
        plot.performTouchInput { click() }
        rule.onNodeWithTag("dsh-ui-readout").assertTextContains("f = 1", substring = true)
        rule.onNodeWithContentDescription(strings.commonClose).performClick()
        rule.onNodeWithTag("dsh-ui-readout").assertDoesNotExist()
    }

    @Test fun workspaceImageRetriesUnderTheSameOwnerAndDropsItsGalleryWhenReplaced() {
        val strings = L10n.forTag("en")
        val source = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(12, 8, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val resolver: (String) -> ChatPictureSource? = { path ->
            if (path != "picture.png") null else ChatPictureSource(path) {
                if (attempts.incrementAndGet() == 1) error("missing")
                source
            }
        }
        val owner = mutableStateOf<ChatWorkspacePictures?>(ChatWorkspacePictures { _, path -> resolver(path) })
        val rows = listOf(io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem(
            "a1", "![photo](picture.png)", "", seq = 1))
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatWorkspacePictures provides owner.value) {
                    ChatTimeline(rows, buildChatTimelineLabels(strings), onImage = { error("No external image launch") })
                }
            }
        }
        fun waitFor(tag: String) {
            rule.waitUntil(5_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        }
        waitFor("markdown_workspace_retry")
        val before = rule.onNodeWithTag("chat_item-a1").fetchSemanticsNode().size.height
        rule.onNodeWithTag("markdown_workspace_retry").performClick()
        waitFor("markdown_workspace_image")
        assertEquals(before, rule.onNodeWithTag("chat_item-a1").fetchSemanticsNode().size.height)
        rule.onNodeWithTag("markdown_workspace_image").performClick()
        waitFor("attachment-picture-0")
        rule.runOnIdle { owner.value = null }
        rule.onNodeWithTag("attachment-gallery").assertDoesNotExist()
        rule.onNodeWithTag("markdown_workspace_image").assertDoesNotExist()
        rule.onNodeWithTag("markdown_image_blocked", useUnmergedTree = true).assertExists()
    }

    @Test fun mermaidRequiresAnExplicitPreviewOfAClosedFence() {
        val strings = L10n.forTag("en")
        val source = "graph LR\nA-->B"
        val text = mutableStateOf("~~~mermaid\n$source")
        val previews = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalMermaidPreview provides { code: String -> previews += code }) {
                    ChatMarkdown(text.value, labels = ChatMarkdownLabels.fromL10n(strings))
                }
            }
        }
        rule.onNodeWithTag("markdown_mermaid_preview").assertDoesNotExist()
        rule.runOnIdle { text.value += "\n~~~" }
        rule.onNodeWithTag("markdown_code_copy").performClick()
        rule.runOnIdle { assertTrue(previews.isEmpty()) }
        rule.onNodeWithTag("markdown_mermaid_preview").performClick()
        rule.runOnIdle { assertEquals(listOf(source), previews) }
    }

    @Test fun patchFencesKeepOneSelectableBlockWhenTogglingWrap() {
        val patch = "--- a\n+++ b\n@@ -1 +1 @@\n-old\n+new"
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown("~~~patch\n$patch\n~~~", labels = ChatMarkdownLabels(wrap = "Wrap", unwrap = "Unwrap"))
            }
        }
        rule.onNodeWithTag("markdown_code_diff").assertIsDisplayed()
        rule.onNodeWithContentDescription("Wrap").performClick()
        rule.onNodeWithContentDescription("Unwrap").assertIsDisplayed()
        rule.onNodeWithText(patch).assertIsDisplayed()
    }

    @Test fun pressingAChartOffersItsDataAndWholeCardTextWithoutExportingBeforeSelection() {
        val s = L10n.forTag("en")
        val json = """{"type":"chart","kind":"bar","categories":["A","B"],"series":[{"values":[1,2]}]}"""
        val actions = mutableListOf<Boolean>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVisualImageActions provides VisualImageActions { save, _ -> actions += save }) {
                    ChatMarkdown("~~~dsh-ui\n$json\n~~~", visualStrings = s)
                }
            }
        }
        rule.onNodeWithTag("dsh-ui-chart").performTouchInput { longClick() }
        rule.onNodeWithTag("visual-actions").assertIsDisplayed()
        rule.onNodeWithTag("visual-copy-data").assertExists()
        rule.onNodeWithTag("visual-copy-text").assertExists()
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        rule.onNodeWithTag("visual-share").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf(false), actions) }
        rule.onNodeWithTag("dsh-ui-chart").performTouchInput { longClick() }
        rule.onNodeWithTag("visual-expand").performScrollTo().performClick()
        rule.onNodeWithTag("dsh-ui-fullscreen").assertIsDisplayed()
    }

    @Test fun pressingMetricUsesTheWholeCardActionsWithoutOfferingSpreadsheetData() {
        val s = L10n.forTag("en")
        val json = """{"type":"metric","label":"Total","value":"7"}"""
        rule.setContent {
            DshTheme(darkTheme = false) { ChatMarkdown("~~~dsh-ui\n$json\n~~~", visualStrings = s) }
        }
        rule.onNodeWithTag("visual-card-body").performTouchInput { longClick() }
        rule.onNodeWithTag("visual-copy-text").assertIsDisplayed()
        rule.onNodeWithTag("visual-copy-data").assertDoesNotExist()
        rule.onNodeWithTag("visual-expand").assertDoesNotExist()
    }

    @Test fun chartOpensFullScreenWithTapReadoutAndExplicitExportActions() {
        val strings = L10n.forTag("en")
        val json = """{"type":"chart","kind":"bar","categories":["A","B"],"series":[{"values":[1,2]}]}"""
        val actions = mutableListOf<Boolean>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVisualImageActions provides VisualImageActions { save, _ -> actions += save }) {
                    ChatMarkdown("~~~dsh-ui\n$json\n~~~", visualStrings = strings)
                }
            }
        }
        rule.onNodeWithContentDescription(strings.viewFullOpen).performClick()
        rule.onNodeWithTag("dsh-ui-fullscreen").assertIsDisplayed()
        rule.onNode(hasTestTag("dsh-ui-chart") and hasAnyAncestor(hasTestTag("dsh-ui-fullscreen")))
            .performTouchInput { click() }
        rule.onNodeWithTag("dsh-ui-readout").assertExists()
        rule.onNodeWithContentDescription(strings.chatSaveToPhotos).performClick()
        rule.onNodeWithContentDescription(strings.viewCardShareImage).performClick()
        rule.onNodeWithContentDescription(strings.commonClose).performClick()
        rule.onNodeWithTag("dsh-ui-fullscreen").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(true, false), actions) }
    }

    @Test fun comboReadoutDisplaysMissingPointsAndTheIndependentLineUnit() {
        val s = L10n.forTag("en")
        val raw = """{"type":"chart","kind":"combo","categories":["A","B","C"],"unit":"m","rightUnit":"%",
            "series":[{"name":"height","values":[1,null,3]},{"name":"ratio","axis":"right","kind":"line","values":[1,90,10]}]}"""
        rule.setContent {
            DshTheme(darkTheme = false) { ChatMarkdown("~~~dsh-ui\n$raw\n~~~", visualStrings = s) }
        }
        rule.onNodeWithTag("dsh-ui-chart").performTouchInput { click() }
        rule.onNodeWithText("B   height —   ratio 90%").assertExists()
        rule.onNodeWithTag("dsh-ui-chart").performTouchInput { click() }
        rule.onNodeWithTag("dsh-ui-readout").assertDoesNotExist()
    }

    @Test fun selectingAHeatmapCellReadsItsOriginalRowColumnAndValue() {
        val s = L10n.forTag("en")
        val raw = """{"type":"chart","kind":"heatmap","x":["Mon","Tue","Wed"],"y":["A","B","C"],
            "values":[[1,2,3],[4,5,6],[7,8,9]]}"""
        rule.setContent {
            DshTheme(darkTheme = false) { ChatMarkdown("~~~dsh-ui\n$raw\n~~~", visualStrings = s) }
        }
        rule.onNodeWithTag("dsh-ui-chart").performTouchInput { click() }
        rule.onNodeWithText("B · Tue   5").assertExists()
        rule.onNodeWithContentDescription(s.viewFullOpen).performClick()
        rule.onNodeWithTag("dsh-ui-fullscreen").assertIsDisplayed()
        rule.onNodeWithContentDescription(s.commonClose).performClick()
        rule.onNodeWithText("B · Tue   5").assertExists()
    }

    @Test fun fullscreenTableKeepsItsOriginalValuesWhileTheInlinePluginRefreshes() {
        val strings = L10n.forTag("en")
        val value = mutableStateOf("old")
        rule.setContent {
            DshTheme(darkTheme = false) {
                PluginVisualTable(listOf("A", "B", "C", "D"), emptyList(), listOf(listOf(value.value)), strings)
            }
        }
        rule.onNodeWithContentDescription(strings.viewFullOpen).performClick()
        rule.onNodeWithTag("dsh-ui-table-full").assertIsDisplayed()
        rule.runOnIdle { value.value = "new" }
        rule.onNodeWithText("old").assertIsDisplayed()
        rule.onNodeWithContentDescription(strings.commonClose).performClick()
        rule.onNodeWithText("old").assertDoesNotExist()
        rule.onNodeWithText("new").assertIsDisplayed()
    }

    @Test fun tabChangesKeepTheDraftAndOnlyTheFormButtonCanSubmit() {
        val s = L10n.forTag("en")
        val raw = """{"v":2,"type":"form","children":[{"type":"tabs","items":[
            {"label":"Amount","children":[{"type":"stepper","bind":"n","label":"Qty","value":20}]},
            {"label":"Details","children":[{"type":"progress","label":"Progress","value":{"=":"n"}}]}
        ]}]}"""
        val sent = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown("~~~dsh-ui\n$raw\n~~~", visualStrings = s, onVisualDraft = { sent += it })
            }
        }
        rule.onNodeWithContentDescription(s.plugInputIncrease("Qty")).performClick()
        rule.onNodeWithText("Details").performClick()
        rule.onNodeWithText("21%").assertExists()
        rule.onNodeWithText("Amount").performClick()
        rule.onNodeWithText("21").assertExists()
        rule.runOnIdle { assertTrue(sent.isEmpty()) }
        rule.onNodeWithTag("dsh-ui-form-submit").performClick()
        rule.runOnIdle { assertEquals(listOf("[dsh-ui reply]\nSubmit: Qty=21"), sent) }
    }

    @Test fun looseModelCardRendersComparisonAndStepProgressWithoutOpeningNestedActions() {
        val s = L10n.forTag("en")
        val raw = """[
            {"type":"compare","items":[{"title":"Plan A","rows":{"Duration":"10 days"}},
              {"title":"Plan B","rows":[{"label":"Duration","value":"3 days"}]}]},
            {"type":"steps","items":[{"title":"Job","status":"running"}]},
            {"type":"callout","tone":"tip","text":"**Note**\n~~~dsh-ui\n{\"type\":\"confirm\"}\n~~~"},
        ]"""
        rule.setContent {
            DshTheme(darkTheme = false) {
                Box(Modifier.verticalScroll(rememberScrollState())) {
                    ChatMarkdown("~~~dsh-ui\n$raw\n~~~", visualStrings = s, onVisualDraft = { error("No nested actions") })
                }
            }
        }
        rule.onNodeWithText("10 days").assertExists()
        rule.onNodeWithText("3 days").assertExists()
        rule.onNodeWithContentDescription(s.commonInProgress).assertExists()
        rule.onAllNodesWithTag("chat-visual-reply").assertCountEquals(1)
    }

    @Test fun singleQuizChecksOnTapAndKeepsLocalVerdictAcrossSourceViewWithoutSending() {
        val s = L10n.forTag("en")
        val raw = """{"type":"quiz","question":"1 + 1","options":["3","2"],"correct":1,"explanation":"**Two**"}"""
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown("~~~dsh-ui\n$raw\n~~~", visualStrings = s, onVisualDraft = { error("Quiz is local") })
            }
        }
        rule.onNodeWithText(s.viewUiQuizCheck).assertDoesNotExist()
        rule.onNodeWithTag("dsh-ui-quiz-0").performClick()
        rule.onNodeWithText(s.viewUiQuizAnswerIs("2")).assertExists()
        rule.onNodeWithText(s.viewShowSource).performClick()
        rule.onNodeWithText(s.commonClose).performClick()
        rule.onNodeWithText(s.viewUiQuizAnswerIs("2")).assertExists()
        rule.onNodeWithText(s.viewUiQuizRetry).performClick()
        rule.onNodeWithTag("dsh-ui-quiz-1").performClick()
        rule.onNodeWithText(s.viewUiQuizCorrect).assertExists()
    }

    @Test fun multiQuizChecksOnlyAfterExplicitSelectionAndCheck() {
        val s = L10n.forTag("en")
        val raw = """{"type":"quiz","question":"Pick two","options":["A","B","C"],"answer":["A","C"]}"""
        rule.setContent {
            DshTheme(darkTheme = false) { ChatMarkdown("~~~dsh-ui\n$raw\n~~~", visualStrings = s) }
        }
        rule.onNodeWithText(s.viewUiQuizCheck).assertDoesNotExist()
        rule.onNodeWithTag("dsh-ui-quiz-0").performClick()
        rule.onNodeWithTag("dsh-ui-quiz-2").performClick()
        rule.onNodeWithText(s.viewUiQuizCorrect).assertDoesNotExist()
        rule.onNodeWithText(s.viewUiQuizCheck).performClick()
        rule.onNodeWithText(s.viewUiQuizCorrect).assertExists()
    }

    @Test fun singleChoiceWithFreeTextWaitsForSubmitAndCanBeDeselected() {
        val strings = L10n.forTag("en")
        val actions = mutableListOf<String>()
        val text = """{"type":"options","title":"Pick","id":"hidden","options":["Blue","Red"],"freetext":true}"""
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVisualReplyImmediate provides true) {
                    ChatMarkdown("~~~dsh-ui\n$text\n~~~", visualStrings = strings, onVisualDraft = { actions += it })
                }
            }
        }
        rule.onNodeWithText("Red").performClick()
        rule.onNodeWithText("Red").performClick()
        rule.onNodeWithTag("dsh-ui-freetext").performTextInput("Green")
        rule.runOnIdle { assertTrue(actions.isEmpty()) }
        rule.onNodeWithTag("dsh-ui-choice-submit").performClick()
        rule.runOnIdle { assertEquals(listOf("[dsh-ui reply] Pick\n" + strings.viewUiReplyOther("Green")), actions) }
    }

    @Test fun checklistStaysLocalAndCountdownReusesTheSameAlarmForPauseResumeAndReset() {
        val strings = L10n.forTag("en")
        val alarms = mutableListOf<VisualTimerAlarm>()
        val cards = """[{"type":"checklist","items":["Ready"]},{"type":"timer","seconds":120,"label":"Break"}]"""
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVisualTimerAlarm provides { alarms.add(it); Unit }) {
                    Box(Modifier.verticalScroll(rememberScrollState())) {
                        ChatMarkdown("~~~dsh-ui\n$cards\n~~~", visualStrings = strings, onVisualDraft = { error(it) })
                    }
                }
            }
        }
        rule.onNodeWithTag("dsh-ui-check-0").performClick()
        rule.onNodeWithText(strings.viewUiChecklistProgress(1, 1)).assertIsDisplayed()
        rule.onNodeWithText(strings.viewUiChecklistClear).performClick()
        rule.onNodeWithText(strings.viewUiChecklistProgress(0, 1)).assertIsDisplayed()
        rule.runOnIdle { assertTrue(alarms.isEmpty()) }
        rule.onNodeWithText(strings.viewUiTimerStart).performScrollTo().performClick()
        rule.onNodeWithText(strings.viewUiTimerPause).performClick()
        rule.onNodeWithText(strings.viewUiTimerResume).performClick()
        rule.onNodeWithContentDescription(strings.viewUiTimerReset).performClick()
        rule.runOnIdle {
            assertEquals(1, alarms.map { it.id }.distinct().size)
            assertEquals(listOf(true, false, true, false), alarms.map { it.at != null })
            assertEquals("Break", alarms.first().title)
        }
    }

    @Test
    fun rendersBlocksSafeLinksAndBlocksUnsafeLinks() {
        val clickedLinks = mutableListOf<String>()
        val md = """
            # Heading

            Click [safe](https://example.com) and ignore [bad](javascript:alert(1)).

            > [!WARNING]
            > Carefully review changes.
        """.trimIndent()

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown(
                    text = md,
                    onLink = { clickedLinks.add(it) },
                    labels = ChatMarkdownLabels(
                        copy = "Copy",
                        copied = "Copied",
                        wrap = "Wrap",
                        unwrap = "Unwrap",
                        formula = "Formula",
                        alertTitles = mapOf(MarkdownAlertKind.WARNING to "Warning"),
                    ),
                )
            }
        }

        rule.onNodeWithText("Heading").assertIsDisplayed()
        rule.onNodeWithTag("markdown_alert_WARNING").assertIsDisplayed()
        rule.onNodeWithText("Warning").assertIsDisplayed()
        assertTrue(clickedLinks.isEmpty())
    }

    @Test
    fun codeBlockTogglesWrapAndCopy() {
        val md = """
            ```kotlin
            val longLine = "abcdefghijklmnopqrstuvwxyz0123456789"
            ```
        """.trimIndent()

        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatMarkdown(
                    text = md,
                    labels = ChatMarkdownLabels(
                        copy = "Copy",
                        copied = "Copied",
                        wrap = "Wrap",
                        unwrap = "Unwrap",
                    ),
                )
            }
        }

        rule.onNodeWithText("kotlin").assertIsDisplayed()
        rule.onNodeWithContentDescription("Wrap").performClick()
        rule.onNodeWithContentDescription("Unwrap").assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy").performClick()
        rule.onNodeWithContentDescription("Copied").assertIsDisplayed()
    }

    @Test fun tableFillsTheMessageAndStillScrollsWhenTheWindowNarrows() {
        val width = mutableStateOf(340.dp)
        rule.setContent {
            DshTheme(darkTheme = false) {
                Box(Modifier.requiredWidth(width.value).testTag("table-frame")) {
                    ChatMarkdown("> | Name | Number |\n> | --- | ---: |\n> | label | value |", selectable = false)
                }
            }
        }
        val frame = rule.onNodeWithTag("table-frame")
        val header = rule.onNodeWithText("Number")
        val cell = rule.onNodeWithText("value")
        fun checkAlignedEnd() {
            val edge = frame.getUnclippedBoundsInRoot().right
            val headerRight = header.getUnclippedBoundsInRoot().right
            val cellRight = cell.getUnclippedBoundsInRoot().right
            assertTrue(headerRight in edge - 16.dp..edge + 1.dp)
            assertEquals(headerRight, cellRight)
        }
        checkAlignedEnd()
        rule.runOnIdle { width.value = 254.dp }
        assertTrue(cell.getUnclippedBoundsInRoot().right > frame.getUnclippedBoundsInRoot().right)
        rule.onNodeWithTag("markdown_table_scroll_1").performTouchInput { swipeLeft() }
        checkAlignedEnd()
    }

    @Test
    fun rendersFormulaTableBandsAndSafeOrBlockedImages() {
        val openedLinks = mutableListOf<String>()
        val tableHeader = "| A | B | C | D |\n| --- | --- | --- | --- |"
        val tableRows = (1..25).joinToString("\n") { "| r$it-a | r$it-b | r$it-c | r$it-d |" }
        val md = """
            $$
            \frac{1}{2} + \sqrt{x}
            $$

            $tableHeader
            $tableRows

            ![safe](https://example.com/pic.png)

            ![unsafe](data:image/svg+xml;base64,AA==)
        """.trimIndent()

        rule.setContent {
            DshTheme(darkTheme = false) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ChatMarkdown(
                        text = md,
                        onLink = { openedLinks.add(it) },
                        labels = ChatMarkdownLabels(formula = "Math", imageFallback = "Image"),
                    )
                }
            }
        }

        rule.onNodeWithTag("markdown_math").assertIsDisplayed()
        val tableBands = rule.onAllNodesWithTag("markdown_table_scroll_1")
        tableBands.assertCountEquals(2)
        tableBands[0].performScrollTo().performTouchInput { swipeLeft() }
        rule.onNodeWithTag("markdown_image").assertDoesNotExist()
        rule.onNodeWithText("safe").assertExists()
        assertTrue(openedLinks.isEmpty())
        rule.onNodeWithTag("markdown_image_link").performScrollTo().performClick()
        assertEquals(listOf("https://example.com/pic.png"), openedLinks)
        rule.onNodeWithTag("markdown_image_blocked").assertExists()
    }

    @Test
    fun rendersLongMarkdownWithoutBlocking() {
        val longParagraph = "Paragraph start " + "content for async chunked markdown rendering. ".repeat(160) + "final marker"
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatMarkdown(text = longParagraph)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Paragraph start", substring = true).assertExists()
        rule.onNodeWithText("final marker", substring = true).assertExists()
    }
}
