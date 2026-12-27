package io.github.kouzakiumi.dsh_pocket.settings.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ShareScreenTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)

    @Test fun startsAtWholeAndThePickerBeginsWithLastPromptAndReply() {
        val rows = listOf(
            UserChatItem(1, 100, "first", emptyList(), emptyList()),
            AssistantChatItem("a2", "earlier", "", seq = 2),
            UserChatItem(3, 200, "second", emptyList(), emptyList()),
            AssistantChatItem("a4", "answer", "", seq = 4),
        )
        compose.setContent { DshTheme(darkTheme = false) { s.ShareScreen({}, rows, "Title") } }
        compose.waitUntil(5000) { compose.onAllNodesWithText(s.viewShareWhole).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s.viewShareWhole).assertIsSelected()
        compose.onNodeWithText(s.viewShareScopeReply).assertDoesNotExist()
        compose.onNodeWithText(s.viewShareThinking).performClick().assertIsNotSelected()
        compose.onNodeWithText(s.viewShareScopePicked).performClick()
        compose.onNodeWithText(s.viewShareDoneCount(2)).performClick()
        compose.onNodeWithText(s.viewShareScopePicked).assertIsSelected()
        compose.onNodeWithText(s.viewShareThinking).assertIsNotSelected()
        compose.onNodeWithText(s.viewSharePreview).performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText(s.viewReplayFull).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s.viewReplayFull).performClick()
        compose.onNodeWithText("second").assertExists()
        compose.onNodeWithText("first").assertDoesNotExist()
    }

    @Test fun originalImageBudgetIsAppliedBeforeEncoding() {
        val source = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream()
        source.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        source.recycle()
        val result = requireNotNull(shrinkSharedImage(bytes.toByteArray()))
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(result, 0, result.size, bounds)
        assertEquals(1600, bounds.outWidth)
        assertEquals(800, bounds.outHeight)
        assertNull(shrinkSharedImage(byteArrayOf(0)))
    }
}
