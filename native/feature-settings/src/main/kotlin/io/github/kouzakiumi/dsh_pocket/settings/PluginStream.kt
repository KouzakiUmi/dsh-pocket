package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** The stream can deliver done before the POST returns or while an immediate picker is open. */
internal class PluginPending(body: JsonObject, private val sendCancel: (JsonObject) -> Unit) {
    val id = checkNotNull(body.field("id"))
    val label = body.field("label")?.caption(16)?.ifBlank { null }
    private val duration = (body["timeoutMs"].presetNumber() ?: 30_000L).coerceIn(1000L, 60_000L)
    private val started = System.nanoTime()
    private val result = CompletableDeferred<JsonObject>()
    val active get() = result.isActive

    fun receive(frame: JsonObject) {
        if (frame.field("pending") == id && frame.field("t") in setOf("done", "void")) result.complete(frame)
    }

    fun disconnect() { result.completeExceptionally(PluginFailure("no-stream")) }

    fun cancel() {
        if (!active) return
        // Cancelling can synchronously resume the waiter and release the last socket lease.
        sendCancel(buildJsonObject { put("t", "cancel"); put("pending", id) })
        result.cancel()
    }

    suspend fun await(now: Long = System.nanoTime()): JsonObject {
        val remaining = duration + 1000L - (now - started) / 1_000_000L
        val frame = if (!active) result.await() else withTimeoutOrNull(remaining) { result.await() }
            ?: throw PluginFailure("timeout")
        if (frame.field("t") == "void") throw PluginFailure(frame.field("reason") ?: "error")
        return frame
    }
}

/** One socket for the panels, status strips and deferred taps of this login.
 * State belongs to the UI dispatcher. OkHttp callbacks only post to a per-connection queue. */
