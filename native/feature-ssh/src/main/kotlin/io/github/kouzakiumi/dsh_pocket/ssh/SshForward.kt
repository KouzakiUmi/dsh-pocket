package io.github.kouzakiumi.dsh_pocket.ssh

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.loginForwardedEngine
import io.github.kouzakiumi.dsh_pocket.core.protocol.loginLocalEngine
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A single successful login. Owned by the shell after and only after it accepts the handoff. */
interface SshForward {
    val id: String
    val viewId: String
    val localPort: Int
    val remotePort: Int
    val cookie: String
    /** A separate login for WebView's local Host header. Never expose the launch token. */
    suspend fun webCookie(): String
    val workingDirectory: String? get() = null
    val lost: StateFlow<Boolean>
    fun current(): Boolean
    suspend fun close()
}

internal enum class SshStep { CONNECT, START, TUNNEL, LOGIN }

private suspend fun SshTransport.destination(host: SshHost, secrets: SshSecrets, action: ManagedAction): DshEndpoint {
    if (!host.attachOnly) return managed(host, action)
    if (action == ManagedAction.RESTART) failSsh(Problem.ATTACH)
    // Never invoke exec, read remote files or probe for a home directory in this mode.
    return DshEndpoint(host.remotePort, secrets.attachToken)
}

private fun checkPin(pin: HostPin, received: HostPin) {
    if (pin.fingerprint != received.fingerprint) throw SshFailure(Problem.KEY_CHANGED, received)
}

internal class SshConnector(
    private val transport: () -> SshTransport = ::JschTransport,
    private val login: suspend (Int, Int, String) -> String = ::loginForwardedEngine,
    private val retries: List<Long> = listOf(500, 1_000, 2_000, 4_000, 8_000),
    private val webLogin: suspend (Int, String) -> String = ::loginLocalEngine,
) {
    suspend fun open(
        host: SshHost,
        secrets: SshSecrets,
        trust: suspend (HostPin) -> Unit,
        restart: Boolean = false,
        origin: SshOrigin? = null,
        progress: (SshStep) -> Unit = {},
        onConnected: (SshForward) -> Boolean,
    ): Boolean {
        val checked = secrets.forHost(host)
        if (restart && host.attachOnly) failSsh(Problem.ATTACH)
        var accepted = host.pin
        var owned = false
        val first = transport()
        var forward: LiveForward? = null
        var problem = Problem.CONNECTION
        try {
            progress(SshStep.CONNECT)
            first.authenticate(host, checked) { received ->
                val pin = accepted
                if (pin == null) {
                    // Persist a saved host's pin only after explicit confirmation and before userauth.
                    trust(received)
                    accepted = received
                } else checkPin(pin, received)
                if (origin?.current() == false) failSsh(Problem.STALE)
            }
            val verified = host.copy(pin = accepted ?: failSsh(Problem.TRUST_CANCELLED))
            currentCoroutineContext().ensureActive()
            if (origin?.current() == false) failSsh(Problem.STALE)
            problem = Problem.START
            if (!host.attachOnly) progress(SshStep.START)
            val endpoint = first.destination(
                verified, checked, if (restart) ManagedAction.RESTART else ManagedAction.OPEN,
            )
            problem = Problem.TUNNEL
            progress(SshStep.TUNNEL)
            first.probe(endpoint.port)
            val pending = LiveForward(verified, endpoint, first, transport, origin, retries, webLogin)
            forward = pending
            pending.bind()
            if (!pending.current()) failSsh(Problem.STALE)
            problem = Problem.LOGIN
            progress(SshStep.LOGIN)
            val cookie = login(pending.localPort, endpoint.port, endpoint.token)
            currentCoroutineContext().ensureActive()
            if (cookie.isBlank() || !first.connected || !pending.current()) failSsh(Problem.STALE)
            pending.activate(cookie)
            // No dispatcher switch or suspension between publication and recording ownership.
            owned = onConnected(pending)
            return owned
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: SshFailure) {
            throw error
        } catch (error: DshHttpException) {
            failSsh(if (error.statusCode == 401) Problem.TOKEN else Problem.LOGIN)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            failSsh(problem)
        } finally {
            if (!owned) withContext(NonCancellable + Dispatchers.IO) {
                forward?.close() ?: first.close()
            }
        }
    }
}

/**
 * Keep the port reserved across a network interruption. An old carrier can reach only the same
 * pinned host, same port and same DSH process. A replacement requires a new login and listener.
 */
