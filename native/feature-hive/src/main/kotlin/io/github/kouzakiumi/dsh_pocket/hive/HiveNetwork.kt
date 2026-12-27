package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Ephemeral navigation intent. Revalidate on the destination login before displaying any messages. */
class HiveTransfer internal constructor(
    val profile: String, val node: String, val agent: String, val sessionKey: String?,
    val room: String?, val seat: String?, val fromRoom: String?,
) {
    internal fun canStart(view: HiveHostView, disabled: Set<String> = emptySet()): Boolean {
        if (view.id != node || sessionKey != null || view.roomCandidates(disabled).none { it.id == agent }) return false
        if (room == null) return seat == null && fromRoom == null
        if (fromRoom != null && fromRoom != room) return false
        return view.dormantSeat(room, seat ?: return false, agent)
    }

    internal fun resolve(view: HiveHostView): HiveHostSession? {
        if (view.id != node || sessionKey == null || !sessionKey.startsWith("$agent/")) return null
        val match = view.sessions.singleOrNull { it.key == sessionKey } ?: return null
        if (match.agent != agent || match.room != room || match.seat != seat) return null
        if (room != null && view.seatTarget(room, seat ?: return null)?.key != sessionKey) return null
        return match
    }
}

internal enum class HiveRelayNeed { None, Grace, Hold }

// Mirrors _relayNeed in Flutter hive_state.dart. Neither a local job nor a stale question
// on an unrelated device should keep the paired computers awake.
internal fun HiveHostView.relayNeed(): HiveRelayNeed {
    var need = HiveRelayNeed.None
    for ((id, log) in withNeighbourRooms().rooms) {
        val room = log.view()
        if (room.paused || room.seats.values.map { it.node }.distinct().size < 2) continue
        if (room.tasks.isNotEmpty() && !room.allFinished) return HiveRelayNeed.Hold
        for (seat in room.seats.values) {
            val session = observedSession(id, seat) ?: continue
            if (session.busy || session.waiting || session.asks.isNotEmpty()) return HiveRelayNeed.Hold
        }
        if (!room.settled) need = HiveRelayNeed.Grace
    }

    val sources = listOf(this) + neighbours
    fun key(source: HiveHostView, talk: HiveHostTalk) =
        talk.ask?.let { if ('@' in it) it else source.id + ":" + it }
    val answered = buildSet {
        for (source in sources) for (talk in source.talk) {
            if (talk.kind == "answer" || talk.kind == "noAnswer") key(source, talk)?.let { add(it) }
        }
    }
    fun active(view: HiveHostView?, address: String): Boolean {
        if (view == null) return false
        val local = address.substringBeforeLast('@')
        val parts = local.split('/')
        return view.sessions.any { session ->
            (session.busy || session.waiting) && when {
                parts.size >= 3 && parts[0] == "room" -> session.room == parts[1] && session.seat == parts[2]
                '/' in local -> session.key == local
                else -> session.agent == local
            }
        }
    }
    for (source in sources) for (talk in source.talk) {
        if (talk.kind != "ask" || talk.ask == null || key(source, talk) in answered) continue
        val from = talk.from.substringAfterLast('@', source.id)
        val to = talk.to.substringAfterLast('@', source.id)
        if (from == to) continue
        val sender = place(from)
        val receiver = place(to)
        if (active(sender, talk.from) || active(receiver, talk.to)) return HiveRelayNeed.Hold
        if (sender != null && receiver != null) need = HiveRelayNeed.Grace
    }
    return need
}

// Do not restart the handoff window for every activity tick from an unrelated session.
internal suspend fun Flow<HiveRelayNeed>.retainRelay(
    graceMillis: Long = 15_000L, retain: (Boolean) -> Unit,
) = distinctUntilChanged().collectLatest { need ->
    retain(need != HiveRelayNeed.None)
    if (need == HiveRelayNeed.Grace) {
        delay(graceMillis)
        retain(false)
    }
}

