// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private const val CHUNK = 512 * 1024
private const val DIRECT = 2 * 1024 * 1024
private const val MAX_TRANSFER = 288 * 1024 * 1024
internal const val TRANSFER = "harness.remote.transfer.v1"
internal const val STREAM_TRANSFER = "harness.remote.stream.transfer.v1"

private fun chunks(bytes: Int) = (bytes + CHUNK - 1) / CHUNK

internal class RelayTransfers(private val rpc: TunnelRpc, private val capabilities: Set<String>) {
    // A JSON tree and its encoded form coexist. Bound aggregate reservations before
    // accepting a descriptor. File downloads in WorkspaceFileClient use bounded windows.
    private val budget = minOf(MAX_TRANSFER.toLong(), Runtime.getRuntime().maxMemory() / 8).toInt()
    private val reserved = AtomicInteger()

    private suspend fun <T> reserve(bytes: Int, action: suspend () -> T): T {
        if (bytes > budget) throw DshRemoteException("FRAME_TOO_LARGE", "FRAME_TOO_LARGE")
        if (reserved.addAndGet(bytes) > budget) {
            reserved.addAndGet(-bytes)
            throw DshRemoteException("RATE_LIMITED", "RATE_LIMITED")
        }
        return try { action() } finally { reserved.addAndGet(-bytes) }
    }

    private fun request(endpoint: String, args: JsonObject) = buildJsonObject {
        put("endpoint", endpoint)
        putJsonObject("payload") { put("args", args) }
    }

    fun fitsInlineFile(session: String, name: String, size: Int, receiptsSupported: Boolean): Boolean {
        if (size !in 1..30 * 1024 * 1024) return false
        val encodedBytes = (size + 2) / 3 * 4
        val args = buildJsonObject {
            put("agentId", session)
            putJsonObject("request") { put("name", name); put("data", "") }
        }
        val total = request("fileUploads/upload", args).toString().encodeToByteArray().size + encodedBytes
        return total <= DIRECT || TRANSFER in capabilities && total <= budget &&
            ("workspace.upload.v1" !in capabilities || receiptsSupported)
    }

    suspend fun call(endpoint: String, args: JsonObject, timeout: Duration): JsonObject {
        val request = request(endpoint, args)
        if (endpoint == "workspaceFiles/readBytes" && "workspace.read.binary.v1" in capabilities &&
            listOf("range", "offset", "length").none { it in args } &&
            (args["options"] as? JsonObject)?.containsKey("range") != true) {
            return binaryRead(request["payload"].obj(), timeout)
        }
        val encoded = request.toString().encodeToByteArray()
        val state = endpoint == "dsBot/call" && args["endpoint"].text() == "state"
        if (encoded.size <= DIRECT && !(state && TRANSFER in capabilities)) {
            try {
                return rpc.request("harness.remote.call", request, timeout).value.obj()
            } catch (e: DshRemoteException) {
                if (e.code != "RESPONSE_TOO_LARGE" || TRANSFER !in capabilities || !mayReplay(endpoint, args)) {
                    if (e.code == "METHOD_NOT_ALLOWED" || e.code == "gateway/invocation-unavailable") {
                        throw DshRemoteException(e.code, e.code, buildJsonObject {
                            put("endpoint", endpoint)
                            put("remote", true)
                        })
                    }
                    throw e
                }
            }
        }
        if (TRANSFER !in capabilities || encoded.size > MAX_TRANSFER) {
            throw DshRemoteException("FRAME_TOO_LARGE", "FRAME_TOO_LARGE")
        }
        val id = uuid7()
        return useTransfer(id) {
            reserve(encoded.size) {
                rpc.request("harness.remote.transfer.open", buildJsonObject {
                    put("transferId", id)
                    put("totalBytes", encoded.size)
                    put("totalChunks", chunks(encoded.size))
                }, timeout)
                repeat(chunks(encoded.size)) { index ->
                    val start = index * CHUNK
                    val part = encoded.copyOfRange(start, minOf(start + CHUNK, encoded.size))
                    rpc.request("harness.remote.transfer.chunk", buildJsonObject {
                        put("transferId", id)
                        put("index", index)
                        put("data", Base64.getEncoder().encodeToString(part))
                    }, timeout)
                }
            }
            val commit = rpc.request("harness.remote.transfer.commit", handle(id), timeout).value.obj()
            if (commit.str("kind") == "inline") commit["response"].obj()
            else read(id, commit, timeout)
        }
    }

