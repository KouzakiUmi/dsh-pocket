package io.github.kouzakiumi.dsh_pocket.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ChatHostModelTest {
    @Test fun quoteUsesTheSameParagraphAndWhitespaceRulesAsTheComposer() {
        assertEquals("> a\n>\n> b\n\nquestion", withQuote("\r\na  \r\n\n\nb \r", " question "))
        assertEquals("question", withQuote("  ", " question "))
        assertEquals("> 🧭", withQuote(" 🧭 ", ""))
    }

    @Test fun truncationNeverSplitsASurrogatePair() {
        val quote = "🧭".repeat(1200)
        assertEquals("> $quote…\n\nnext", withQuote(quote + "!", "next"))
    }

    @Test fun ambiguousRetryKeepsIdOnlyForUnchangedTextAndAttachments() {
        val first = Attempt("draft", listOf("1"))
        assertEquals(first.requestId, first.forSubmission("draft", listOf("1")).requestId)
        assertNotEquals(first.requestId, first.forSubmission("edited", listOf("1")).requestId)
        assertNotEquals(first.requestId, first.forSubmission("draft", listOf("2")).requestId)
    }

    @Test fun sessionSwitchRestoresDraftAndRetryOnlyOnTheOriginalHost() {
        val firstHost = SessionDrafts()
        val secondHost = SessionDrafts()
        val retry = Attempt("draft", emptyList())
        firstHost.save("same-id", "draft", retry)
        firstHost.save("other", "other text", null)
        assertEquals(null, secondHost.take("same-id"))
        val restored = checkNotNull(firstHost.take("same-id"))
        assertEquals("draft", restored.text)
        assertEquals(retry.requestId, restored.retry.forSubmission("draft", emptyList()).requestId)
        assertEquals("other text", firstHost.take("other")?.text)
        assertEquals(null, firstHost.take("same-id"))
        firstHost.save("same-id", "stale", null)
        firstHost.save("same-id", "", null)
        assertEquals(null, firstHost.take("same-id"))
    }
}
