package io.github.kouzakiumi.dsh_pocket.terminal

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierLostException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A logical stream: items in wire order, an optional uplink, and detach. */
class TerminalStream(
    val items: Flow<JsonElement?>,
    private val sender: (JsonObject) -> Unit,
    private val canceller: () -> Unit,
) {
    fun send(value: JsonObject) = sender(value)
    fun cancel() = canceller()
}

/** The terminal calls of one carrier, over one shared link. Closing does not close the carrier. */
class TerminalApi(private val carrier: DshCarrier, private val current: () -> Boolean = { true }) {
    private val lock = Any()
    private val opening = Mutex()
    private var link: DshMuxLink? = null
    private val streams = HashMap<String, Channel<JsonElement?>>()
    private var closed = false

    val supported: Boolean
        get() = if (carrier.supportsUplink) {
            carrier.allowsEndpoint("terminal/attach")
        } else {
            listOf("follow", "write", "resize").all { carrier.allowsEndpoint("terminal/$it") }
        }

    internal fun supports(owner: String) = current() &&
        if (owner == HOST_TERMINAL_OWNER) carrier.hostTerminalEndpoints() else supported

    private fun checkEndpoint(endpoint: String) {
        if (!current()) throw DshClosedException("terminal owner retired")
        if (!carrier.allowsEndpoint(endpoint)) throw DshRemoteException("TERMINAL_DISABLED", "Terminal unavailable")
    }

    suspend fun environment(owner: String): TerminalEnvironment =
        TerminalEnvironment.fromJson(readWhenReady(current) { call(operation(owner, "environment"), ownerArgs(owner)) })

    /** Installed shells, the default first; the Host's own terminals offer no choice. */
    suspend fun shells(owner: String): List<TerminalShell> = if (owner == HOST_TERMINAL_OWNER) {
        emptyList()
    } else {
        (readWhenReady(current) { call("terminal/shells", ownerArgs(owner)) } as? JsonArray).orEmpty().mapNotNull { TerminalShell.fromJson(it) }
    }

    /** Terminals the Host keeps, exited ones included. Does not wake the Agent. */
    suspend fun list(owner: String): List<TerminalInfo> =
        TerminalInfo.listFromJson(readWhenReady(current) { call(operation(owner, "list"), ownerArgs(owner, "sessionId")) })

    /** Idempotent for an open [id]; a closed id can never be created again. */
    suspend fun create(
        owner: String, id: String, cols: Int, rows: Int, shellPath: String? = null, cwd: String? = null,
    ): TerminalInfo {
        val value = call(
            operation(owner, "create"),
            args(owner) {
                putJsonObject("request") {
                    put("id", id)
                    put("cols", cols)
                    put("rows", rows)
                    if (owner != HOST_TERMINAL_OWNER && shellPath != null) put("shellPath", shellPath)
                    if (owner == HOST_TERMINAL_OWNER && cwd != null) put("cwd", cwd)
                }
            },
        )
        return TerminalInfo.fromJson(value) ?: TerminalInfo(id, "", cols = cols, rows = rows)
    }

    suspend fun rename(owner: String, id: String, title: String) {
        require(title.isNotBlank() && title.length <= 120)
        call(operation(owner, "rename"), args(owner) {
            put("id", id)
            put("title", title)
        })
    }

    /** Ends the process tree and frees the slot; repeating it succeeds. */
    suspend fun close(owner: String, id: String) {
        call(operation(owner, "close"), args(owner) { put("id", id) })
    }

    /** Holds [id] so it is not reclaimed while the stream stays open. */
    suspend fun retain(owner: String, id: String): TerminalStream = open(
        operation(owner, "retain"),
        args(owner, "sessionId") { put("id", id) },
    )

    /**
     * A new attachment; it takes input control from older ones. Carriers without an uplink use
     * `follow` plus unary `write` and `resize`, run on [scope].
     */
    suspend fun attach(owner: String, id: String, scope: CoroutineScope): TerminalStream {
        if (carrier.supportsUplink && owner != HOST_TERMINAL_OWNER) {
            return open("terminal/attach", args(owner) { put("id", id) })
        }
        return follow(owner, id, scope)
    }

    /** Releases every stream and the link. Idempotent. */
    suspend fun dispose() {
        val old: DshMuxLink?
        val channels: List<Channel<JsonElement?>>
        synchronized(lock) {
            closed = true
            old = link
            link = null
            channels = streams.values.toList()
            streams.clear()
        }
        channels.forEach { it.close(DshClosedException("terminal closed")) }
        old?.close()
    }

    private fun operation(owner: String, name: String) =
        "${if (owner == HOST_TERMINAL_OWNER) "hostTerminal" else "terminal"}/$name"

    private fun ownerArgs(owner: String, key: String = "agentId") = args(owner, key) {}

    private fun args(owner: String, key: String = "agentId", more: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        if (owner != HOST_TERMINAL_OWNER) put(key, owner)
        more()
    }

    private suspend fun call(endpoint: String, args: JsonObject): JsonElement? {
        checkEndpoint(endpoint)
        return when (val result = carrier.call(endpoint, args)) {
            is DshRpcResult.Ok -> result.value
            is DshRpcResult.Error -> throw result.error
        }
    }

    private suspend fun connected(): DshMuxLink = opening.withLock {
        synchronized(lock) {
            if (closed) throw DshClosedException("terminal closed")
            link
        }?.let { return@withLock it }
        val created = readWhenReady({ synchronized(lock) { !closed } && current() }) { carrier.openLink() }
        val accepted = synchronized(lock) {
            if (!closed) link = created
            !closed
        }
        if (!accepted) {
            created.close()
            throw DshClosedException("terminal closed")
        }
        created.start(::receive) { failure, _ -> lost(created, failure) }
        created
    }

