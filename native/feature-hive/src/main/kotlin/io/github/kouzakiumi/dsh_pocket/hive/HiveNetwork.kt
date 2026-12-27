package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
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
    internal fun resolve(view: HiveHostView): HiveHostSession? {
        if (view.id != node || sessionKey == null || !sessionKey.startsWith("$agent/")) return null
        val match = view.sessions.singleOrNull { it.key == sessionKey } ?: return null
        if (match.agent != agent || match.room != room || match.seat != seat) return null
        if (room != null && view.seatTarget(room, seat ?: return null)?.key != sessionKey) return null
        return match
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
    val showing get() = pages > 0
    val watching get() = viewers > 0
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

    internal val profiles: Map<String, String> get() =
        bindings.values.map { it.owner.hostId }.distinct().mapNotNull { id ->
            direct(id)?.profile?.let { id to it }
        }.toMap()

    /** Keep the source's own projection separate so updates never loop between peers. */
    private suspend fun observe(
        client: HiveWatchClient, source: DshCarrier, key: String?, current: () -> Boolean,
    ) {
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
                                syncHivePreferences(store, key, client.agentChannel, agents, binding.current)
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
            watch.start()
            onDispose {
                if (primary === watch) primary = null
                watch.closeAsync()
            }
        }
        LaunchedEffect(watch) { observe(watch, carrier, profile) { primary === watch } }
    }

    /** The caller retains its authenticated carrier. Cancel and join this block before returning it. */
    suspend fun follow(peer: DshCarrier, key: String, current: () -> Boolean) {
        val joined = mesh ?: return
        val root = snapshotFlow { primary }.filterNotNull().first()
        val other = HiveWatchClient(peer, joined)
        try {
            coroutineScope {
                other.start()
                launch { observe(other, peer, key, current) }
                while (isActive && current() && primary === root) delay(1000)
                coroutineContext.cancelChildren()
            }
        } finally {
            root.peer(other, null)
            withContext(NonCancellable) { other.close() }
        }
    }

    companion object {
        @Composable
        fun rememberFor(carrier: DshCarrier, across: Boolean, profile: String?): HiveNetwork {
            val app = LocalContext.current.applicationContext
            return remember(carrier, across, profile) {
                HiveNetwork(carrier, across, FlutterSharedPrefsStore(app), profile)
            }
        }
    }
}

val LocalHiveNetwork = compositionLocalOf<HiveNetwork?> { null }
