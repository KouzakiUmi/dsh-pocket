package io.github.kouzakiumi.dsh_pocket.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMarkdownParserTest {
    @Test fun actionCardFencesOnlyExposeTheTwoPlainLabels() {
        val example = """{"title":" T ","brief":"B","details":{"secret":"private"},"action":"create"}"""
        assertEquals(" T \nB", actionCardFenceSummary(example))
        assertEquals(null, actionCardFenceSummary(example.replace("\"create\"", "true")))
        assertEquals(null, actionCardFenceSummary(example.replace(" T ", " ")))
        assertEquals(null, actionCardFenceSummary(example.replace("details", "missing")))
        assertEquals(null, actionCardFenceSummary(example.dropLast(1)))
        assertEquals(null, actionCardFenceSummary(example.padEnd(32769)))
    }

    @Test fun pipeTablesKeepDefaultHeaderAndUseOnlyTheRequestedAlternatingFill() {
        val ink = androidx.compose.ui.graphics.Color.Black
        val header = androidx.compose.ui.graphics.Color.LightGray
        val clear = androidx.compose.ui.graphics.Color.Transparent
        assertEquals(TableTintFills(header, clear), ChatTableTint.Follow.fills(header, ink, false, false))
        assertEquals(TableTintFills(clear, clear), ChatTableTint.None.fills(header, ink, true, true))
        assertEquals(TableTintFills(header, ink.copy(alpha = .05f)), ChatTableTint.Fill.fills(header, ink, false, false))
        assertEquals(TableTintFills(ink.copy(alpha = .10f), ink.copy(alpha = .06f)),
            ChatTableTint.Fill.fills(header, ink, true, true))
        assertEquals(0, ChatMarkdownParser.MAX_ROWS_PER_TABLE_BAND % 2)
    }

    @Test fun miniAppUsesTheOriginalStorageNamespaceAndBlocksLocalNavigations() {
        val origin = miniAppOrigin("abc")
        assertEquals("https://a9993e364706816a.app.dsh-go.invalid/", origin.toString())
        assertEquals(AppNavigation.Stay, miniAppNavigation(origin, origin.toString() + "#step2"))
        assertEquals(AppNavigation.Confirm, miniAppNavigation(origin, "https://example.org/docs"))
        for (target in listOf("http://example.org", "https://127.0.0.1", "https://127.1", "https://10.0.0.1/",
            "https://local.test.local.", "https://[::1]/", "https://localhost", "file:///sdcard/", "content://app",
            "https://name@example.org", "https://192.168.0.2/", origin.toString() + "other")) {
            assertEquals(target, AppNavigation.Block, miniAppNavigation(origin, target))
        }
    }

    @Test fun appFenceHonoursUtf8BudgetThemeTitleAndEarlyGuards() {
        val raw = "<script>let title = '<h1>ignored</h1>';</script><h2>A &amp; <b>B</b></h2>"
        assertEquals("A & B", miniAppTitle(raw))
        assertEquals("Chosen", miniAppTitle(raw + "<title>Chosen</title>"))
        val doc = miniAppDocument(raw, "token", "css", false)
        assertTrue(doc.indexOf(APP_POLICY) in 0 until doc.indexOf(raw))
        assertTrue(doc.contains("dshapp:token:") && doc.contains("Q=false"))
        assertTrue(doc.endsWith(raw))
        assertTrue(runCatching { miniAppDocument("测".repeat(45000), "token", "css", false) }.isFailure)
        assertEquals(401, miniAppError("bad".repeat(500))!!.length)
    }

    @Test fun workspaceImagesNeedAnOwnerAndNeverResolveWebOrCodeExamples() {
        val text = "Before ![portrait](img/a.png) after\n\n> ![two](<dir/photo 2.jpg>)\n\n" +
            "![web](https://example.com/secret.png)\n\n~~~md\n![example](skip.png)\n~~~"
        val blocks = ChatMarkdownParser.parse(text).blocks
        assertTrue(markdownWorkspacePictures(blocks, null).files.isEmpty())
        assertTrue(markdownPictures(blocks).isEmpty())
        val resolved = mutableListOf<String>()
        val display = markdownWorkspacePictures(blocks) { path ->
            resolved += path
            ChatPictureSource(path) { error("Resolution must not read files") }
        }
        assertEquals(listOf("img/a.png", "dir/photo 2.jpg"), resolved)
        assertEquals(resolved, markdownPictures(display.blocks, display.files).map { it.url })
        assertEquals(2, display.blocks.filterIsInstance<MarkdownBlock.Paragraph>().size)
    }

    @Test fun codeFencesPreserveLeadingBlankLinesAndDiffHeadersUseTheRightInk() {
        val code = ChatMarkdownParser.parse("~~~patch\n\n+++ file\n+added\n\n~~~").blocks.single() as MarkdownBlock.CodeBlock
        assertEquals("\n+++ file\n+added\n", code.code)
        assertEquals(CodeDiffLine.Meta, codeDiffLine("+++ file"))
        assertEquals(CodeDiffLine.Meta, codeDiffLine("--- file"))
        assertEquals(CodeDiffLine.Meta, codeDiffLine("diff a b"))
        assertEquals(CodeDiffLine.Hunk, codeDiffLine("@@ -3 +2 @@"))
        assertEquals(CodeDiffLine.Add, codeDiffLine("+added"))
        assertEquals(CodeDiffLine.Delete, codeDiffLine("-deleted"))
        assertEquals(CodeDiffLine.Context, codeDiffLine(""))
        assertEquals(MarkdownBlock.ThematicBreak, ChatMarkdownParser.parse("- ".repeat(9000)).blocks.single())
        assertFalse(ChatMarkdownParser.parse("* - *").blocks.first() is MarkdownBlock.ThematicBreak)
    }

    @Test fun galleryUsesOnlyInlineRasterBlocksInOrderAndNeverIncludesWebOrWorkspaceTargets() {
        val first = MarkdownBlock.Image("First", "data:image/png;base64,dGVzdA==", true)
        val second = first.copy(alt = "Same data, another position")
        val rows = listOf(first, first.copy(url = "https://example.com/remote.png"),
            first.copy(url = "workspace.png"), first.copy(url = "data:image/svg+xml;base64,dGVzdA=="),
            MarkdownBlock.BlockQuote(listOf(second)), first.copy(safe = false))
        assertEquals(listOf(first, second), markdownPictures(rows))
    }


    @Test
    fun parsesHeadingsListsTasksQuotesAndThematicBreak() {
        val md = """
            # Title
            ## Subtitle

            Paragraph with **bold**, *italic*, ~~strike~~ and `inline code`.

            - [x] Done
            - [ ] Pending
            - Plain

            1. First
            2. Second

            > Quoted text

            ---
        """.trimIndent()

        val parsed = ChatMarkdownParser.parse(md)
        assertFalse(parsed.truncated)
        assertTrue(parsed.blocks[0] is MarkdownBlock.Heading)
        assertEquals(1, (parsed.blocks[0] as MarkdownBlock.Heading).level)
        assertEquals(2, (parsed.blocks[1] as MarkdownBlock.Heading).level)
        assertTrue(parsed.blocks[2] is MarkdownBlock.Paragraph)

        val unordered = parsed.blocks[3] as MarkdownBlock.ListBlock
        assertFalse(unordered.ordered)
        assertEquals(true, unordered.items[0].checked)
        assertEquals(false, unordered.items[1].checked)
        assertEquals(null, unordered.items[2].checked)

        val ordered = parsed.blocks[4] as MarkdownBlock.ListBlock
        assertTrue(ordered.ordered)
        assertEquals("1.", ordered.items[0].marker)
        assertEquals("2.", ordered.items[1].marker)

        assertTrue(parsed.blocks[5] is MarkdownBlock.BlockQuote)
        assertEquals(MarkdownBlock.ThematicBreak, parsed.blocks[6])
    }

    @Test
    fun fencesProtectRawSyntaxAndHandleUnclosedStreamingBlocks() {
        val md = """
            ```kotlin
            # Not a heading
            val x = "$5 and $10"
            ```

            ~~~python
            print("streaming")
        """.trimIndent()

        val blocks = ChatMarkdownParser.parse(md).blocks
        assertEquals(2, blocks.size)
        val first = blocks[0] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", first.language)
        assertTrue(first.closed)
        assertTrue(first.code.contains("# Not a heading"))

        val second = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("python", second.language)
        assertFalse(second.closed)
        assertEquals("print(\"streaming\")", second.code)
    }

    @Test
    fun parsesAlertsAndLeavesUnknownTagsAsBlockQuotes() {
        val md = """
            > [!WARNING]
            > Watch out for edge cases.

            > [!UNKNOWN]
            > Just a quote.
        """.trimIndent()

        val blocks = ChatMarkdownParser.parse(md).blocks
        val alert = blocks[0] as MarkdownBlock.Alert
        assertEquals(MarkdownAlertKind.WARNING, alert.kind)
        assertEquals(1, alert.blocks.size)
        assertTrue(blocks[1] is MarkdownBlock.BlockQuote)
    }

    @Test
    fun splitsLargeTablesIntoSynchronizedBandsWithSameGroupId() {
        val header = "| Col A | Col B |\n| :--- | ---: |"
        val rows = (1..45).joinToString("\n") { "| r$it | $it |" }
        val blocks = ChatMarkdownParser.parse("$header\n$rows").blocks.filterIsInstance<MarkdownBlock.Table>()

        assertEquals(3, blocks.size)
        assertEquals(blocks[0].groupId, blocks[1].groupId)
        assertEquals(blocks[1].groupId, blocks[2].groupId)
        assertTrue(blocks[0].showHeader)
        assertFalse(blocks[1].showHeader)
        assertFalse(blocks[2].showHeader)
        assertEquals(listOf(TableAlign.START, TableAlign.END), blocks[0].alignments)
        assertEquals(20, blocks[0].rows.size)
        assertEquals(20, blocks[1].rows.size)
        assertEquals(5, blocks[2].rows.size)
    }

    @Test
    fun distinguishesCurrencyFromMathAndFormatsLatex() {
        val currency = ChatMarkdownParser.parseInlines("It costs \$5 and \$10 today.")
        assertTrue(currency.all { it is MarkdownInline.Text })

        val inlineMath = ChatMarkdownParser.parseInlines("Solve \$x^2 + 1 = 0\$ and \\(\\alpha + \\beta\\).")
        val maths = inlineMath.filterIsInstance<MarkdownInline.InlineMath>()
        assertEquals(2, maths.size)
        assertEquals("x^2 + 1 = 0", maths[0].tex)
        assertEquals("\\alpha + \\beta", maths[1].tex)

        val displayBlocks = ChatMarkdownParser.parse("$$\n\\frac{a}{b} + \\sqrt{x}\n$$").blocks
        val math = displayBlocks.single() as MarkdownBlock.DisplayMath
        assertEquals("\\frac{a}{b} + \\sqrt{x}", math.tex)
        assertEquals("(a)/(b) + √(x)", ChatMarkdownMath.formatReadable(math.tex))
        assertTrue(ChatMarkdownMath.parseDisplay(math.tex).any { it is MathNode.Fraction })
        assertTrue(ChatMarkdownMath.parseDisplay(math.tex).any { it is MathNode.Sqrt })
    }

    @Test
    fun enforcesStrictLinkAndImageAllowlists() {
        assertTrue(ChatMarkdownParser.isSafeLinkUrl("https://example.com/path"))
        assertTrue(ChatMarkdownParser.isSafeLinkUrl("http://example.com"))
        assertTrue(ChatMarkdownParser.isSafeLinkUrl("mailto:user@example.com"))
        assertTrue(ChatMarkdownParser.isSafeLinkUrl("/relative/doc.md"))
        assertFalse(ChatMarkdownParser.isSafeLinkUrl("javascript:alert(1)"))
        assertFalse(ChatMarkdownParser.isSafeLinkUrl("vbscript:msgbox(1)"))
        assertFalse(ChatMarkdownParser.isSafeLinkUrl("file:///etc/passwd"))
        assertFalse(ChatMarkdownParser.isSafeLinkUrl("data:text/html,<script>"))
        assertFalse(ChatMarkdownParser.isSafeLinkUrl("//evil.example/x"))

        assertTrue(ChatMarkdownParser.isSafeImageUrl("https://example.com/a.png"))
        assertTrue(ChatMarkdownParser.isSafeImageUrl("data:image/png;base64,AQID"))
        assertFalse(ChatMarkdownParser.isSafeImageUrl("data:image/svg+xml;base64,PHN2Zz4="))
        assertFalse(ChatMarkdownParser.isSafeImageUrl("javascript:alert(1)"))
        for (path in listOf(
            "file:///data/private.png", "content://media/42", "/sdcard/photo.png", "photo.png", "../secret.png",
            "//example.org/photo.png", "https:///photo.png", "https://name@example.org/photo.png",
        )) assertFalse(path, ChatMarkdownParser.isSafeImageUrl(path))

        val inline = ChatMarkdownParser.parseInlines("![](https://example.com/a.png)").single() as MarkdownInline.Link
        assertEquals(listOf(MarkdownInline.Text(inline.url)), inline.label)

        val inlines = ChatMarkdownParser.parseInlines("[ok](https://ok.test) [bad](javascript:alert(1))")
        val links = inlines.filterIsInstance<MarkdownInline.Link>()
        assertTrue(links[0].safe)
        assertFalse(links[1].safe)

        val blocks = ChatMarkdownParser.parse("![bad](data:image/svg+xml;base64,AA==)").blocks
        val img = blocks.single() as MarkdownBlock.Image
        assertFalse(img.safe)
    }

    @Test
    fun chunksLongTextWithoutSplittingSurrogatePairsAndCapsNesting() {
        val emoji = "\uD83D\uDE00"
        val long = emoji.repeat(ChatMarkdownParser.MAX_CHUNK_CHARS)
        val chunks = ChatMarkdownParser.splitSafeChunks(long, maxChunkChars = 101)
        assertEquals(long, chunks.joinToString(""))
        for (chunk in chunks) {
            assertFalse("Chunk ended on high surrogate", Character.isHighSurrogate(chunk.last()))
            assertFalse("Chunk started on low surrogate", Character.isLowSurrogate(chunk.first()))
        }

        val deeplyNested = "*".repeat(60) + "deep" + "*".repeat(60)
        val inlines = ChatMarkdownParser.parseInlines(deeplyNested)
        assertTrue(inlines.isNotEmpty())

        val oversized = "a".repeat(ChatMarkdownParser.MAX_INPUT_CHARS + 500)
        val parsed = ChatMarkdownParser.parse(oversized)
        assertTrue(parsed.truncated)
    }
}
