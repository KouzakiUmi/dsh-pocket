package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentFeedLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSocketChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCommands
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Narrow seam over [AgentSocketChannel] so feed wiring, reconnect, cancellation,
 * and room RPCs are fully JVM-testable without real sockets.
 */
internal interface HiveTransport : AgentChannel {
    val pushes: Flow<AgentPush>
    suspend fun link(node: String, onFrame: (JsonElement) -> Unit): AgentFeedLink?
    suspend fun stopDsh(sessionId: String)
    suspend fun close()
}

internal class AgentSocketHiveTransport(
    private val carrier: DshCarrier,
) : HiveTransport {
    private val channel = AgentSocketChannel(carrier)
    override val pushes: Flow<AgentPush> get() = channel.pushes

    override suspend fun request(
        op: String,
        args: JsonObject,
        timeout: Duration,
    ): JsonElement? = channel.request(op, args, timeout)

    override suspend fun link(
        node: String,
        onFrame: (JsonElement) -> Unit,
    ): AgentFeedLink? = channel.link(node, onFrame)

    // dsh-peer.js binds dsh/<id> to a DSH session, outside AgentHub's live turns.
    override suspend fun stopDsh(sessionId: String) {
        require(sessionId.isNotBlank() && carrier.allowsEndpoint(SessionCommands.ENDPOINT_CANCEL))
        val result = carrier.call(SessionCommands.ENDPOINT_CANCEL, buildJsonObject {
            putJsonObject("request") { put("sessionId", sessionId) }
        })
        if (result is DshRpcResult.Error) throw result.error
    }

    override suspend fun close() = channel.close()
}

/** Referenced by identity. A reconnected Host can advertise the same rooms, seats and keys. */
internal class HiveConnection(val hostId: String)

/** One entry inside a Hive feed `data` frame: `[pos, body, notes?]`. */
data class HiveFeedEntry(
    val pos: Long,
    val body: JsonElement?,
    val notes: JsonObject? = null,
)

/** Metadata accompanying a Hive feed `data` frame. */
data class HiveFeedChange(
    val reset: Boolean,
    val epoch: String?,
    val floor: Long?,
    val head: Long?,
)

private class FeedSubscription(
    var channelId: Int,
    val feed: String,
    val onEntries: (AgentFeedLink, List<HiveFeedEntry>, HiveFeedChange) -> Unit,
    val onGone: () -> Unit,
    var epoch: String? = null,
    var after: Long = 0L,
    var mark: String? = null,
    var done: Long = 0L,
) {
    fun positionJson(): JsonObject = if (epoch == null) {
        JsonObject(emptyMap())
    } else {
        buildJsonObject {
            put("epoch", epoch)
            put("after", after)
            if (mark != null) put("mark", mark)
            put("done", done)
        }
    }
}

private class NeighbourState(val nodeId: String) {
    var here: JsonObject = JsonObject(emptyMap())
    var talk: List<HiveHostTalk> = emptyList()
    val rooms = LinkedHashMap<String, HiveRoomLog>()
    val feeds = LinkedHashMap<String, FeedSubscription>()
    var gone = false
}

private class NodeCard(
    val seq: Long,
    val links: List<String>,
    val boot: String,
)

/**
 * Kotlin port of Dart `HiveWatch` + minimal `HiveNode` feed reader over [AgentSocketChannel.link].
 *
 * - Owns one logical link and reconnect generation per instance; calling [close] permanently
 *   retires the client and cancels all in-flight reads/writes/reconnects.
 * - Unary writes never retry automatically; failures propagate so the UI can show explicit retry.
 * - Reuses [AgentOperations.cancel] for stopping an individual member session.
 */
