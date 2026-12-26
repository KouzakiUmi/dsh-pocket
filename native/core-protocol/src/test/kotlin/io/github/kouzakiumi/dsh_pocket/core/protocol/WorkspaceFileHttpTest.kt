package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class WorkspaceFileHttpTest {
    private val type = """multipart/form-data; boundary="dsh-test"""".toMediaType()

    private fun binary(
        id: String = "rpc",
        path: String = "data",
        placeholder: String = "null",
        duplicate: Boolean = false,
        part: String = "payload",
    ): ByteArray {
        val metadata = """{"type":"server-response","rpcId":"$id","result":{"ok":true,"value":{"data":$placeholder,"eof":true,"version":"v"}},"attachments":[{"codec":"bytes","path":["$path"],"part":"$part"}]}"""
        val out = Buffer()
        fun field(name: String, data: ByteArray) {
            out.writeUtf8("--dsh-test\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n")
            out.write(data)
            out.writeUtf8("\r\n")
        }
        field("payload", byteArrayOf(0, 1, -1, 13, 10))
        field("metadata", metadata.encodeToByteArray())
        if (duplicate) field("payload", byteArrayOf(0))
        out.writeUtf8("--dsh-test--\r\n")
        return out.readByteArray()
    }

    private fun decode(bytes: ByteArray, endpoint: String = "workspaceFiles/readBytes") = Response.Builder()
        .request(Request.Builder().url("https://localhost/api/$endpoint").build())
        .code(200).protocol(Protocol.HTTP_1_1).message("OK")
        .body(bytes.toResponseBody(type)).build().use { readWorkspaceFileResponse(it, "rpc", endpoint) }

    @Test(timeout = 15_000) fun boundedAttachmentKeepsTheAuthenticatedPostAndOriginalRpcId(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject
                    val id = body.getValue("rpcId").jsonPrimitive.content
                    val args = body.getValue("payload").jsonObject.getValue("args").jsonObject
                    val result = if (body["method"] == JsonPrimitive("workspaceFiles/readBytes")) {
                        assertEquals(JsonPrimitive("chat"), args["workspaceFileScopeId"])
                        assertEquals(JsonPrimitive("doc"), args["path"])
                        MockResponse().setHeader("Content-Type", type.toString()).setChunkedBody(Buffer().write(binary(id)), 13)
                    } else {
                        MockResponse().setBody("""{"type":"server-response","rpcId":"$id","result":{"ok":true,"value":{"bytes":5,"version":"v"}}}""")
                    }
                    return result
                }
            }
            val carrier = HttpWsCarrier(server.url("/host/").toString(), cookie = "dsh-auth-test=token")
            try {
                val payload = WorkspaceFileClient(carrier, "chat").preview("doc")
                assertArrayEquals(byteArrayOf(0, 1, -1, 13, 10), payload.data)
                assertEquals(listOf("stat", "readBytes", "stat"), List(3) {
                    val request = server.takeRequest(2, TimeUnit.SECONDS)!!
                    assertEquals("POST", request.method)
                    assertNull(request.getHeader("Origin"))
                    assertEquals("dsh-auth-test=token", request.getHeader("Cookie"))
                    assertTrue(request.path!!.startsWith("/host/api/workspaceFiles/"))
                    request.path!!.substringAfterLast('/')
                })
            } finally {
                carrier.close()
            }
        }
    }

    @Test fun malformedAttachmentsCannotReplaceUnrelatedValuesOrBypassRpcId() {
        for (bytes in listOf(
            binary(id = "old"), binary(path = "version"), binary(placeholder = "42"),
            binary(duplicate = true), binary(part = "absent"), binary().copyOf(50),
        )) {
            assertThrows(DshProtocolException::class.java) { decode(bytes) }
        }
        assertThrows(DshProtocolException::class.java) { decode(binary(), "workspaceFiles/list") }
        assertFalse(isWorkspaceFileEndpoint("session/prompt"))
        assertFalse(isWorkspaceFileEndpoint("workspaceFiles/write"))
        assertEquals(JsonPrimitive("AAH/DQo="), (decode(binary(), "officeKit/render") as DshRpcResult.Ok)
            .value!!.jsonObject["data"])
    }

    @Test(timeout = 15_000) fun workspaceHttpErrorsStayTypedAndJsonSizeIsCapped(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("refused"))
            server.enqueue(MockResponse().setChunkedBody("x".repeat(64 * 1024 + 1), 1024))
            server.enqueue(MockResponse().setBody("""{"type":"server-response","rpcId":"invalid-request","result":{"ok":false,"error":{"code":"workspace-file/not-found","message":"gone"}}}"""))
            val carrier = HttpWsCarrier(server.url("/").toString())
            try {
                val auth = runCatching { carrier.call("workspaceFiles/stat") }.exceptionOrNull() as DshHttpException
                assertTrue(auth.requiresSignIn)
                assertEquals("refused", auth.body)
                assertTrue(runCatching { carrier.call("workspaceFiles/stat") }.exceptionOrNull() is DshProtocolException)
                val result = carrier.call("workspaceFiles/readBytes") as DshRpcResult.Error
                assertEquals("workspace-file/not-found", result.error.code)
                assertEquals(3, server.requestCount)
            } finally {
                carrier.close()
            }
        }
    }
}
