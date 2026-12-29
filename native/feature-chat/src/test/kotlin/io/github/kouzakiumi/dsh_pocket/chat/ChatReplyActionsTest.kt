package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import org.junit.Assert.*
import org.junit.Test

class ChatReplyActionsTest {
    @Test fun secondLookUsesAlreadyDetectedPeersInOrderExceptDisabledOrSignedOut() {
        fun agent(id: String, login: Boolean = true, installed: Boolean = true) =
            AgentBackendInfo(id, "Label", id.startsWith("acp:"), installed, auth = if (login) "ok" else "missing")
        val found = listOf(agent("codex"), agent("acp:gemini"), agent("gone", installed = false),
            agent("no-login", login = false), agent("off"), agent("claude"), agent("codex"))
        assertEquals(listOf("Codex", "Claude"), secondLookAgents("dsh", found, setOf("off")).map { it.name })
        assertEquals(listOf("DSH", "Claude"), secondLookAgents("codex", found, setOf("off")).map { it.name })
    }

    private val prompt = UserChatItem(1, 0, "question", emptyList(), emptyList())
    private val reply = AssistantChatItem("a2", "answer", "", seq = 2)
    private val aside = AssistantChatItem("s3", "aside", "", seq = 3, screenLine = true)

    @Test fun onlyTheReaderCanAuthorizeABranchForAStoppedPartialReply() {
        val partial = AssistantChatItem("a2", "partial", "", seq = 2, interrupted = true)
        assertTrue(partial.canBranch(setOf(2)))
        assertFalse(partial.canBranch(emptySet()))
        assertFalse(partial.canBranch(null))
        assertFalse(aside.canBranch(setOf(3)))
        assertFalse(AssistantChatItem("live", "draft", "", seq = 2, streaming = true).canBranch(setOf(2)))
        assertNull(regenerableReply(listOf(prompt, partial), setOf(2), false, false))
    }

    @Test fun peerMessagesAreNeverReplayedAsHumanPrompts() {
        val end = NoticeChatItem(4, "error", "raw", LlmFailure("raw", "TRANSPORT"))
        for (id in listOf("peer-7", "disk")) {
            val peer = UserChatItem(1, 0, "codex/1 answered a1:\n\nDone", emptyList(), emptyList(), requestId = id)
            assertNull(regenerableReply(listOf(peer, reply), setOf(2), false, false))
            assertNull(recoverableTurn(listOf(peer, end), false, false, null, 0, false))
        }
    }

    @Test fun recoveryUsesOnlyTheLastFailureAndNeverReplaysWorkOrAttachments() {
        fun failure(code: String) = NoticeChatItem(4, "error", "raw", LlmFailure("raw", code))
        val end = failure("TRANSPORT")
        val items = listOf(prompt, end)
        fun action(rows: List<ChatItem>, continuation: Int? = null) =
            recoverableTurn(rows, false, false, continuation, 0, true)?.action
        assertEquals(TurnRecovery.Rerun, action(items, 4))
        assertEquals(TurnRecovery.RepeatText, action(items, 2))
        assertEquals(TurnRecovery.Continue, action(listOf(prompt, reply, end)))
        assertEquals(TurnRecovery.Continue, action(listOf(
            UserChatItem(1, 0, "file", emptyList(), listOf(FileAttachment(name = "a"))), end)))
        assertNull(action(items + reply))
        assertNull(action(listOf(prompt, failure("ACCOUNT_QUOTA")), 4))
        assertNull(recoverableTurn(items, true, false, 4, 0, false))
        assertNull(recoverableTurn(items, false, true, 4, 0, false))
        assertNull(recoverableTurn(items, false, false, null, 2, false))
        assertEquals(TurnRecovery.Settings, action(listOf(failure("MISSING_CREDENTIAL"))))
        assertEquals(TurnRecovery.Update, action(listOf(failure("CLIENT_UPGRADE_REQUIRED"))))
        assertEquals(TurnRecovery.Model, action(listOf(failure("UNSUPPORTED_REASONING_EFFORT"))))
    }

    @Test fun onlyTheLastClosedAnswerToAHumanPromptCanRegenerate() {
        val rows = listOf(prompt, reply, aside, NoticeChatItem(4, "notice", "notice"))
        assertSame(prompt, regenerableReply(rows, setOf(2), false, false)!!.prompt)
        assertNull(regenerableReply(rows, setOf(2), true, false))
        assertNull(regenerableReply(rows, setOf(2), false, true))
        assertNull(regenerableReply(rows, setOf(3), false, false))
        assertNull(regenerableReply(rows + prompt, setOf(2), false, false))
        assertNull(regenerableReply(rows + AssistantChatItem("draft", "working", "", streaming = true), setOf(2), false, false))
        assertNull(regenerableReply(listOf(reply), setOf(2), false, false))
        val file = UserChatItem(1, 0, "file", emptyList(), listOf(FileAttachment(name = "a.txt")))
        assertNull(regenerableReply(listOf(file, reply), setOf(2), false, false))
        val image = UserChatItem(1, 0, "", listOf(ImageAttachment("img", "image/png")), emptyList())
        assertSame(image, regenerableReply(listOf(image, reply), setOf(2), false, false)!!.prompt)
    }

    @Test fun anchorsSkipAsidesAndInterruptedRepliesAndStayOnThePromptUntilFinished() {
        val later = UserChatItem(4, 0, "later", emptyList(), emptyList())
        val rows = listOf(prompt, reply, aside, later, AssistantChatItem("a5", "part", "", seq = 5),
            AssistantChatItem("a6", "final", "", seq = 6), AssistantChatItem("a7", "late", "", seq = 7, interrupted = true))
        assertEquals(mapOf(1 to 2, 4 to null), replyAnchors(rows, setOf(2, 3, 5)))
        assertEquals(mapOf(1 to 2, 4 to 6), replyAnchors(rows, setOf(2, 3, 5, 6, 7)))
    }

    @Test fun editAndWithdrawRestoreTheChipWithoutClippingALongPassage() {
        val draft = restoreChatDraft("> one\n> two\n\nquestion")
        assertEquals("one\ntwo", draft.quote)
        assertEquals("question", draft.text)
        val long = "> " + "a".repeat(1201) + "\n\nquestion"
        assertEquals(ChatDraftSubmission(long), restoreChatDraft(long))
    }
}
