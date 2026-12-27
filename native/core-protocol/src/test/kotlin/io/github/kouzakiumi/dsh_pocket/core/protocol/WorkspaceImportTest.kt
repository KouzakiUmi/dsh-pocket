package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class WorkspaceImportTest {
    private val workspace = "space / 中文"
    private val done = """{"type":"outcome","outcome":{"ok":true,"reusedExportAt":1700000000123,"value":{"workspaceId":"space / 中文","workspacePath":"/root/a","sessionIds":["s2","s1"],"conversationCount":4,"omittedByLimit":1,"skipped":[{"conversationId":"bad","title":"不完整🙂","reason":"missing"}]}}}"""
    private val write = """{"type":"progress","done":1,"total":2}"""

    private suspend fun withHost(
        account: Boolean = true,
        replies: List<MockResponse>,
        block: suspend (MockWebServer, WorkspaceImport) -> Unit,
    ) {
        MockWebServer().use { server ->
            val queue = java.util.concurrent.ConcurrentLinkedQueue(replies)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path != "/mount/api/deepseekChatImport/limits") {
                        return queue.poll() ?: MockResponse().setResponseCode(400)
                    }
                    val id = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject["rpcId"]
                    return MockResponse().setHeader("Content-Type", "application/json")
                        .setBody("""{"type":"server-response","rpcId":$id,"result":{"ok":true,"value":{"maxUploadBytes":5,"maxSessions":45,"account":$account}}}""")
                }
            }
            val http = HttpWsCarrier(server.url("/mount/").toString(), "dsh-auth-demo=fixture", "localhost:3210")
            try {
                val source = WorkspaceImport.probe(http)!!
                assertEquals(WorkspaceImportLimits(5, 45, account), source.limits)
                val request = server.takeRequest(3, TimeUnit.SECONDS)!!
                val probe = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                assertEquals("deepseekChatImport/limits", probe["method"]?.jsonPrimitive?.content)
                assertEquals(JsonObject(emptyMap()), probe["payload"]?.jsonObject?.get("args"))
                block(server, source)
            } finally { http.close() }
        }
    }

    private fun events(text: String) = MockResponse()
        .setHeader("Content-Type", "application/x-ndjson; charset=utf-8").setChunkedBody(text, 1)

    @Test fun accountUsesCurrentMountAndHandlesSplitUtf8AndUnterminatedOutcome() = runBlocking {
        val export = """{"type":"export","state":"queued"}"""
        val download = """{"type":"download","received":5,"total":null}"""
        withHost(replies = listOf(events("$export\r\n$download\n\n$write\n$done"))) { server, source ->
            val steps = mutableListOf<WorkspaceImportStep>()
            val result = source.run(workspace, "2.3.25+12", null) { steps += it } as WorkspaceImportResult.Done
            assertEquals(listOf(WorkspaceImportStep.Export("queued"), WorkspaceImportStep.Download(5, null),
                WorkspaceImportStep.Write(1, 2)), steps)
            assertEquals(listOf("s2", "s1"), result.sessionIds)
            assertEquals(1700000000123L, result.reusedExportAt)
            assertEquals(1L, result.omittedByLimit)
            assertEquals("不完整🙂", result.skipped.single().title)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/mount/api/deepseek-chat-import/account", request.path)
            assertEquals("localhost:3210", request.getHeader("Host"))
            assertEquals("dsh-auth-demo=fixture", request.getHeader("Cookie"))
            val json = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals(workspace, json["workspaceId"]?.jsonPrimitive?.content)
            assertEquals("2.3.25", json["client"]?.jsonObject?.get("version")?.jsonPrimitive?.content)
        }
    }

    @Test fun archiveChecksCapabilitiesAndLengthBeforeAnyWriteAndUsesEncodedQuery() = runBlocking {
        val failure = """{"type":"outcome","outcome":{"ok":false,"error":{"reason":"busy","message":"detail"}}}"""
        withHost(false, listOf(events("$failure\n$done\n"))) { server, source ->
            val file = File.createTempFile("dsh", ".zip")
            try {
                file.writeBytes(ByteArray(6))
                assertTrue(runCatching { source.run(workspace, "", null) {} }.exceptionOrNull() is IllegalArgumentException)
                assertTrue(runCatching { source.run(workspace, "", file) {} }.exceptionOrNull() is IllegalArgumentException)
                assertEquals(1, server.requestCount)
                file.writeBytes(byteArrayOf(1, 2, 3, -1, 0))
                assertEquals(WorkspaceImportResult.Failure("busy"), source.run(workspace, "", file) {})
                val request = server.takeRequest()
                assertEquals("/mount/api/deepseek-chat-import/archive", request.requestUrl?.encodedPath)
                assertEquals(workspace, request.requestUrl?.queryParameter("workspaceId"))
                assertEquals("5", request.getHeader("Content-Length"))
                assertEquals("application/octet-stream", request.getHeader("Content-Type"))
                assertArrayEquals(file.readBytes(), request.body.readByteArray())
            } finally { file.delete() }
        }
    }

    @Test fun noProbeOnTunnelAndNoRedirectOrReplayOnAuthFailure() = runBlocking {
        val other = object : DshCarrier {
            override val kind = "http"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult = error("unexpected")
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
        }
        assertNull(WorkspaceImport.probe(other))
        withHost(replies = listOf(MockResponse().setResponseCode(302).addHeader("Location", "/elsewhere"),
            MockResponse().setResponseCode(401), MockResponse().setBody(done))) { server, source ->
            for (status in listOf(302, 401)) {
                val failure = runCatching { source.run(workspace, "", null) {} }.exceptionOrNull()
                assertEquals(status, (failure as? DshHttpException)?.statusCode)
            }
            assertTrue(runCatching { source.run(workspace, "", null) {} }.exceptionOrNull() is DshProtocolException)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun missingOutcomeIsInterruptedAndInvalidFieldsNeverOpenAnotherWorkspace() = runBlocking {
        suspend fun failure(text: String) =
            runCatching { readImportOutcome(Buffer().writeUtf8(text), workspace) {} }.exceptionOrNull()
        for (text in listOf("", "$write\n", "$write\n{")) assertTrue(failure(text) is WorkspaceImportInterrupted)
        for (text in listOf("{\n", done.replace(workspace, "other"), write.replace(":1", ":-1"),
            write.replace(":1", ":\"1\""), """{"type":"unknown"}""")) {
            assertTrue(failure(text) is DshProtocolException)
        }
    }

    @Test fun cancellingAStalledExportAbortsTheSinglePost() = runBlocking {
        withHost(replies = listOf(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))) { server, source ->
            val job = launch(Dispatchers.IO) { source.run(workspace, "", null) {} }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            withTimeout(4_000) { job.cancelAndJoin() }
            assertEquals(2, server.requestCount)
        }
    }
}
