package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.Base64
import java.util.UUID
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceFileUploadTest {
    private class Carrier(override var workspaceFileConnection: WorkspaceFileConnection?) : WorkspaceFileUploadCarrier {
        override val kind = "remote"
        override val peerCapabilities = setOf("workspace.upload.v1")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            error("not a Gateway upload")
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no subscriptions")
    }

    private class Link : WorkspaceFileConnection {
        override var capabilities = setOf("workspace.upload.v1")
        val methods = mutableListOf<String>()
        val chunks = mutableListOf<ByteArray>()
        var after: suspend (String) -> Unit = {}
        var finalPath = "./doc (1).bin"
        var expected = 0L
        var id: String? = null
        var badAck = false

        override suspend fun request(method: String, args: JsonObject, timeout: Duration): JsonElement? {
            assertEquals(JsonPrimitive("chat"), args["sessionId"])
            val uploadId = args.getValue("uploadId").jsonPrimitive.content
            if (id == null) id = uploadId
            assertEquals(7, UUID.fromString(uploadId).version())
            assertEquals(id, uploadId)
            val operation = method.removePrefix("workspace.upload.")
            methods += operation
            val response = when (operation) {
                "open" -> {
                    assertEquals(JsonPrimitive("doc.bin"), args["name"])
                    assertEquals(JsonPrimitive(expected), args["totalBytes"])
                    buildJsonObject { put("uploadId", uploadId); put("chunkBytes", 2) }
                }
                "chunk" -> {
                    assertEquals(JsonPrimitive(chunks.sumOf { it.size }), args["offset"])
                    chunks += Base64.getDecoder().decode(args.getValue("data").jsonPrimitive.content)
                    buildJsonObject {
                        put("uploadId", uploadId)
                        put("receivedBytes", if (badAck) 0 else chunks.sumOf { it.size })
                    }
                }
                "commit" -> buildJsonObject {
                    put("name", "doc (1).bin")
                    put("path", finalPath)
                    put("bytes", expected)
                }
                "abort" -> null
                else -> error("unexpected method")
            }
            after(operation)
            return response
        }
    }

    @Test fun onlyLiveSupportAndSafeNamesEnableUpload(): Unit = runBlocking {
        val carrier = Carrier(null)
        assertNull(WorkspaceFileUpload.capture(carrier, "chat"))
        val link = Link()
        link.capabilities = emptySet()
        carrier.workspaceFileConnection = link
        assertNull(WorkspaceFileUpload.capture(carrier, "chat"))
        link.capabilities = setOf("workspace.upload.v1")
        val upload = WorkspaceFileUpload.capture(carrier, "chat")!!
        for (name in listOf("", ".", "..", "../path", "a/b", "a\\b", "nul", "CoM9.txt", "a:", "n.", "n ",
            ".dsh-upload-x", "a\nb", "界".repeat(74))) {
            assertFalse(name, validWorkspaceUploadName(name))
            assertTrue(runCatching { upload.upload(name, 0, byteArrayOf().inputStream()) }.isFailure)
        }
        assertTrue(validWorkspaceUploadName("a".repeat(220)))
        assertTrue(runCatching {
            upload.upload("doc.bin", WORKSPACE_FILE_TRANSFER_LIMIT + 1, byteArrayOf().inputStream())
        }.isFailure)
        assertTrue(link.methods.isEmpty())
    }

    @Test fun sendsOriginalBytesWithNegotiatedOffsetsAndOneCommit(): Unit = runBlocking {
        val link = Link().apply { expected = 5L }
        val upload = WorkspaceFileUpload.capture(Carrier(link), "chat")!!
        val data = byteArrayOf(0, 1, -1, 10, 3)
        val progress = mutableListOf<Long>()
        assertEquals("doc (1).bin", upload.upload("doc.bin", 5, data.inputStream()) { progress += it })
        assertEquals(listOf(2L, 4L, 5L), progress)
        assertEquals(listOf("open", "chunk", "chunk", "chunk", "commit"), link.methods)
        assertEquals(data.toList(), link.chunks.flatMap { it.toList() })
        val empty = Link()
        WorkspaceFileUpload.capture(Carrier(empty), "chat")!!.upload("doc.bin", 0, byteArrayOf().inputStream())
        assertEquals(listOf("open", "commit"), empty.methods)
    }

    @Test fun retiringTheSessionStopsTheUploadEvenWhenTheTunnelStaysOpen(): Unit = runBlocking {
        var active = true
        val link = Link().apply {
            expected = 3
            after = { if (it == "chunk") active = false }
        }
        val upload = WorkspaceFileUpload.capture(Carrier(link), "chat") { active }!!
        assertTrue(runCatching { upload.upload("doc.bin", 3, byteArrayOf(1, 2, 3).inputStream()) }
            .exceptionOrNull() is DshClosedException)
        assertFalse(upload.active)
        assertEquals(listOf("open", "chunk", "abort"), link.methods)
    }

    @Test fun abortsOnOriginalConnectionWithoutPublishingToReplacement(): Unit = runBlocking {
        val old = Link().apply { expected = 3L }
        val replacement = Link()
        val owner = Carrier(old)
        old.after = { if (it == "chunk") owner.workspaceFileConnection = replacement }
        val upload = WorkspaceFileUpload.capture(owner, "chat")!!
        assertTrue(runCatching { upload.upload("doc.bin", 3, byteArrayOf(1, 2, 3).inputStream()) }
            .exceptionOrNull() is DshClosedException)
        assertFalse(upload.active)
        assertEquals(listOf("open", "chunk", "abort"), old.methods)
        assertTrue(replacement.methods.isEmpty())
    }

    @Test fun invalidSizesAcknowledgementsAndUncertainCommitAreNeverRetried(): Unit = runBlocking {
        suspend fun failed(link: Link, bytes: ByteArray): List<String> {
            val upload = WorkspaceFileUpload.capture(Carrier(link), "chat")!!
            assertTrue(runCatching { upload.upload("doc.bin", link.expected, bytes.inputStream()) }.isFailure)
            return link.methods
        }
        assertEquals(listOf("open", "abort"), failed(Link().apply { expected = 2 }, byteArrayOf(1)))
        assertEquals(listOf("open", "abort"), failed(Link(), byteArrayOf(1)))
        assertEquals(listOf("open", "chunk", "abort"), failed(Link().apply {
            expected = 2
            badAck = true
        }, byteArrayOf(1, 2)))
        assertEquals(listOf("open", "commit", "abort"), failed(Link().apply { finalPath = "/elsewhere" }, byteArrayOf()))
        assertEquals(listOf("open", "commit", "abort"), failed(Link().apply {
            after = { if (it == "commit") throw DshCarrierLostException("lost") }
        }, byteArrayOf()))
    }

    @Test(timeout = 10_000) fun cancellationDuringOpenReclaimsThePendingTransfer(): Unit = runBlocking {
        val opening = CompletableDeferred<Unit>()
        val link = Link().apply { after = { if (it == "open") { opening.complete(Unit); awaitCancellation() } } }
        val job = launch {
            WorkspaceFileUpload.capture(Carrier(link), "chat")!!.upload("doc.bin", 0, byteArrayOf().inputStream())
        }
        opening.await()
        job.cancelAndJoin()
        assertEquals(listOf("open", "abort"), link.methods)
    }
}
