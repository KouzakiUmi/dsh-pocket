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
}
