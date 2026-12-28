package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceFileClientTest {
    private class Host(
        val blocked: Set<String> = emptySet(),
        override val hostVersion: String? = null,
        val answer: (String, JsonObject) -> String,
    ) : DshCarrier {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        override val kind = "fixture"
        override fun allowsEndpoint(endpoint: String) = endpoint !in blocked
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls += endpoint to args
            return DshRpcResult.Ok(Json.parseToJsonElement(answer(endpoint, args)))
        }
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
    }
    private fun Host.client() = WorkspaceFileClient(this, "chat")
    private val stat = """{"version":"v","bytes":4,"absolutePath":"/w/a"}"""

    @Test fun scopedListingAndReferencesRejectEscapeAndUnexpectedRows(): Unit = runBlocking {
        val host = Host(setOf("workspaceFiles/search")) { endpoint, args ->
            when (endpoint) {
                "workspaceFiles/list" -> {
                    assertEquals(JsonPrimitive("chat"), args["workspaceFileScopeId"])
                    assertEquals(JsonPrimitive("."), args["path"])
                    """{"truncated":true,"entries":[{"name":"src","type":"directory"},{"name":"src","type":"file"},{"name":"a/b","type":"file"},{"name":"x","type":"other"}]}"""
                }
                "fileReferences/list" -> {
                    assertEquals(Json.parseToJsonElement("""{"agentId":"chat","query":"src"}"""), args)
                    """[{"kind":"file","path":"src/doc"},{"kind":"directory","path":"src/sub"},{"path":"../secret"},{"path":"/absolute"},{"path":"C:/work/secret"},{"path":"x//a"},{"path":"a\\b"}]"""
                }
                else -> error(endpoint)
            }
        }
        val client = host.client()
        val root = client.list("")
        assertTrue(root.truncated)
        assertTrue(root.children.single().directory)
        val hits = client.search("  src ")
        assertEquals(listOf("src/doc", "src/sub"), hits.children.map { it.path })
        assertEquals(listOf(false, true), hits.children.map { it.directory })
        for (path in listOf("", "/", "..", "a//b", "a/./b", "a/../b", "a\\b", "/a", "C:/a", "a\nb")) {
            assertTrue(runCatching { client.stat(path) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(2, host.calls.size)
    }

    @Test fun searchAndWorkspaceUseTheSameRc1VersionFloor() {
        for (version in listOf(null, "", "0.3.0-rc.4", "0.4.0-alpha.10", "0.4.0-beta.20",
            "0.4.0-rc.0", "0.4.0-rc", "0.4.0-rc.extra", "0.4.0.1", "0.5.x")) {
            assertFalse("Unexpected RC1 support for $version", sessionReleaseAtLeast(version))
        }
        for (version in listOf("0.4.0-rc.1", "v0.4.0-rc.1+build.2", "0.4.0-rc.10", "0.4.0", "0.5.0-alpha.1")) {
            assertTrue(version, sessionReleaseAtLeast(version))
        }
    }

    @Test fun rc1DownloadsPinOneExecutionHostAcrossAllBytesAndVerifyTheSameLocation(): Unit = runBlocking {
        val host = Host(hostVersion = "0.4.0-rc.1") { endpoint, args ->
            if (endpoint == "session/projections") {
                assertEquals(JsonPrimitive("chat"), args.getValue("request").jsonObject["sessionId"])
                """{"values":{"workingDirectory":"/stand-in","workingDirectoryHost":{"id":"pc","cwd":"D:\\work"}}}"""
            } else {
                assertEquals(JsonPrimitive("chat"), args["workspaceFileScopeId"])
                assertFalse("path" in args)
                assertEquals(Json.parseToJsonElement("""{"hostId":"pc","path":"D:\\work\\src\\a"}"""), args["location"])
                when (endpoint) {
                    "workspaceFiles/stat" -> """{"version":"v","bytes":4}"""
                    "workspaceFiles/readBytes" -> {
                        val range = args.getValue("options").jsonObject.getValue("range").jsonObject
                        if (range["offset"] == JsonPrimitive(0)) """{"data":[1,2],"eof":false}"""
                        else """{"data":[3,4],"eof":true}"""
                    }
                    else -> error(endpoint)
                }
            }
        }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), host.client().preview("src/a").data)
        assertEquals(listOf("session/projections", "workspaceFiles/stat", "workspaceFiles/readBytes",
            "workspaceFiles/readBytes", "workspaceFiles/stat"), host.calls.map { it.first })
    }

    @Test fun onlyAnExactDescriptorMismatchSwitchesToLocationAndNewOperationsResolveAgain(): Unit = runBlocking {
        var root = "/one"
        val host = Host { endpoint, args ->
            when (endpoint) {
                "session/projections" -> """{"values":{"workingDirectory":"$root"}}"""
                "workspaceFiles/list" -> {
                    if ("path" in args) throw DshRemoteException("gateway/arguments-invalid",
                        "unexpected \"path\", missing \"location\"", buildJsonObject { put("endpoint", endpoint) })
                    assertEquals(JsonPrimitive(root), args.getValue("location").jsonObject["path"])
                    """{"entries":[]}"""
                }
                "workspaceFiles/search" -> {
                    assertEquals(JsonPrimitive(root), args.getValue("location").jsonObject["path"])
                    assertEquals(JsonPrimitive("abc"), args.getValue("request").jsonObject["query"])
                    """{"matches":[{"type":"file","path":"abc.txt"},{"type":"file","path":"../escape"}],"incomplete":true}"""
                }
                else -> error(endpoint)
            }
        }
        val client = host.client()
        client.list("")
        root = "/two"
        val hits = client.search("abc")
        assertEquals(listOf("abc.txt"), hits.children.map { it.path })
        assertTrue(hits.truncated)
        assertEquals(JsonPrimitive("/two/docs"), client.watchArguments("docs").getValue("location").jsonObject["path"])
        assertEquals(3, host.calls.count { it.first == "session/projections" })
        assertEquals(2, host.calls.count { it.first == "workspaceFiles/list" })
        val malformed = Host(hostVersion = "0.4.0") { endpoint, _ ->
            assertEquals("session/projections", endpoint)
            """{"values":{"workingDirectory":"/stand-in","workingDirectoryHost":{"cwd":"/remote"}}}"""
        }
        val error = runCatching { malformed.client().stat("a") }.exceptionOrNull()
        assertEquals("workspace-file/host-unavailable", (error as DshRemoteException).code)
        assertEquals(1, malformed.calls.size)
    }

    @Test fun descriptorAndSearchRefusalsCannotProbeAnotherHostOrFallback(): Unit = runBlocking {
        for ((code, source) in listOf("gateway/arguments-invalid" to "other", "forbidden" to "workspaceFiles/search")) {
            val host = Host { _, _ -> throw DshRemoteException(code, "missing \"location\"",
                buildJsonObject { put("endpoint", source) }) }
            val failure = runCatching { host.client().search("x") }.exceptionOrNull()
            assertEquals(code, (failure as DshRemoteException).code)
            assertEquals(listOf("workspaceFiles/search"), host.calls.map { it.first })
        }
    }

    @Test fun readUsesActualLineCountAndChecksVersionPathAndRange(): Unit = runBlocking {
        val host = Host { endpoint, args ->
            assertEquals("workspaceFiles/read", endpoint)
            assertEquals(JsonPrimitive("chat"), args["workspaceFileScopeId"])
            assertEquals(JsonPrimitive(301), args.getValue("range").jsonObject["offset"])
            if (args.getValue("range").jsonObject["limit"] == JsonPrimitive(500)) {
                throw DshRemoteException("workspace-file/too-large", "smaller window")
            }
            """{"version":"v","absolutePath":"/w/a","text":"one\ntwo","offset":301,"lines":2,"eof":false}"""
        }
        val expected = WorkspaceFileStat("/w/a", "v", null)
        assertEquals(303, host.client().text("a", 301, expected).next)
        assertEquals(2, host.calls.size)
        for (other in listOf(expected.copy(version = "old"), expected.copy(absolutePath = "/other"))) {
            val error = runCatching { host.client().text("a", 301, other) }.exceptionOrNull()
            assertEquals("workspace-file/changed", (error as DshRemoteException).code)
        }
        for (body in listOf(
            """{"text":"x","offset":2,"lines":1,"eof":true}""",
            """{"text":"","lines":0,"eof":false}""",
            """{"text":"x","lines":501,"eof":true}""",
            """{"text":"x\u0000","lines":1,"eof":true}""",
            """{"text":"x","lines":1,"eof":"true"}""",
        )) {
            val failure = runCatching { Host { _, _ -> body }.client().text("a") }.exceptionOrNull()
            assertTrue(body, failure is DshProtocolException)
        }
    }

    @Test fun orderedBinaryWindowsObserveProgressAndRecheckStat(): Unit = runBlocking {
        val host = Host { endpoint, args ->
            assertEquals(JsonPrimitive("chat"), args["workspaceFileScopeId"])
            when (endpoint) {
                "workspaceFiles/stat" -> stat
                "workspaceFiles/readBytes" -> {
                    val range = args.getValue("options").jsonObject.getValue("range").jsonObject
                    assertEquals(JsonPrimitive(1024 * 1024), range["length"])
                    when (range.getValue("offset").jsonPrimitive.int) {
                        0 -> """{"data":"AAE=","offset":0,"version":"v","bytes":4,"eof":false}"""
                        2 -> """{"data":[2,255],"offset":2,"version":"v","bytes":4,"eof":true}"""
                        else -> error("offset")
                    }
                }
                else -> error(endpoint)
            }
        }
        val progress = mutableListOf<Long>()
        val sink = ByteArrayOutputStream()
        val actual = host.client().copyTo("a", sink) { received, total ->
            assertEquals(4L, total)
            progress += received
        }
        assertArrayEquals(byteArrayOf(0, 1, 2, -1), sink.toByteArray())
        assertEquals(WorkspaceFileStat("/w/a", "v", 4L), actual)
        assertEquals(listOf(0L, 2L, 4L), progress)
        assertEquals(4, host.calls.size)
    }

    @Test fun staleTruncatedOrMalformedWindowCannotPublishChangedBytes(): Unit = runBlocking {
        for (payload in listOf(
            """{"version":"new","data":[0,1,2,3],"eof":true}""",
            """{"absolutePath":"/other","data":[0,1,2,3],"eof":true}""",
            """{"offset":1,"data":[0,1,2,3],"eof":true}""",
            """{"data":[0,1,2],"eof":true}""",
            """{"data":[0,1,-1,3],"eof":true}""",
            """{"data":"!bad","eof":true}""",
            """{"data":[],"eof":false}""",
            """{"data":[0,1,2,3,4],"eof":true}""",
        )) {
            val host = Host { endpoint, _ -> if (endpoint == "workspaceFiles/stat") stat else payload }
            val sink = ByteArrayOutputStream()
            assertTrue(payload, runCatching { host.client().copyTo("a", sink) }.exceptionOrNull() is DshException)
            assertEquals(0, sink.size())
            assertEquals(2, host.calls.size)
        }
        var seen = 0
        val changed = Host { _, _ ->
            when (++seen) {
                1 -> stat
                2 -> """{"data":[0,1,2,3],"eof":true}"""
                else -> """{"version":"new","bytes":4,"absolutePath":"/w/a"}"""
            }
        }
        val failure = runCatching { changed.client().preview("a") }.exceptionOrNull()
        assertEquals("workspace-file/changed", (failure as DshRemoteException).code)
        val large = Host { _, _ -> """{"bytes":${WORKSPACE_PREVIEW_BYTES + 1}}""" }
        val tooLarge = runCatching { large.client().preview("a") }.exceptionOrNull()
        assertEquals("workspace-file/too-large", (tooLarge as DshRemoteException).code)
        assertEquals(1, large.calls.size)
    }

    @Test fun capabilityAndConsumerRefusalsNeverRetryOrSwitchTransport(): Unit = runBlocking {
        val blocked = Host(setOf("workspaceFiles/search", "fileReferences/list", "workspaceFiles/readBytes")) { _, _ -> stat }
        assertFalse(blocked.client().canDownload)
        assertFalse(blocked.client().canSearch)
        assertTrue(runCatching { blocked.client().search("a") }.exceptionOrNull() is DshRemoteException)
        assertTrue(blocked.calls.isEmpty())
        val host = Host { endpoint, _ ->
            if (endpoint.endsWith("stat")) stat else """{"data":[1,2],"eof":false}"""
        }
        val sink = object : java.io.OutputStream() {
            override fun write(b: Int) = throw java.io.IOException("consumer stopped")
        }
        assertTrue(runCatching { host.client().copyTo("a", sink) }.exceptionOrNull() is java.io.IOException)
        assertEquals(2, host.calls.size)
    }

    @Test fun onlyAnAbsentPrimaryAllowsLegacyOfficeConversion(): Unit = runBlocking {
        var failure: DshException = DshHttpException(403, "denied")
        val host = Host { endpoint, args ->
            when (endpoint) {
                "workspaceFiles/stat" -> stat
                "officeKit/render" -> throw failure
                "officeToPdf/render" -> {
                    assertEquals(JsonPrimitive("foreground"), args["priority"])
                    """{"data":"AQI=","missingFonts":["ABC"]}"""
                }
                else -> error(endpoint)
            }
        }
        assertSame(failure, runCatching { host.client().office("report.doc") }.exceptionOrNull())
        assertEquals(2, host.calls.size)
        failure = DshHttpException(404, "absent")
        val converted = host.client().office("report.doc")
        assertArrayEquals(byteArrayOf(1, 2), converted.data)
        assertEquals(listOf("ABC"), converted.missingFonts)
        assertEquals(1, host.calls.count { it.first == "officeToPdf/render" })
    }

    @Test fun archiveReadUsesDirectoryOnlyWithoutInflatingEntries(): Unit = runBlocking {
        val sink = ByteArrayOutputStream()
        ZipOutputStream(sink).use {
            it.putNextEntry(ZipEntry("报告.txt"))
            it.write(byteArrayOf(3, 2, 1))
            it.closeEntry()
        }
        val bytes = sink.toByteArray()
        val host = Host { endpoint, args ->
            if (endpoint == "workspaceFiles/stat") """{"version":"v","bytes":${bytes.size}}"""
            else {
                assertEquals("workspaceFiles/readBytes", endpoint)
                val range = args.getValue("options").jsonObject.getValue("range").jsonObject
                assertEquals(JsonPrimitive(0), range["offset"])
                assertEquals(JsonPrimitive(bytes.size), range["length"])
                """{"data":"${Base64.getEncoder().encodeToString(bytes)}","version":"v","eof":true}"""
            }
        }
        assertEquals(WorkspaceArchiveEntry("报告.txt", 3L, false), host.client().archive("a.zip").entries.single())
        assertEquals(3, host.calls.size)
        assertTrue(runCatching { readWorkspaceZip(21L) { _, _ -> error("must reject first") } }.isFailure)
    }
}