    private suspend fun open(endpoint: String, payload: JsonObject): TerminalStream {
        checkEndpoint(endpoint)
        val link = connected()
        checkEndpoint(endpoint)
        val id = UUID.randomUUID().toString()
        val items = Channel<JsonElement?>(Channel.UNLIMITED)
        synchronized(lock) {
            if (closed || this.link !== link) throw DshClosedException("terminal link closed")
            streams[id] = items
        }
        fun live() = synchronized(lock) { streams[id] === items }
        try {
            link.open(id, endpoint, buildJsonObject { put("args", payload) })
        } catch (error: Exception) {
            synchronized(lock) { streams.remove(id) }
            throw error
        }
        return TerminalStream(
            items.consumeAsFlow(),
            sender = { value ->
                checkEndpoint(endpoint)
                if (!live()) throw DshClosedException("terminal detached")
                link.sendItem(id, value)
            },
            canceller = {
                if (synchronized(lock) { streams.remove(id, items) }) {
                    items.close()
                    runCatching { link.cancel(id) }
                }
            },
        )
    }

    private fun receive(frame: JsonObject) {
        val id = frame.text("streamId") ?: return
        val items = synchronized(lock) { streams[id] } ?: return
        when (frame.text("type")) {
            "item" -> items.trySend(frame["value"])
            "end" -> {
                synchronized(lock) { streams.remove(id) }
                items.close()
            }
            "error" -> {
                synchronized(lock) { streams.remove(id) }
                val error = frame["error"] as? JsonObject
                items.close(
                    DshRemoteException(error?.text("code") ?: "failed", error?.text("message").orEmpty()),
                )
            }
        }
    }

    private fun lost(from: DshMuxLink, failure: DshCarrierLostException) {
        val channels: List<Channel<JsonElement?>>
        synchronized(lock) {
            if (link !== from) return
            link = null
            channels = streams.values.toList()
            streams.clear()
        }
        channels.forEach { it.close(failure) }
    }

    /**
     * One attachment over a carrier without uplink: commands go out one call at a time and are
     * acknowledged here once the call succeeded. A failed call ends the attachment with what
     * is still queued; nothing is sent twice.
     */
    private suspend fun follow(owner: String, id: String, scope: CoroutineScope): TerminalStream {
        val attachmentId = UUID.randomUUID().toString()
        fun target(more: JsonObjectBuilder.() -> Unit = {}) = args(owner) {
            put("id", id)
            put("attachmentId", attachmentId)
            more()
        }
        val source = open(operation(owner, "follow"), target())
        val out = Channel<JsonElement?>(Channel.UNLIMITED)
        // Calls and stream updates share the controller's dispatcher. Commands already
        // handed to this adapter can still be waiting behind a suspended unary call.
        val queue = ArrayDeque<Pair<Long, JsonObject>>()
        var inputEpoch = 0L
        var draining: Job? = null
        var closed = false
        var writable = false
        var sending = false
        val pump = scope.launch {
            try {
                source.items.collect { item ->
                    val map = item as? JsonObject ?: return@collect
                    val info = map["info"] as? JsonObject
                    when (map.text("type")) {
                        "snapshot", "state" -> if (info != null) {
                            writable = info.text("controllerId") == attachmentId &&
                                info.text("state") !in listOf("exited", "failed")
                            if (!writable) inputEpoch++
                            out.trySend(JsonObject(map + ("writable" to JsonPrimitive(writable))))
                        }
                        // Acknowledgements are made here, once the call succeeded.
                        "ack" -> Unit
                        else -> out.trySend(map)
                    }
                }
                out.close()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                out.close(error)
            } finally {
                closed = true
                queue.clear()
                draining?.cancel()
            }
        }

        fun ack(command: JsonObject, refusal: String? = null) {
            out.trySend(
                buildJsonObject {
                    put("type", "ack")
                    put("sequence", command.long("sequence") ?: 0)
                    if (refusal != null) put("refusal", refusal)
                },
            )
        }

        suspend fun drain() {
            try {
                while (!closed && queue.isNotEmpty()) {
                    val (epoch, command) = queue.removeFirst()
                    if (!writable || epoch != inputEpoch) {
                        // The state frame already revoked the old grant. Retire this
                        // sequence without revoking a newer grant on the same stream.
                        ack(command, if (writable) null else "read-only")
                        continue
                    }
                    if (command.text("type") == "resize") {
                        call(
                            operation(owner, "resize"),
                            target {
                                put("cols", command.int("cols") ?: 80)
                                put("rows", command.int("rows") ?: 24)
                            },
                        )
                    } else {
                        call(operation(owner, "write"), target { put("data", command.text("data").orEmpty()) })
                    }
                    ack(command)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                closed = true
                queue.clear()
                out.close(error)
                source.cancel()
            } finally {
                sending = false
            }
        }

        return TerminalStream(
            out.consumeAsFlow(),
            sender = { command ->
                checkEndpoint(operation(owner, if (command.text("type") == "resize") "resize" else "write"))
                if (closed) throw DshClosedException("terminal detached")
                queue.addLast(inputEpoch to command)
                if (!sending) {
                    sending = true
                    draining = scope.launch { drain() }
                }
            },
            canceller = {
                closed = true
                queue.clear()
                draining?.cancel()
                pump.cancel()
                out.close()
                source.cancel()
            },
        )
    }
}
