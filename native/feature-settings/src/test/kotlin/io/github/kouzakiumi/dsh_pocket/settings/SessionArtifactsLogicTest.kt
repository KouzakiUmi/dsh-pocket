package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionArtifactInput.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileClient
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlin.time.Duration
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.*
import org.junit.Test

class SessionArtifactsLogicTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun onlyTheLivePhoneOutputIsAlreadyInDownloadsButNotItsFrozenTurnImage() {
        val dir = "/sdcard/Download/DSH-Go"
        val phone = PhoneArtifact("$dir/draft.pdf", 123, 12)
        assertTrue(SessionArtifact(phone.path, phone = phone).alreadyDownloaded(null))
        val image = phone.copy(path = "$dir/draft.png")
        assertFalse(SessionArtifact(image.path, phone = image).alreadyDownloaded(null))
        assertTrue(SessionArtifact("report.txt").alreadyDownloaded(dir))
        assertFalse(SessionArtifact("report.txt").alreadyDownloaded("/sdcard/Download-other"))
        assertFalse(SessionArtifact("report.txt").alreadyDownloaded("/home/owner"))
    }


    @Test fun replyImageLinksStayUnderTheSessionRootAndNeverOpenUrlsOrContentProviders() {
        val cwd = "/home/me/work"
        assertEquals("pic/one two.png", workspaceReplyImagePath("./pic/one%20two.png", cwd))
        assertEquals("pic/one two.png", workspaceReplyImagePath("<$cwd/pic/one two.png>", cwd))
        assertEquals("a/b.jpg", workspaceReplyImagePath("C:\\work\\a\\b.jpg", "C:\\work"))
        assertEquals("x.webp", workspaceReplyImagePath("x.webp", null))
        for (path in listOf("/private/secret.png", "../a.png", "%2e%2e/a.png", "D:\\work\\a.png",
            "file://$cwd/in.png", "content://local/a.png", "//files/a.png", "https://host/a.png",
            "data:image/png;base64,abc", "a.svg", "a.html", "dir/x:ads.jpg", "a%00.png")) {
            assertNull(path, workspaceReplyImagePath(path, cwd))
        }
    }

    @Test fun replyGallerySharesTheFrozenTurnButCannotReuseItAfterLogout() = runBlocking {
        val calls = mutableListOf<String>()
        var allowed = true
        val host = object : DshCarrier {
            override val kind = "fixture"
            override fun allowsEndpoint(endpoint: String) = allowed
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No second subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals("room", args.getValue("workspaceFileScopeId").jsonPrimitive.content)
                assertEquals("photo.png", args.getValue("path").jsonPrimitive.content)
                calls += endpoint
                return DshRpcResult.Ok(when (endpoint) {
                    "workspaceFiles/stat" -> Json.parseToJsonElement("""{"version":"v","bytes":3}""")
                    "workspaceFiles/readBytes" -> Json.parseToJsonElement("""{"version":"v","eof":true,"data":"AAH/"}""")
                    else -> error(endpoint)
                })
            }
        }
        val reply = AssistantChatItem("a", "text", "", seq = 2, turn = 1)
        fun read(path: String, status: ToolStatus = ToolStatus.SUCCEEDED) =
            ToolChatItem("read", "read_image", "{}", status, seq = 1, meta = mapOf("path" to path))
        val tool = read("/work/photo.png")
        val pictures = workspaceReplyImages(WorkspaceFileClient(host, "room"), "room", "host", "/work",
            SessionImageSnapshots(temporary.newFolder("images"))) { it === reply || it === tool }
        assertNull(pictures.toolImage(read("/other/photo.png"), 1))
        assertNull(pictures.toolImage(read("/work/../other/photo.png"), 1))
        assertNull(pictures.toolImage(read("/work/report.txt"), 1))
        assertNull(pictures.toolImage(read("photo.png", ToolStatus.DENIED), 1))
        val toolImage = checkNotNull(pictures.toolImage(tool, 1))
        assertNull(pictures.resolve(AssistantChatItem("draft", "", "", streaming = true), "photo.png"))
        val picture = checkNotNull(pictures.resolve(reply, "/work/photo.png"))
        assertTrue(calls.isEmpty())
        assertArrayEquals(byteArrayOf(0, 1, -1), picture.load())
        assertArrayEquals(byteArrayOf(0, 1, -1), toolImage.load())
        val staleTool = checkNotNull(pictures.toolImage(read("/work/photo.png"), 1))
        assertTrue(runCatching { staleTool.load() }.exceptionOrNull() is CancellationException)
        assertArrayEquals(byteArrayOf(0, 1, -1), picture.load())
        assertEquals(3, calls.size)
        val other = checkNotNull(pictures.resolve(AssistantChatItem("a", "", "", seq = 2, turn = 1), "photo.png"))
        assertTrue(runCatching { other.load() }.exceptionOrNull() is CancellationException)
        allowed = false
        assertNull(pictures.resolve(reply, "photo.png"))
        assertNull(pictures.toolImage(tool, 1))
        assertTrue(runCatching { toolImage.load() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { picture.load() }.exceptionOrNull() is CancellationException)
        assertEquals(3, calls.size)
    }

    @Test fun outputsRequireBothGrantsAndStayWithinTwoDownloadTrees() = runBlocking {
        val root = temporary.newFolder("Download").canonicalFile
        val local = object : PermissionLocalHost {
            var enabled = false
            var granted = true
            override fun read() = PermissionDevice(enabled, granted, false)
            override fun canOpenAllFilesSettings() = false
            override fun setStorage(enabled: Boolean, current: () -> Boolean) = error("read-only")
            override fun clearLegacyOverride(current: () -> Boolean) = error("read-only")
            override fun repair(version: String, current: () -> Boolean) = error("read-only")
        }
        for (name in listOf("DSH-Go/out.txt", "DSH/a/b/image.jpg", "DSH/a/b/c/too-deep.png",
            "DSH-Go/.key", "DSH/.folder/missing.jpg", "elsewhere/report.pdf")) {
            root.resolve(name).apply { parentFile?.mkdirs(); writeText("ok") }
        }
        runCatching { Files.createSymbolicLink(root.resolve("DSH-Go/link").toPath(), root.resolve("elsewhere").toPath()) }
        assertTrue(phoneArtifacts(root, local) { true }.isEmpty())
        local.enabled = true
        local.granted = false
        assertTrue(phoneArtifacts(root, local) { true }.isEmpty())
        local.granted = true
        assertTrue(phoneArtifacts(root, local) { false }.isEmpty())
        val outputs = phoneArtifacts(root, local) { true }
        assertEquals(setOf("/sdcard/Download/DSH-Go/out.txt", "/sdcard/Download/DSH/a/b/image.jpg"),
            outputs.map { it.path }.toSet())
        assertFalse(PhoneArtifact("/sdcard/Download/DSH/../private", 1, 0).valid)
        val output = outputs.first()
        val bytes = ByteArrayOutputStream()
        output.copyPhoneFile(root, local, bytes, 32, { true }) { _, _ -> }
        assertEquals("ok", bytes.toString("UTF-8"))
        local.enabled = false
        assertTrue(runCatching { output.copyPhoneFile(root, local, bytes, 32, { true }) { _, _ -> } }.isFailure)
        local.enabled = true
        root.resolve(output.suffix).writeText("changed")
        assertTrue(runCatching { output.copyPhoneFile(root, local, bytes, 32, { true }) { _, _ -> } }.isFailure)
        assertEquals(2, bytes.size())
    }

    @Test fun completedTurnWindowIncludesOneSecondBeforeAndTwoAfterUnlessExplicitlyPresented() {
        val windows = phoneArtifactWindows(listOf(
            SessionTraceEvent(SessionTraceEvent.Kind.Start, 1, 10_000, 1),
            SessionTraceEvent(SessionTraceEvent.Kind.End, 2, 11_000, 1),
            SessionTraceEvent(SessionTraceEvent.Kind.Start, 3, 20_000, 2),
        ))
        assertEquals(mapOf(1 to 9_000L..13_000L), windows)
        val outputs = listOf(13_000L, 8_999L, 9_000L, 13_001L).map {
            PhoneArtifact("/sdcard/Download/DSH-Go/report-$it.txt", it, 8L)
        }
        val events = listOf(Start(1), End(1, 2), Start(2))
        val group = sessionArtifacts(events, "/work", outputs, windows).single()
        assertEquals(listOf(9_000L, 13_000L), group.files.map { it.phone?.modified })
        assertTrue(group.files.all { it.scoped("/work") })
        val explicit = events + Presented(1, listOf(File(outputs[1].path, "delivered")))
        assertEquals(outputs[1], sessionArtifacts(explicit, "/work", outputs, windows).single().files.single().phone)
        assertTrue(sessionArtifacts(explicit, "/work").isEmpty())
    }

    @Test fun imageSnapshotsKeepFirstBytesAcrossReadersAndNeverReloadAnEvictedTurn() = runBlocking {
        val root = temporary.newFolder("app").canonicalFile
        val snapshots = SessionImageSnapshots(root, budget = 4)
        var reads = 0
        suspend fun read(store: SessionImageSnapshots, turn: Int, content: String, host: String = "local:"): String =
            store.get(host, "s", turn, "/report.png", { true }) {
                reads++
                val bytes = content.toByteArray()
                it.write(bytes)
                bytes.size.toLong()
            }.readText()
        assertEquals("ab", read(snapshots, 1, "ab"))
        val restarted = SessionImageSnapshots(root, budget = 4)
        assertEquals("ab", read(restarted, 1, "zz"))
        assertEquals(1, reads)
        assertEquals("cd", read(restarted, 2, "cd"))
        assertEquals("ef", read(restarted, 1, "ef", "ssh:other"))
        val missing = runCatching { read(snapshots, 1, "xx") }.exceptionOrNull()
        assertEquals("workspace-file/not-found", (missing as? DshRemoteException)?.code)
        assertEquals(3, reads)
        assertEquals("cd", read(snapshots, 2, "xx"))
    }

    @Test fun cancelledSnapshotDoesNotLeaveOrPublishAStagingFile() = runBlocking {
        val root = temporary.newFolder("app").canonicalFile
        val snapshots = SessionImageSnapshots(root)
        val started = CompletableDeferred<Unit>()
        val loading = launch {
            snapshots.get("h", "s", 1, "/image.png", { true }) {
                it.write(1)
                started.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(5_000) { started.await() }
        loading.cancelAndJoin()
        assertTrue(root.walkTopDown().none { it.isFile })
        val file = snapshots.get("h", "s", 1, "/image.png", { true }) {
            it.write(2)
            1L
        }
        assertArrayEquals(byteArrayOf(2), file.readBytes())
    }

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
