// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal const val REMOTE_V3 = "harness.remote.v3"

internal class FakeRpc(
    private val respond: suspend (String, JsonObject) -> RpcReply = { _, _ -> RpcReply(EMPTY) },
) : TunnelRpc {
    override val lost = MutableStateFlow(false)
    override val mode = "relay"
    override var onEvent: ((String, JsonObject, Int) -> Unit)? = null
    val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    override suspend fun request(method: String, params: JsonObject, timeout: Duration): RpcReply {
        calls.add(method to params)
        return respond(method, params)
    }

    override fun close() { lost.value = true }
}

class RelayCarrierTest {
    @Test fun freshV3DescriptorAndNegotiatedLimitsAreRequired() = runBlocking {
        val limit = fixture("protocol-v1/negotiation/secure-message-limit.json").obj()
        val rpc = FakeRpc { method, params ->
            when (method) {
                "harness.transport.describe" -> RpcReply(buildJsonObject {
                    putJsonArray("capabilities") { add(REMOTE_V3); add(SECURE_CAPABILITY); add("remote.history.compact.v1") }
                })
                "remote.secure.negotiate" -> {
                    assertEquals(limit["request"].obj()["payload"].obj()["params"], params)
                    RpcReply(limit["accepted"].obj()["payload"].obj()["result"])
                }
                "remote.history.configure" -> RpcReply(params)
                else -> error(method)
            }
        }
        assertTrue(REMOTE_V3 in describe(rpc, true))
        assertEquals(listOf("harness.transport.describe", "remote.secure.negotiate", "remote.history.configure"),
            rpc.calls.map { it.first })
        val conflicting = FakeRpc { _, _ ->
            RpcReply(wireObject("""{"capabilities":["harness.remote.v3","harness.remote.v1"]}"""))
        }
        assertTrue(runCatching { describe(conflicting, false) }.isFailure)
        assertEquals(1, conflicting.calls.size)
    }

    @Test fun allowlistRelocationsAndNoMutationReplay() = runBlocking {
        val rpc = FakeRpc { _, _ -> throw DshRemoteException("RESPONSE_TOO_LARGE", "RESPONSE_TOO_LARGE") }
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, TRANSFER), "0.2.2")
        try {
            assertFalse(carrier.supportsUplink)
            assertFalse(carrier.allowsEndpoint("userQuestions/holdTimeout"))
            assertFalse(carrier.allowsEndpoint("workspace.upload.open"))
            assertTrue(carrier.call("session/follow") is DshRpcResult.Error)
            assertTrue(carrier.call("bogus") is DshRpcResult.Error)
            assertTrue(rpc.calls.isEmpty())
            assertTrue(carrier.call("models/initializeDefaultModel") is DshRpcResult.Error)
            assertEquals("session/initializeDefaultModel", rpc.calls.single().second.str("endpoint"))
            assertEquals("harness.remote.call", rpc.calls.single().first)
            assertEquals("models/catalog", hostEndpoint("models/catalog", "0.2.3-alpha.4"))
            assertFalse(mayReplay("dsBot/call", wireObject("""{"endpoint":"memory-view","payload":{"regenerate":true}}""")))
            assertTrue(mayReplay("session/list", EMPTY))
        } finally { carrier.close() }
    }

    @Test fun streamIdsAreIndependentAndOneLinkCannotCloseItsSibling() = runBlocking {
        val rpc = FakeRpc()
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, STREAM_TRANSFER), "0.2.3")
        try {
            val chat = carrier.openLink()
            val workspace = carrier.openLink()
            val frames = Channel<JsonObject>(2)
            val lost = Channel<String>(2)
            chat.start({ frames.trySend(it) }, { _, _ -> lost.trySend("chat") })
            workspace.start({ frames.trySend(it) }, { _, _ -> lost.trySend("workspace") })
            chat.open("same", "session/follow", EMPTY)
            workspace.open("same", "workspace/follow", EMPTY)
            assertEquals(2, rpc.calls.size)
            val first = rpc.calls[0].second.str("streamId")
            val second = rpc.calls[1].second.str("streamId")
            assertNotEquals(first, second)
            assertTrue(rpc.calls[0].second["transferFrames"].flag() == true)
            chat.close()
            fun event(wire: String, value: String) = buildJsonObject {
                put("streamId", wire)
                put("hasValue", true)
                put("value", value)
            }
            rpc.onEvent!!("harness.remote.frame", event(first, "retired"), 64)
            rpc.onEvent!!("harness.remote.frame", event(second, "active"), 64)
            val frame = withTimeout(3000L) { frames.receive() }
            assertEquals("same", frame.str("streamId"))
            assertEquals("active", frame.str("value"))
            rpc.close()
            assertEquals("workspace", withTimeout(3000L) { lost.receive() })
            assertTrue(lost.tryReceive().isFailure)
        } finally { carrier.close() }
    }

    @Test fun transferReadReleasesHandleOnMalformedResult() = runBlocking {
        val rpc = FakeRpc { method, data ->
            when (method) {
                "harness.remote.call" -> throw DshRemoteException("RESPONSE_TOO_LARGE", "oversize")
                "harness.remote.transfer.commit" -> RpcReply(buildJsonObject {
                    put("transferId", data.str("transferId"))
                    put("kind", "chunked")
                    put("totalBytes", 3)
                    put("totalChunks", 1)
                })
                "harness.remote.transfer.read" -> RpcReply(buildJsonObject {
                    put("transferId", data.str("transferId"))
                    put("index", 1)
                    put("data", "e30K")
                })
                else -> RpcReply(EMPTY)
            }
        }
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, TRANSFER), null)
        try {
            assertTrue(runCatching { carrier.call("session/list") }.exceptionOrNull() is DshProtocolException)
            assertEquals("harness.remote.transfer.close", rpc.calls.last().first)
            assertEquals(1, rpc.calls.drop(1).map { it.second.str("transferId") }.distinct().size)
        } finally { carrier.close() }
    }

    @Test fun workspaceUploadIsTopLevelAndPinnedToOneLiveConnection() = runBlocking {
        val rpc = FakeRpc { method, data ->
            val id = data.str("uploadId")
            RpcReply(buildJsonObject {
                when (method) {
                    "workspace.upload.open" -> { put("uploadId", id); put("chunkBytes", 3) }
                    "workspace.upload.chunk" -> { put("uploadId", id); put("receivedBytes", 3) }
                    "workspace.upload.commit" -> { put("name", "x.txt"); put("path", "./x.txt"); put("bytes", 3) }
                    else -> error(method)
                }
            })
        }
        val carrier = RelayCarrier(rpc, setOf(REMOTE_V3, "workspace.upload.v1"), null)
        try {
            val connection = carrier.workspaceFileConnection!!
            val upload = WorkspaceFileUpload.capture(carrier, "session")!!
            assertTrue(runCatching { connection.request("session/prompt", EMPTY, 5.seconds) }.isFailure)
            assertEquals("x.txt", upload.upload("x.txt", 3, ByteArrayInputStream(byteArrayOf(1, 2, 3))))
            assertEquals(listOf("workspace.upload.open", "workspace.upload.chunk", "workspace.upload.commit"),
                rpc.calls.map { it.first })
            rpc.close()
            assertFalse(upload.active)
            assertNull(carrier.workspaceFileConnection)
        } finally { carrier.close() }
    }
}