/** The lifetime of this object is one login and one cross-device preference. */
class HiveNetwork(
    private val carrier: DshCarrier,
    private val across: Boolean,
    private val store: PrefsStore,
    private val profile: String?,
) {
    private val mesh = if (across) HiveMesh() else null
    private var viewers by mutableIntStateOf(0)
    private var pages by mutableIntStateOf(0)
    private var retained by mutableStateOf(false)
    val showing get() = pages > 0 || retained
    val watching get() = viewers > 0 || retained
    // Keep retry available while the connection owner is still being reacquired.
    private val readers = mutableSetOf<HiveWatchClient>()
    fun refresh() = readers.forEach { it.refresh() }
    internal var primary by mutableStateOf<HiveWatchClient?>(null)
        private set

    @Composable
    fun watch(full: Boolean = false): HiveWatchClient? {
        DisposableEffect(this, full) {
            viewers++
            if (full) pages++
            onDispose {
                if (full) pages--
                viewers--
            }
        }
        return primary
    }

    internal class Direct(
        val profile: String?, val carrier: DshCarrier, val client: HiveWatchClient,
        val owner: HiveConnection, val current: () -> Boolean,
    )

    private val bindings = mutableStateMapOf<HiveWatchClient, Direct>()

    internal fun direct(id: String): Direct? =
        bindings.values.singleOrNull { it.owner.hostId == id }?.takeIf { it.current() }

    internal fun directReaders(): List<Direct> = bindings.values.filter { direct(it.owner.hostId) === it }

    internal val profiles: Map<String, String> get() =
        bindings.values.map { it.owner.hostId }.distinct().mapNotNull { id ->
            direct(id)?.profile?.let { id to it }
        }.toMap()

    /** Keep the source's own projection separate so updates never loop between peers. */
    private suspend fun observe(
        client: HiveWatchClient, source: DshCarrier, key: String?, current: () -> Boolean,
    ) = withContext(Dispatchers.Main) {
        // A watch may publish a StateFlow while holding its own lock. Always enqueue
        // cross-watch projections on the main looper, even under an unconfined
        // Compose clock, so neither publisher can enter its peer's lock inline.
        client.connection.collectLatest { owner ->
            if (owner == null || !current()) return@collectLatest
            val binding = Direct(key, source, client, owner) {
                client.connection.value === owner && client.source.value.id == owner.hostId && current()
            }
            bindings[client] = binding
            try {
                coroutineScope {
                    if (key != null) launch {
                        client.source.map { it.agents.map { agent -> agent.id }.sorted() }.distinctUntilChanged()
                            .collectLatest { agents ->
                                val keys = agents.mapTo(mutableSetOf("agent_disabled.$key")) { "agent_defaults.$key.$it" }
                                store.changes(keys).map { Unit }.onStart { emit(Unit) }
                                    .catch { /* Re-read again at the next agent change or connection. */ }
                                    .collectLatest {
                                        syncHivePreferences(store, key, client.agentChannel, agents, binding.current)
                                    }
                            }
                    }
                    snapshotFlow { bindings.keys.toSet() }.collectLatest { readers ->
                        client.source.collect { view ->
                            if (view.id == owner.hostId && binding.current()) {
                                for (reader in readers) if (reader !== client) reader.peer(client, view)
                            }
                        }
                    }
                }
            } finally {
                bindings.remove(client)
                for (reader in bindings.keys.toList()) reader.peer(client, null)
                for (other in bindings.keys.toList()) client.peer(other, null)
            }
        }
    }

    @Composable
    fun Maintain(keepAlive: Boolean) {
        if (!watching && !keepAlive) return
        val watch = remember(this) { mesh?.let { HiveWatchClient(carrier, it) } ?: HiveWatchClient(carrier, false) }
        DisposableEffect(watch) {
            primary = watch
            readers.add(watch)
            watch.start()
            onDispose {
                readers.remove(watch)
                if (primary === watch) primary = null
                watch.closeAsync()
            }
        }
        if (across && showing) LaunchedEffect(watch) {
            watch.view.map { it.relayNeed() }.retainRelay { retained = it }
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(watch, lifecycle) {
            var paused = false
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) paused = true
                if (event == Lifecycle.Event.ON_RESUME && paused) {
                    paused = false
                    refresh()
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(watch) { observe(watch, carrier, profile) { primary === watch } }
    }

    /** The caller retains its authenticated carrier. Cancel and join this block before returning it. */
    suspend fun follow(peer: DshCarrier, key: String, current: () -> Boolean) {
        // With forwarding disabled only the phone and the selected login are visible.
        // Each direct feed has a separate identity and cannot relay another host's traffic.
        if (!across && key != "local.local") return
        val root = snapshotFlow { primary }.filterNotNull().first()
        val other = mesh?.let { HiveWatchClient(peer, it) } ?: HiveWatchClient(peer, false)
        readers.add(other)
        try {
            coroutineScope {
                other.start()
                launch { observe(other, peer, key, current) }
                while (isActive && current() && primary === root) delay(1000)
                coroutineContext.cancelChildren()
            }
        } finally {
            readers.remove(other)
            root.peer(other, null)
            withContext(NonCancellable) { other.close() }
        }
    }

    // Two credentials for the same endpoint can compare equal. Never reuse a previous login.
    private class Login(val carrier: DshCarrier) {
        override fun equals(other: Any?) = other is Login && other.carrier === carrier
        override fun hashCode() = System.identityHashCode(carrier)
    }

    companion object {
        @Composable
        fun rememberFor(carrier: DshCarrier, across: Boolean, profile: String?): HiveNetwork {
            val app = LocalContext.current.applicationContext
            return remember(Login(carrier), across, profile) {
                HiveNetwork(carrier, across, FlutterSharedPrefsStore(app), profile)
            }
        }
    }
}

val LocalHiveNetwork = compositionLocalOf<HiveNetwork?> { null }
