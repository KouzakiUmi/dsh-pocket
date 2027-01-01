package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import java.time.Instant
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceReaderTest {
    @Test fun directoryWatchCoalescesBurstsRelistsAfterReadyAndCancelsOnlyItsLink(): Unit = runBlocking {
        var links = 0
        var cancelled = false
        var closed = false
        lateinit var push: (String, Boolean) -> Unit
        val reader = WorkspaceReader(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?) = error("watch is not unary")
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = object : DshMuxLink {
                private lateinit var emit: DshMuxFrameHandler
                override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) { emit = onFrame }
                override fun open(streamId: String, endpoint: String, payload: JsonObject) {
                    links++
                    assertEquals("workspaceFiles/changes", endpoint)
                    assertEquals(Json.parseToJsonElement("""{"args":{"workspaceFileScopeId":"chat-a","path":"."}}"""), payload)
                    push = { kind, ours -> emit(buildJsonObject {
                        put("type", "item")
                        put("streamId", if (ours) streamId else "foreign")
                        putJsonObject("value") { put("kind", kind) }
                    }) }
                    push("ready", true)
                }
                override fun sendItem(streamId: String, value: JsonElement?) = error("no writes")
                override fun endUplink(streamId: String) = error("no writes")
                override fun cancel(streamId: String) { cancelled = true }
                override suspend fun close(code: Int, reason: String) { closed = true }
            }
            override suspend fun close() = error("must not close the shared carrier")
        }, "chat-a")
        val updates = Channel<Unit>(Channel.UNLIMITED)
        val ready = CompletableDeferred<Unit>()
        val job = launch { reader.watchFolder(WorkspaceLocation(), ready) { updates.trySend(Unit) } }
        try {
            withTimeout(2_000) { ready.await() }
            push("change", false)
            push("unknown", true)
            assertNull(withTimeoutOrNull(300) { updates.receive() })
            repeat(10) { push("change", true) }
            assertNull(withTimeoutOrNull(100) { updates.receive() })
            withTimeout(2_000) { updates.receive() }
            assertTrue(updates.tryReceive().isFailure)
            push("ready", true)
            withTimeout(2_000) { updates.receive() }
        } finally {
            job.cancelAndJoin()
        }
        assertTrue(closed && cancelled)
        for (location in listOf(WorkspaceLocation(query = "abc"), WorkspaceLocation("file", 1), WorkspaceLocation("../bad"))) {
            reader.watchFolder(location, CompletableDeferred()) { fail() }
        }
        assertEquals(1, links)
    }

    @Test fun onlyPlausibleFilesystemVersionsContributeModificationTimes() {
        val now = Instant.ofEpochMilli(1_700_000_000_000L)
        assertEquals(now, workspaceModified("1:2:3:1700000000000123456:4", now))
        for (token in listOf(null, "opaque", "1:2:3:4", "1:2:3:4:5", "1:2:x:1700000000000123456:4",
            "1:2:3:1700200000000000000:4", "1:2:3:99999999999999999999999:4")) {
            assertNull(workspaceModified(token, now))
        }
    }

    @Test fun chooserCopiesRejectMissingChangedOrRetiredRevisions(): Unit = runBlocking {
        val output = java.io.File.createTempFile("handoff-", ".txt")
        var version = "v1"
        var finalVersion = "v1"
        var windows = 0
        val files = WorkspaceFileClient(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected stream")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals(JsonPrimitive("s"), args["workspaceFileScopeId"])
                assertEquals(JsonPrimitive("report.txt"), args["path"])
                return DshRpcResult.Ok(buildJsonObject {
                    put("version", version)
                    put("bytes", 3)
                    when (endpoint) {
                        "workspaceFiles/stat" -> Unit
                        "workspaceFiles/readBytes" -> {
                            windows++
                            put("data", "YWJj"); put("eof", true)
                            version = finalVersion
                        }
                        else -> error(endpoint)
                    }
                })
            }
        }, "s")
        var current = true
        suspend fun copy(expected: WorkspaceFileStat?) = writeWorkspaceHandoff(
            files, "report.txt", expected, output, { current }, { _, _ -> })
        try {
            val stale = runCatching { copy(WorkspaceFileStat(null, "old", 3L)) }.exceptionOrNull()
            assertEquals("workspace-file/changed", (stale as DshRemoteException).code)
            version = ""
            assertTrue(runCatching { copy(null) }.exceptionOrNull() is DshRemoteException)
            assertEquals(0, windows)
            version = "v1"
            finalVersion = "v2"
            val changed = runCatching { copy(null) }.exceptionOrNull()
            assertEquals("workspace-file/changed", (changed as DshRemoteException).code)
            copy(null)
            assertEquals("abc", output.readText())
            current = false
            assertTrue(runCatching { copy(null) }.exceptionOrNull() is CancellationException)
            assertEquals(2, windows)
        } finally { output.delete() }
    }

    @Test fun publicNamesUseOnlyTheSafeLeafAndReportTheNameRetainedByDownloads() {
        assertEquals("report__.pdf", downloadName("out/ report?*.pdf "))
        assertEquals("one_two.txt", downloadName("dir/one\\two.txt"))
        assertEquals("file", downloadName("../../.."))
        assertEquals("file", downloadName("path/  "))
        assertEquals("DSH-Go/report (1).pdf", PublicDownload("report (1).pdf").relativePath)
    }

    @Test fun onlyCompleteCurrentDownloadsArePublishedAndFailedRowsAreDiscarded(): Unit = runBlocking {
        var live = true
        var discarded = 0
        var commits = 0
        suspend fun publish(bytes: ByteArray, accepted: Boolean, retire: Boolean = false): ByteArray {
            val result = object : java.io.ByteArrayOutputStream() {
                override fun close() {
                    super.close()
                    if (retire) live = false
                }
            }
            publishPendingDownload(bytes.inputStream(), { live }, { result },
                { commits++; accepted }, { discarded++ })
            return result.toByteArray()
        }
        assertArrayEquals(byteArrayOf(), publish(byteArrayOf(), true))
        val payload = ByteArray(100_000) { it.toByte() }
        assertArrayEquals(payload, publish(payload, true))
        assertTrue(runCatching { publish(payload, false) }.exceptionOrNull() is java.io.IOException)
        assertTrue(runCatching { publish(payload, true, retire = true) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(3, commits)
        assertEquals(2, discarded)
        live = true
        val denied = runCatching {
            publishPendingDownload(payload.inputStream(), { live }, { throw SecurityException() },
                { error("permission denial cannot publish") }, { discarded++ })
        }.exceptionOrNull()
        assertTrue(denied is SecurityException)
        assertEquals(3, discarded)
    }

    @Test fun generatedGalleryRequiresTheSelectedResultAndNeverStartsAHiddenVideo() {
        val foreign = listOf("/a.png", "../a.png", "ftp:other.png", "https://site/b.png",
            "~/a.png", "C:/a.png", "image.pdf", "data:video/mp4,a.mp4")
        val media = ChatMediaResult(false, ToolStatus.SUCCEEDED,
            listOf("a.png", "clip.MP4", "b.jpg", "a.png", "other.mov") + foreign)
        assertEquals(listOf("a.png", "b.jpg"), mediaViewerPaths(media, "b.jpg"))
        assertEquals(listOf("clip.MP4"), mediaViewerPaths(media, "clip.MP4"))
        for (bad in foreign + "c.jpg") assertTrue(mediaViewerPaths(media, bad).isEmpty())
        assertTrue(mediaViewerPaths(media.copy(status = ToolStatus.RUNNING), "a.png").isEmpty())
        assertTrue(mediaViewerPaths(media.copy(status = ToolStatus.FAILED), "clip.MP4").isEmpty())
    }

    @Test fun viewerUsesFlutterSpeedCycleAndWholeSecondLabels() {
        val labels = generateSequence(1f, ::nextMediaSpeed).take(7).map(::mediaSpeedLabel).toList()
        assertEquals(listOf("1×", "1.25×", "1.5×", "2×", "0.5×", "0.75×", "1×"), labels)
        assertEquals(1f, nextMediaSpeed(5f), 0f)
        assertEquals("0:00", mediaVideoTime(-1))
        assertEquals("1:05", mediaVideoTime(65_999))
        assertEquals("60:01", mediaVideoTime(3_601_000))
    }

    @Test fun pathsStayInScopeAndNextWindowRequiresSameRevision(): Unit = runBlocking {
        val calls = mutableListOf<JsonObject>()
        val reader = WorkspaceReader(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls.add(args)
                assertEquals("chat-a", args["workspaceFileScopeId"]?.jsonPrimitive?.content)
                val response = when (endpoint) {
                    "workspaceFiles/list" -> """{"entries":[{"name":"a","type":"file"},{"name":"../b","type":"file"}]}"""
                    "workspaceFiles/read" -> """{"version":"new","text":"one\ntwo","lines":2,"eof":false}"""
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(response))
            }
        }, "chat-a")
        val root = reader.read(WorkspaceLocation()) as WorkspacePage.Folder
        assertEquals("a", root.children.single().name)
        assertEquals(".", calls.single()["path"]?.jsonPrimitive?.content)
        assertTrue(runCatching { reader.read(WorkspaceLocation("../file", 1)) }.isFailure)
        val page = reader.read(WorkspaceLocation("a", 1)) as WorkspacePage.TextPage
        assertEquals(3, page.next)
        assertEquals(1, calls.last()["range"]?.jsonObject?.get("offset")?.jsonPrimitive?.int)
        assertEquals(WorkspacePage.Changed, reader.read(WorkspaceLocation("a", 3, "old")))
        assertEquals(3, calls.size)
    }

    @Test fun paginationPinsBothDirectionsAndRetiresOldCallbacks() {
        val state = WorkspaceFileState()
        val root = state.request
        state.open(root, WorkspaceFileEntry("a", false, 3))
        val first = state.request
        val stat = WorkspaceFileStat("/w/a", "v1", 3)
        val page = WorkspacePage.TextPage("a", stat, 1, 2, listOf("a"))
        state.page(first, page, true)
        val second = state.request
        assertEquals(2, second.location.offset)
        assertEquals(stat, second.location.expected)
        state.page(first, page, true)
        state.open(root, WorkspaceFileEntry("b", false, null))
        assertSame(second, state.request)
        state.page(second, page.copy(next = null), false)
        assertEquals(1, state.request.location.offset)
        assertEquals(stat, state.request.location.expected)
        state.refresh(state.request, restart = true)
        assertNull(state.request.location.expected)
        state.up(state.request) { fail() }
        assertEquals(WorkspaceLocation(), state.request.location)
        assertNotSame(root, state.request)
        state.search(root, "late")
        assertEquals("", state.request.location.query)
    }

    @Test fun workspaceWideSearchAndBreadcrumbsReturnWithoutCrossingScopes() {
        val state = WorkspaceFileState()
        state.open(state.request, WorkspaceFileEntry("src", true, null))
        state.search(state.request, "doc")
        state.open(state.request, WorkspaceFileEntry("other/path/doc", false, 10))
        assertEquals("other/path/doc", state.request.location.path)
        state.up(state.request) { fail() }
        assertEquals(WorkspaceLocation("src", query = "doc"), state.request.location)
        state.up(state.request) { fail() }
        assertEquals("src", state.request.location.path)
        state.folder(state.request, "other/path")
        state.up(state.request) { fail() }
        assertEquals("other", state.request.location.path)
        state.up(state.request) { fail() }
        var exited = false
        state.up(state.request) { exited = true }
        assertTrue(exited)
    }

    @Test fun textChunkingPreservesEveryCodePointWithoutSplittingPairs() {
        val text = "a".repeat(4095) + "🌱" + "b".repeat(4000) + "\n" + "c".repeat(4020)
        val chunks = workspaceTextChunks(text)
        assertTrue(chunks.all { it.length <= 4096 && !it.last().isHighSurrogate() && !it.first().isLowSurrogate() })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test fun tableRespectsQuotedRowsEscapedDelimitersAndPageBoundaries() {
        val table = workspaceFileTable("\uFEFFa,b,c\r\n\"x,y\",\"say \"\"hi\"\"\",\"x\ny\"\n,,", ',', false)!!
        assertEquals(listOf("a", "b", "c"), table.rows[0])
        assertEquals(listOf("x,y", "say \"hi\"", "x\ny"), table.rows[1])
        assertEquals(listOf("", "", ""), table.rows[2])
        assertEquals(listOf("a", "b"), workspaceFileTable("a\tb", '\t', false)!!.rows.single())
        val cut = workspaceFileTable("h1,h2\n1,\"broken\nrecord", ',', true)!!
        assertEquals(1, cut.repeatAtLine)
        assertEquals(1, cut.rows.size)
        assertNull(workspaceFileTable("1,\"unclosed\nrecord", ',', true))
        assertNull(workspaceFileTable("1,\"unclosed", ',', false))
        assertNull(workspaceFileTable("a".repeat(4097), ',', false))
        assertTrue(workspaceFileTable("x,".repeat(200), ',', false)!!.clipped)
    }

    @Test fun markdownNeverLoadsNetworkOrDeviceImageSourcesAndKeepsExactSource(): Unit = runBlocking {
        val source = "# Heading\n![external](https://example.org/a)\n![local](file:///etc/hosts)"
        val reader = WorkspaceReader(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals("workspaceFiles/read", endpoint)
                return DshRpcResult.Ok(buildJsonObject {
                    put("text", source)
                    put("lines", 3)
                    put("eof", true)
                })
            }
        }, "s")
        val page = reader.read(WorkspaceLocation("doc.MD", 1)) as WorkspacePage.TextPage
        assertEquals(source, page.text)
        assertEquals(source, page.chunks.joinToString(""))
        assertFalse(page.markdown!!.contains("!["))
    }

    @Test fun splitCsvRecordHasNoDuplicateSourceAndAdvancesFromItsFirstLine(): Unit = runBlocking {
        val reader = WorkspaceReader(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val first = args.getValue("range").jsonObject["offset"] == JsonPrimitive(1)
                return DshRpcResult.Ok(buildJsonObject {
                    put("text", if (first) "a,b\n1,\"split" else "1,\"split\nrecord\"")
                    put("lines", 2)
                    put("version", "v1")
                    put("eof", !first)
                })
            }
        }, "s")
        val first = reader.read(WorkspaceLocation("data.csv", 1)) as WorkspacePage.TextPage
        assertEquals("a,b", first.text)
        assertEquals(1, first.lines)
        assertEquals(2, first.next)
        val next = reader.read(WorkspaceLocation("data.csv", first.next!!, first.version)) as WorkspacePage.TextPage
        assertEquals(listOf("1", "split\nrecord"), next.table!!.rows.single())
        assertNull(next.next)
    }

    @Test fun unknownLengthDocumentsAndExportCopiesStayBounded(): Unit = runBlocking {
        val bytes = byteArrayOf(0, 1, -1)
        val sink = java.io.ByteArrayOutputStream()
        assertEquals(3L, copyWorkspaceStream(bytes.inputStream(), sink, 3L))
        assertArrayEquals(bytes, sink.toByteArray())
        val small = java.io.ByteArrayOutputStream()
        val failure = runCatching { copyWorkspaceStream(bytes.inputStream(), small, 2L) }.exceptionOrNull()
        assertEquals("WORKSPACE_UPLOAD_TOO_LARGE", (failure as DshRemoteException).code)
        assertEquals(0, small.size())
    }

    @Test fun destinationStaysClosedUntilFinalRevisionWasCheckedAndStagingLeavesNoFiles(): Unit = runBlocking {
        val directory = java.nio.file.Files.createTempDirectory("workspace-test").toFile()
        try {
            val calls = mutableListOf<String>()
            var changed = true
            val files = WorkspaceFileClient(object : DshCarrier {
                override val kind = "fixture"
                override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
                override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                    calls += endpoint
                    val value = when (endpoint) {
                        "workspaceFiles/stat" -> buildJsonObject {
                            put("bytes", 3)
                            put("version", if (changed && calls.size == 3) "new" else "v")
                        }
                        "workspaceFiles/readBytes" -> Json.parseToJsonElement("""{"version":"v","eof":true,"data":"AAH/"}""")
                        else -> error(endpoint)
                    }
                    return DshRpcResult.Ok(value)
                }
            }, "s")
            val destination = java.io.ByteArrayOutputStream()
            suspend fun save() = publishWorkspaceFile(directory, files, "doc", null) {
                calls += "publish"
                destination
            }
            assertTrue(runCatching { save() }.exceptionOrNull() is DshRemoteException)
            assertFalse("publish" in calls)
            assertEquals(0, destination.size())
            assertTrue(directory.listFiles()!!.isEmpty())
            calls.clear()
            changed = false
            save()
            assertEquals(listOf("workspaceFiles/stat", "workspaceFiles/readBytes", "workspaceFiles/stat", "publish"), calls)
            assertArrayEquals(byteArrayOf(0, 1, -1), destination.toByteArray())
            assertTrue(directory.listFiles()!!.isEmpty())
            var live = true
            val retired = runCatching {
                withVerifiedWorkspaceFile(directory, files, "doc", null,
                    { received, _ -> if (received > 0) live = false }, null, { live }) { _, _ ->
                    error("A changed owner cannot create a public file")
                }
            }.exceptionOrNull()
            assertTrue(retired is kotlinx.coroutines.CancellationException)
            assertTrue(directory.listFiles()!!.isEmpty())
        } finally {
            directory.delete()
        }
    }

    @Test fun workspaceFileStateReportsInnerBackForSearchNestedEntriesAndInitialFileBoundary() {
        val state = WorkspaceFileState()
        assertFalse(state.canGoUp(state.request, null))

        state.search(state.request, "report")
        assertTrue(state.canGoUp(state.request, null))
        state.up(state.request) { fail("clearing search must not exit") }
        assertFalse(state.canGoUp(state.request, null))

        state.open(state.request, WorkspaceFileEntry("docs", directory = true, bytes = null))
        assertTrue(state.canGoUp(state.request, null))
        state.open(state.request, WorkspaceFileEntry("docs/readme.md", directory = false, bytes = 12))
        assertTrue(state.canGoUp(state.request, null))
        assertFalse(state.canGoUp(state.request, "docs/readme.md"))
        state.up(state.request) { fail("popping file must not exit") }
        assertTrue(state.canGoUp(state.request, null))
        state.up(state.request) { fail("popping folder must not exit") }
        assertFalse(state.canGoUp(state.request, null))
    }
}
