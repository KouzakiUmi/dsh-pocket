package io.github.kouzakiumi.dsh_pocket.settings.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.settings.PersonalizationHost
import io.github.kouzakiumi.dsh_pocket.settings.ReplyPreferences
import kotlin.time.Duration
import kotlinx.serialization.json.JsonObject
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import java.io.ByteArrayOutputStream
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ShareScreenTest {
    @get:Rule val compose = createComposeRule()
    private val s = L10n.of(L10nLocale.En)

    @Test fun longProfileRequiresExplicitConsentAndProtectsAnUnusedTokenOnBack() {
        val posts = java.util.concurrent.atomic.AtomicInteger(0)
        val publisher = GistPublisher(okhttp3.OkHttpClient.Builder().addInterceptor {
            posts.incrementAndGet()
            throw java.io.IOException("No external requests")
        }.build())
        val login = GistSession()
        val output = ProfileOutput("Reader", "x".repeat(2000) + ".BBBBBBBB")
        var closed = false
        compose.setContent { DshTheme(darkTheme = false) {
            ProfileSharePanel(s, output, login, { true }, publisher) { closed = true }
        } }
        compose.onNodeWithTag("share-code-copy").assertIsNotEnabled()
        compose.onNodeWithTag("share-code-qr").assertIsNotEnabled()
        compose.onNodeWithTag("share-code-share").assertIsEnabled()
        compose.onNodeWithTag("share-code-save").assertIsEnabled()
        compose.onNodeWithTag("share-code-gist").performClick()
        compose.onNodeWithTag("share-code-gist-token").performTextInput("fixture-token")
        compose.onNodeWithTag("share-code-gist-make").performScrollTo().performClick()
        compose.onNodeWithText("api.github.com", substring = true).assertExists()
        compose.onNodeWithText(s.commonCancel).performClick()
        compose.onNodeWithContentDescription(s.commonBack).performClick()
        compose.onNodeWithText(s.botsKeepEditing).performClick()
        compose.onNodeWithContentDescription(s.commonBack).performClick()
        compose.onNodeWithText(s.botsDiscard).performClick()
        compose.runOnIdle {
            assertTrue(closed)
            assertNull(login.token)
            assertEquals(0, posts.get())
        }
    }

    @Test fun skillReviewRequiresConsentAndSupportsUndoWithoutAnyRemoteCalls() {
        val carrier = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                error("No request expected")
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No subscription")
        }
        val writes = java.util.concurrent.atomic.AtomicInteger(0)
        val local = object : PersonalizationHost, ProfileSkillStore {
            override fun read(current: () -> Boolean): ReplyPreferences = error("Unrelated")
            override fun save(expected: ReplyPreferences, text: String, importing: Boolean, current: () -> Boolean):
                ReplyPreferences = error("Unrelated")
            override fun skills(current: () -> Boolean) = emptyList<ProfileSkill>()
            override fun review(skill: ProfileSkill, current: () -> Boolean) =
                SkillProposal(writes.get() == 1, true) { live ->
                    check(live() && writes.compareAndSet(0, 1))
                    SkillUndo { check(it() && writes.compareAndSet(1, 0)) }
                }
        }
        val skill = ProfileSkill("recipes", mapOf("SKILL.md" to "Never execute this"))
        val incoming = ProfileBundle(emptyMap(), emptyList(), emptyList(), listOf(skill.encode()), null)
        compose.setContent { DshTheme(darkTheme = false) { ProfilePanel(s, carrier, local, { true }, incoming) {} } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("recipes").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("recipes").performClick()
        compose.onNodeWithText("Never execute this", substring = true).assertExists()
        compose.onNodeWithText(s.commonCancel).performClick()
        assertEquals(0, writes.get())
        compose.onNodeWithText("recipes").performClick()
        compose.onNode(hasText(s.pluginsReplaceSkill) and hasClickAction()).performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText(s.commonClose).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, writes.get())
        compose.onNodeWithText(s.commonClose).performClick()
        compose.onNodeWithText(s.remoteUndo).performClick()
        compose.onNode(hasText(s.remoteUndo) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(5000) { writes.get() == 0 }
    }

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

    @Test fun allFiveTemplatesAndMultiStripPngUseOneFrozenSelection() = runBlocking {
        val replay = Replay("Card", Instant.EPOCH, listOf(
            ReplayEntry("user", 0, "Question"),
            ReplayEntry("reply", 1, "## Answer\n\n" + "Line with **emphasis**.\n\n".repeat(108), model = "model"),
        ))
        val accent = android.graphics.Color.BLUE
        for (template in ShareTemplate.entries) {
            val card = ShareCard(replay, CardStyle(template), s, accent)
            val hidden = ShareCard(replay, CardStyle(template, questions = false, meta = false), s, accent)
            assertTrue(hidden.height < card.height)
            assertTrue(card.height > 2048)
            if (template != ShareTemplate.Paper) continue
            val out = ByteArrayOutputStream()
            card.png(out) { true }
            val bytes = out.toByteArray()
            val photo = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            assertEquals(780, photo.width)
            assertEquals(card.height * 2, photo.height)
            assertTrue(android.graphics.Color.alpha(photo.getPixel(0, 4096)) > 0)
            photo.recycle()
        }
    }
}