class HiveWatchClient internal constructor(
    private val transport: HiveTransport,
    private val scope: CoroutineScope,
    private val selfNodeId: String = "pocket-${UUID.randomUUID().toString().take(8)}",
    private val selfBoot: String = UUID.randomUUID().toString().take(8),
    private val reconnectDelayMs: Long = 2_000L,
    private val across: Boolean = true,
    private val mesh: HiveMesh? = null,
) {
    constructor(carrier: DshCarrier, across: Boolean = true) : this(
        transport = AgentSocketHiveTransport(carrier),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        across = across,
    )

    internal constructor(carrier: DshCarrier, group: HiveMesh) : this(
        transport = AgentSocketHiveTransport(carrier),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        selfNodeId = group.id, mesh = group,
    )

    private val lock = Any()
    private val linkMutex = Mutex()
    private val channelSeq = AtomicInteger(0)
    private val _connection = MutableStateFlow<HiveConnection?>(null)
    internal val connection = _connection.asStateFlow()

    private val _view = MutableStateFlow(HiveHostView.empty)
    private val _source = MutableStateFlow(HiveHostView.empty)
    internal val source = _source.asStateFlow()
    val view: StateFlow<HiveHostView> = _view.asStateFlow()

    private val _supported = MutableStateFlow<Boolean?>(null)
    val supported: StateFlow<Boolean?> = _supported.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    @Volatile
    private var closed = false
    private var generation = 0
    private var announcement = 0L
    private var activeLink: AgentFeedLink? = null
    private val direct = linkedMapOf<HiveWatchClient, HiveHostView>()

    internal fun peer(source: HiveWatchClient, snapshot: HiveHostView?) = synchronized(lock) {
        if (closed) return@synchronized
        if (snapshot == null || snapshot.id.isBlank()) direct.remove(source) else direct[source] = snapshot
        publishView()
    }

    internal fun directSource(host: String): HiveWatchClient? = synchronized(lock) {
        if (host == _view.value.id) this else direct.entries.singleOrNull { it.value.id == host }?.key
    }
    private var hostId: String? = null
    private var here: JsonObject = JsonObject(emptyMap())
    private var talk: List<HiveHostTalk> = emptyList()
    private val rooms = LinkedHashMap<String, HiveRoomLog>()
    private val feedsByName = LinkedHashMap<String, FeedSubscription>()
    private val feedsByChannel = HashMap<Int, FeedSubscription>()
    private val neighbours = LinkedHashMap<String, NeighbourState>()
    private val nodeCards = HashMap<String, NodeCard>()
    private val incomingCards = HashMap<String, NodeCard>()
    private val incomingRequests = mutableListOf<JsonArray>()
    private var pushJob: Job? = null
    private var reconnectJob: Job? = null
    private var startJob: Job? = null

    /** Opens (or re-joins) the Hive feed link for this Host. */
    fun start() {
        synchronized(lock) {
            if (closed) return
            if (pushJob == null) {
                pushJob = scope.launch {
                    transport.pushes.collect { push ->
                        if (push is AgentPush.Down) {
                            onLinkDown()
                        }
                    }
                }
            }
            if (activeLink != null || startJob?.isActive == true) return
            startJob = scope.launch {
                connectInternal()
            }
        }
    }

    /** Re-opens every active feed with its acknowledged cursor to catch up after resume. */
    fun refresh() {
        val currentLink: AgentFeedLink?
        val currentSubs: List<FeedSubscription>
        synchronized(lock) {
            if (closed) return
            if (_supported.value == false && activeLink != null) {
                onLinkDown()
                start()
                return
            }
            currentLink = activeLink
            if (currentLink == null || hostId == null) {
                start()
                return
            }
            currentSubs = feedsByName.values.toList()
        }
        val live = currentLink ?: return
        scope.launch {
            for (sub in currentSubs) {
                synchronized(lock) { if (closed || activeLink !== live) return@launch }
                try {
                    reopenFeed(live, sub)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    synchronized(lock) { if (!closed && activeLink === live) onLinkDown() }
                    return@launch
                }
            }
        }
    }

    /** Speaks in [room] to everybody or seat [to]. Throws on failure; never retries automatically. */
    suspend fun say(room: String, text: String, to: String? = null) {
        sendMessage(room, text, to, emptyList())
    }

    internal suspend fun sendAttachments(
        owner: HiveConnection, room: String, text: String, to: String?, files: List<HiveUpload>,
    ) {
        val host = current(owner)
        check(host.attachments.bounded()?.accepts(files) == true)
        val view = checkNotNull(host.rooms[room]).view()
        check(view.records.isNotEmpty() && (to == null || to in view.seats))
        sendMessage(room, text, to, files)
        current(owner)
    }

    internal suspend fun download(owner: HiveConnection, room: String, document: HiveDocument): HiveDownload {
        check(current(owner).containsDocument(room, document))
        val args = buildJsonObject {
            put("room", room)
            when (document) {
                is HiveDocument.Said -> put("file", document.file.id)
                is HiveDocument.Made -> {
                    put("task", document.task)
                    put("path", document.file.path)
                }
            }
        }
        val result = readWhenReady({ runCatching { current(owner).containsDocument(room, document) }.getOrDefault(false) }) {
            transport.request(if (document is HiveDocument.Said) "room-file" else "room-made", args)
        }
        val file = withContext(Dispatchers.Default) { document.decode(result) }
        check(current(owner).containsDocument(room, document))
        return file
    }

    private suspend fun sendMessage(room: String, text: String, to: String?, files: List<HiveUpload>) {
        ensureOpen()
        require(room.isNotBlank()) { "room is required" }
        require(text.isNotBlank()) { "text is required" }
        transport.request(
            "room-say",
            buildJsonObject {
                put("room", room)
                put("text", text)
                if (!to.isNullOrBlank()) put("to", to)
                if (files.isNotEmpty()) put("files", JsonArray(files.map { it.payload }))
            },
        )
    }

    /** Adds a task to [room], optionally addressed to [to]. */
    suspend fun addTask(room: String, title: String, to: String? = null) {
        ensureOpen()
        require(room.isNotBlank()) { "room is required" }
        require(title.isNotBlank()) { "title is required" }
        transport.request(
            "room-add",
            buildJsonObject {
                put("room", room)
                put("title", title)
                if (!to.isNullOrBlank()) put("to", to)
            },
        )
    }

    /** Assigns [task] in [room] to seat [to]. */
    suspend fun assign(room: String, task: String, to: String) {
        ensureOpen()
        require(room.isNotBlank() && task.isNotBlank() && to.isNotBlank())
        transport.request(
            "room-assign",
            buildJsonObject {
                put("room", room)
                put("task", task)
                put("to", to)
            },
        )
    }

    /** Answers a task waiting on the person in [room]. */
    suspend fun answerTask(room: String, task: String, text: String) {
        ensureOpen()
        require(room.isNotBlank() && task.isNotBlank() && text.isNotBlank())
        transport.request(
            "room-answer",
            buildJsonObject {
                put("room", room)
                put("task", task)
                put("text", text)
            },
        )
    }

    /** Answers a pending permission or question ask on [sessionKey]. */
    suspend fun answerAsk(
        sessionKey: String,
        askId: String,
        optionId: String? = null,
        text: String? = null,
    ) {
        ensureOpen()
        require(sessionKey.isNotBlank() && askId.isNotBlank())
        val trimmed = text?.trim()?.takeIf { it.isNotEmpty() }
        transport.request(
            "ask-answer",
            buildJsonObject {
                put("key", sessionKey)
                put("ask", askId)
                if (!optionId.isNullOrBlank()) put("option", optionId)
                if (trimmed != null) put("text", trimmed)
            },
        )
    }

    /** Stops every member in [room] until the person speaks there again. */
    suspend fun stopRoom(room: String) {
        ensureOpen()
        require(room.isNotBlank()) { "room is required" }
        transport.request("room-stop", buildJsonObject { put("room", room) })
    }

    internal fun current(owner: HiveConnection): HiveHostView = synchronized(lock) {
        if (closed || _connection.value !== owner || _view.value.id != owner.hostId) {
            throw DshClosedException("Hive connection changed")
        }
        _view.value
    }

    internal fun member(owner: HiveConnection, target: HiveSeatTarget, isLocalHost: Boolean = false) =
        HiveSeatClient(transport, target, isLocalHost) { current(owner) }

    internal val agentChannel: AgentChannel get() = transport

    internal fun sessionOperations() = AgentOperations(transport)

    /** Direct, non-room sessions only. A room owns its seats' modes via room-seat-mode. */
    internal suspend fun setSessionMode(owner: HiveConnection, session: HiveHostSession, mode: String) {
        require(mode.isNotBlank() && session.room == null && session.seat == null &&
            session.key.startsWith(session.agent + "/") && session.key.substringAfter('/').isNotBlank())
        val live = current(owner).sessions.single { it.key == session.key }
        check(live.agent == session.agent && live.room == null && live.seat == null &&
            live.mode == session.mode && live.syntheticBypass == session.syntheticBypass)
        check(AgentOperations(transport).setMode(live.key, mode).mode == mode)
        current(owner)
    }

    /** A session-only cancel is refused for working Agents. Resolve and pin the actual live turn. */
    suspend fun stopMember(sessionKey: String) {
        val owner = connection.value ?: throw DshClosedException()
        val host = current(owner)
        val session = host.sessions.single { it.key == sessionKey }
        val target = checkNotNull(host.seatTarget(checkNotNull(session.room), checkNotNull(session.seat)))
        check(target.key == sessionKey)
        member(owner, target).stop()
    }

    internal suspend fun createRoom(
        owner: HiveConnection,
        text: String,
        setup: HiveRoomSetup,
        disabled: Set<String>,
        isLocalHost: Boolean,
    ): String {
        val host = current(owner)
        require(setup.validFor(host, disabled, isLocalHost))
        return sendOpenRoom(
            owner = owner,
            text = text,
            agents = setup.seats.map { it.candidate.address(host.id) },
            title = setup.title.trim(), cwd = setup.cwd.trim(), each = setup.separate,
            first = setup.starters.map { it.address(host.id) },
            modes = setup.seats.associate { it.candidate.address(host.id) to it.mode },
            folders = setup.folders.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() },
        ).also { current(owner) }
    }

    /** Opens a new room and immediately follows its feed. */
    suspend fun openRoom(
        text: String,
        agents: List<String>,
        title: String? = null,
        cwd: String? = null,
        each: Boolean = false,
        first: List<String> = emptyList(),
        modes: Map<String, String> = emptyMap(),
        folders: Map<String, String> = emptyMap(),
    ): String = sendOpenRoom(
        connection.value ?: throw DshClosedException(), text, agents, title, cwd, each, first, modes, folders,
    )

    private suspend fun sendOpenRoom(
        owner: HiveConnection,
        text: String,
        agents: List<String>,
        title: String?,
        cwd: String?,
        each: Boolean,
        first: List<String>,
        modes: Map<String, String>,
        folders: Map<String, String>,
    ): String {
        ensureOpen()
        require(text.isNotBlank() && text.length <= 100_000)
        require(agents.size in 1..MAX_ROOM_AGENTS && agents.all { it.isNotBlank() && it.length <= 128 } &&
            agents.distinct().size == agents.size)
        require(first.all { it in agents } && (!each || first.isEmpty()))
        require(modes.all { (agent, mode) -> agent in agents && mode.isNotBlank() && mode.length <= 128 })
        require((title?.length ?: 0) <= 200 && (cwd?.length ?: 0) <= 4096)
        require(folders.all { (id, dir) -> id.isNotBlank() && id.length <= 64 && dir.isNotBlank() && dir.length <= 4096 })
        val link = synchronized(lock) {
            current(owner)
            activeLink ?: throw DshClosedException()
        }
        if (mesh != null && agents.any { '@' in it }) {
            val directHosts = synchronized(lock) { direct.values.map { it.id }.toSet() }
            mesh.awaitAgents(link, agents, directHosts)
            current(owner)
        }
        val reply = transport.request(
            "room-open",
            buildJsonObject {
                put("text", text)
                putJsonArray("agents") { agents.forEach { add(it) } }
                if (!title.isNullOrBlank()) put("title", title)
                if (!cwd.isNullOrBlank()) put("cwd", cwd)
                if (modes.isNotEmpty()) put("modes", buildJsonObject { modes.forEach { (id, mode) -> put(id, mode) } })
                if (folders.isNotEmpty()) put("folders", buildJsonObject { folders.forEach { (id, dir) -> put(id, dir) } })
                if (each) put("each", true)
                if (first.isNotEmpty()) {
                    putJsonArray("first") { first.forEach { add(it) } }
                }
            },
        ) as? JsonObject
        val roomId = reply?.str("room")?.takeIf { it.isNotBlank() }
            ?: throw DshProtocolException("room-open returned no room id")
        synchronized(lock) {
            if (closed || activeLink !== link || owner !== _connection.value) {
                throw DshClosedException("Room opened on a retired connection")
            }
        }
        followRoomLocked(link, link.host, roomId)
        return roomId
    }

    /** Permanently closes links, feeds, reconnect timers, and the underlying transport. Idempotent. */
    suspend fun close() {
        val oldLink: AgentFeedLink?
        synchronized(lock) {
            if (closed) return
            closed = true
            _connection.value = null
            generation += 1
            oldLink = activeLink
            if (oldLink != null) mesh?.leave(oldLink)
            activeLink = null
            feedsByName.clear()
            feedsByChannel.clear()
            neighbours.clear()
            reconnectJob?.cancel()
            reconnectJob = null
            startJob?.cancel()
            startJob = null
            pushJob?.cancel()
            pushJob = null
        }
        _connected.value = false
        runCatching { oldLink?.close() }
        runCatching { transport.close() }
        scope.cancel()
    }

    /** Non-suspending teardown helper for Compose `DisposableEffect`. */
    fun closeAsync() {
        synchronized(lock) {
            if (closed) return
            _connected.value = false
            _connection.value = null
        }
        scope.launch { close() }
    }

    private fun clearHost() {
        rooms.clear()
        nodeCards.clear()
        talk = emptyList()
        here = JsonObject(emptyMap())
        neighbours.clear()
        feedsByName.clear()
        feedsByChannel.clear()
    }

    private suspend fun connectInternal() = linkMutex.withLock {
        val gen: Int
        synchronized(lock) {
            if (closed) return@withLock
            if (activeLink != null) return@withLock
            gen = ++generation
            incomingCards.clear()
            incomingRequests.clear()
        }
        _error.value = null
        try {
            val link = transport.link(selfNodeId) { frame ->
                onFrame(gen, frame)
            }
            if (link == null) {
                synchronized(lock) { if (closed || gen != generation) return@withLock }
                _supported.value = false
                _connected.value = false
                return@withLock
            }
            val shouldAnnounce: Boolean
            synchronized(lock) {
                if (closed || gen != generation) {
                    shouldAnnounce = false
                } else {
                    activeLink = link
                    val sameHost = hostId == link.host
                    if (!sameHost) {
                        hostId = link.host
                        clearHost()
                    }
                    mesh?.join(link, scope, channelSeq::incrementAndGet) {
                        synchronized(lock) { if (activeLink === link) onLinkDown() }
                    }
                    // AgentSocketChannel can deliver initial cards before link() returns.
                    for ((id, card) in incomingCards) {
                        mesh?.receive(link, buildJsonArray {
                            add("node"); add(id); add(card.seq); addJsonArray { card.links.forEach { add(it) } }; add(card.boot)
                        })
                        if (card.seq > (nodeCards[id]?.seq ?: -1L)) nodeCards[id] = card
                    }
                    incomingCards.clear()
                    // A returning Node reroutes its subscriptions inside link(), using the previous
                    // Pocket card. Its first batch can already contain room opens and withdrawals.
                    for (request in incomingRequests) mesh?.receive(link, request)
                    incomingRequests.clear()
                    syncNeighbours(link)
                    shouldAnnounce = true
                }
            }
            if (!shouldAnnounce) {
                runCatching { link.close() }
                return@withLock
            }
            synchronized(lock) {
                if (closed || gen != generation) return@withLock
                _supported.value = null
                publishView()
            }
            // Shared devices announce one phone card containing all direct links.
            if (mesh == null) link.send(
                buildJsonArray {
                    add("node")
                    add(selfNodeId)
                    add(++announcement)
                    addJsonArray { add(link.host) }
                    add(selfBoot)
                },
            )
            subscribeHostFeeds(link, link.host)
            synchronized(lock) {
                if (!closed && gen == generation) {
                    _connected.value = true
                    updateConnection()
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (error: Throwable) {
            synchronized(lock) {
                if (closed || gen != generation) return@withLock
                _error.value = error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName
                onLinkDown()
            }
        }
    }

    private suspend fun subscribeHostFeeds(link: AgentFeedLink, host: String) {
        openOrReopenFeed(
            link = link,
            feed = "$host/hive",
            onEntries = hostEntries@ { liveLink, entries, _ ->
                var newRooms: List<String> = emptyList()
                synchronized(lock) {
                    val found = ArrayList<String>()
                    for (entry in entries) {
                        val body = entry.body as? JsonObject ?: continue
                        (body["here"] as? JsonObject)?.let { next ->
                            val previous = here.str("id")
                            if (!previous.isNullOrBlank() && next.str("id") != previous) {
                                // The node can outlive its Host. Its old cursors and seat bindings cannot.
                                clearHost()
                                hostId = null
                                _supported.value = null
                                onLinkDown()
                                publishView()
                                return@hostEntries
                            }
                            here = next
                        }
                        body.str("room")?.let { found.add(it) }
                    }
                    newRooms = found
                    mesh?.identify(liveLink, here)
                    _supported.value = true
                }
                publishView()
                if (newRooms.isNotEmpty()) {
                    scope.launch {
                        for (roomId in newRooms) {
                            followRoomLocked(liveLink, host, roomId)
                        }
                    }
                }
            },
            onGone = {
                synchronized(lock) {
                    _supported.value = false
                    updateConnection()
                }
            },
        )
        openOrReopenFeed(
            link = link,
            feed = "$host/talk",
            onEntries = { _, entries, change ->
                synchronized(lock) {
                    val next = if (change.reset) mutableListOf() else talk.toMutableList()
                    for (entry in entries) {
                        HiveHostView.parseTalk(entry.body)?.let { next.add(it) }
                    }
                    talk = next
                }
                publishView()
            },
            onGone = {},
        )
        // Named subscriptions retain acknowledged cursors across a disconnect.
        // Rebind room and neighbour feeds to this link before waiting for new announcements.
        val dormant = synchronized(lock) {
            if (closed || activeLink !== link) return
            feedsByName.values.filter { feedsByChannel[it.channelId] !== it }
        }
        for (sub in dormant) reopenFeed(link, sub)
        val existingRooms = synchronized(lock) { rooms.keys.toList() }
        for (roomId in existingRooms) {
            followRoomLocked(link, host, roomId)
        }
    }

    private suspend fun followRoomLocked(link: AgentFeedLink, host: String, roomId: String) {
        val feedName = "$host/t/$roomId"
        val already = synchronized(lock) {
            if (closed || activeLink !== link) return
            rooms.getOrPut(roomId) { HiveRoomLog() }
            feedsByName.containsKey(feedName)
        }
        if (already) return
        openOrReopenFeed(
            link = link,
            feed = feedName,
            onEntries = { _, entries, _ ->
                synchronized(lock) {
                    rooms.appendRoomEntries(roomId, entries, here.str("id"))
                }
                publishView()
            },
            onGone = {
                // The direct copy is no longer ours to mutate. A mesh copy, if
                // there is one, can still be shown read-only by the overview.
                synchronized(lock) { rooms.remove(roomId) }
                publishView()
            },
        )
    }

    private suspend fun openOrReopenFeed(
        link: AgentFeedLink,
        feed: String,
        onEntries: (AgentFeedLink, List<HiveFeedEntry>, HiveFeedChange) -> Unit,
        onGone: () -> Unit,
        peer: NeighbourState? = null,
        resuming: FeedSubscription? = null,
    ) {
        val sub: FeedSubscription
        val oldCh: Int?
        synchronized(lock) {
            if (closed || activeLink !== link) return
            if (peer != null && neighbours[peer.nodeId] !== peer) return
            val existing = feedsByName[feed]
            if (resuming != null && existing !== resuming) return
            if (existing != null) {
                oldCh = existing.channelId.takeIf { feedsByChannel.remove(it) === existing }
                existing.channelId = channelSeq.incrementAndGet()
                feedsByChannel[existing.channelId] = existing
                sub = existing
            } else {
                oldCh = null
                sub = FeedSubscription(
                    channelId = channelSeq.incrementAndGet(),
                    feed = feed,
                    onEntries = onEntries,
                    onGone = onGone,
                )
                feedsByName[feed] = sub
                feedsByChannel[sub.channelId] = sub
            }
        }
        try {
            if (oldCh != null) link.send(buildJsonArray { add("close"); add(oldCh) })
            val frame = synchronized(lock) {
                if (closed || activeLink !== link || feedsByName[feed] !== sub) return
                buildJsonArray {
                    add("open")
                    add(sub.channelId)
                    add(sub.feed)
                    add(sub.positionJson())
                }
            }
            link.send(frame)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            synchronized(lock) {
                if (closed || activeLink !== link) return
                _error.value = error.message ?: error::class.simpleName
                onLinkDown()
            }
        }
    }

    private suspend fun reopenFeed(link: AgentFeedLink, sub: FeedSubscription) {
        openOrReopenFeed(link, sub.feed, sub.onEntries, sub.onGone, resuming = sub)
    }

    private fun onFrame(gen: Int, raw: JsonElement) {
        val frame = raw as? JsonArray ?: return
        val type = frame.getOrNull(0)?.strOrNull() ?: return
        if (type == "node") return handleNodeCard(gen, frame)
        synchronized(lock) {
            if (closed || gen != generation) return
            val link = activeLink
            if (link == null && mesh != null && (type == "open" || type == "close" || type == "ack")) {
                incomingRequests.add(frame)
                return
            }
            if (link != null && mesh?.receive(link, frame) == true) return
        }
        // "close" retires a channel served to the peer. It must never retire an
        // unrelated reader that happened to use the same numeric channel.
        if (type == "data") handleDataFrame(gen, frame)
    }

    private fun handleNodeCard(gen: Int, frame: JsonArray) {
        if (!across) return
        val id = frame.getOrNull(1)?.strOrNull() ?: return
        val seq = frame.getOrNull(2)?.longOrNull() ?: return
        val links = (frame.getOrNull(3) as? JsonArray)?.mapNotNull { it.strOrNull() }.orEmpty()
        val boot = frame.getOrNull(4)?.strOrNull() ?: ""
        if (id == selfNodeId || id.isBlank() || '/' in id) return
        synchronized(lock) {
            if (closed || gen != generation) return
            // A link can finish joining while we decode the first card. Choose between
            // queuing it for join and forwarding it to the mesh under the same lock.
            val link = activeLink
            if (link == null) {
                if (seq > (incomingCards[id]?.seq ?: -1L)) incomingCards[id] = NodeCard(seq, links, boot)
                return
            }
            if (mesh?.receive(link, frame) == true) return
            val existing = nodeCards[id]
            if (existing != null && seq <= existing.seq) return
            nodeCards[id] = NodeCard(seq, links, boot)
            if (existing != null && boot != existing.boot) dropNeighbour(link, id)
            syncNeighbours(link)
        }
    }

    // Like HiveNode.nextHop, only traverse reciprocal edges. Some older Hosts omit their
    // own card, so a direct peer's backlink remains sufficient until that first card.
    private fun syncNeighbours(link: AgentFeedLink) {
        if (!across) return
        val reachable = linkedSetOf(link.host)
        val queue = ArrayDeque(reachable)
        while (queue.isNotEmpty()) {
            val from = queue.removeFirst()
            val edges = nodeCards[from]?.links ?: if (from == link.host) nodeCards.keys else emptyList()
            for (to in edges) {
                if (to == selfNodeId || to in reachable || nodeCards[to]?.links?.contains(from) != true) continue
                reachable.add(to)
                queue.addLast(to)
            }
        }
        neighbours.keys.filterNot(reachable::contains).forEach { dropNeighbour(link, it) }
        for (id in reachable) {
            if (id == link.host || id in neighbours) continue
            val peer = NeighbourState(id)
            neighbours[id] = peer
            scope.launch { followNeighbour(link, peer) }
        }
    }

    private fun dropNeighbour(link: AgentFeedLink, id: String) {
        if (neighbours.remove(id) == null) return
        val closing = feedsByName.keys.filter { it.startsWith("$id/") }.mapNotNull {
            val sub = feedsByName.remove(it) ?: return@mapNotNull null
            feedsByChannel.remove(sub.channelId)?.channelId
        }
        publishView()
        scope.launch {
            for (channel in closing) runCatching { link.send(buildJsonArray { add("close"); add(channel) }) }
        }
    }

    private suspend fun followNeighbour(link: AgentFeedLink, peer: NeighbourState) {
        val neighbourId = peer.nodeId
        openOrReopenFeed(
            link = link,
            feed = "$neighbourId/hive",
            peer = peer,
            onEntries = { liveLink, entries, _ ->
                val newRooms = ArrayList<String>()
                var shouldFollowTalk = false
                synchronized(lock) {
                    val state = neighbours[neighbourId] ?: return@synchronized
                    for (entry in entries) {
                        val body = entry.body as? JsonObject ?: continue
                        (body["here"] as? JsonObject)?.let { hereObj ->
                            val remoteId = hereObj.str("id").orEmpty()
                            if (remoteId.isNotEmpty()) {
                                neighbours.values.filter { it !== state && it.here.str("id") == remoteId }
                                    .forEach { dropNeighbour(liveLink, it.nodeId) }
                            }
                            state.here = hereObj
                            if (remoteId.isNotEmpty() && !feedsByName.containsKey("$neighbourId/talk")) {
                                shouldFollowTalk = true
                            }
                        }
                        body.str("room")?.let { newRooms.add(it) }
                    }
                }
                publishView()
                if (shouldFollowTalk || newRooms.isNotEmpty()) {
                    scope.launch {
                        if (shouldFollowTalk) {
                            openOrReopenFeed(
                                link = liveLink,
                                feed = "$neighbourId/talk",
                                peer = peer,
                                onEntries = { _, talkEntries, change ->
                                    synchronized(lock) {
                                        val state = neighbours[neighbourId] ?: return@synchronized
                                        val next = if (change.reset) mutableListOf() else state.talk.toMutableList()
                                        for (entry in talkEntries) {
                                            HiveHostView.parseTalk(entry.body)?.let { next.add(it) }
                                        }
                                        state.talk = next
                                    }
                                    publishView()
                                },
                                onGone = {},
                            )
                        }
                        for (roomId in newRooms) {
                            val feedName = "$neighbourId/t/$roomId"
                            val exists = synchronized(lock) {
                                val state = neighbours[neighbourId] ?: return@synchronized true
                                state.rooms.getOrPut(roomId) { HiveRoomLog() }
                                feedsByName.containsKey(feedName)
                            }
                            if (!exists) {
                                openOrReopenFeed(
                                    link = liveLink,
                                    feed = feedName,
                                    peer = peer,
                                    onEntries = { _, roomEntries, _ ->
                                        synchronized(lock) {
                                            val state = neighbours[neighbourId] ?: return@synchronized
                                            state.rooms.appendRoomEntries(roomId, roomEntries, state.here.str("id"))
                                        }
                                        publishView()
                                    },
                                    onGone = {
                                        peer.rooms.remove(roomId)
                                        publishView()
                                    },
                                )
                            }
                        }
                    }
                }
            },
            onGone = {
                synchronized(lock) { neighbours[neighbourId]?.gone = true }
                publishView()
            },
        )
    }

    private fun handleDataFrame(gen: Int, frame: JsonArray) {
        val ch = frame.getOrNull(1)?.intOrNull() ?: return
        val rawEntries = frame.getOrNull(2)
        val sub: FeedSubscription
        synchronized(lock) {
            if (closed || gen != generation) return
            sub = feedsByChannel[ch] ?: return
        }
        if (rawEntries == null || rawEntries is JsonNull) {
            synchronized(lock) {
                if (closed || gen != generation || feedsByChannel[ch] !== sub) return
                feedsByChannel.remove(ch)
                if (feedsByName[sub.feed] === sub) feedsByName.remove(sub.feed)
                sub.onGone()
            }
            return
        }
        val entriesArray = rawEntries as? JsonArray ?: return
        val meta = frame.getOrNull(3) as? JsonObject
        val epoch = meta?.str("epoch")
        val floor = meta?.get("floor")?.longOrNull()
        val head = meta?.get("head")?.longOrNull()
        val reset = epoch != null
        val entries = entriesArray.mapNotNull { item ->
            val tuple = item as? JsonArray ?: return@mapNotNull null
            val pos = tuple.getOrNull(0)?.longOrNull() ?: return@mapNotNull null
            val body = tuple.getOrNull(1)
            val notes = tuple.getOrNull(2) as? JsonObject
            HiveFeedEntry(pos = pos, body = body, notes = notes)
        }
        val ackLink: AgentFeedLink?
        val ackEpoch: String?
        val ackDone: Long
        synchronized(lock) {
            if (closed || gen != generation || feedsByChannel[ch] !== sub) return
            if (reset) {
                sub.epoch = epoch
                sub.after = floor ?: 0L
                sub.done = floor ?: 0L
                sub.mark = null
            }
            for (entry in entries) {
                if (entry.pos > sub.after) {
                    sub.after = entry.pos
                    sub.done = entry.pos
                }
                entry.notes?.str("b")?.let { sub.mark = it }
            }
            ackLink = activeLink
            ackEpoch = sub.epoch
            ackDone = sub.done
            sub.onEntries(ackLink ?: return, entries, HiveFeedChange(reset, ackEpoch, floor, head))
        }
        if (ackLink != null && ackEpoch != null && entries.isNotEmpty()) {
            scope.launch {
                runCatching {
                    ackLink.send(
                        buildJsonArray {
                            add("ack")
                            add(ch)
                            add(ackEpoch)
                            add(ackDone)
                        },
                    )
                }
            }
        }
    }

    private fun onLinkDown() {
        val gen: Int
        val oldLink: AgentFeedLink?
        synchronized(lock) {
            if (closed) return
            gen = ++generation
            oldLink = activeLink
            if (oldLink != null) mesh?.leave(oldLink)
            activeLink = null
            feedsByChannel.clear()
            _connection.value = null
            _connected.value = false
        }
        if (oldLink != null) {
            scope.launch { runCatching { oldLink.close() } }
        }
        scheduleReconnect(gen)
    }

    private fun scheduleReconnect(gen: Int) {
        synchronized(lock) {
            if (closed || gen != generation) return
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(reconnectDelayMs)
                val stillCurrent = synchronized(lock) { !closed && gen == generation }
                if (stillCurrent) connectInternal()
            }
        }
    }

    private fun publishView() {
        synchronized(lock) {
            val ownId = here.str("id").orEmpty()
            val seenHosts = HashSet<String>().apply { if (ownId.isNotEmpty()) add(ownId) }
            val peerViews = ArrayList<HiveHostView>()
            for (peer in neighbours.values) {
                if (peer.gone) continue
                val pid = peer.here.str("id").orEmpty()
                if (pid.isEmpty() || !seenHosts.add(pid)) continue
                peerViews.add(HiveHostView.fromJson(peer.here, peer.rooms, peer.talk))
            }
            val self = HiveHostView.fromJson(here, rooms, talk, peerViews)
            _source.value = self
            val all = direct.values.map { it.copy(neighbours = emptyList()) } + peerViews +
                direct.values.flatMap { it.neighbours }
            _view.value = if (direct.isEmpty()) self else self.copy(
                neighbours = all.filterNot { it.id == ownId }.distinctBy { it.id })
            updateConnection()
        }
    }

    private fun updateConnection() {
        val id = _view.value.id
        if (closed || !_connected.value || _supported.value != true || id.isBlank() || activeLink == null) {
            _connection.value = null
        } else if (_connection.value?.hostId != id) {
            _connection.value = HiveConnection(id)
        }
    }

    private fun ensureOpen() {
        if (closed) throw DshClosedException("hive watch client closed")
    }
}

// Host snapshots share untouched logs. Never mutate a published log in place:
// StateFlow would see two equal snapshots and Compose could keep the old board forever.
internal fun MutableMap<String, HiveRoomLog>.appendRoomEntries(
    id: String, entries: List<HiveFeedEntry>, localHost: String?,
) {
    val previous = get(id)
    val added = entries.mapNotNull { HiveRoomRecord.fromJson(it.body) { localHost } }
        .filterNot { previous?.containsId(it.id) == true }
    if (added.isEmpty()) return
    this[id] = HiveRoomLog().apply {
        previous?.all?.forEach { know(it) }
        added.forEach { know(it) }
    }
}

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonElement.strOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonElement.longOrNull(): Long? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

private fun JsonElement.intOrNull(): Int? =
    longOrNull()?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()
