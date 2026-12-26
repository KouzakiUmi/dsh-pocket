package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionArtifactInput.*
import org.junit.Assert.*
import org.junit.Test

class SessionArtifactsLogicTest {
    @Test fun lateDeclarationsOverrideGeneratedFilesWithoutLosingOrderOrRepeatsInOtherTurns() {
        val groups = sessionArtifacts(listOf(
            Start(1),
            Call(1, 2, "write", "write", "{}"),
            Result(1, "write", 2, "create", "/work/other.pdf", ""),
            Presented(1, listOf(File("/work/report.pdf", "draft"), File("notes.md", " "))),
            End(1, 5),
            Start(2),
            Presented(2, listOf(File("report.pdf", null))),
            End(2, 8),
            Presented(1, listOf(File("./report.pdf", " final "), File("out/chart.png", null))),
        ), "/work")
        assertEquals(listOf(8, 5), groups.map { it.endSeq })
        assertTrue(groups.all { it.delivered })
        assertEquals(listOf("report.pdf", "notes.md", "out/chart.png"), groups.last().files.map { it.path })
        assertEquals("final", groups.last().files.first().description)
        assertNull(groups.last().files[1].description)
        assertEquals(3, groups.uniqueCount())
    }

    @Test fun runningPartialAndOutOfScopeDeclarationsDoNotLeakFallbackFiles() {
        val groups = sessionArtifacts(listOf(
            Presented(1, listOf(File("partial.pdf", null))),
            End(1, 2),
            Start(2),
            Call(2, 4, "write", "write", "{}"),
            Result(2, "write", 4, "create", "/work/written.pdf", ""),
            Presented(2, listOf(File("/work-other/report.pdf", null))),
            End(2, 7),
            Start(3),
            Presented(3, listOf(File("running.pdf", null))),
        ), "/work")
        assertTrue(groups.isEmpty())
    }

    @Test fun onlyCreatedFilesAndToolNamedLinksFromTheLastReplyCount() {
        val groups = sessionArtifacts(listOf(
            Start(1),
            Call(1, 2, "write", "write", "{malformed"),
            Result(1, "write", 2, "create", "/work/report.PDF", ""),
            Call(1, 4, "edit", "str_replace_editor", """{"command":"create","path":"site/index.html"}"""),
            Result(1, "edit", null, null, null, ""),
            Call(1, 6, "update", "write", """{"path":"existing.png"}"""),
            Result(1, "update", 6, "update", "/work/existing.png", ""),
            Call(1, 8, "reuse", "write", """{"path":"old.pdf"}"""),
            Result(1, "reuse", 6, "create", "/work/old.pdf", ""),
            Call(1, 10, "shell", "bash", "build draft.png and fig.png"),
            Result(1, "shell", 10, null, null, "saved Q3 report.xlsx"),
            Reply(1, "[first](draft.png)"),
            Reply(1, "![chart](fig.png) [final](<out/Q3 report.xlsx>) [unknown](made-up.pdf)"),
            End(1, 14),
        ), "/work")
        assertFalse(groups.single().delivered)
        assertEquals(listOf("report.PDF", "site/index.html", "fig.png", "out/Q3 report.xlsx"),
            groups.single().files.map { it.path })
    }

    @Test fun markdownSkipsCodeRemoteSchemesAndEscapesAndDecodesOnce() {
        val reply = """
            `[example](ignored.pdf)` [local](file:///work/a%20b.pdf#page=2)
            [literal](one%2520two.png) [query](x.csv?source=chart)
            ~~~md
            [skip](example.pdf)
            ~~~
            [remote](https://example.org/a.pdf) [host](file://other/work/file)
            [escape](%2e%2e/passwd) [scheme](file%3A%2F%2F%2Fwork%2Ff.pdf)
            ```
            [unclosed](ignore.png)
        """.trimIndent()
        assertEquals(listOf("a b.pdf", "one%20two.png", "x.csv"), artifactLinks(reply, "/work").toList())
        assertEquals(setOf("x%20y.pdf", "x y.pdf"),
            artifactLinks("[a](<C:/Work/x%20y.pdf>) [b](C:/Work/x%20y.pdf)", """C:\Work"""))
    }

    @Test fun workspaceScopeAndCopyPathStayBoundToTheSameRoot() {
        assertEquals("out/r.pdf", sessionArtifactPath("/work/dir/../out/r.pdf", "/work/"))
        assertEquals("out/r.pdf", sessionArtifactPath("""D:\work\out\r.pdf""", "D:/work"))
        assertEquals("""D:\work\out\r.pdf""", artifactCopyPath("out/r.pdf", """D:\work"""))
        assertEquals("/work/report.pdf", artifactCopyPath("report.pdf", "/work"))
        assertEquals("report.pdf", artifactCopyPath("report.pdf", null))
        for (path in listOf("../r.pdf", "/work/../r.pdf", "/worker/r.pdf", "D:/work/r.pdf", "//share/r.pdf",
            "https://host/r.pdf", "~/r.pdf", "a/../../r.pdf", "dir\\r.pdf", "file://remote/work/a.pdf")) {
            assertNull(path, sessionArtifactPath(path, "/work"))
        }
        assertNull(sessionArtifactPath("/work/r.pdf", null))
        assertNull(sessionArtifactPath("C:/work/r.pdf", "D:/work"))
        assertNull(sessionArtifactPath("D:/work/../../r.pdf", "D:/work"))
    }

    @Test fun generatedOutputsExcludeCodeNotesAndHiddenFiles() {
        for (path in listOf("a.jpg", "s.csv", "p.pptx", "doc.docx", "a.7z", "v.mov", "m.mid", "c.ics", "c.vcf")) {
            assertTrue(path, SessionArtifact(path).generated)
        }
        for (path in listOf("README.md", "notes.txt", "debug.log", "config.toml", ".pdf", "app.kt", "data.json")) {
            assertFalse(path, SessionArtifact(path).generated)
        }
    }
}
