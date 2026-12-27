package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.Message
import io.github.kouzakiumi.dsh_pocket.nativeclient.MessageRole
import io.github.kouzakiumi.dsh_pocket.nativeclient.MessageSource
import io.github.kouzakiumi.dsh_pocket.nativeclient.QueuedPrompt
import io.github.kouzakiumi.dsh_pocket.nativeclient.TextPart
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ReplyVersionsTest {
    @Test fun withdrawProtectsUnsentTextQuotePicksAndPendingSubmission() {
        assertTrue(canReturnPrompt("", null, true, false))
        assertFalse(canReturnPrompt(" ", null, true, false))
        assertFalse(canReturnPrompt("", "keep", true, false))
        assertFalse(canReturnPrompt("", null, false, false))
        assertFalse(canReturnPrompt("", null, true, true))
    }

    @Test fun lostResponseRequiresExactRequestEvidenceAndNeverJustMatchingText() {
        val attempt = Attempt("draft", emptyList(), requestId = "mine")
        fun queued(id: String) = QueuedPrompt(Message("id", MessageRole.USER, listOf(TextPart("draft")),
            MessageSource("user", JSONObject().put("rpcId", id))), false)
        val row = UserChatItem(1, 0, "draft", emptyList(), emptyList(), "mine")
        assertFalse(attempt.observed(listOf(row), emptyList()))
        attempt.modeForDispatch(null)
        attempt.started(ChatDraftSubmission("draft"))
        assertFalse(attempt.observed(emptyList(), listOf(queued("other"))))
        assertTrue(attempt.observed(emptyList(), listOf(queued("mine"))))
        assertTrue(attempt.observed(listOf(row), emptyList()))
        attempt.rejected()
        assertFalse(attempt.observed(listOf(row), emptyList()))
        assertNull(attempt.dispatched)
    }

    private fun index() = ReplyIndex()
        .record(ReplyVersion("a", 10), "b", false).bind("b", 14)
        .record(ReplyVersion("b", 40), "c", false).bind("c", 46)
        .record(ReplyVersion("c", 14), "d", false).bind("d", 17)
        .record(ReplyVersion("b", 40), "e", true).bind("e", 39)

    private fun rows(vararg ids: String) =
        ids.map { SessionSummary(it, Instant.EPOCH, running = false, blank = false, agentAvailable = true) }

    @Test fun inheritedPrefixAndRealResendSeqIdentifyEachTurn() {
        val loaded = ReplyIndex.decode(index().encode())
        val first = loaded.selectionFor("c", 14)!!
        assertEquals(listOf(ReplyVersion("a", 10), ReplyVersion("b", 14), ReplyVersion("d", 17)), first.versions)
        assertEquals(1, first.index)
        assertFalse(first.hasEdits)
        val second = loaded.selectionFor("e", 39)!!
        assertEquals(listOf(ReplyVersion("b", 40), ReplyVersion("c", 46), ReplyVersion("e", 39)), second.versions)
        assertEquals(2, second.index)
        assertTrue(second.hasEdits)
        assertNull(loaded.selectionFor("a", 40))
        assertNull(loaded.selectionFor("d", 46))
    }

    @Test fun absentAuthorAndArchivedSelectionUseOnlyAnAvailableContinuation() {
        val index = index().record(ReplyVersion("c", 70), "pending", false)
            .select("c").select("pending").select("a")
        val selected = index.selectionFor("a", 10)!!
        assertEquals(ReplyVersion("c", 14), selected.versions[1])
        val archived = index.selectionFor("a", 10, setOf("b", "a"))!!
        assertEquals(listOf(ReplyVersion("a", 10), ReplyVersion("b", 14)), archived.versions)
        assertNull(index.selectionFor("c", 46, setOf("a", "c")))
        assertEquals(rows("c", "manual"), index.collapse(rows("pending", "b", "c", "manual")))
        assertEquals(rows("manual", "a"), index.collapse(rows("pending", "b", "manual", "a")))
        assertEquals(rows("pending"), index.collapse(rows("pending")))
    }

    @Test fun onlyAnObservedDispatchedPromptCanBindAndOneReceiptCannotRebind() {
        val stored = mutableListOf<String>()
        val versions = ReplyVersions { stored += it.encode() }
        versions.record("a", 10, "b", true)
        versions.select("b")
        versions.dispatch("b", "secret")
        fun prompt(seq: Int, request: String) = UserChatItem(seq, 0, "private", emptyList(), emptyList(), request)
        versions.observe("b", listOf(prompt(4, "earlier")))
        assertTrue(versions.index.needsPrompt("b"))
        versions.observe("b", listOf(prompt(4, "earlier"), prompt(17, "secret")))
        versions.dispatch("b", "second")
        versions.observe("b", listOf(prompt(24, "second")))
        assertTrue(stored.none { "private" in it || "secret" in it })
        val loaded = ReplyIndex.decode(stored.last())
        assertEquals(ReplyVersion("b", 17), loaded.selectionFor("a", 10)!!.versions.last())
        assertEquals(rows("b"), loaded.collapse(rows("a", "b")))
    }

    @Test fun flutterJsonIgnoresInvalidRowsCyclesAndUnknownRecentIds() {
        val loaded = ReplyIndex.decode("""{"forks":[null,{"parentSessionId":"a","parentPromptSeq":3,
            "childSessionId":"b","childPromptSeq":7,"edited":true},
            {"parentSessionId":"b","parentPromptSeq":7,"childSessionId":"a","childPromptSeq":8}],
            "recent":["b","gone"]}""")
        assertTrue(loaded.selectionFor("b", 7)!!.hasEdits)
        assertSame(loaded, loaded.record(ReplyVersion("b", 7), "a", true))
        assertSame(loaded, loaded.bind("b", 9))
        assertEquals("a", loaded.group("b"))
        assertFalse(loaded.encode().contains("gone"))
        assertNull(ReplyIndex.decode("bad").selectionFor("a", 10))
    }
}
