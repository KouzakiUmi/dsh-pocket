package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeSyntaxColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMarkdownHighlightTest {

    @Test fun numberingStartsAtTheReadOffsetAndKeepsBlankLinesAndSyntaxColours() {
        val source = highlightCode("val x = 1\n\nval y = 2", "kotlin", null, false)
        val shown = numberedCode(source, 9, Color.Gray)
        assertEquals(" 9  val x = 1\n10  \n11  val y = 2", shown.text)
        assertEquals(Color.Gray, colorAt(shown, 1))
        assertEquals(colorAt(source, 0), colorAt(shown, 4))
        assertEquals(colorAt(source, 0), colorAt(shown, shown.text.lastIndexOf("val")))
        assertEquals("val x = 1\n\nval y = 2", source.text)
    }

    private fun colorAt(span: AnnotatedString, index: Int): Color? =
        span.spanStyles.lastOrNull { it.start <= index && index < it.end }?.item?.color

    private fun fontStyleAt(span: AnnotatedString, index: Int): FontStyle? =
        span.spanStyles.lastOrNull { it.start <= index && index < it.end }?.item?.fontStyle

    private fun hasSpanAt(span: AnnotatedString, index: Int): Boolean =
        span.spanStyles.any { it.start <= index && index < it.end }

    @Test fun defaultThemeColorsCodeEvenWithoutThemePackSyntax() {
        val code = "final x = 42; // note"
        val span = highlightCode(code, "dart", syntax = null, dark = false)
        val keywordColor = Color(0xFF6A499B)
        assertEquals(keywordColor, colorAt(span, code.indexOf("final")))
        assertEquals(Color(0xFF90561A), colorAt(span, code.indexOf("42")))
        assertEquals(Color(0xFF636975), colorAt(span, code.indexOf("note")))
        assertEquals(FontStyle.Italic, fontStyleAt(span, code.indexOf("note")))
        assertEquals(null, colorAt(span, code.indexOf("x")))
    }

    @Test fun keywordsAndTypesAreLanguageSpecific() {
        val keywordColor = Color(0xFF6A499B)
        val typeColor = Color(0xFF006E77)
        val functionColor = Color(0xFF2C5CA3)

        val dart = highlightCode("fun final()", "dart", null, false)
        // `fun` is a Kotlin keyword, not Dart; `final` is Dart's keyword.
        assertEquals(null, colorAt(dart, 0))
        assertEquals(keywordColor, colorAt(dart, dart.text.indexOf("final")))

        val kotlin = highlightCode("fun greet(name: String): Int = 0", "kotlin", null, false)
        assertEquals(keywordColor, colorAt(kotlin, 0))
        assertEquals(functionColor, colorAt(kotlin, 4))
        assertEquals(typeColor, colorAt(kotlin, kotlin.text.indexOf("String")))
        assertEquals(typeColor, colorAt(kotlin, kotlin.text.indexOf("Int")))

        val ts = highlightCode("interface Props { count: number }", "ts", null, false)
        assertEquals(keywordColor, colorAt(ts, 0))
        assertEquals(typeColor, colorAt(ts, ts.text.indexOf("number")))

        val js = highlightCode("interface Props", "js", null, false)
        assertEquals(null, colorAt(js, 0))

        val python = highlightCode("def run(x):\n    return None", "py", null, false)
        assertEquals(keywordColor, colorAt(python, 0))
        assertEquals(keywordColor, colorAt(python, python.text.indexOf("return")))
        assertEquals(Color(0xFF90561A), colorAt(python, python.text.indexOf("None")))
        assertEquals(functionColor, colorAt(python, python.text.indexOf("run")))
    }

    @Test fun jsonKeysStringsNumbersAndLiteralsUseJsonRoles() {
        val code = """{"name": "bob", "ok": true, "n": -42, "url": "https://a.com", "nil": null}"""
        val span = highlightCode(code, "json", null, false)
        val attrColor = Color(0xFF97464F)
        val stringColor = Color(0xFF336F43)
        assertEquals(attrColor, colorAt(span, code.indexOf("\"name\"")))
        assertEquals(stringColor, colorAt(span, code.indexOf("\"bob\"")))
        assertEquals(Color(0xFF90561A), colorAt(span, code.indexOf("true")))
        assertEquals(Color(0xFF90561A), colorAt(span, code.indexOf("-42")))
        assertEquals(stringColor, colorAt(span, code.indexOf("https://")))
        assertEquals(attrColor, colorAt(span, code.indexOf("\"nil\"")))
        assertEquals(Color(0xFF90561A), colorAt(span, code.indexOf("null")))
    }

    @Test fun pythonTripleStringsAndShellInlineCommentsKeepBoundaries() {
        val pySource = "s = \"\"\"\nif x: pass\n\"\"\"\nif y: pass"
        val pySpan = highlightCode(pySource, "python", null, false)
        val keywordColor = Color(0xFF6A499B)
        val stringColor = Color(0xFF336F43)
        assertEquals(stringColor, colorAt(pySpan, pySource.indexOf("if x")))
        assertEquals(keywordColor, colorAt(pySpan, pySource.lastIndexOf("if y")))
        assertEquals(null, fontStyleAt(pySpan, pySource.indexOf("if x")))

        val inlinePy = highlightCode("x = 1  # trailing", "python", null, false)
        assertEquals(FontStyle.Italic, fontStyleAt(inlinePy, inlinePy.text.indexOf("#")))
        assertEquals(Color(0xFF636975), colorAt(inlinePy, inlinePy.text.indexOf("#")))

        val sh = "if [ -n \"\$X\" ]; then export Y=1; fi # done\necho http://a#frag"
        val shSpan = highlightCode(sh, "sh", null, false)
        assertEquals(keywordColor, colorAt(shSpan, sh.indexOf("if")))
        assertEquals(keywordColor, colorAt(shSpan, sh.indexOf("then")))
        assertEquals(keywordColor, colorAt(shSpan, sh.indexOf("fi")))
        assertEquals(stringColor, colorAt(shSpan, sh.indexOf("\"")))
        assertEquals(Color(0xFF636975), colorAt(shSpan, sh.indexOf("# done")))
        assertNotEquals(Color(0xFF636975), colorAt(shSpan, sh.indexOf("#frag")))
    }

    @Test fun packSyntaxOverridesNamedRolesAndPreservesItalicsAndDefaults() {
        val syntax = ThemeSyntaxColors(keyword = Color(0xFF112233))
        val code = "val a = \"s\"; true // c"
        val span = highlightCode(code, "kotlin", syntax, false)
        assertEquals(Color(0xFF112233), colorAt(span, 0))
        assertEquals(Color(0xFF112233), colorAt(span, code.indexOf("true")))
        // Unnamed roles keep Mist defaults rather than falling back to plain text.
        assertEquals(Color(0xFF336F43), colorAt(span, code.indexOf("\"s\"")))
        assertEquals(FontStyle.Italic, fontStyleAt(span, code.indexOf("//")))
    }

    @Test fun unknownLanguageIsPlainAndPathExtensionsNormalize() {
        assertNull(normalizeCodeLanguage(null))
        assertNull(normalizeCodeLanguage(""))
        assertNull(normalizeCodeLanguage("cobol-74"))
        assertTrue(highlightCode("val x = 1", "made-up-lang", null, false).spanStyles.isEmpty())
        assertEquals("kotlin", normalizeCodeLanguage(" KT "))
        assertEquals("typescript", normalizeCodeLanguage("TSX"))
        assertEquals("python", normalizeCodeLanguage("py"))
        assertEquals("bash", normalizeCodeLanguage("zsh"))
        assertEquals("kotlin", languageForCodePath("src/main/kotlin/Foo.kt"))
        assertEquals("typescript", languageForCodePath("web/a.ts"))
        assertNull(languageForCodePath("Makefile"))
    }

    @Test fun builtinPalettesReachAllSixCodeRolesInBothBrightnesses() {
        val source = "fun greet(n: Int = 1) = \"hello\" // test"
        val stream = CodeStreamHighlight()
        for (pack in ThemePack.BUILT_INS) for (dark in listOf(false, true)) {
            val colors = if (dark) pack.palette.dark else pack.palette.light
            val syntax = DshThemeStyle.build(pack, dark).syntax
            val shown = stream.render(source, "kt", syntax, dark, closed = false, nowMs = 100L)
            for ((token, expected) in mapOf(
                "fun" to colors.syntaxKeyword, "greet" to colors.syntaxFunction, "Int" to colors.syntaxType,
                "1" to colors.syntaxNumber, "hello" to colors.syntaxString, "//" to colors.syntaxComment,
            )) assertEquals(Color(checkNotNull(expected)), colorAt(shown, source.indexOf(token)))
        }
    }

    @Test fun configurationAndScriptFencesIncludeKeysCommandsAndAliases() {
        assertEquals("kotlin", normalizeCodeLanguage("{.kt}"))
        assertEquals("csharp", normalizeCodeLanguage("language-c#"))
        assertEquals("powershell", languageForCodePath("C:\\src\\test.ps1:18:2"))
        assertEquals("dockerfile", languageForCodePath("build/Dockerfile.dev"))
        assertEquals("yaml", languageForCodePath("file:///ci/test.yml?raw=1#L1"))
        for ((lang, code) in mapOf(
            "yml" to "runs-on: ubuntu", "toml" to "build-name = 'dev'", "css" to "font-size: 12px",
        )) assertEquals(Color(0xFF97464F), colorAt(highlightCode(code, lang), 0))
        val xml = highlightCode("<view android:id=\"a\" />", "html")
        assertEquals(Color(0xFF6A499B), colorAt(xml, 1))
        assertEquals(Color(0xFF97464F), colorAt(xml, 6))
        assertEquals(Color(0xFF2C5CA3), colorAt(highlightCode("Get-Item .", "pwsh"), 0))
        for ((lang, token) in mapOf("docker" to "FROM", "cs" to "using", "swift" to "func", "lua" to "local")) {
            assertEquals(Color(0xFF6A499B), colorAt(highlightCode(token, lang), 0))
        }
    }

    @Test fun denseCodeAndLargeLinesCannotStripColourFromAdjacentRows() {
        val dense = ("val name = \"" + "a".repeat(300) + "\"\r\n").repeat(90)
        val parts = codeChunks(dense)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= CODE_HIGHLIGHT_MAX_CHARS })
        assertEquals(dense, parts.joinToString(""))
        val source = dense + "b".repeat(CODE_HIGHLIGHT_MAX_CHARS + 1) + "\nval end = 1"
        val shown = highlightCode(source, "kotlin")
        assertEquals(source, shown.text)
        assertTrue(hasSpanAt(shown, 0))
        assertTrue(hasSpanAt(shown, dense.lastIndexOf("val")))
        assertTrue(hasSpanAt(shown, source.lastIndex))
    }

    @Test fun oversizedSingleChunkFallsBackToPlainWithoutLosingText() {
        val bigLine = "val value = 1; ".repeat(1_600) // > 20_000 chars, still one line
        assertTrue(bigLine.length > CODE_HIGHLIGHT_MAX_CHARS)
        val span = highlightCode(bigLine, "kotlin", null, false)
        assertEquals(bigLine, span.text)
        assertTrue(span.spanStyles.isEmpty())
    }

    // Ported from Flutter app/test/chat/code_chunk_test.dart.
    @Test fun largeCodeKeepsColorsThroughTailAndReusesCompletedChunks() {
        val code = (0 until 700).joinToString("\n") { i ->
            if (i % 205 == 204) "" else "final value$i = \"a reasonably long string value\";"
        }
        assertTrue(code.length > 30_000)
        highlightCode(code, "dart", null, false)
        val blocks = highlightCodeChunks(code, "dart", null, false)
        assertTrue(blocks.size > 1)
        assertTrue(blocks.last().spanStyles.isNotEmpty())
        val next = highlightCodeChunks("$code\nfinal tail = 42;", "dart", null, false)
        for (i in 0 until blocks.size - 1) {
            assertSame(blocks[i], next[i])
        }
        assertEquals(code, codeChunks(code).joinToString(""))
    }

    @Test fun preferredCutsDoNotBreakBlockCommentsOrTripleQuotedStrings() {
        for ((open, close) in listOf("/*" to "*/", "\"\"\"" to "\"\"\"")) {
            val prefix = List(190) { "final x = 1;\n" }.joinToString("")
            val body = "$open\n${List(20) { "inside\n" }.joinToString("")}topLevelInside\n$close\n\n"
            val source = "${prefix}${body}final outside = 2;\n"
            val chunks = codeChunks(source)
            assertTrue(chunks.first().contains("topLevelInside\n$close"))
            assertEquals(source, chunks.joinToString(""))
        }
    }

    @Test fun shortCodeStaysOneSpanAndCompleteResultIsCached() {
        val code = "final answer = 42;"
        assertEquals(listOf(code), codeChunks(code))
        assertSame(highlightCode(code, "dart", null, true), highlightCode(code, "dart", null, true))
    }

    @Test fun streamingCooldownKeepsHighlightedPrefixAndAppendsPlainTail() {
        val stream = CodeStreamHighlight(cooldownMs = 250L)
        val t0 = 10_000L
        val s1 = stream.render("val a = 1", "kotlin", null, false, closed = false, nowMs = t0)
        assertEquals(Color(0xFF6A499B), colorAt(s1, 0))
        assertEquals(0L, stream.remainingCooldownMs(t0))

        // First growth highlights and arms a 250ms cooldown from this highlight.
        val t1 = t0 + 50L
        stream.render("val a = 12", "kotlin", null, false, closed = false, nowMs = t1)
        assertEquals(250L, stream.remainingCooldownMs(t1))

        // Subsequent growth during cooldown renders the appended tail plain, not half-highlighted.
        val t2 = t0 + 100L
        val s3 = stream.render("val a = 123", "kotlin", null, false, closed = false, nowMs = t2)
        assertEquals("val a = 123", s3.text)
        assertEquals(Color(0xFF6A499B), colorAt(s3, 0))
        assertFalse(hasSpanAt(s3, s3.text.lastIndex))
        assertSame(s3, stream.render(s3.text, "kotlin", null, false, closed = false, nowMs = t2 + 1))
        assertEquals(200L, stream.remainingCooldownMs(t2))
        assertFalse(stream.flushDue(t0 + 250L))

        // Cooldown expiry re-highlights the full current code and leaves no pending timer.
        val expiry = t0 + 300L
        assertTrue(stream.flushDue(expiry))
        val settled = stream.shown
        assertEquals("val a = 123", settled.text)
        assertEquals(Color(0xFF90561A), colorAt(settled, settled.text.lastIndex))
        assertEquals(0L, stream.remainingCooldownMs(expiry))

        // Resyncing back to the highlighted code drops any plain tail.
        stream.render("val a = 12", "kotlin", null, false, closed = false, nowMs = expiry + 10L)
        stream.render("val a = 12", "kotlin", null, false, closed = false, nowMs = expiry + 20L)
        assertEquals("val a = 12", stream.shown.text)
        assertEquals("val a = 12".length, stream.shown.length)
    }

    @Test fun closingFenceDuringCooldownHighlightsImmediately() {
        val stream = CodeStreamHighlight(cooldownMs = 250L)
        stream.render("val a = 1", "kotlin", null, false, closed = false, nowMs = 1_000L)
        stream.render("val a = 12", "kotlin", null, false, closed = false, nowMs = 1_100L)
        stream.render("val a = 123", "kotlin", null, false, closed = false, nowMs = 1_150L)
        assertFalse(hasSpanAt(stream.shown, 10))
        assertTrue(hasSpanAt(stream.shown, 9))

        val closed = stream.render("val a = 123", "kotlin", null, false, closed = true, nowMs = 1_160L)
        assertEquals(Color(0xFF90561A), colorAt(closed, closed.text.lastIndex))
        assertEquals(0L, stream.remainingCooldownMs(1_160L))
    }
}
