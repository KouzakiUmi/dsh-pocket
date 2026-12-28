package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierLostException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxFrameHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLossHandler
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Maps the read-only agentBackends/watch contract to Desktop attach and link. */
internal class DesktopAgentLink(
    private val carrier: ComputerAgentCarrier,
    private val readyTimeout: Duration,
) : DshMuxLink {
    private val watches = mutableMapOf<String, DesktopAgentWatch>()
    private var closed = false
    private var deliver: DshMuxFrameHandler? = null
    private var lost: DshMuxLossHandler? = null

    override fun start(onFrame: DshMuxFrameHandler, onLost: DshMuxLossHandler) {
        synchronized(this) {
            if (closed) throw DshClosedException()
            check(deliver == null)
            deliver = onFrame
            lost = onLost
        }
    }

    override fun open(streamId: String, endpoint: String, payload: JsonObject) {
        carrier.checkLive()
        require(endpoint == AGENT_WATCH && streamId.isNotEmpty())
        val args = payload["args"] as? JsonObject ?: throw DshProtocolException("Missing Agent Host watch args")
        val request = args.fields()
        val key = request.text("key")?.takeIf { it.isNotBlank() && it.length <= 1024 }
        val node = request.text("node")?.takeIf { it.isNotBlank() && it.length <= 64 }
        val replayChunks = request.flag("replayChunks") == true
        require((key != null) != (node != null))
        require(request.size == 1 || (key != null && replayChunks && request.size == 2))
        val watch = DesktopAgentWatch(carrier, this, streamId, key, node, replayChunks)
        synchronized(this) {
            if (closed || deliver == null) throw DshClosedException("Agent link closed")
            require(streamId !in watches)
            watches[streamId] = watch
        }
        watch.begin(readyTimeout)
    }

    fun publish(watch: DesktopAgentWatch, frame: JsonObject) {
        val callback = synchronized(this) {
            if (closed || watches[watch.id] !== watch) null else deliver
        }
        callback?.invoke(frame)
    }

    fun disconnect(failure: Throwable) = retire(failure)

    override fun sendItem(streamId: String, value: JsonElement?) {
        throw DshProtocolException("Desktop watches are read-only")
    }

    override fun endUplink(streamId: String) = Unit

    override fun cancel(streamId: String) {
        synchronized(this) { watches.remove(streamId) }?.close()
    }

    override suspend fun close(code: Int, reason: String) = retire(null)

    private fun retire(error: Throwable?) {
        val pending: List<DesktopAgentWatch>
        val handler: DshMuxLossHandler?
        synchronized(this) {
            if (closed) return
            closed = true
            pending = watches.values.toList()
            watches.clear()
            handler = lost
            lost = null
            deliver = null
        }
        carrier.forget(this)
        pending.forEach { it.close() }
        if (error != null) handler?.invoke(DshCarrierLostException("Agent link lost"), error)
    }
}

/**
 * Desktop owns attachments and Hive links per socket. A socket per watch lets
 * cancellation detach exactly its own session, without a remote session close
 * or an unlink on another screen's feed.
 */
internal class DesktopAgentWatch(
    private val carrier: ComputerAgentCarrier,
    private val owner: DesktopAgentLink,
    val id: String,
    private val key: String?,
    private val node: String?,
    private val replayChunks: Boolean,
) : Closeable {
    private val stopped = AtomicBoolean()
    @Volatile private var attached = false
    private val socket = DesktopAgentSocket(carrier, ::push) { if (!stopped.get()) owner.disconnect(it) }

    fun begin(timeout: Duration) {
        carrier.scope.launch {
            try {
                carrier.connect(socket)
                withTimeout(timeout.inWholeMilliseconds) { socket.ready.await() }
                val command = buildJsonObject {
                    if (key != null) {
                        put("op", "attach")
                        put("key", key)
                        if (replayChunks) put("replayChunks", true)
                    } else {
                        put("op", "link")
                        put("node", checkNotNull(node))
                    }
                }
                socket.exchange(command, ::reply)
            } catch (error: Exception) {
                if (!stopped.get()) owner.disconnect(DshTransportException("Agent watch unavailable", error))
            }
        }
    }

    private fun reply(value: JsonObject) {
        if (stopped.get()) return
        if (value.flag("ok") != true) {
            val error = value["error"] as? JsonObject ?: throw DshProtocolException("Invalid watch refusal")
            owner.publish(this, buildJsonObject {
                put("type", "error")
                put("streamId", id)
                put("error", error)
            })
            owner.cancel(id)
            return
        }
        val snapshot = value["result"] as? JsonObject ?: throw DshProtocolException("Missing watch snapshot")
        if (key != null && snapshot.text("key") != key) throw DshProtocolException("Wrong Agent session")
        if (node != null) {
            if (snapshot.text("node").isNullOrBlank()) throw DshProtocolException("Missing Hive host")
            carrier.reserve(node, this)
            if (stopped.get()) {
                carrier.release(node, this)
                return
            }
        }
        attached = true
        item(snapshot)
    }

    private fun push(message: JsonElement) {
        if (stopped.get() || !attached) return
        when {
            message is JsonArray && node != null -> item(buildJsonObject { put("frames", JsonArray(listOf(message))) })
            message is JsonObject && key != null && message.text("key") == key &&
                message.text("op") in setOf("events", "closed") -> item(message)
            message is JsonObject && message.text("op") == "install-progress" -> item(message)
        }
    }

    private fun item(value: JsonObject) = owner.publish(this, buildJsonObject {
        put("type", "item")
        put("streamId", id)
        put("value", value)
    })

    @Synchronized
    fun send(frames: JsonArray) {
        if (stopped.get() || !attached || node == null) throw DshClosedException("Hive feed unavailable")
        if (frames.size > 64 || frames.any { it !is JsonArray }) throw DshProtocolException("Invalid Hive frames")
        for (frame in frames) socket.send(frame)
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        if (node != null) carrier.release(node, this)
        socket.close()
    }
}
