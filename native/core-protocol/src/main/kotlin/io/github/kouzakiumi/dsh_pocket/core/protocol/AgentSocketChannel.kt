package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Formal Agent RPC and watch transport over one [DshCarrier].
 *
 * Unary calls use `agentBackends/call`; attachments use one logical
 * `agentBackends/watch` stream on a shared `remote.mux` link. A lost link
 * invalidates every attachment and emits [AgentPush.Down], but requests are
 * never replayed.
 */
class AgentSocketChannel(private val carrier: DshCarrier) : AgentChannel {
    /** Only compare by reference. Independent page sockets can use the same authenticated carrier. */
    val connectionIdentity: Any get() = carrier
    val canCall: Boolean get() = !closed.get() && carrier.allowsEndpoint(CALL_ENDPOINT)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closed = AtomicBoolean()
    private val lock = Any()
    private val linkMutex = Mutex()
    private var link: AgentLink? = null
    private val watches = mutableMapOf<String, AgentWatch>()
    private val attaching = mutableMapOf<String, AgentOperation>()
    private val pending = mutableSetOf<AgentOperation>()
    private val feeds = mutableSetOf<AgentFeed>()
    @Volatile private var pendingDown: CompletableDeferred<Unit>? = null
    private val pushEvents = Channel<AgentPush>(Channel.UNLIMITED)

    /** Broadcast pushes for attachments and feed links owned by this channel. */
    val pushes: SharedFlow<AgentPush> = pushEvents.receiveAsFlow()
        .shareIn(scope, SharingStarted.Eagerly, replay = 0)

    override suspend fun request(
        op: String,
        args: JsonObject,
        timeout: Duration,
    ): JsonElement? {
        checkOpen()
        require(op.isNotBlank() && "op" !in args) { "expected a single agent operation" }
        require(timeout > Duration.ZERO) { "agent timeout must be positive" }
        val operation = AgentOperation()
        synchronized(lock) {
            if (closed.get()) throw DshClosedException("agent channel closed")
            pending.add(operation)
        }
        operation.job = scope.launch {
            try {
                operation.reply.complete(requestInternal(op, args, timeout, operation))
            } catch (error: Throwable) {
                operation.reply.completeExceptionally(error)
            }
        }
        return try {
            withTimeout(timeout.inWholeMilliseconds) { operation.reply.await() }
        } catch (_: TimeoutCancellationException) {
            operation.current = false
            operation.job?.cancel()
            val error = DshTransportException("agent channel: $op timed out")
            operation.watch?.let { removeWatch(it, error) }
            throw operation.failure(error)
        } catch (cancelled: CancellationException) {
            operation.current = false
            operation.job?.cancel()
            operation.watch?.let { removeWatch(it, cancelled) }
            throw cancelled
        } catch (error: Exception) {
            throw operation.failure(error)
        } finally {
            operation.current = false
            synchronized(lock) {
                pending.remove(operation)
                operation.attachmentKey?.let { key ->
                    if (attaching[key] === operation) attaching.remove(key)
                }
            }
        }
    }

