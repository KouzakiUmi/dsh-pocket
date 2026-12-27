package io.github.kouzakiumi.dsh_pocket.ssh

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.ExecHostChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

private const val CHUNK = 32 * 1024
private const val TIMEOUT = 30_000L

/** Only the managed local login calls this. Foreground lifetime and login changes cancel the flow. */
fun savedExecHosts(
    context: Context, carrier: HttpWsCarrier, port: Int, current: () -> Boolean,
): Flow<ExecHostUpdate> = channelFlow {
    val roster = SshBook(context.applicationContext).execProfiles().stateIn(this)
    roster.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { wanted ->
        if (!wanted) {
            send(ExecHostUpdate(0))
            return@collectLatest
        }
        var failures = 0
        while (currentCoroutineContext().isActive && current()) {
            val saved = roster.value
            send(ExecHostUpdate(saved.size))
            try {
                carrier.withExecHostChannel(port, current) { socket ->
                    ExecHostBridge(socket, roster, changed = { update ->
                        failures = 0
                        trySend(update)
                    }).run()
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                if (!current()) return@collectLatest
                val rows = roster.value
                send(ExecHostUpdate(rows.size, rows.mapValues { "error" }))
                if (failure is DshHttpException && failure.statusCode in setOf(401, 403, 404)) {
                    // Retry refused upgrades only after the saved profiles or login change.
                    roster.first { it !== saved }
                    continue
                }
            }
            delay(minOf(10_000L, 1000L shl minOf(failures++, 4)))
        }
    }
}.flowOn(Dispatchers.Default)

private enum class Failure(val text: String) {
    CONNECT_FAILED("The SSH connection could not be opened."),
    AUTH_FAILED("SSH authentication failed."),
    HOST_KEY_UNTRUSTED("Confirm this SSH host key in the saved host settings."),
    HOST_KEY_CHANGED("The saved SSH host key does not match."),
    CHANNEL_CLOSED("The SSH execution channel closed."),
    HOST_REMOVED("The saved SSH host is no longer available."),
}

private fun failureOf(error: Exception): Failure = when ((error as? SshFailure)?.reason) {
    Problem.KEY_CHANGED -> Failure.HOST_KEY_CHANGED
    Problem.TRUST_CANCELLED -> Failure.HOST_KEY_UNTRUSTED
    Problem.STALE -> Failure.HOST_REMOVED
    Problem.PASSWORD, Problem.PRIVATE_KEY, Problem.AUTH_PASSWORD, Problem.AUTH_KEY,
    Problem.NEEDS_PASSPHRASE, Problem.PASSPHRASE, Problem.KEY_FORMAT -> Failure.AUTH_FAILED
    else -> Failure.CONNECT_FAILED
}

private fun JsonObject.string(key: String) =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Expected a string")

private fun JsonObject.number(key: String) =
    (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: error("Expected an integer")

/** One generation owns every request, ACK and pooled SSH login. All state changes are serialized.
 * Only a local, already authenticated engine can request channels on the pinned saved profiles. */
internal class ExecHostBridge(
    private val channel: ExecHostChannel,
    private val profiles: StateFlow<Map<String, SavedExecProfile>>,
    private val changed: (ExecHostUpdate) -> Unit = {},
    private val transport: () -> SshExecTransport = ::JschTransport,
    private val timeout: Long = TIMEOUT,
) {
    private var published = emptyMap<String, SavedExecProfile>()
    private val phases = mutableMapOf<String, String>()
    private val owners = mutableMapOf<String, Owner>()
    private val jobs = mutableMapOf<String, Request>()
    private lateinit var scope: CoroutineScope
    private var retiring = false

    private inner class Owner(val saved: SavedExecProfile) {
        val ssh = transport()
        val authenticated = scope.async(start = CoroutineStart.LAZY) {
            runCatching {
                val host = saved.host
                val pin = host.pin ?: failSsh(Problem.TRUST_CANCELLED)
                checkCurrent()
                val secrets = withTimeoutOrNull(timeout) {
                    saved.origin.credentials(host).forHost(host)
                } ?: failSsh(Problem.READ_KEY)
                checkCurrent()
                ssh.authenticate(host, secrets) { received ->
                    if (!saved.origin.current() || !channel.active) failSsh(Problem.STALE)
                    if (pin.fingerprint != received.fingerprint || (pin.type.isNotEmpty() && pin.type != received.type))
                        failSsh(Problem.KEY_CHANGED)
                }
                checkCurrent()
            }
        }

        fun checkCurrent() {
            if (!channel.active || !saved.origin.current() || owners[saved.host.id] !== this) failSsh(Problem.STALE)
        }

        fun retire() {
            if (!owners.remove(saved.host.id, this)) return
            authenticated.cancel()
            ssh.close()
        }
    }

    private inner class Request(val id: String, val owner: Owner) {
        lateinit var task: Job
        var command: SshCommand? = null
        var input: Job? = null
        var nextInput = 0L
        var ended = false
        var exited = false
        var stopped: Failure? = null
        val acks = mutableMapOf<String, Pair<Long, CompletableDeferred<Unit>>>()

        fun stop(failure: Failure) {
            if (stopped != null || jobs[id] !== this) return
            stopped = failure
            task.cancel()
            if (command == null && jobs.values.none { it.owner === owner && it.stopped == null }) owner.retire()
        }

        fun acceptInput(data: ByteArray?) {
            val target = checkNotNull(command)
            if (exited) return
            check(input == null && !ended)
            ended = data == null
            input = scope.launch {
                try {
                    owner.checkCurrent()
                    if (data == null) target.eof() else {
                        target.write(data)
                        if (jobs[id] === this@Request && stopped == null) {
                            owner.checkCurrent()
                            emit("ack", id) { put("stream", "stdin"); put("seq", nextInput++) }
                        }
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { if (!exited) stop(Failure.CHANNEL_CLOSED) }
                finally { input = null }
            }
        }

        suspend fun drain(stream: String, target: SshCommand) {
            val buffer = ByteArray(CHUNK)
            var seq = 0L
            while (true) {
                val size = target.read(stream == "stderr", buffer)
                if (size < 0) return
                if (size == 0) continue
                owner.checkCurrent()
                val ack = CompletableDeferred<Unit>()
                acks[stream] = seq to ack
                emit(stream, id) {
                    put("seq", seq++)
                    put("data", Base64.getEncoder().encodeToString(buffer.copyOf(size)))
                }
                withTimeoutOrNull(timeout) { ack.await() } ?: throw DshClosedException()
            }
        }

        suspend fun run(raw: String) {
            var code: Int? = null
            try {
                owner.authenticated.await().getOrThrow()
                owner.checkCurrent()
                check(owner.ssh.connected)
                val target = withTimeoutOrNull(timeout) {
                    owner.ssh.execute(raw).also { command = it }
                } ?: throw DshClosedException()
                owner.checkCurrent()
                currentCoroutineContext().ensureActive()
                emit("opened", id)
                coroutineScope {
                    launch { drain("stdout", target) }
                    launch { drain("stderr", target) }
                    code = target.exitCode()
                    exited = true
                }
            } catch (_: CancellationException) {
                if (stopped == null) stopped = Failure.CHANNEL_CLOSED
            } catch (error: Exception) {
                if (stopped == null) stopped = if (command == null) failureOf(error) else Failure.CHANNEL_CLOSED
            } finally {
                input?.cancel()
                try { command?.close() }
                catch (_: Exception) { if (stopped == null) stopped = Failure.CHANNEL_CLOSED }
                jobs.remove(id, this)
                if (command == null && jobs.values.none { it.owner === owner }) owner.retire()
                if (!retiring && scope.isActive && channel.active) {
                    val failure = stopped
                    if (failure != null) reject(id, failure)
                    else emit("exit", id) {
                        put("code", code?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("signal", JsonNull)
                    }
                }
            }
        }
    }

    suspend fun run(): Unit = withContext(Dispatchers.Default.limitedParallelism(1)) {
        coroutineScope {
            scope = this
            val ready = withTimeoutOrNull(timeout) { channel.receive() } ?: throw DshClosedException()
            require(ready.string("type") == "ready" && ready.number("v") == 1L)
            try {
                launch(start = CoroutineStart.UNDISPATCHED) { profiles.collect(::sync) }
                while (isActive && channel.active) receive(channel.receive())
                throw DshClosedException()
            } finally {
                retiring = true
                owners.values.toList().forEach { it.retire() }
            }
        }
    }

    private fun sync(next: Map<String, SavedExecProfile>) {
        if (next.isEmpty()) throw DshClosedException()
        // Never reinterpret a queued open for an old endpoint, credential generation or pin.
        // A new channel registers the new identity before accepting any further requests.
        if (published.any { (id, old) -> next[id]?.let {
                !old.origin.current() || !old.host.sameConnection(it.host)
            } == true }) throw DshClosedException()
        for (owner in owners.values.toList()) {
            if (owner.saved.host.id !in next) {
                jobs.values.filter { it.owner === owner }.forEach { it.stop(Failure.HOST_REMOVED) }
                owner.retire()
            }
        }
        phases.keys.retainAll(next.keys)
        published = next
        channel.send(buildJsonObject {
            put("v", 1)
            put("type", "hosts")
            putJsonArray("hosts") {
                for (profile in next.values) addJsonObject {
                    val host = profile.host
                    put("id", host.id)
                    put("name", host.name)
                    put("host", host.host)
                    put("port", host.port)
                    put("user", host.user)
                    put("hostKeyType", host.pin?.type?.takeIf { it.isNotBlank() }?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("hostKeyFingerprint", host.pin?.fingerprint?.let { JsonPrimitive(it) } ?: JsonNull)
                }
            }
        })
        changed(ExecHostUpdate(next.size, phases.toMap()))
    }

    private fun emit(kind: String, id: String, payload: JsonObjectBuilder.() -> Unit = {}) {
        channel.send(buildJsonObject { put("type", kind); put("id", id); payload() })
    }

    private fun reject(id: String, failure: Failure) = emit("error", id) {
        put("code", "EXEC_HOST_SSH_${failure.name}")
        put("message", failure.text)
    }

    private fun receive(frame: JsonObject) {
        val type = frame.string("type")
        if (type == "status") {
            val hostId = frame.string("hostId")
            if (hostId !in published) return
            val phase = frame.string("phase")
            require(phase in setOf("connecting", "preparing", "ready", "error"))
            if (phases.put(hostId, phase) == phase) return
            changed(ExecHostUpdate(published.size, phases.toMap(), rosterChanged = false))
            return
        }
        val id = frame.string("id")
        require(id.isNotBlank())
        if (type == "open") {
            require(id !in jobs)
            val hostId = frame.string("hostId")
            val raw = frame.string("command")
            val saved = published[hostId] ?: return reject(id, Failure.HOST_REMOVED)
            if (!saved.origin.current()) return reject(id, Failure.HOST_REMOVED)
            if (saved.host.pin == null) return reject(id, Failure.HOST_KEY_UNTRUSTED)
            val owner = owners.getOrPut(hostId) { Owner(saved) }
            val request = Request(id, owner)
            jobs[id] = request
            request.task = scope.launch(start = CoroutineStart.UNDISPATCHED) { request.run(raw) }
            return
        }
        val request = jobs[id]?.takeIf { it.stopped == null } ?: return
        when (type) {
            "cancel" -> request.stop(Failure.CHANNEL_CLOSED)
            "ack" -> {
                val stream = frame.string("stream")
                val (seq, ack) = checkNotNull(request.acks.remove(stream))
                require(frame.number("seq") == seq)
                ack.complete(Unit)
            }
            "stdin" -> {
                require(frame.number("seq") == request.nextInput)
                val data = frame.string("data")
                require(data.length <= (CHUNK + 2) / 3 * 4)
                val bytes = Base64.getDecoder().decode(data)
                require(bytes.size <= CHUNK)
                request.acceptInput(bytes)
            }
            "eof" -> request.acceptInput(null)
            else -> throw DshClosedException()
        }
    }
}
