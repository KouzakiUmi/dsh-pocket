package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import org.junit.Assert.*
import org.junit.Test

class ChatReplyActionsTest {
    private val prompt = UserChatItem(1, 0, "question", emptyList(), emptyList())
    private val reply = AssistantChatItem("a2", "answer", "", seq = 2)
    private val aside = AssistantChatItem("s3", "aside", "", seq = 3, screenLine = true)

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