internal class PluginStream(
    private val locale: String,
    private val ui: CoroutineScope? = null,
    private val onDenied: (PluginLoadFailure) -> Unit = {},
    private val connect: suspend (WebSocketListener, () -> Boolean) -> WebSocket,
) {
    private class Watch(
        val current: () -> Boolean,
        val target: PluginSubscription?,
        val onData: (JsonElement) -> Unit,
        val onStale: (Boolean) -> Unit,
        val onChanged: () -> Unit,
        val lost: () -> Unit = {},
        val onEnd: ((String) -> Unit)? = null,
        val onSynced: () -> Unit = {},
    )
    private var sequence = 0L
    private var loop: Job? = null
    private var socket: WebSocket? = null
    private val watches = mutableMapOf<String, Watch>()
    private val connection = MutableStateFlow<String?>(null)
    @Volatile private var epoch: Any? = null
    var negotiated: Set<String> = emptySet()
        private set
    private var offered = emptySet<String>()
    private val surfaces = mutableMapOf<Any, Set<String>>()
    private var requested = emptySet<String>()

    fun declare(runtime: Any, features: Set<String>?) {
        if (surfaces[runtime] == features) return
        if (features.isNullOrEmpty()) surfaces.remove(runtime) else surfaces[runtime] = features
        val next = surfaces.values.flatten().toSet()
        if (requested == next) return
        requested = next
        // Features are part of hello, not a mutable grant on an existing socket.
        if (socket != null && offered != requested) {
            epoch = null
            connection.value = null
            disconnectPending()
            watches.values.toList().forEach { it.lost() }
            socket?.cancel()
        }
    }

    private class Micro(val channel: PluginMicroChannel, val current: () -> Boolean) {
        val pending = Channel<Pair<Any, JsonObject>>(Channel.CONFLATED)
    }
    private val captions = mutableMapOf<String, Micro>()

    /** Membership in one negotiated welcome, revoked on changed or reconnect even if an id is reused. */
    fun owner(stream: String?): () -> Boolean {
        val token = epoch
        return { stream != null && token != null && epoch === token && connection.value == stream }
    }

    fun fileOwner(stream: String?): () -> Boolean = if ("files" in negotiated) owner(stream) else ({ false })

    /** Keep the exact welcome alive beyond the invocation. Never replay a lease on reconnect. */
    fun hold(current: () -> Boolean, lost: () -> Unit): () -> Unit {
        val key = add(Watch(current, null, {}, {}, {}, lost))
        return { remove(key) }
    }

    /** Static panels need changed but have no data source to subscribe to yet.
     * A welcome closes the gap before hello or during a disconnect. A changed
     * frame already invalidates the directory, independently of this callback. */
    suspend fun observeCatalog(
        current: () -> Boolean, onDenied: ((String) -> Unit)? = null, onWelcome: () -> Unit,
    ) {
        if (!current()) return
        val key = add(Watch(current, null, {}, {}, {}, onEnd = onDenied))
        try {
            connection.filterNotNull().collect { if (current()) onWelcome() }
        } finally {
            remove(key)
        }
    }

    fun event(valid: () -> Boolean, lease: String, seq: Int, kind: String, reason: String?) {
        val frame = pluginCapabilityEvent(negotiated, lease, seq, kind, reason) ?: return
        if (valid()) socket?.send(frame.toString())
    }

    private fun subscribe(sid: String, sub: Micro) {
        if (!sub.current() || "micro" !in negotiated) sub.pending.close()
        else socket?.send(sub.channel.subscribe(sid).toString())
    }

    suspend fun micro(pkg: String, id: String, scope: JsonObject, current: () -> Boolean, data: (JsonObject) -> Unit) {
        if (!current() || captions.size >= 8 || captions.values.count { it.channel.pkg == pkg } >= 2) return
        val sid = "m" + ++sequence
        val sub = Micro(PluginMicroChannel(pkg, id, scope), current)
        val release = hold(current) {}
        captions[sid] = sub
        try {
            if (connection.value != null) subscribe(sid, sub)
            var last: JsonObject? = null
            for ((token, value) in sub.pending) {
                if (!current()) break
                if (token !== epoch || value == last) continue
                last = value
                data(value)
                delay(100)
            }
        } finally {
            if (captions.remove(sid) != null && connection.value != null && "micro" in negotiated) {
                socket?.send(buildJsonObject { put("t", "micro.unsub"); put("sub", sid) }.toString())
            }
            release()
        }
    }
    private val waiting = mutableMapOf<String, PluginPending>()
    private val early = linkedMapOf<String, Pair<Long, JsonObject>>()

    private fun add(watch: Watch): String {
        val key = watch.target?.sid ?: "h" + ++sequence
        watches[key] = watch
        if (loop?.isActive != true) {
            loop = (ui ?: CoroutineScope(Dispatchers.Main)).launch { follow() }
        } else watch.target?.let { socket?.send(it.subscribe().toString()) }
        return key
    }

    private fun remove(key: String) {
        if (watches.remove(key)?.target != null) {
            socket?.send(buildJsonObject { put("t", "unsub"); put("sub", key) }.toString())
        }
        if (watches.isEmpty()) {
            loop?.cancel()
            loop = null
            reset()
        }
    }

    private fun reset() {
        socket?.close(1000, null)
        socket = null
        epoch = null
        negotiated = emptySet()
        connection.value = null
        watches.values.toList().forEach { it.lost() }
        disconnectPending()
    }

    private fun disconnectPending() {
        early.clear()
        val pending = waiting.values.toList()
        waiting.clear()
        pending.forEach { it.disconnect() }
    }

    private fun denied(reason: String) {
        val retired = watches.values.toList()
        watches.clear()
        loop = null
        reset()
        captions.values.toList().forEach { it.pending.close() }
        captions.clear()
        onDenied(pluginAccessFailure(reason))
        for (watch in retired) {
            watch.target?.end()
            if (!watch.current()) continue
            if (watch.onEnd != null) watch.onEnd.invoke(reason)
            else if (watch.target != null) watch.onStale(true)
            else watch.lost()
        }
    }

    suspend fun watch(
        feed: PluginFeed, current: () -> Boolean,
        onData: (JsonElement) -> Unit, onStale: (ended: Boolean) -> Unit, onChanged: () -> Unit = {},
        onLost: () -> Unit = {}, onEnd: ((String) -> Unit)? = null, onSynced: () -> Unit = {},
    ) {
        check(current())
        val sub = PluginSubscription("s" + ++sequence, feed)
        val key = add(Watch(current, sub, onData, onStale, onChanged, onLost, onEnd, onSynced))
        try { awaitCancellation() } finally { remove(key) }
    }

    /** Hold until the POST and any deferred answer complete. A reconnect invalidates
     * the old pending id. A missing welcome still permits an ordinary v1.0 POST. */
    suspend fun invoke(
        current: () -> Boolean, post: suspend (String?) -> JsonObject,
        acknowledge: suspend (String?, JsonObject) -> Unit, pending: (PluginPending) -> (() -> Unit),
    ): JsonObject? {
        check(current())
        val key = add(Watch(current, null, {}, {}, {}))
        try {
            val conn = withTimeoutOrNull(1000) { connection.filterNotNull().first() }
            check(current())
            // A rejected upgrade is not a legacy host without a stream. Do not send a fallback POST.
            if (key !in watches) throw PluginFailure("no-stream")
            val sameWelcome = owner(conn)
            val result = post(conn)
            val body = result["pending"] as? JsonObject
            if ((conn != null || body != null) && !sameWelcome()) throw PluginFailure("no-stream")
            if (body == null) {
                if (current()) acknowledge(conn, result)
                return null
            }
            val work = PluginPending(body) { if (sameWelcome()) socket?.send(it.toString()) }
            check(work.id !in waiting)
            waiting[work.id] = work
            var clear: (() -> Unit)? = null
            try {
                early.remove(work.id)?.takeIf { System.nanoTime() - it.first in 0L..5_000_000_000L }
                    ?.let { work.receive(it.second) }
                if (!current()) throw CancellationException()
                acknowledge(conn, result)
                if (!current()) throw CancellationException()
                if (work.active) clear = pending(work)
                val reply = work.await()
                if (!current()) throw CancellationException()
                if (!sameWelcome()) throw PluginFailure("no-stream")
                return reply
            } finally {
                clear?.invoke()
                waiting.remove(work.id, work)
                work.cancel()
            }
        } finally { remove(key) }
    }

    private suspend fun follow() {
        var retry = 1000L
        val driver = currentCoroutineContext().job
        while (driver.isActive && watches.values.any { it.current() }) {
            val frames = Channel<String>(32)
            val listener = object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.length > 4 * 1024 * 1024 || !frames.trySend(text).isSuccess) {
                        frames.close()
                        webSocket.cancel()
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code ?: 0
                    if (code == 401 || code == 403) frames.close(DshHttpException(code, "Plugin access denied"))
                    else frames.close()
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
            }
            try {
                // Capture stable owner predicates for the IO-side guard, never a mutable view of watches.
                val owners = watches.values.toList()
                val client = connect(listener) { driver.isActive && owners.any { it.current() } }
                socket = client
                offered = requested
                client.send(buildJsonObject {
                    put("t", "hello"); putJsonArray("v") { add(1) }; put("locale", locale)
                    if (offered.isNotEmpty()) putJsonArray("features") { offered.sorted().forEach { add(it) } }
                }.toString())
                for (watch in watches.values) {
                    if (watch.current()) watch.target?.let { client.send(it.subscribe().toString()) }
                }
                while (watches.values.any { it.current() }) {
                    val raw = withTimeoutOrNull(30_000) { frames.receiveCatching() } ?: run {
                        client.send("""{"t":"ping"}""")
                        withTimeoutOrNull(30_000) { frames.receiveCatching() }
                    }
                    raw?.exceptionOrNull()?.let { throw it }
                    val text = raw?.getOrNull() ?: break
                    val frame = withContext(Dispatchers.Default) { Json.parseToJsonElement(text) as? JsonObject } ?: continue
                    receive(frame, text)
                    retry = 1000L
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (failure.revokesPluginAccess()) {
                    if (driver == loop) denied(failure.panelFailureCode())
                    return
                }
                // A broken connection is re-established using the last delivered revisions.
            } finally {
                frames.cancel()
                if (driver == loop) reset()
            }
            delay(retry)
            retry = (retry * 2).coerceAtMost(30_000L)
        }
    }

    private fun receive(frame: JsonObject, raw: String) {
        when (frame.field("t")) {
            "welcome" -> {
                val id = frame.field("conn")?.takeIf { frame["v"].presetNumber() == 1L }
                if (epoch != null) {
                    epoch = null
                    disconnectPending()
                    watches.values.toList().forEach { it.lost() }
                }
                epoch = id?.let { Any() }
                negotiated = if (id == null) emptySet() else (frame["features"] as? JsonArray).orEmpty()
                    .mapNotNull { it.presetString() }.intersect(offered)
                connection.value = id
                captions.toMap().forEach { (sid, sub) -> subscribe(sid, sub) }
            }
            "micro.data", "micro.end" -> {
                val token = epoch ?: return
                if ("micro" !in negotiated || raw.length > 4096 || raw.toByteArray().size > 4096) return
                val sid = frame.field("sub") ?: return
                val sub = captions[sid]?.takeIf { it.current() } ?: return
                if (frame.field("t") == "micro.end") captions.remove(sid)?.pending?.close()
                else sub.channel.receive(frame)?.let { sub.pending.trySend(token to it) }
            }
            "ping" -> socket?.send(buildJsonObject {
                put("t", "pong"); frame["at"]?.let { put("at", it) }
            }.toString())
            "changed" -> {
                if (epoch != null) epoch = Any()
                disconnectPending()
                pluginSurfaceRevision.longValue++
                watches.values.toList().forEach { if (it.target == null) it.lost() }
                watches.values.toList().forEach { if (it.current()) it.onChanged() }
            }
            "done", "void" -> {
                val id = frame.field("pending") ?: return
                if (waiting[id]?.receive(frame) == null && connection.value != null) {
                    if (early.size >= 8) early.remove(early.keys.first())
                    early[id] = System.nanoTime() to frame
                }
            }
            else -> {
                val watch = watches[frame.field("sub")]?.takeIf { it.current() } ?: return
                val target = watch.target ?: return
                when (target.receive(frame)) {
                    PluginSubscription.Update.Resubscribe -> socket?.send(target.subscribe().toString())
                    PluginSubscription.Update.Data -> watch.onData(target.data)
                    PluginSubscription.Update.Sync -> watch.onSynced()
                    PluginSubscription.Update.Stale -> watch.onStale(false)
                    PluginSubscription.Update.End -> {
                        remove(target.sid)
                        watch.onEnd?.invoke(frame.field("reason") ?: "error") ?: watch.onStale(true)
                    }
                    PluginSubscription.Update.Ignore -> Unit
                }
            }
        }
    }
}
