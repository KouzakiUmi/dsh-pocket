package io.github.kouzakiumi.dsh_pocket.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptImage
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentImageLimits
import kotlinx.coroutines.runBlocking
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatImageInputTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val read = mutableListOf<Uri>()
    private var failures = 0

    private fun uri(name: String) = Uri.parse("content://test.images/$name")

    private fun loaded(name: String, byteCount: Int = 3) =
        LoadedChatImage(PromptImage("image/png", "AQID", name), byteCount, null)

    private fun input(loader: ChatImageLoader = ChatImageLoader { loaded(record(it)) }) =
        compose.runOnUiThread {
            ChatImageInput("session", loader).also { it.onFailure = { failures++ } }
        }

    private fun record(uri: Uri): String {
        synchronized(read) { read.add(uri) }
        return uri.lastPathSegment!!
    }

    private fun ui(block: () -> Unit) = compose.runOnUiThread(block)
    private fun settle(input: ChatImageInput) = compose.waitUntil(5_000) { !input.busy }
    private fun names(input: ChatImageInput) = compose.runOnUiThread { input.attachments.map { it.name } }

    @Test fun confirmedReplayStaysInMemoryAndObeysTheTrayBudgetAndType() {
        val input = input()
        val bytes = "# Work\n".encodeToByteArray()
        ui {
            assertTrue(!input.receiveReplay(IncomingShareFile("../work.md", "text/markdown", bytes)))
            assertTrue(!input.receiveReplay(IncomingShareFile("work.md", "application/octet-stream", bytes)))
            assertTrue(!input.receiveReplay(IncomingShareFile("work.md", "text/markdown", byteArrayOf())))
            assertTrue(input.receiveReplay(IncomingShareFile("work.md", "text/markdown", bytes)))
            assertEquals("work.md", input.attachments.single().name)
            assertSame(bytes, input.files.single().bytes)
            assertTrue(read.isEmpty())
            input.remove(input.attachments.single().id)
            assertTrue(input.files.isEmpty())
        }
    }

    @Test fun regenerateRestoresOnlyToAnEmptyChildTrayAndPreservesOriginalOrder() {
        val input = input()
        val recovered = ReplyImages(listOf(loaded("first"), loaded("second")))
        ui {
            assertTrue(!input.restoreReplyImages("parent", recovered))
            assertTrue(input.restoreReplyImages("session", recovered))
            assertTrue(!input.restoreReplyImages("session", recovered))
            assertEquals(recovered.attachments, input.attachments)
            assertEquals(listOf("first", "second"), input.images.map { it.name })
            input.close()
            assertTrue(!input.restoreReplyImages("session", recovered))
        }
    }

    @Test fun withdrawalCanWinTheRaceWithItsNotificationButCannotReplaceNewPicks() {
        val input = input()
        val first = ReplyImages(listOf(loaded("first")))
        ui {
            assertTrue(input.restoreReplyImages("session", first))
            input.retainQueued("request", input.attachments.map { it.id })
            input.clear()
            input.reconcileQueued(setOf("request"), emptyList())
            assertNull(input.queuedRestore("wrong", 1))
            assertNull(input.queuedRestore("request", 2))
            val restore = checkNotNull(input.queuedRestore("request", 1))
            input.reconcileQueued(emptySet(), emptyList())
            assertNull(input.queuedRestore("request", 1))
            assertTrue(restore())
            assertEquals(first.attachments, input.attachments)
            input.clear()
            assertTrue(input.restoreReplyImages("session", ReplyImages(listOf(loaded("second")))))
            assertTrue(!restore())
            assertEquals("second", input.attachments.single().name)
            input.close()
        }
    }

    @Test fun onlyContentUrisAreRead() {
        val input = input()
        ui {
            input.receive(
                listOf(
                    Uri.parse("file:///data/secret.png"),
                    Uri.parse("https://example.test/a.png"),
                    uri("ok"),
                ),
            )
        }
        settle(input)
        assertEquals(listOf(uri("ok")), synchronized(read) { read.toList() })
        assertEquals(listOf("ok"), names(input))
        assertEquals(1, compose.runOnUiThread { failures })
    }

    @Test fun countIsLimitedAndImagesStayParallel() {
        val input = input()
        ui { input.receive(List(MaxChatImages + 2) { uri("$it") }) }
        settle(input)
        assertEquals(List(MaxChatImages) { "$it" }, names(input))
        ui {
            assertEquals(input.attachments.map { it.name }, input.images.map { it.name })
            input.remove(input.attachments.first().id)
            assertEquals("1", input.images.first().name)
            assertEquals(MaxChatImages - 1, input.images.size)
            input.clear()
            assertTrue(input.attachments.isEmpty() && input.images.isEmpty())
        }
        assertEquals(1, compose.runOnUiThread { failures })
    }

    @Test fun totalBytesAreLimited() {
        val input = input { loaded(record(it), MaxChatImageBytes) }
        ui { input.receive(listOf(uri("a"), uri("b"))) }
        settle(input)
        assertEquals(listOf("a"), names(input))
        assertEquals(1, compose.runOnUiThread { failures })
    }

    @Test fun filesAndImagesShareOneOrderedBudgetAndSeparatePayloads() {
        val limits = mutableListOf<Int>()
        val input = compose.runOnUiThread {
            ChatImageInput("session", ChatImageLoader { loaded("photo", MaxChatImageBytes) },
                readFile = { uri, budget ->
                    limits.add(budget)
                    IncomingShareFile(checkNotNull(uri.lastPathSegment), "text/plain", "notes".toByteArray())
                }).also { it.onFailure = { failures++ } }
        }
        ui {
            input.receive(listOf(uri("photo")))
            input.receiveFiles(listOf(Uri.parse("file:///secret"), uri("notes.txt")))
        }
        settle(input)
        ui {
            assertEquals(listOf(MaxChatImagesTotalBytes - MaxChatImageBytes), limits)
            assertEquals(listOf("photo", "notes.txt"), input.attachments.map { it.name })
            assertEquals("photo", input.images.single().name)
            val document = input.files.single()
            assertEquals("notes", document.bytes.decodeToString())
            assertEquals(input.attachments.last().id, document.id)
            input.remove(document.id)
            assertTrue(input.files.isEmpty())
            assertEquals("photo", input.images.single().name)
            assertEquals(1, failures)
            input.close()
        }
    }

    @Test fun aFailingReadIsReportedOnce() {
        val input = input { if (it.lastPathSegment == "ok") loaded("ok") else error("unreadable") }
        ui { input.receive(listOf(uri("a"), uri("ok"), uri("b"))) }
        settle(input)
        assertEquals(listOf("ok"), names(input))
        assertEquals(1, compose.runOnUiThread { failures })
    }

    @Test fun lateReadAfterClearIsDropped() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val input = input {
            if (it.lastPathSegment == "slow") {
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            loaded(it.lastPathSegment!!)
        }
        ui { input.receive(listOf(uri("slow"))) }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        ui { input.clear() }
        ui { input.receive(listOf(uri("next"))) }
        // A stuck read does not hold back the next pick.
        settle(input)
        release.countDown()
        compose.waitForIdle()
        assertEquals(listOf("next"), names(input))
    }

    @Test fun completedDraftFollowsTheSameLoginAndFirstSendOwnerButNeverADeletedChat() {
        val holder = ChatImageHolder()
        val media = ChatDraftMedia()
        fun open(input: String, id: String, store: ChatDraftMedia = media) = compose.runOnUiThread {
            holder.forSession(input, store, id) { ChatImageInput(input, ChatImageLoader { loaded("kept") }) }
        }
        val draft = open("initial", "new")
        ui { draft.receive(listOf(uri("kept"))) }
        settle(draft)
        assertSame(draft, open("initial", "session/one"))
        assertTrue(names(open("second", "session/two")).isEmpty())
        assertEquals(listOf("kept"), names(open("reopened", "session/one")))
        ui { media.forget("session/one") }
        open("second", "session/two")
        assertTrue(names(open("new-owner", "session/one")).isEmpty())
        val current = open("third", "session/three")
        ui { current.receive(listOf(uri("private"))) }
        settle(current)
        assertTrue(names(open("third", "session/three", ChatDraftMedia())).isEmpty())
    }

    @Test fun queuedOriginalsReturnToTheirOwnSessionOnlyAndNeverReplaceTheCurrentDraft() {
        val holder = ChatImageHolder()
        val media = ChatDraftMedia()
        fun open(id: String, login: ChatDraftMedia = media) = holder.forSession(id, login, "session/$id") {
            ChatImageInput(id, ChatImageLoader { loaded("unused") })
        }
        ui {
            val first = open("a")
            val file = IncomingShareFile("request.md", "text/markdown", "original".encodeToByteArray())
            assertTrue(first.receiveReplay(file))
            val original = checkNotNull(first.completedDraft())
            first.retainQueued("r", original)
            first.clear()
            assertTrue(first.restoreReplyImages("a", ReplyImages(listOf(loaded("newer")))))
            assertNull(open("b").queuedAttachments("r", 1))
            val back = open("a")
            assertEquals("newer", back.attachments.single().name)
            val restore = checkNotNull(back.queuedRestore("r", 1))
            assertFalse(restore())
            back.clear()
            assertTrue(restore())
            assertSame(file.bytes, back.files.single().bytes)
            back.retainQueued("next", original)
            back.clear()
            open("b")
            assertNull(open("a", ChatDraftMedia()).queuedAttachments("next", 1))
            media.forget("session/a")
            assertNull(open("a").queuedAttachments("next", 1))
        }
    }

    @Test fun savedAgentImagesMoveOnceAndAClosedLoginRejectsLateDraftSaves() {
        val holder = ChatImageHolder()
        val media = ChatDraftMedia()
        fun open(input: String, id: String) = compose.runOnUiThread {
            holder.forSession(input, media, id) { ChatImageInput(input, ChatImageLoader { loaded("attached") }) }
        }
        val initial = open("one", "agent/new")
        ui { initial.receive(listOf(uri("attached"))) }
        settle(initial)
        open("two", "agent/other")
        ui { media.move("agent/new", "agent/assigned") }
        assertTrue(names(open("three", "agent/new")).isEmpty())
        val restored = open("four", "agent/assigned")
        assertEquals(listOf("attached"), names(restored))
        ui { media.close() }
        open("five", "agent/other")
        assertTrue(names(open("six", "agent/assigned")).isEmpty())
    }

    @Test fun anotherSessionNeverReceivesTheOldRead() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = ChatImageHolder()
        val slow = ChatImageLoader {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            loaded("late")
        }
        val first = compose.runOnUiThread { holder.forSession("a") { ChatImageInput("a", slow) } }
        val photo = File.createTempFile("capture-", ".jpg", compose.activity.cacheDir)
        ui {
            first.cameraFile = photo
            first.receive(listOf(uri("a")))
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val second = compose.runOnUiThread { holder.forSession("b") { ChatImageInput("b", slow) } }
        release.countDown()
        compose.waitForIdle()
        assertNotSame(first, second)
        assertTrue(!photo.exists())
        ui {
            second.finishPhoto(photo, uri("old-photo"))
            assertTrue(!second.busy)
            assertSame(second, holder.forSession("b") { error("must be kept") })
            first.receive(listOf(uri("again")))
            assertTrue(first.attachments.isEmpty() && second.attachments.isEmpty())
        }
    }

    @Test fun composableResetsWhenTheSessionKeyChanges() {
        var key by mutableStateOf("a")
        lateinit var input: ChatImageInput
        compose.setContent { input = rememberChatImageInput(key) { failures++ } }
        val first = compose.runOnIdle { input }
        ui { first.receive(listOf(Uri.parse("file:///nope"))) }
        settle(first)
        compose.runOnIdle {
            assertEquals(1, failures)
            key = "b"
        }
        compose.runOnIdle {
            assertNotSame(first, input)
            assertEquals("b", input.sessionKey)
        }
    }

    private fun encoded(width: Int, height: Int, format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()
    }

    private fun sentBytes(image: LoadedChatImage) = Base64.getDecoder().decode(image.image.base64Data)

    @Test fun agentBatchFitsBothPixelsAndThePerPictureShareWithoutChangingTheDraft(): Unit = runBlocking {
        val limits = AgentImageLimits(listOf("image/png", "image/jpeg"), 4096, 8192, 2, 800, 512L * 512)
        val png = encoded(1000, 500, Bitmap.CompressFormat.PNG)
        val picture = PromptImage.fromBytes(png, "image/png", "scan.png")
        val fitted = checkNotNull(fitAgentImages(listOf(picture, picture), limits))
        val data = Base64.getDecoder().decode(fitted.first().base64Data)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        assertEquals(512, bounds.outWidth)
        assertEquals(256, bounds.outHeight)
        assertArrayEquals(png, Base64.getDecoder().decode(picture.base64Data))
        assertNull(fitAgentImages(listOf(picture, picture), limits.copy(maxImagesPerMessage = 1)))
        assertNull(fitAgentImages(listOf(picture, picture), limits.copy(maxMessageImageBytes = 4)))
    }

    @Test fun smallImagesGoUnchangedAndLargeOnesShrink() {
        val small = encoded(40, 20, Bitmap.CompressFormat.PNG)
        val kept = prepareChatImage(small, "shot.png")!!
        assertArrayEquals(small, sentBytes(kept))
        assertEquals("image/png", kept.image.mediaType)

        val shrunk = prepareChatImage(encoded(4000, 1000, Bitmap.CompressFormat.JPEG), "photo.jpg")!!
        val bytes = sentBytes(shrunk)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        assertEquals(MaxChatImageSide, bounds.outWidth)
        assertEquals(640, bounds.outHeight)
        assertEquals(bytes.size, shrunk.byteCount)

        assertNull(prepareChatImage("not an image".toByteArray(), "a.png"))
    }
}
