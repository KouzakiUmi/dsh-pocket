package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.core.protocol.loginForwardedEngine
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A login handed to the shell. Agents-only logins must never create a DSH reader. */
interface ComputerForward {
    val id: String
    val localPort: Int
    val remotePort: Int
    val cookie: String
    val hasDsh: Boolean
    val agentsPort: Int
    val agentsCookie: String
    val lost: StateFlow<Boolean>
    fun current(): Boolean
    suspend fun close()
}

internal class ComputerConnector(
    private val store: ComputerStore,
    private val deviceName: String,
    private val login: suspend (Int, Int, String) -> String = ::loginForwardedEngine,
) {
    /** Returns to the UI caller for a synchronous ownership transfer, even when login ran on IO. */
    suspend fun connect(
        computer: PairedComputer,
        pair: String? = null,
        onConnected: (ComputerForward) -> Boolean,
    ): Boolean = open(computer, pair, hiveOnly = false, onConnected = onConnected)

    /** Hive borrows an existing pairing without starting DSH or updating the active computer. */
    suspend fun connectHive(id: String, onConnected: (ComputerForward) -> Boolean): Boolean {
        val computer = withContext(Dispatchers.IO) { store.all().singleOrNull { it.id == id } } ?: return false
        return open(computer, null, hiveOnly = true, onConnected = onConnected)
    }

    private suspend fun open(
        computer: PairedComputer,
        pair: String?,
        hiveOnly: Boolean,
        onConnected: (ComputerForward) -> Boolean,
    ): Boolean {
        var pending: LiveComputer? = null
        var accepted = false
        try {
            val ready = withContext(Dispatchers.IO) {
                if (pair == null && store.all().none { it == computer }) throw ComputerFailure("unknown")
                val wire = store.identity(pair != null).use { identity ->
                    dialComputer(computer, identity, deviceName, pair)
                }
                val next = LiveComputer(computer, wire)
                pending = next
                currentCoroutineContext().ensureActive()
                val seen = computer.lastUsed(wire.address)
                if (pair != null) {
                    val paired = seen.copy(name = wire.host.name.ifEmpty { seen.name })
                    store.remember(paired, pairing = true)
                } else if (!hiveOnly && seen != computer) {
                    store.remember(seen, pairing = false)
                }
                next.activate(store, login, hiveOnly)
                next
            }
            currentCoroutineContext().ensureActive()
            if (!ready.current()) throw ComputerFailure("unreachable")
            accepted = onConnected(ready)
            return accepted
        } finally {
            if (!accepted) pending?.close()
        }
    }
}

private class LiveComputer(
    private val computer: PairedComputer,
    private val wire: GatewayWire,
) : ComputerForward {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val stopped = AtomicBoolean()
    private val failed = MutableStateFlow(false)
    private val listeners = ConcurrentHashMap.newKeySet<ServerSocket>()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    // DSH authorization probes use a separate Agent Host stream. Keep slots for those.
    private val dshSlots = Semaphore(16)
    private var discovery: ComputerDiscovery? = null
    override val id = computer.id
    override val lost = failed.asStateFlow()
    override var localPort = 0
        private set
    override var remotePort = 0
        private set
    override lateinit var cookie: String
        private set
    override var hasDsh = false
        private set
    override var agentsPort = 0
        private set
    override val agentsCookie = wire.host.cookie

    override fun current() = !stopped.get() && !failed.value && wire.current

    suspend fun activate(store: ComputerStore, login: suspend (Int, Int, String) -> String, hiveOnly: Boolean) {
        wire.start(::lose)
        agentsPort = listen(Service.AGENTS)
        val api = ComputerDiscovery(agentsPort, agentsCookie)
        discovery = api
        api.ping()
        val target = if (hiveOnly) null else api.dsh(startInstalled = true)
        if (target == null) {
            localPort = agentsPort
            remotePort = agentsPort
            cookie = agentsCookie
        } else {
            remotePort = target.port
            val digest = target.tokenDigest()
            // Desktop resolves the running DSH again for *each* open stream. Recheck
            // before sending a launch token or forwarding bytes from any old carrier.
            localPort = listen(Service.DSH) {
                api.dsh(startInstalled = false)?.matches(remotePort, digest) == true
            }
            cookie = login(localPort, remotePort, target.token)
            if (cookie.isBlank()) throw ComputerFailure("refused")
            // A replacement during sign-in cannot inherit this login either.
            if (api.dsh(startInstalled = false)?.matches(remotePort, digest) != true) {
                throw ComputerFailure("changed")
            }
            hasDsh = true
        }
        if (!current() || store.all().none { it.key == computer.key }) throw ComputerFailure("unknown")
        monitor(store, api, target?.tokenDigest())
    }

    private fun monitor(store: ComputerStore, api: ComputerDiscovery, digest: ByteArray?) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                store.changes().onStart { if (!known(store)) lose() }.collect {
                    if (!known(store)) lose()
                }
            } catch (_: Exception) {
                if (isActive) lose()
            }
        }
        scope.launch {
            var misses = 0
            while (isActive && current()) {
                delay(15_000)
                try {
                    if (!known(store)) {
                        lose()
                        return@launch
                    }
                    api.ping()
                    if (digest != null && api.dsh(startInstalled = false)?.matches(remotePort, digest) != true) {
                        lose()
                        return@launch
                    }
                    misses = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if ((e as? ComputerFailure)?.code == "refused" || ++misses >= 2) {
                        lose()
                        return@launch
                    }
                }
            }
        }
    }

    private fun known(store: ComputerStore) = store.all().any { it.key == computer.key }

    private fun listen(service: Service, authorize: (suspend () -> Boolean)? = null): Int {
        val listener = ServerSocket()
        listeners.add(listener)
        listener.bind(InetSocketAddress("127.0.0.1", 0), 24)
        scope.launch {
            try {
                while (isActive) {
                    val local = listener.accept()
                    if (!current() || sockets.size >= 24) {
                        local.release()
                        continue
                    }
                    sockets.add(local)
                    if (!current()) {
                        sockets.remove(local)
                        local.release()
                        continue
                    }
                    if (service == Service.DSH && !dshSlots.tryAcquire()) {
                        sockets.remove(local)
                        local.release()
                        continue
                    }
                    val worker = scope.launch {
                        try {
                            local.tcpNoDelay = true
                            if (authorize != null && !authorize()) lose()
                            else if (current()) wire.forward(local, service)
                        } catch (e: ComputerFailure) {
                            if (e.code == "refused") lose()
                        } catch (_: Exception) {
                            // An HTTP/WebSocket peer may disconnect independently.
                        }
                    }
                    worker.invokeOnCompletion {
                        if (service == Service.DSH) dshSlots.release()
                        sockets.remove(local)
                        local.release()
                    }
                }
            } catch (_: Exception) {
                if (isActive) lose()
            }
        }
        return listener.localPort
    }

    private fun lose() {
        if (stopped.get() || !failed.compareAndSet(false, true)) return
        wire.close()
        sockets.forEach { it.release() }
        // Reserve both ports until the shell retires its carriers. The accept loops
        // reject all further sockets, so an old login cannot reach a replacement.
    }

    override suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        if (stopped.compareAndSet(false, true)) {
            job.cancel()
            listeners.forEach { it.release() }
            sockets.forEach { it.release() }
            discovery?.close()
            wire.close()
        }
        job.join()
        wire.join()
    }
}
