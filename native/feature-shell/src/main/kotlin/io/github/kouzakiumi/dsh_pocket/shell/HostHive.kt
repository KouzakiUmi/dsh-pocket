package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.kouzakiumi.dsh_pocket.computer.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.hive.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal val LocalHostHiveAcross = compositionLocalOf<HiveAcrossState?> { null }

/** A paired Agent connection is independent of the directory and main chat reader. */
@Composable
internal fun WithHostHive(model: ChatHostModel, carrier: DshCarrier, content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext
    val primary = model.agentCarrier ?: return
    val setting = rememberHiveAcross()
    val profile = model.chatView?.hostId?.replaceFirst(':', '.')
    val across = setting.loaded && setting.enabled && !model.safeMode
    val remote = model.remoteProfile
    val network = HiveNetwork.rememberFor(primary, across, profile)
    val keep = across && remote?.kind == "computer"
    network.Maintain(keep)
    fun owns() = model.owns(carrier) && model.agentCarrier === primary
    val engine = model.engine
    if (remote != null && engine != null && setting.loaded && !model.safeMode && (network.watching || keep)) {
        LaunchedEffect(network, engine) {
            while (isActive && owns()) {
                try {
                    val run = withContext(Dispatchers.IO) { engine.currentRun() }
                    if (run != null && !run.safeMode && run.current()) {
                        val local = ChatConnection.local(run.port, run.signIn(), run)
                        try {
                            network.follow(local.agentCarrier, "local.local") { owns() && local.current() }
                        } finally {
                            withContext(NonCancellable) { local.close() }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The selected host remains usable while the engine is restarting.
                }
                delay(5_000)
            }
        }
    }
    if (across && network.showing) {
        val devices by produceState(emptyList<String>(), network) {
            FlutterSharedPrefsStore(app).changes(setOf("paired_computers")).map { Unit }.onStart { emit(Unit) }
                .catch { value = emptyList() }
                .collectLatest {
                    try {
                        value = computerBookmarks(app).map { it.id }.distinct()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        value = emptyList()
                    }
                }
        }
        val selectedComputer = remote?.takeIf { it.kind == "computer" }?.id
        for (id in devices) if (id != selectedComputer) key(id) {
            LaunchedEffect(network, id) {
                while (isActive && owns()) {
                    var peer: ComputerForward? = null
                    try {
                        val connected = connectHiveComputer(app, id) { next ->
                            if (owns() && next.current()) { peer = next; true } else false
                        }
                        if (!connected) break
                        val live = checkNotNull(peer)
                        val agents = live.agentCarrier()
                        try {
                            network.follow(agents, "computer.$id") { owns() && live.current() }
                        } finally {
                            withContext(NonCancellable) { agents.close() }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Discovery can outlive an individual gateway connection.
                    } finally {
                        withContext(NonCancellable) { peer?.close() }
                    }
                    delay(5_000)
                }
            }
        }
    }
    CompositionLocalProvider(LocalHiveNetwork provides network, LocalHostHiveAcross provides setting, content = content)
}

/** Only an explicit member tap can promote a saved pairing into the active login. */
internal suspend fun openHiveComputer(
    context: android.content.Context, id: String, needsDsh: Boolean, current: () -> Boolean,
): ChatConnection {
    var accepted: ChatConnection? = null
    check(selectHiveComputer(context, id) { tunnel ->
        if (!current() || !tunnel.current() || tunnel.id != id || needsDsh && !tunnel.hasDsh) false
        else {
            accepted = ChatConnection.forwarded(
                RemoteProfile("computer", tunnel.id), tunnel.localPort, tunnel.remotePort,
                tunnel.cookie, tunnel.lost, tunnel::current, tunnel::close, hasDsh = tunnel.hasDsh,
                agents = { dsh -> tunnel.agentCarrier(dsh) },
            )
            true
        }
    })
    return checkNotNull(accepted)
}
