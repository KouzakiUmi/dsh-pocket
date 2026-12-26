package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatMarkdownTest {

    @get:Rule
    val rule = createComposeRule()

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
