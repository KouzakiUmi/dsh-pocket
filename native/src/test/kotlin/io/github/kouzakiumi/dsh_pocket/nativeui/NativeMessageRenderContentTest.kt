package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeMessageRenderContentTest {
    private fun body(revision: Int = 1) = NativeMessageBodyModel(
        revision = revision,
        text = "Hello world",
        spans = emptyList(),
        links = listOf(NativeMessageLink(0, 5)),
        fg = 0xFF111827.toInt(),
        accent = 0xFF2563EB.toInt(),
        size = 16.0,
        lineHeight = 1.5,
        letterSpacing = 0.0,
        live = true,
        tap = true,
        actions = listOf("quote"),
        heading = null,
        weight = null,
        decoration = "none",
        rule = null,
    )

    private fun code(revision: Int = 1) = NativeMessageCodeModel(
        revision = revision,
        label = "kotlin",
        muted = 0xFF6B7280.toInt(),
        headerFill = 0xFFE5E7EB.toInt(),
        card = 0xFFF3F4F6.toInt(),
        accent = 0xFF2563EB.toInt(),
        wrap = false,
        copied = false,
        copyLabel = "Copy",
        wrapLabel = "Wrap",
        copyIcon = 0xE100,
        wrapIcon = 0xE101,
    )

    @Test
    fun bodyRevisionAloneDoesNotChangeRenderContent() {
        val previous = body(revision = 1)
        assertTrue(previous.hasSameContent(body(revision = 2)))
    }

    @Test
    fun bodyContentFieldsRemainSignificant() {
        val previous = body()
        assertFalse(previous.hasSameContent(previous.copy(text = "Changed")))
        assertFalse(previous.hasSameContent(previous.copy(
            spans = listOf(MessageSelectionSpan(0, 5, bold = true)),
        )))
        assertFalse(previous.hasSameContent(previous.copy(links = listOf(NativeMessageLink(6, 11)))))
        assertFalse(previous.hasSameContent(previous.copy(actions = listOf("translate"))))
        assertFalse(previous.hasSameContent(previous.copy(size = 18.0)))
        assertFalse(previous.hasSameContent(previous.copy(tap = false)))
    }

    @Test
    fun codeRevisionAloneDoesNotChangeRenderContent() {
        val previous = code(revision = 1)
        assertTrue(previous.hasSameContent(code(revision = 2)))
    }

    @Test
    fun codeHeaderWrapAndCopyStateRemainSignificant() {
        val previous = code()
        assertFalse(previous.hasSameContent(previous.copy(label = "dart")))
        assertFalse(previous.hasSameContent(previous.copy(wrap = true)))
        assertFalse(previous.hasSameContent(previous.copy(copied = true)))
        assertFalse(previous.hasSameContent(previous.copy(showHeader = false)))
        assertFalse(previous.hasSameContent(previous.copy(copyLabel = "Copied")))
    }

    @Test
    fun tableRevisionAloneDoesNotChangeRenderContent() {
        val previous = NativeMessageTableModel(
            body = body(revision = 1),
            grid = 0xFFD1D5DB.toInt(),
            widths = listOf(100.0),
            aligns = listOf("start"),
            rows = listOf(NativeTableRow(false, 0xFFFFFFFF.toInt(), listOf(NativeMessageRun("cell", emptyList(), emptyList())))),
        )
        val next = previous.copy(body = previous.body.copy(revision = 2))
        assertTrue(previous.hasSameContent(next))
        assertFalse(previous.hasSameContent(next.copy(rows = listOf(
            NativeTableRow(false, 0xFFFFFFFF.toInt(), listOf(NativeMessageRun("changed", emptyList(), emptyList()))),
        ))))
    }
}