    /** Fetches and decodes one Host image with the Dart client's byte budgets. */
    suspend fun image(key: String, id: String): ByteArray {
        checkOpen()
        require(key.isNotBlank() && id.isNotBlank()) { "agent image key and id are required" }
        if (!carrier.allowsEndpoint(IMAGE_ENDPOINT)) throw unsupported()
        val result = carrier.call(
            IMAGE_ENDPOINT,
            buildJsonObject {
                putJsonObject("request") {
                    put("key", key)
                    put("id", id)
                }
            },
            IMAGE_TIMEOUT,
        ).unwrap()?.jsonObject ?: throw DshProtocolException("agent image returned no result")
        val encoded = result.string("base64") ?: throw DshProtocolException("agent image returned no base64 data")
        if (encoded.length > MAX_BASE64) throw DshProtocolException("agent image exceeds its encoded byte budget")
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw DshProtocolException("agent image contains invalid base64")
        }
        if (bytes.size > MAX_IMAGE_BYTES) throw DshProtocolException("agent image exceeds its byte budget")
        return bytes
    }

    /**
     * Links this channel to [node]. The first watch frame names the Host; later
     * `frames` arrays are delivered to [onFrame] in wire order.
     */
    suspend fun link(
        node: String,
        onFrame: (JsonElement) -> Unit,
        timeout: Duration = LINK_TIMEOUT,
    ): AgentFeedLink? {
        checkOpen()
        require(node.isNotBlank()) { "agent link node is required" }
        require(timeout > Duration.ZERO) { "agent link timeout must be positive" }
        if (!carrier.allowsEndpoint(WATCH_ENDPOINT)) throw unsupported()
        val feed = AgentFeed(node)
        synchronized(lock) {
            if (closed.get()) throw DshClosedException("agent channel closed")
            feeds.add(feed)
        }
        try {
            pendingDown?.await()
            val agentLink = currentLink()
            feed.onFailed = { agentLink.fail(it) }
            feed.bind(agentLink.open(WATCH_ENDPOINT, nodeRequest(node), feed::receive, feed::fail))
            val first = withTimeout(timeout.inWholeMilliseconds) { feed.first.await() }
            val host = first.string("node")?.takeIf { it.isNotBlank() } ?: run {
                feed.close()
                synchronized(lock) { feeds.remove(feed) }
                return null
            }
            feed.ready(onFrame)
            return AgentFeedLink(
                host = host,
                sendFrame = { feed.send(it, ::remoteCall) },
                closeFeed = {
                    feed.close()
                    synchronized(lock) { feeds.remove(feed) }
                },
            )
        } catch (_: TimeoutCancellationException) {
            feed.close()
            synchronized(lock) { feeds.remove(feed) }
            throw DshTransportException("agent link timed out")
        } catch (error: Throwable) {
            feed.close()
            synchronized(lock) { feeds.remove(feed) }
            throw error
        }
    }

    /** Releases watches, feed links and the shared physical link. Idempotent. */
    suspend fun close() {
        if (!closed.compareAndSet(false, true)) return
        val operations: List<AgentOperation>
        val oldWatches: List<AgentWatch>
        val oldFeeds: List<AgentFeed>
        val oldLink: AgentLink?
        synchronized(lock) {
            operations = pending.toList()
            oldWatches = watches.values.toList()
            oldFeeds = feeds.toList()
            oldLink = link
            pending.clear()
            attaching.clear()
            watches.clear()
            feeds.clear()
            link = null
        }
        operations.forEach { operation ->
            operation.current = false
            operation.reply.completeExceptionally(DshClosedException("agent channel closed"))
            operation.job?.cancel()
        }
        oldWatches.forEach { removeWatch(it, DshClosedException("agent channel closed")) }
        oldFeeds.forEach { it.close() }
        pendingDown?.complete(Unit)
        try {
            oldLink?.close()
        } finally {
            pushEvents.close()
            scope.cancel()
        }
    }

    private suspend fun requestInternal(
        op: String,
        args: JsonObject,
        timeout: Duration,
        operation: AgentOperation,
    ): JsonElement? {
        val key = args.string("key").orEmpty()
        if (op == "detach") {
            detach(key)
            return JsonObject(emptyMap())
        }
        if (op == "attach" && args.boolean("feed") != true) return attach(key, operation)
        // A channel switch waits for the original instance's closed frame before resuming.
        // Keep its watch through the RPC, including when the Host refuses to close.
        if (op == "close") ensureCurrent(operation)
        // The watch supplies the authoritative snapshot. Asking open for the full log
        // too can exceed the unary reply budget before the watch is even started.
        val watchOpened = (op == "open" || op == "resume-retired") && args.boolean("feed") != true
        val request = if (watchOpened) JsonObject(args + ("feed" to JsonPrimitive(true))) else args
        val result = remoteCall(op, request, timeout)
        ensureCurrent(operation)
        if (watchOpened) {
            val opened = AgentLiveSession.fromJson(result)
            if (op == "resume-retired") {
                // Validate before replacing any watch, including another live chat's
                // watch if a Host returned the wrong key or skipped its instance id.
                val target = args["target"] as? JsonObject
                if (opened.instanceId.isNullOrBlank() || opened.instanceId == args.string("instanceId") ||
                    opened.backendId != args.string("backend") || opened.sessionId != target?.string("sessionId") ||
                    opened.key != opened.backendId + "/" + opened.sessionId || opened.cwd != target?.string("cwd") ||
                    opened.status == "disposed") throw DshProtocolException("Unexpected retired session identity")
            }
            operation.opened = opened.takeIf { it.key.isNotBlank() }
            return attach(opened.key, operation, opened.instanceId)
        }
        return result
    }

    private suspend fun attach(key: String, operation: AgentOperation, instanceId: String? = null): JsonObject {
        if (key.isBlank()) throw DshRemoteException("agent-backends/bad-request", "key is required")
        operation.attachmentKey = key
        synchronized(lock) { attaching[key] = operation }
        pendingDown?.await()
        ensureCurrent(operation)
        synchronized(lock) {
            if (closed.get() || attaching[key] !== operation) {
                throw DshClosedException("agent attachment is no longer current")
            }
            watches[key]?.let { removeWatch(it, DshClosedException("agent attachment replaced")) }
        }
        val agentLink = currentLink()
        val watch = AgentWatch(key, instanceId)
        watch.onFrame = { onWatchFrame(watch, it) }
        watch.onLost = { onWatchLost(watch, it) }
        watch.onSnapshotConsumed = { flushWatch(watch) }
        synchronized(lock) {
            if (closed.get() || !operation.current || attaching[key] !== operation || link !== agentLink) throw DshClosedException("agent attachment is no longer current")
            watches[key] = watch
            operation.watch = watch
        }
        try {
            watch.stream = agentLink.open(WATCH_ENDPOINT, keyRequest(key), watch::receive, watch::fail)
            watch.first.await()
            val snapshot = checkNotNull(watch.snapshot)
            // Do not pin the full history in a completed Deferred for this watch's lifetime.
            watch.snapshot = null
            watch.snapshotConsumed()
            return snapshot
        } catch (error: Throwable) {
            removeWatch(watch, error)
            throw error
        }
    }

    private suspend fun detach(key: String) {
        val operation = synchronized(lock) { attaching.remove(key) }
        operation?.let {
            it.current = false
            it.reply.completeExceptionally(DshClosedException("agent attachment detached"))
            it.job?.cancel()
        }
        val watch = synchronized(lock) { watches.remove(key) }
        watch?.let { removeWatch(it, DshClosedException("agent attachment detached")) }
    }

    private suspend fun remoteCall(op: String, args: JsonObject, timeout: Duration): JsonElement? {
        checkOpen()
        if (!carrier.allowsEndpoint(CALL_ENDPOINT)) throw unsupported()
        val request = buildJsonObject {
            put("op", op)
            args.forEach { (key, value) -> put(key, value) }
        }
        return carrier.call(
            CALL_ENDPOINT,
            buildJsonObject { put("request", request) },
            timeout,
        ).unwrap(startupRead = isReadOnlyAgentOp(op, args)).let(::parseReply)
    }

    private fun parseReply(value: JsonElement?): JsonElement? {
        val reply = value as? JsonObject ?: throw DshProtocolException("agent reply is not an object")
        return when (reply["ok"]?.let { it as? JsonPrimitive }?.takeIf { !it.isString }?.booleanOrNull) {
            true -> reply["result"]?.takeUnless { it is JsonNull }
            false -> {
                val error = reply["error"] as? JsonObject
                val code = error?.string("code")?.takeIf { it.isNotBlank() } ?: "failed"
                throw DshRemoteException(
                    "agent-backends/$code",
                    error?.string("message").orEmpty(),
                    error?.get("details") as? JsonObject,
                )
            }
            else -> throw DshProtocolException("agent reply is neither ok nor error")
        }
    }

    private suspend fun currentLink(): AgentLink = linkMutex.withLock {
        checkOpen()
        synchronized(lock) { link }?.let { return@withLock it }
        val mux = carrier.openLink()
        val created = AgentLink(mux) { lost, cause -> onLinkLost(lost, cause) }
        val accepted = synchronized(lock) {
            if (closed.get()) false else {
                link = created
                true
            }
        }
        if (!accepted) {
            created.close()
            throw DshClosedException("agent channel closed")
        }
        try {
            created.start()
        } catch (error: Throwable) {
            synchronized(lock) { if (link === created) link = null }
            mux.close()
            throw error
        }
        created.failure?.let { failure ->
            synchronized(lock) { if (link === created) link = null }
            throw failure
        }
        created
    }

    private fun onLinkLost(lost: AgentLink, cause: Throwable) {
        val lostWatches: List<AgentWatch>
        val lostFeeds: List<AgentFeed>
        val barrier: CompletableDeferred<Unit>
        synchronized(lock) {
            if (link !== lost) return
            link = null
            barrier = CompletableDeferred()
            pendingDown = barrier
            lostWatches = watches.values.toList()
            lostFeeds = feeds.toList()
            watches.clear()
            feeds.clear()
        }
        lostWatches.forEach { removeWatch(it, cause) }
        lostFeeds.forEach { it.close() }
        scope.launch {
            emitPush(AgentPush.Down)
            barrier.complete(Unit)
            synchronized(lock) {
                if (pendingDown === barrier) pendingDown = null
            }
        }
    }

    private fun removeWatch(watch: AgentWatch, error: Throwable) {
        synchronized(lock) {
            if (watches[watch.key] === watch) watches.remove(watch.key)
        }
        watch.terminal = true
        synchronized(watch) {
            watch.deferred.clear()
            watch.replay = null
        }
        if (!watch.first.isCompleted) {
            val failure = if (error is DshCarrierLostException) {
                DshTransportException(error.message ?: "agent link lost", error)
            } else {
                error
            }
            watch.first.completeExceptionally(failure)
        }
        watch.stream?.cancel()
    }

    private fun onWatchFrame(watch: AgentWatch, frame: JsonObject) {
        if (!currentWatch(watch) || watch.terminal) return
        if (!watch.attached) {
            // Keep historical mode/model/permission changes out of the live push path.
            // Only a complete, same-instance snapshot may enable input or approvals.
            val snapshot = try {
                if (frame.string("key") != watch.key ||
                    (watch.instanceId != null && frame.string("instanceId") != watch.instanceId)) {
                    throw DshProtocolException("Agent attachment changed while loading history")
                }
                val replay = watch.replay
                if (replay == null && "replayMore" !in frame && "replayFragment" !in frame) {
                    if ("op" in frame && frame.string("op") != "attached") {
                        throw DshProtocolException("Missing Agent attachment")
                    }
                    frame // Unsplit response, including older hosts.
                } else {
                    val state = replay ?: AgentReplay().also { watch.replay = it }
                    state.accept(frame) ?: return
                }
            } catch (error: DshProtocolException) {
                removeWatch(watch, error)
                return
            }
            watch.replay = null
            watch.snapshot = snapshot
            watch.instanceId = snapshot.string("instanceId")
            watch.attached = true
            watch.first.complete(Unit)
            return
        }
        if ("key" in frame && frame.string("key") != watch.key) return
        if (watch.instanceId != null && "instanceId" in frame && frame.string("instanceId") != watch.instanceId) return
        when (frame.string("op")) {
            "events" -> {
                val events = (frame["events"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
                publish(
                    watch,
                    AgentPush.Events(
                        key = watch.key,
                        events = events,
                        turn = frame.agentString("instanceId")?.let { instance ->
                            (frame["activeTurn"] as? JsonObject)?.agentLong("turnToken")?.let { token ->
                                buildJsonObject {
                                    put("instanceId", instance)
                                    put("turnToken", token)
                                }
                            }
                        },
                        cost = frame["cost"] as? JsonObject,
                        reset = frame.boolean("reset") == true,
                    ),
                )
            }
            "closed" -> {
                watch.terminal = true
                publish(watch, AgentPush.Closed(watch.key, frame.string("reason") ?: "closed"))
                if (watch.readyForPush) removeWatch(watch, DshClosedException("agent attachment closed"))
            }
            "install-progress" -> publish(watch, AgentPush.InstallProgress(frame))
        }
    }

    private fun onWatchLost(watch: AgentWatch, error: Throwable) {
        if (!currentWatch(watch)) return
        if (!watch.attached) {
            removeWatch(watch, error)
        } else {
            synchronized(lock) { link }?.fail(error)
        }
    }

    private fun flushWatch(watch: AgentWatch) {
        synchronized(watch) {
            watch.deferred.forEach(::emitPush)
            watch.deferred.clear()
            watch.readyForPush = true
        }
        if (watch.terminal) removeWatch(watch, DshClosedException("agent attachment closed"))
    }

    private fun currentWatch(watch: AgentWatch): Boolean = synchronized(lock) {
        !closed.get() && watches[watch.key] === watch
    }

    private fun publish(watch: AgentWatch, push: AgentPush) {
        synchronized(watch) {
            if (watch.readyForPush) emitPush(push) else watch.deferred.add(push)
        }
    }

    private fun emitPush(push: AgentPush) {
        pushEvents.trySend(push)
    }

    private fun ensureCurrent(operation: AgentOperation) {
        if (closed.get() || !operation.current) throw DshClosedException("agent request is no longer current")
    }

    private fun checkOpen() {
        if (!closed.get()) return
        throw DshClosedException("agent channel closed")
    }

    private fun unsupported(message: String = "This connection cannot reach agent backends"): DshRemoteException =
        DshRemoteException("agent-backends/unsupported", message)

    private class AgentOperation {
        @Volatile
        var current = true
        val reply = CompletableDeferred<JsonElement?>()
        @Volatile var job: Job? = null
        @Volatile var opened: AgentLiveSession? = null
        var attachmentKey: String? = null
        var watch: AgentWatch? = null

        fun failure(error: Exception): Exception = opened?.let { AgentWatchException(it, error) } ?: error
    }

    private class AgentWatch(val key: String, var instanceId: String?) {
        val first = CompletableDeferred<Unit>()
        var snapshot: JsonObject? = null
        var replay: AgentReplay? = null
        val deferred = mutableListOf<AgentPush>()
        var stream: AgentStream? = null
        @Volatile
        var attached = false
        @Volatile
        var readyForPush = false
        @Volatile
        var terminal = false
        var onFrame: (JsonObject) -> Unit = {}
        var onLost: (Throwable) -> Unit = {}
        var onSnapshotConsumed: () -> Unit = {}

        fun receive(frame: JsonObject) = onFrame(frame)
        fun fail(error: Throwable) = onLost(error)
        fun snapshotConsumed() = onSnapshotConsumed()
    }

    private inner class AgentLink(
        private val mux: DshMuxLink,
        private val onLost: (AgentLink, Throwable) -> Unit,
    ) {
        private val streams = mutableMapOf<String, AgentStream>()
        private var closed = false
        var failure: Throwable? = null
            private set

        fun start() = mux.start(::receive) { failure, cause -> lose(cause ?: failure) }

        fun open(
            endpoint: String,
            args: JsonObject,
            onFrame: (JsonObject) -> Unit,
            onLost: (Throwable) -> Unit,
        ): AgentStream {
            val id = UUID.randomUUID().toString()
            val stream = AgentStream(id, mux, onFrame, onLost) {
                synchronized(this) { streams.remove(id) }
            }
            synchronized(this) {
                if (closed) throw failure ?: DshClosedException("agent link closed")
                streams[stream.id] = stream
            }
            try {
                // DshLink takes the full payload, unlike DshCarrier.call which wraps the args for us.
                mux.open(stream.id, endpoint, buildJsonObject { put("args", args) })
                return stream
            } catch (error: Throwable) {
                synchronized(this) { streams.remove(stream.id) }
                throw error
            }
        }

        fun fail(error: Throwable) = lose(error)

        suspend fun close() {
            val current = synchronized(this) {
                if (closed) return
                closed = true
                streams.values.toList().also { streams.clear() }
            }
            current.forEach { it.finish(DshClosedException("agent link closed")) }
            mux.close(1000, "agent channel closed")
        }

        private fun receive(frame: JsonObject) {
            val id = frame.string("streamId").orEmpty()
            val stream = synchronized(this) { streams[id] } ?: return
            when (frame.string("type")) {
                "item" -> {
                    val value = frame["value"] as? JsonObject
                    if (value == null) {
                        lose(DshProtocolException("agent watch item is not an object"))
                    } else {
                        runCatching { stream.onFrame(value) }.onFailure { lose(DshTransportException("agent frame handler failed", it)) }
                    }
                }
                "end" -> finish(id, stream, DshTransportException("agent watch ended"))
                "error" -> finish(id, stream, frame.remoteError())
            }
        }

        private fun finish(id: String, stream: AgentStream, error: Throwable) {
            val removed = synchronized(this) { streams.remove(id) === stream }
            if (removed) stream.finish(error)
        }

        private fun lose(error: Throwable) {
            val current = synchronized(this) {
                if (closed) return
                closed = true
                failure = error
                streams.values.toList().also { streams.clear() }
            }
            current.forEach { it.finish(error) }
            // A logical stream error can arrive while the socket itself is still open.
            // Retire that socket too, outside any mux callback or cancellation scope.
            scope.launch(kotlinx.coroutines.NonCancellable) {
                runCatching { mux.close(1000, "agent link retired") }
            }
            onLost(this, error)
        }
    }

    private class AgentStream(
        val id: String,
        private val mux: DshMuxLink,
        val onFrame: (JsonObject) -> Unit,
        private val onLost: (Throwable) -> Unit,
        private val onCancel: () -> Unit,
    ) {
        private val closed = AtomicBoolean()

        fun cancel() {
            if (closed.compareAndSet(false, true)) runCatching {
                onCancel()
                mux.cancel(id)
            }
        }

        fun finish(error: Throwable) {
            if (closed.compareAndSet(false, true)) onLost(error)
        }
    }

    private inner class AgentFeed(private val node: String) {
        val first = CompletableDeferred<JsonObject>()
        private val early = mutableListOf<JsonElement>()
        private val outgoing = ConcurrentLinkedQueue<JsonElement>()
        private val sendMutex = Mutex()
        @Volatile
        private var closed = false
        private var stream: AgentStream? = null
        var onFailed: ((Throwable) -> Unit)? = null
        private var onFrame: ((JsonElement) -> Unit)? = null

        fun bind(opened: AgentStream) {
            synchronized(this) {
                if (!closed) {
                    stream = opened
                    return
                }
            }
            opened.cancel()
        }

        // The mux can synchronously deliver more frames as the handshake resumes.
        // Serialize the handoff so that no later frame overtakes the backlog.
        @Synchronized
        fun receive(frame: JsonObject) {
            if (closed || first.complete(frame)) return
            if (frame.string("op") == "install-progress") {
                emitPush(AgentPush.InstallProgress(frame))
                return
            }
            val frames = frame["frames"] as? JsonArray ?: return
            val callback = onFrame
            if (callback == null) {
                if (frames.size > MAX_EARLY_FRAMES - early.size) {
                    throw DshProtocolException("agent handshake frame limit exceeded")
                }
                early.addAll(frames)
            } else {
                frames.forEach(callback)
            }
        }

        @Synchronized
        fun ready(callback: (JsonElement) -> Unit) {
            if (closed) throw DshClosedException("agent feed link closed")
            // Reentrant delivery during a callback also joins the end of this queue.
            var index = 0
            while (!closed && index < early.size) callback(early[index++])
            early.clear()
            if (closed) throw DshClosedException("agent feed link closed")
            onFrame = callback
        }

        suspend fun send(frame: JsonElement, call: suspend (String, JsonObject, Duration) -> JsonElement?) {
            if (closed) throw DshClosedException("agent feed link closed")
            outgoing.add(frame)
            sendMutex.withLock {
                if (closed) throw DshClosedException("agent feed link closed")
                try {
                    while (!closed) {
                        val batch = ArrayList<JsonElement>()
                        while (batch.size < MAX_FRAME_BATCH) {
                            val next = outgoing.poll() ?: break
                            batch.add(next)
                        }
                        if (batch.isEmpty()) break
                        call(
                            "frames",
                            buildJsonObject {
                                put("node", node)
                                putJsonArray("frames") { batch.forEach { add(it) } }
                            },
                            FRAME_TIMEOUT,
                        )
                    }
                } catch (error: Throwable) {
                    fail(error)
                    throw error
                }
            }
        }

        fun fail(error: Throwable) {
            if (retire(error)) onFailed?.invoke(error)
        }

        fun close() {
            retire(DshClosedException("agent feed link closed"))
        }

        private fun retire(error: Throwable): Boolean {
            val old = synchronized(this) {
                if (closed) return false
                closed = true
                outgoing.clear()
                early.clear()
                onFrame = null
                stream
            }
            first.completeExceptionally(error)
            old?.cancel()
            return true
        }
    }

    private fun DshRpcResult.unwrap(startupRead: Boolean = false): JsonElement? = when (this) {
        is DshRpcResult.Ok -> value
        is DshRpcResult.Error -> {
            // Preserve the gateway's startup signal for callers that explicitly opt into bounded reads.
            if (error.code == "METHOD_NOT_ALLOWED" || !startupRead && error.code == "gateway/invocation-unavailable") {
                throw unsupported(error.message)
            }
            throw error
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun JsonObject.remoteError(): DshRemoteException {
        val error = this["error"] as? JsonObject
        val code = error?.string("code")?.takeIf { it.isNotBlank() } ?: "failed"
        return DshRemoteException(
            "agent-backends/$code",
            error?.string("message").orEmpty(),
            error?.get("details") as? JsonObject,
        )
    }

    private fun keyRequest(key: String): JsonObject = buildJsonObject {
        putJsonObject("request") {
            put("key", key)
            put("replayChunks", true)
        }
    }

    private fun nodeRequest(node: String): JsonObject = buildJsonObject {
        putJsonObject("request") { put("node", node) }
    }

    private fun isReadOnlyAgentOp(op: String, args: JsonObject): Boolean =
        op in READ_ONLY_AGENT_OPS || ((op == "settings" || op == "agy-settings") && args.isEmpty())

    private companion object {
        const val CALL_ENDPOINT = "agentBackends/call"
        const val WATCH_ENDPOINT = "agentBackends/watch"
        const val IMAGE_ENDPOINT = "agentBackends/image"
        val READ_ONLY_AGENT_OPS = setOf(
            "list", "capabilities", "channels", "agy-models", "api-keys", "inventory",
            "sessions", "preview", "account", "account-quota", "context", "instruction-file",
            "task-output", "subagent-history", "commands", "custom-agents", "codex-fork-offer",
            "room-file", "room-made",
        )
        val LINK_TIMEOUT = 90.seconds
        val IMAGE_TIMEOUT = 60.seconds
        val FRAME_TIMEOUT = 30.seconds
        const val MAX_IMAGE_BYTES = 25 * 1024 * 1024
        const val MAX_BASE64 = ((MAX_IMAGE_BYTES + 2) / 3) * 4
        const val MAX_EARLY_FRAMES = 1024
        const val MAX_FRAME_BATCH = 64
    }
}