private class LiveForward(
    private val host: SshHost,
    endpoint: DshEndpoint,
    initial: SshTransport,
    private val transport: () -> SshTransport,
    private val origin: SshOrigin?,
    private val retries: List<Long>,
    private val webLogin: suspend (Int, String) -> String,
) : SshForward {
    private val browserExchange = Mutex()
    private val closed = AtomicBoolean()
    private val failed = MutableStateFlow(false)
    private val active = AtomicReference<SshTransport?>(initial)
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val process = digest(endpoint.token)
    private var listener: ServerSocket? = null

    override val id = host.id
    override val viewId = host.viewId
    override val remotePort = endpoint.port
    override val workingDirectory = ManagedDsh.resolve(host.workingDirectory, endpoint.home)
    override val localPort: Int get() = checkNotNull(listener).localPort
    override lateinit var cookie: String
        private set
    override val lost = failed.asStateFlow()
    override fun current() = !closed.get() && !failed.value && origin?.current() != false

    override suspend fun webCookie(): String = withContext(Dispatchers.IO) {
        val session = active.get() ?: failSsh(Problem.STALE)
        fun live() = current() && active.get() === session && session.connected
        if (!live()) failSsh(Problem.STALE)
        // Resolve the existing process again instead of keeping a launch token on
        // the forward. RESUME cannot start a process. Attach-only never runs exec.
        val endpoint = if (host.attachOnly) {
            val saved = origin ?: failSsh(Problem.STALE)
            DshEndpoint(remotePort, saved.credentials(host).forHost(host).attachToken)
        } else session.managed(host, ManagedAction.RESUME)
        if (endpoint.port != remotePort || !MessageDigest.isEqual(process, digest(endpoint.token))) {
            failSsh(Problem.STALE)
        }
        browserExchange.withLock {
            currentCoroutineContext().ensureActive()
            if (!live()) failSsh(Problem.STALE)
            val login = webLogin(localPort, endpoint.token)
            currentCoroutineContext().ensureActive()
            if (!live() || login.isBlank()) failSsh(Problem.STALE)
            login
        }
    }

    suspend fun bind() = withContext(Dispatchers.IO) {
        val server = ServerSocket()
        listener = server
        server.bind(InetSocketAddress(LOOPBACK, 0), 32)
        scope.launch {
            try {
                while (isActive) {
                    val socket = server.accept()
                    val session = active.get()
                    if (session == null || !current() || clients.size >= 64) {
                        release(socket)
                        continue
                    }
                    clients.add(socket)
                    try {
                        socket.tcpNoDelay = true
                        if (session !== active.get() || !current()) release(socket)
                        else session.forward(socket, remotePort) { release(socket) }
                    } catch (_: Exception) {
                        release(socket)
                    }
                }
            } catch (_: Exception) {
                if (!closed.get()) failed.value = true
            }
        }
        Unit
    }

    fun activate(auth: String) {
        cookie = auth
        scope.launch {
            try {
                while (current()) {
                    delay(500)
                    if (active.get()?.connected == true) continue
                    retire()
                    if (!recover()) break
                }
            } finally {
                if (!closed.get()) failed.value = true
                retire()
            }
        }
    }

    private suspend fun recover(): Boolean {
        val source = origin ?: return false
        val trusted = host.pin ?: return false
        for (wait in retries) {
            delay(wait)
            if (!current()) return false
            val next = transport()
            var installed = false
            try {
                val auth = source.credentials(host).forHost(host)
                next.authenticate(host, auth) { key ->
                    checkPin(trusted, key)
                    if (!current()) failSsh(Problem.STALE)
                }
                val endpoint = next.destination(host, auth, ManagedAction.RESUME)
                if (endpoint.port != remotePort || !MessageDigest.isEqual(process, digest(endpoint.token))) return false
                next.probe(remotePort)
                currentCoroutineContext().ensureActive()
                if (!next.connected || !current()) return false
                active.set(next)
                installed = true
                return true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: SshFailure) {
                if (failure.reason !in setOf(Problem.CONNECTION, Problem.HANDSHAKE, Problem.TUNNEL)) return false
            } catch (_: Exception) {
                return false
            } finally {
                if (!installed) next.close()
            }
        }
        return false
    }

    private fun release(client: Socket) {
        clients.remove(client)
        runCatching { client.close() }
    }

    private fun retire() {
        val old = active.getAndSet(null)
        clients.forEach(::release)
        old?.close()
    }

    override suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        closed.set(true)
        job.cancel()
        retire()
        // Keep the port reserved until any in-flight browser exchange has retired.
        browserExchange.withLock { runCatching { listener?.close() } }
        job.cancelAndJoin()
        retire()
    }

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
}
