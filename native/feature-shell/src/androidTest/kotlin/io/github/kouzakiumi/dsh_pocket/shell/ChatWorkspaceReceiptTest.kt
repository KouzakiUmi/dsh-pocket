package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftMedia
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.chat.ChatImageInput
import io.github.kouzakiumi.dsh_pocket.chat.rememberChatImageInput
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ChatWorkspaceReceiptTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theUnallocatedShelfKeepsOriginalsAcrossEditorsButNotAcrossLoginsOrNamedSessions() {
        val body = "  keep exact text\n"
        val writes = mutableListOf<Pair<String, String>>()
        val drafts = SessionDrafts(mapOf(NEW_DRAFT to body)) { key, text -> writes.add(key to text) }
        val first = NewConversation(body)
        val next = NewConversation()
        val session = mutableStateOf(first.key)
        val media = ChatDraftMedia()
        lateinit var tray: ChatImageInput
        rule.setContent {
            tray = rememberChatImageInput(session.value, media) { error("unexpected file read") }
        }
        val file = IncomingShareFile("spec.md", "text/markdown", "original".encodeToByteArray())
        rule.runOnIdle {
            first.guideNote = "guide"
            assertTrue(tray.receiveMarkdown(file))
            first.busy = true
            assertFalse(first.holdDraft(drafts, tray))
            first.busy = false
            assertTrue(first.holdDraft(drafts, tray))
            assertTrue(first.field.text.isEmpty() && tray.attachments.isEmpty())
            assertNull(first.guideNote)
            assertEquals(listOf(NEW_DRAFT to ""), writes)
            assertTrue(drafts.shelf[NEW_DRAFT].isEmpty())
            drafts.shelf.forget(NEW_DRAFT)
            session.value = next.key
        }
        rule.runOnIdle {
            val held = drafts.shelf[null].single()
            assertFalse(next.restoreHeld(SessionDrafts().shelf, held, tray))
            assertFalse(NewConversation("typing").restoreHeld(drafts.shelf, held, tray))
            assertTrue(tray.receiveMarkdown(file))
            assertFalse(next.restoreHeld(drafts.shelf, held, tray))
            tray.clear()
            assertTrue(next.restoreHeld(drafts.shelf, held, tray))
            assertEquals(body, next.field.text.toString())
            assertEquals("guide", next.guideNote)
            assertSame(file.bytes, tray.files.single().bytes)
            assertTrue(drafts.shelf[null].isEmpty())
        }
    }

    @Test fun textOnlyWorkspaceQueueRestoresOriginalFilesAndQuoteAfterReentryWithoutTrimmingUserText() {
        val media = ChatDraftMedia()
        val shelf = ChatDraftShelf()
        val session = mutableStateOf("one")
        lateinit var tray: ChatImageInput
        rule.setContent {
            tray = rememberChatImageInput(session.value, media) { error("unexpected file read") }
        }
        val file = IncomingShareFile("request.md", "text/markdown", "original".encodeToByteArray())
        val body = "  user text\n\nPaths:\n- \"./request.md\"  "
        val quote = "earlier"
        val prompt = withQuote(quote, body)
        val rendered = prompt + "\n\nPaths:\n- \"./request (2).md\""
        fun queued(text: String) = QueuedPrompt(Message(
            "q", MessageRole.USER, listOf(TextPart(text)), MessageSource("user", JSONObject().put("rpcId", "r")),
        ), false)
        val source = queued(rendered)
        rule.runOnIdle {
            assertTrue(tray.receiveMarkdown(file))
            val submission = ChatDraftSubmission(body, quote, tray.attachments)
            val attempt = Attempt(prompt, tray.attachments.map { it.id }, "r")
            shelf.rememberUpload("one", attempt, submission, null, rendered, 0)
            tray.retainQueued("r", attempt.attachments)
            tray.clear()
            session.value = "two"
        }
        rule.runOnIdle {
            assertNull(shelf.upload("two", source))
            assertNull(tray.queuedAttachments("r", 1))
            session.value = "one"
        }
        rule.runOnIdle {
            val original = checkNotNull(shelf.upload("one", source))
            val payload = checkNotNull(source.localAttachments(tray, original))
            val backup = checkNotNull(source.withdrawalDraft(payload, original))
            assertEquals(body, backup.draft.text)
            assertEquals(quote, backup.draft.quote)
            assertSame(file.bytes, checkNotNull(backup.payload).files.single().bytes)
            val moved = queuePlan(listOf(source), source, tray) { shelf.upload("one", it) }.single()
            assertEquals(prompt, moved.attempt.text)
            assertEquals(body, moved.draft.text)
            assertSame(file.bytes, checkNotNull(moved.payload).files.single().bytes)
            val edited = queued("changed remotely")
            assertNull(shelf.upload("one", edited))
            assertNull(edited.localAttachments(tray, null))
            assertEquals(edited.text, edited.withdrawalDraft(null)?.draft?.text)
            shelf.forget("one")
            assertNull(shelf.upload("one", source))
        }
    }
}
