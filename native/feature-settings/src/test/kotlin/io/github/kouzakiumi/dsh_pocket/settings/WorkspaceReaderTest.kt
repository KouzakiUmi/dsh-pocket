package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceReaderTest {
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
}
