package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** One socket for the panels, status strips and deferred taps of this login.
 * State belongs to the UI dispatcher. OkHttp callbacks only post to a per-connection queue. */
internal class PluginStream(
    private val locale: String,
    private val connect: suspend (WebSocketListener, () -> Boolean) -> WebSocket,
) {
    private class Watch(
        val current: () -> Boolean,
        val target: PluginSubscription?,
        val onData: (JsonElement) -> Unit,
        val onStale: (Boolean) -> Unit,
        val onChanged: () -> Unit,
    )
    private var sequence = 0L
    private var loop: Job? = null
    private var socket: WebSocket? = null
    private val watches = mutableMapOf<String, Watch>()
    private val connection = MutableStateFlow<String?>(null)
    @Volatile private var fileSession: Any? = null
    private val files = PluginWebHost.views?.pluginFileBudget != null

    /** Membership in one negotiated welcome, revoked on changed or reconnect even if an id is reused. */
    fun fileOwner(stream: String?): () -> Boolean {
        val token = fileSession
        return { stream != null && token != null && fileSession === token && connection.value == stream }
    }
    private val waiting = mutableMapOf<String, CompletableDeferred<JsonObject?>>()
    private val early = linkedMapOf<String, Pair<Long, JsonObject>>()

    private fun add(watch: Watch): String {
        val key = watch.target?.sid ?: "h" + ++sequence
        watches[key] = watch
        if (loop == null) {
            loop = CoroutineScope(Dispatchers.Main).launch { follow() }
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
        fileSession = null
        connection.value = null
        early.clear()
        val pending = waiting.values.toList()
        waiting.clear()
        pending.forEach { it.complete(null) }
    }

    suspend fun watch(
        pkg: String, id: String, scope: JsonObject, current: () -> Boolean,
        initial: JsonElement = JsonNull, revision: String? = null,
        onData: (JsonElement) -> Unit, onStale: (ended: Boolean) -> Unit, onChanged: () -> Unit = {},
    ) {
        check(current())
        val sub = PluginSubscription("s" + ++sequence, pkg, id, scope, initial, revision)
        val key = add(Watch(current, sub, onData, onStale, onChanged))
        try { awaitCancellation() } finally { remove(key) }
    }

    /** Hold until the POST and any deferred answer complete. A reconnect invalidates
     * the old pending id. A missing welcome still permits an ordinary v1.0 POST. */
    suspend fun invoke(
        current: () -> Boolean, post: suspend (String?) -> JsonObject,
    ): JsonObject {
        check(current())
        val key = add(Watch(current, null, {}, {}, {}))
        try {
            val conn = withTimeoutOrNull(1000) { connection.filterNotNull().first() }
            check(current())
            val result = post(conn)
            check(current() && (conn == null || connection.value == conn))
            val pending = result["pending"] as? JsonObject ?: return result
            val id = checkNotNull(pending.field("id"))
            check(conn != null && id !in waiting)
            val duration = (pending["timeoutMs"].presetNumber() ?: 30_000L).coerceIn(1000L, 60_000L)
            val immediate = early.remove(id)?.takeIf { System.nanoTime() - it.first in 0L..5_000_000_000L }
            val reply = if (immediate != null) immediate.second else {
                val future = CompletableDeferred<JsonObject?>()
                waiting[id] = future
                try {
                    withTimeoutOrNull(duration + 1000L) { future.await() }
                } finally {
                    waiting.remove(id, future)
                    if (!future.isCompleted && connection.value == conn) {
                        socket?.send(buildJsonObject { put("t", "cancel"); put("pending", id) }.toString())
                    }
                }
            }
            check(current() && connection.value == conn && reply?.field("t") == "done")
            return checkNotNull(reply)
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
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { frames.close() }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { frames.close() }
            }
            try {
                // Capture stable owner predicates for the IO-side guard, never a mutable view of watches.
                val owners = watches.values.toList()
                val client = connect(listener) { driver.isActive && owners.any { it.current() } }
                socket = client
                client.send(buildJsonObject {
                    put("t", "hello"); putJsonArray("v") { add(1) }; put("locale", locale)
                    if (files) putJsonArray("features") { add("files") }
                }.toString())
                for (watch in watches.values) {
                    if (watch.current()) watch.target?.let { client.send(it.subscribe().toString()) }
                }
                while (watches.values.any { it.current() }) {
                    val raw = withTimeoutOrNull(30_000) { frames.receiveCatching() } ?: run {
                        client.send("""{"t":"ping"}""")
                        withTimeoutOrNull(30_000) { frames.receiveCatching() }
                    }
                    val text = raw?.getOrNull() ?: break
                    val frame = withContext(Dispatchers.Default) { Json.parseToJsonElement(text) as? JsonObject } ?: continue
                    receive(frame)
                    retry = 1000L
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A broken connection is re-established using the last delivered revisions.
            } finally {
                frames.cancel()
                if (driver == loop) reset()
            }
            delay(retry)
            retry = (retry * 2).coerceAtMost(30_000L)
        }
    }

    private fun receive(frame: JsonObject) {
        when (frame.field("t")) {
            "welcome" -> {
                val id = frame.field("conn")?.takeIf { frame["v"].presetNumber() == 1L }
                fileSession = if (files && id != null && JsonPrimitive("files") in (frame["features"] as? JsonArray).orEmpty()) Any() else null
                connection.value = id
            }
            "ping" -> socket?.send(buildJsonObject {
                put("t", "pong"); frame["at"]?.let { put("at", it) }
            }.toString())
            "changed" -> {
                if (fileSession != null) fileSession = Any()
                watches.values.toList().forEach { if (it.current()) it.onChanged() }
            }
            "done", "void" -> {
                val id = frame.field("pending") ?: return
                if (waiting[id]?.complete(frame) == null && connection.value != null) {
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
                    PluginSubscription.Update.Stale -> watch.onStale(false)
                    PluginSubscription.Update.End -> { remove(target.sid); watch.onStale(true) }
                    PluginSubscription.Update.Ignore -> Unit
                }
            }
        }
    }
}
