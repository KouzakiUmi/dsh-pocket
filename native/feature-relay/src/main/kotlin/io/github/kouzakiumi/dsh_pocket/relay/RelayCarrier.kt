// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

class RelaySession internal constructor(val id: String, private val tunnel: RelayCarrier) {
    val carrier: DshCarrier get() = tunnel
    val lost: StateFlow<Boolean> get() = tunnel.lost
    fun current(): Boolean = tunnel.current()
    suspend fun close() = tunnel.close()
}

private fun denied(endpoint: String) = DshRemoteException(
    "METHOD_NOT_ALLOWED", "METHOD_NOT_ALLOWED", buildJsonObject { put("endpoint", endpoint) },
)

private fun serviceError(error: JsonObject): DshRemoteException {
    val code = error.str("code")
    val details = error["details"] as? JsonObject ?: EMPTY
    // Service payload fields cannot prove an outer tunnel dispatch refusal.
    return DshRemoteException(code, error["message"].text() ?: code, JsonObject(details - "remote"))
}

/** Chat, workspace, terminal and agent consumers each own a mux link. Their stream
 * IDs are local to that link. Wire IDs are unique across all links on this Noise session. */
internal class RelayCarrier(
    private val rpc: TunnelRpc,
    private val negotiated: Set<String>,
    private val version: String?,
    private val valid: () -> Boolean = { true },
    backupPeer: BackupPeer? = null,
    internal val network: RelayNetwork? = null,
) : WorkspaceFileUploadCarrier {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val transfers = RelayTransfers(rpc, negotiated)
    private val closed = AtomicBoolean()
    internal val backup = backupPeer?.let { WorkspaceBackupTransfer(rpc, negotiated, it, ::current) }
    internal val web = RelayWebService(rpc, negotiated, ::current)
    internal val compactionPeer = backupPeer?.takeIf { COMPACTION_CAPABILITY in negotiated }

    /** The authenticated v3 connection alone owns this API. Keep its methods out of the generic
     * endpoint allowlist, including relay calls from extensions. */
    internal suspend fun compact(method: CompactMethod, session: String, id: String): JsonObject {
        if (!current() || compactionPeer == null) throw DshClosedException()
        val args = buildJsonObject {
            put("sessionId", session)
            put(if (method == CompactMethod.Submit) "requestId" else "operationId", id)
        }
        val result = rpc.request(method.wire, args, 30.seconds)
        currentCoroutineContext().ensureActive()
        if (!current()) throw DshClosedException()
        enforce(result.binary == null)
        return result.value.obj()
    }
    private val streams = mutableMapOf<String, Stream>()
    private val links = mutableSetOf<Link>()
    private val buffered = AtomicInteger()
    private val upload: WorkspaceFileConnection = object : WorkspaceFileConnection {
        override val capabilities get() = negotiated
        override suspend fun request(method: String, args: JsonObject, timeout: Duration): JsonElement? {
            if (workspaceFileConnection !== this) throw DshClosedException()
            if (method !in setOf("workspace.upload.open", "workspace.upload.chunk", "workspace.upload.commit",
                    "workspace.upload.abort")) throw denied(method)
            val result = rpc.request(method, args, timeout)
            if (workspaceFileConnection !== this) throw DshClosedException()
            return result.value
        }
    }
    val lost get() = rpc.lost
    override val kind = "remote-relay"
    override val supportsUplink = false
    override val hostVersion get() = version.takeIf { current() }
    override val peerCapabilities get() = negotiated
    override val workspaceFileConnection: WorkspaceFileConnection?
        get() = upload.takeIf { current() && "workspace.upload.v1" in negotiated }
    @Volatile private var issuedFileReceipt = false
    override fun canStagePromptFile(sessionId: String, name: String, size: Int): Boolean =
        current() && transfers.fitsInlineFile(sessionId, name, size, issuedFileReceipt)

    init {
        enforce("harness.remote.v3" in negotiated && "harness.remote.v1" !in negotiated)
        rpc.onEvent = ::receive
        scope.launch {
            lost.first { it }
            terminate(unexpected = true)
        }
    }

    fun current() = !closed.get() && !lost.value && valid()

    fun watchAccount(generation: StateFlow<Long>, expected: Long) {
        scope.launch {
            generation.first { it != expected }
            terminate(unexpected = true)
        }
    }

    override fun allowsEndpoint(endpoint: String) = endpoint in ALLOWED

    override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
        if (!current()) throw DshClosedException()
        if (!allowsEndpoint(endpoint) || endpoint in STREAMS) return DshRpcResult.Error(denied(endpoint))
        val actual = hostEndpoint(endpoint, version)
        val budget = timeout ?: if (actual == "speech/transcribe") 240.seconds else 65.seconds
        return try {
            val result = withTimeoutOrNull(budget) {
                withContext(Dispatchers.IO) { transfers.call(actual, args, budget) }
            } ?: throw DshTransportException("RPC_TIMEOUT")
            if (!current()) throw DshClosedException()
            when (result["ok"].flag()) {
                true -> {
                    val value = result["value"]?.takeUnless { it == JsonNull }
                    if (endpoint == "fileUploads/upload" && value is JsonObject && !value["receiptId"].text().isNullOrBlank()) {
                        issuedFileReceipt = true
                    }
                    DshRpcResult.Ok(value)
                }
                false -> DshRpcResult.Error(serviceError(result["error"].obj()))
                null -> invalid()
            }
        } catch (e: DshRemoteException) {
            DshRpcResult.Error(e)
        }
    }

    override suspend fun openLink(options: DshMuxOptions): DshMuxLink = synchronized(links) {
        if (!current()) throw DshClosedException()
        if (links.size >= 128) throw DshTransportException("RATE_LIMITED")
        Link().also { links.add(it) }
    }

    private class Event(val type: String, val data: JsonObject, val size: Int)

    private fun receive(name: String, data: JsonObject, bytes: Int) {
        if (!current() || name !in setOf("harness.remote.frame", "harness.remote.stream.closed")) return
        val wire = data["streamId"].text() ?: return
        val stream = synchronized(links) { streams[wire] } ?: return
        if (buffered.addAndGet(bytes) > 2 * LARGE_SECURE_BYTES || stream.events.trySend(Event(name, data, bytes)).isFailure) {
            buffered.addAndGet(-bytes)
            if (stream.active()) throw DshCarrierLostException("SLOW_CONSUMER")
        }
    }

    private inner class Stream(val link: Link, val local: String, val wire: String = uuid7()) {
        val events = Channel<Event>(128, onUndeliveredElement = { buffered.addAndGet(-it.size) })
        var reader: Job? = null
        fun active() = synchronized(links) { streams[wire] === this && current() }

        suspend fun consume() {
            try {
                for (event in events) {
                    try {
                        if (!active()) return
                        val data = event.data
                        if (event.type == "harness.remote.frame") {
                            if (data["hasValue"].flag() != true) continue
                            val item = if ("transfer" in data) transfers.frame(wire, data) else data
                            if (active()) link.emit(local, "item", item["value"] ?: JsonNull)
                            continue
                        }
                        when (data["reason"].text()) {
                            "peer-disconnected" -> terminate(unexpected = true)
                            "failed" -> {
                                val failure = data["failure"] as? JsonObject
                                val error = if (failure == null) DshRemoteException("internal", "internal")
                                    else serviceError(failure)
                                if (remove(this)) link.error(local, error)
                            }
                            else -> if (remove(this)) link.emit(local, "end")
                        }
                        return
                    } finally {
                        buffered.addAndGet(-event.size)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(DshRemoteException("INVALID_MESSAGE", "INVALID_MESSAGE"))
            }
        }

        fun fail(error: DshRemoteException) {
            if (remove(this)) {
                closeRemote()
                link.error(local, error)
            }
        }

        fun closeRemote() {
            if (!current()) return
            scope.launch {
                try {
                    rpc.request("harness.remote.stream.close", buildJsonObject { put("streamId", wire) }, 15.seconds)
                } catch (_: Exception) { }
            }
        }
    }

    private fun remove(stream: Stream): Boolean = synchronized(links) {
        if (streams.remove(stream.wire) == null) return@synchronized false
        stream.link.localStreams.remove(stream.local)
        stream.events.cancel()
        true
    }

    private inner class Link : DshMuxLink {
        val localStreams = mutableMapOf<String, Stream>()
        @Volatile private var ended = false
        private var started = false
        private var frame: DshMuxFrameHandler? = null
        private var loss: DshMuxLossHandler? = null

        override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
            val failed = synchronized(links) {
                check(!started)
                started = true
                if (!ended && current()) {
                    frame = onFrame
                    loss = onLost
                    false
                } else true
            }
            if (failed) onLost(DshCarrierLostException("TRANSPORT_CLOSED"), null)
        }

        fun emit(local: String, type: String, value: JsonElement? = null) {
            val handler = synchronized(links) { if (ended || !current()) null else frame } ?: return
            handler(buildJsonObject {
                put("type", type)
                put("streamId", local)
                if (type == "item") put("value", value ?: JsonNull)
                if (type == "error") put("error", value ?: EMPTY)
            })
        }

        fun error(local: String, failure: DshRemoteException) = emit(local, "error", buildJsonObject {
            put("code", failure.code)
            put("message", failure.message)
            put("details", failure.details ?: EMPTY)
        })

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            if (endpoint !in STREAMS) {
                scope.launch { error(streamId, denied(endpoint)) }
                return
            }
            val stream = synchronized(links) {
                if (ended || !current()) throw DshClosedException()
                check(started && streamId.isNotEmpty() && streamId !in localStreams)
                if (streams.size >= 128) throw DshTransportException("RATE_LIMITED")
                Stream(this, streamId).also {
                    localStreams[streamId] = it
                    streams[it.wire] = it
                }
            }
            stream.reader = scope.launch { stream.consume() }
            // Register the receiver before dispatch. Early items can precede the open ack.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (!stream.active()) return@launch
                    rpc.request("harness.remote.stream.open", buildJsonObject {
                        put("streamId", stream.wire)
                        put("endpoint", hostEndpoint(endpoint, version))
                        put("payload", payload)
                        if (STREAM_TRANSFER in negotiated) put("transferFrames", true)
                    }, 15.seconds)
                    if (!stream.active()) stream.closeRemote()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (current()) stream.fail(e as? DshRemoteException ?: DshRemoteException("RPC_TIMEOUT", "RPC_TIMEOUT"))
                }
            }
        }

        override fun cancel(streamId: String) {
            val stream = synchronized(links) { localStreams[streamId] } ?: return
            if (remove(stream)) {
                stream.reader?.cancel()
                stream.closeRemote()
            }
        }

        override fun sendItem(streamId: String, value: JsonElement?) = throw UnsupportedOperationException()
        override fun endUplink(streamId: String) = throw UnsupportedOperationException()

        fun finish(unexpected: Boolean) {
            val callback = synchronized(links) {
                if (ended) return
                ended = true
                links.remove(this)
                frame = null
                loss.also { loss = null }
            }
            synchronized(links) { localStreams.keys.toList() }.forEach(::cancel)
            if (unexpected) callback?.invoke(DshCarrierLostException("TRANSPORT_CLOSED"), null)
        }

        override suspend fun close(code: Int, reason: String) = finish(false)
    }

    private fun terminate(unexpected: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        rpc.onEvent = null
        try {
            synchronized(links) { links.toList() }.forEach { link ->
                try { link.finish(unexpected) } catch (_: Exception) { }
            }
        } finally {
            scope.cancel()
            rpc.close()
        }
    }

    override suspend fun close() = terminate(unexpected = false)
}