    suspend fun frame(id: String, data: JsonObject): JsonObject {
        enforce(STREAM_TRANSFER in capabilities && "value" !in data)
        val descriptor = data["transfer"].obj()
        val handle = descriptor.str("transferId")
        return useTransfer(handle) {
            val result = withTimeoutOrNull(65_000L) { read(handle, descriptor, 65.seconds) }
                ?: throw DshTransportException("RPC_TIMEOUT")
            enforce(result.str("streamId") == id && result["hasValue"].flag() == true && "transfer" !in result)
            result
        }
    }

    private fun handle(id: String) = buildJsonObject { put("transferId", id) }

    private suspend fun <T> useTransfer(id: String, action: suspend () -> T): T {
        enforce(TRANSFER_ID.matches(id))
        try {
            return action()
        } finally {
            // Even an open timeout may leave a server allocation. Never switch connections.
            if (!rpc.lost.value) withContext(NonCancellable) {
                withTimeoutOrNull(5_000L) {
                    try { rpc.request("harness.remote.transfer.close", handle(id), 5.seconds) } catch (_: Exception) { }
                }
            }
        }
    }

    private suspend fun read(id: String, descriptor: JsonObject, timeout: Duration): JsonObject {
        val size = descriptor.num("totalBytes", 1, MAX_TRANSFER.toLong()).toInt()
        enforce(descriptor.str("kind") == "chunked" && descriptor.str("transferId") == id &&
            descriptor.num("totalChunks") == chunks(size).toLong())
        return reserve(size) {
            val out = ByteArray(size)
            repeat(chunks(size)) { index ->
                val chunk = rpc.request("harness.remote.transfer.read", buildJsonObject {
                    put("transferId", id)
                    put("index", index)
                }, timeout).value.obj()
                enforce(chunk.str("transferId") == id && chunk.num("index") == index.toLong())
                val expected = minOf(size - index * CHUNK, CHUNK)
                val encoded = chunk.str("data")
                enforce(encoded.length == (expected + 2) / 3 * 4)
                val data = try { Base64.getDecoder().decode(encoded) } catch (_: IllegalArgumentException) { invalid() }
                enforce(data.size == expected && Base64.getEncoder().encodeToString(data) == encoded)
                data.copyInto(out, index * CHUNK)
            }
            wireObject(out.decodeToString(throwOnInvalidSequence = true))
        }
    }

    private suspend fun binaryRead(payload: JsonObject, timeout: Duration): JsonObject {
        val opened = rpc.request("workspace.read.binary.open", buildJsonObject { put("payload", payload) }, timeout)
            .value.obj()
        if (opened.str("kind") == "inline") return opened["response"].obj()
        val id = opened.str("transferId")
        return useTransfer(id) {
            val metadata = opened["metadata"].obj()
            val ceiling = if ("workspace.upload.relay.100m.v1" in capabilities) 32 else 20
            val size = opened.num("totalBytes", 1, ceiling * 1024L * 1024L).toInt()
            enforce(opened.str("kind") == "chunked" && opened.num("totalChunks") == chunks(size).toLong() &&
                "data" !in metadata)
            reserve(size) {
                val out = ByteArray(size)
                repeat(chunks(size)) { index ->
                    val reply = rpc.request("workspace.read.binary.chunk", buildJsonObject {
                        put("transferId", id)
                        put("index", index)
                    }, timeout)
                    val result = reply.value.obj()
                    val data = reply.binary ?: invalid()
                    enforce(result.str("kind") == "workspace.binary.chunk" && result.str("transferId") == id &&
                        result.num("index") == index.toLong() && data.size == minOf(size - index * CHUNK, CHUNK))
                    data.copyInto(out, index * CHUNK)
                }
                buildJsonObject {
                    put("ok", true)
                    put("value", JsonObject(metadata + ("data" to JsonPrimitive(Base64.getEncoder().encodeToString(out)))))
                }
            }
        }
    }
}
