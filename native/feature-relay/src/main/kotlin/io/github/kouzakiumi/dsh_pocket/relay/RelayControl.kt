// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.noise.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*

private const val RTC_RESUME = "transport.webrtc.resume.v1"
private const val RELAY_RESUME = "transport.relay.resume.v1"

internal class RtcUnavailable : Exception("WEBRTC_UNAVAILABLE")

internal interface DataPeer : AutoCloseable {
    val live: Boolean
    val opened: Boolean
    val observation: RelayIce? get() = null
    suspend fun inspect(): RelayIce? = null
    suspend fun negotiate(
        servers: List<IceServer>, turn: Boolean,
        signals: Channel<RelayFrame>, signal: (String, JsonObject) -> Unit,
    ): String?
    suspend fun send(ciphertext: ByteArray)
}

internal class RelayControl private constructor(
    private val account: RelayAccount,
    private val gateway: String,
    private val device: String,
    private val host: String,
    private val preferred: List<String>,
    private val current: () -> Boolean,
) : RelayTransport {
    companion object {
        suspend fun connect(
            account: RelayAccount,
            gateway: String,
            token: String,
            phone: String,
            host: String,
            preferred: List<String>,
            peer: ((ByteArray) -> Unit, () -> Unit) -> DataPeer,
            current: () -> Boolean,
        ): RelayControl {
            var choices = preferred
            var fallback: RelayFallback? = null
            while (true) {
                val control = RelayControl(account, gateway, phone, host, choices, current)
                control.fallback = fallback
                try {
                    control.open(token)
                    val paths = control.paths
                    val direct = paths.any { it == "lan" || it == "p2p" }
                    if (direct || "turn" in paths) {
                        val opened = control.tryRtc(token, !direct, peer)
                        if (opened) return control
                        fallback = control.fallback
                        control.ensureLive()
                        if (direct && "turn" in paths) {
                            control.close()
                            choices = listOf("turn", "relay")
                            continue
                        }
                        if (control.didOpen && "relay" in paths) {
                            control.close()
                            choices = listOf("relay")
                            continue
                        }
                    }
                    control.selectRelay()
                    return control
                } catch (error: Throwable) {
                    control.close()
                    throw error
                }
            }
        }
    }

    private val offered = buildSet {
        if (preferred.any { it != "relay" }) add(RTC_RESUME)
        add(RELAY_RESUME)
        preferred.forEach { add("transport.$it") }
        add("transport.relay.attach")
        add("gateway.discovery.v1")
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val stopped = AtomicReference<RelayFailure?>()
    private val signals = Channel<RelayFrame>(128)
    private val stepTwo = CompletableDeferred<ByteArray>()
    private val handshaking = AtomicBoolean()
    private val input = Channel<EncryptedPacket>(128)
    @Volatile private var control: RelaySocket? = null
    @Volatile private var data: RelaySocket? = null
    @Volatile private var rtc: DataPeer? = null
    @Volatile private var lease: RelayLease? = null
    @Volatile private var heartbeat = 25_000L
    @Volatile private var selected = ""
    private var fallback: RelayFallback? = null
    private var accepted = EMPTY
    private var negotiated = emptySet<String>()
    private var paths = emptyList<String>()
    private var rtcTimeoutMs = 8_000L
    private var didOpen = false
    private var controlToken = ""
    private var refreshed = false

    override val connectionId get() = accepted.str("connectionId")
    override val mode get() = selected

    fun diagnostics(setupMs: Long) = RelayNetwork(selected == "relay", setupMs, fallback, rtc?.observation) {
        rtc?.takeIf { current() && it.live }?.inspect()
    }

    private fun ensureLive() {
        stopped.get()?.let { throw it }
        if (!current()) throw RelayFailure("CLIENT_CLOSED")
        lease?.checkValid()
    }

    private suspend fun open(token: String) {
        ensureLive()
        val socket = RelaySocket.open(account.api.http, controlUrl(gateway))
        control = socket
        controlToken = token
        withTimeoutOrNull(10_000L) {
            val ack = hello(socket, token)
            negotiated = acceptedCapabilities(offered, ack)
            paths = preferred.filter {
                "transport.$it" in negotiated && (it == "relay" || ack["webrtcEnabled"].flag() != false)
            }
            if (paths.isEmpty()) throw RelayFailure("CAPABILITY_NOT_SUPPORTED")
            socket.send("connect.request", buildJsonObject {
                put("hostDeviceId", host)
                putJsonArray("preferredTransports") { paths.forEach { add(it) } }
            })
            accepted = expect(socket, "connect.accepted")
            rtcTimeoutMs = minOf(15_000L, accepted["webrtcFallbackTimeoutMs"].number()
                ?: ack["webrtcFallbackTimeoutMs"].number() ?: 8_000L)
        } ?: throw RelayFailure("CONNECTION_FAILED", retryable = true)
        task { listenControl(socket) }
    }

    private suspend fun hello(socket: RelaySocket, token: String, recovery: String? = null): JsonObject {
        currentCoroutineContext().ensureActive()
        ensureLive()
        socket.send("hello", buildJsonObject {
            put("role", "client")
            put("deviceId", device)
            put("accessToken", token)
            putJsonArray("protocols") { add(1) }
            putJsonArray("capabilities") { offered.forEach { add(it) } }
            put("clientVersion", account.version)
            if (recovery != null) putJsonArray("recoveryTickets") { add(recovery) }
        })
        val ack = expect(socket, "hello.ack")
        socket.limits = ControlLimits(ack.num("maxControlFrameBytes").toInt(), ack.num("maxRelayFrameBytes").toInt())
        heartbeat = ack.num("heartbeatIntervalMs").coerceAtMost(300_000L)
        return ack
    }

    private suspend fun expect(socket: RelaySocket, type: String, dataSocket: Boolean = false): JsonObject {
        while (true) {
            val frame = socket.read(dataSocket)
            when (frame.type) {
                type -> return frame.payload
                "ping" -> socket.send("pong", frame.payload, dataSocket)
                "error", "connect.rejected" -> reject(frame)
                "pong" -> Unit
                else -> invalid()
            }
        }
    }

    private fun reject(frame: RelayFrame): Nothing {
        val code = frame.payload["code"].text()?.takeIf { it.matches(Regex("[A-Z0-9_]{1,96}")) }
        throw RelayFailure(code ?: "CONNECTION_REJECTED")
    }

    private fun task(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: RelayFailure) {
                stop(e)
            } catch (_: Exception) {
                stop(RelayFailure("CONNECTION_FAILED"))
            }
        }
    }

    private suspend fun listenControl(first: RelaySocket) {
        var socket = first
        while (true) {
            ensureLive()
            try {
                val frame = withTimeoutOrNull(maxOf(15_000L, heartbeat * 3)) { socket.read() }
                    ?: throw RelayFailure("HEARTBEAT_TIMEOUT", retryable = true)
                val p = frame.payload
                when (frame.type) {
                    "ping" -> socket.send("pong", buildJsonObject { put("nonce", p.str("nonce")) })
                    "pong" -> Unit
                    "error", "connect.rejected" -> {
                        if ("connectionId" !in p || p.str("connectionId") == connectionId) reject(frame)
                    }
                    "hello.ack", "connect.accepted", "connection.lease.close" -> invalid()
                    "connection.lease.ack" -> {
                        val activeLease = lease ?: invalid()
                        if (activeLease.acknowledge(p)) refreshed = false
                    }
                    "signal.answer", "signal.ice" -> {
                        if (p.str("connectionId") == connectionId && p.str("targetDeviceId") == device &&
                            selected.isEmpty() && !signals.trySend(frame).isSuccess) invalid()
                    }
                    "secure.handshake" -> handshakeResponse(p)
                    "relay" -> if (data == null && selected == "relay") relay(p)
                }
            } catch (e: RelayFailure) {
                if (!e.retryable || lease == null) throw e
                control = null
                socket.close()
                socket = recover()
                control = socket
                if (stopped.get() != null) socket.close()
            }
        }
    }

    /** Recovery retains an existing independent data plane and its counters. No new
     * connect.request, no provisional tickets, and no migration to a different gateway. */
    private suspend fun recover(): RelaySocket {
        val active = lease ?: throw RelayFailure("RECOVERY_REJECTED")
        val ticket = active.detach()
        var needsRefresh = false
        while (true) {
            ensureLive()
            if (data?.live != true && rtc?.live != true) throw RelayFailure("CONNECTION_FAILED")
            delay(Random.nextLong(15_000L))
            ensureLive()
            var next: RelaySocket? = null
            try {
                val token = account.accessToken(if (needsRefresh) controlToken else null)
                if (needsRefresh) refreshed = true
                needsRefresh = false
                controlToken = token
                val socket = RelaySocket.open(account.api.http, controlUrl(gateway))
                next = socket
                val ack = withTimeoutOrNull(15_000L) { hello(socket, token, ticket) }
                    ?: throw RelayFailure("CONNECTION_FAILED", retryable = true)
                val capability = if (rtc != null) RTC_RESUME else RELAY_RESUME
                if (capability !in acceptedCapabilities(offered, ack)) throw RelayFailure("RECOVERY_REJECTED")
                val request = active.renew(force = true) ?: invalid()
                socket.send("connection.lease.request", request)
                ensureLive()
                next = null
                return socket
            } catch (e: RelayFailure) {
                if (e.authFailure && !refreshed) needsRefresh = true
                else if (!e.retryable) throw e
            } finally {
                next?.close()
            }
        }
    }

    private fun targeted(body: JsonObject): JsonObject = buildJsonObject {
        put("connectionId", connectionId)
        put("targetDeviceId", host)
        body.forEach { (name, value) -> put(name, value) }
    }

    private fun signal(type: String, body: JsonObject) {
        ensureLive()
        val socket = control ?: throw RelayFailure("CONNECTION_FAILED")
        socket.send(type, targeted(body))
    }

    private suspend fun tryRtc(
        token: String,
        turn: Boolean,
        create: ((ByteArray) -> Unit, () -> Unit) -> DataPeer,
    ): Boolean {
        val servers = try { account.api.ice(gateway, token, connectionId) } catch (e: CancellationException) {
            throw e
        } catch (e: RelayFailure) {
            if (e.authFailure || e.status == 403) throw e
            emptyList()
        }
        ensureLive()
        if (turn && servers.none { it.urls.any { url -> url.startsWith("turn:") || url.startsWith("turns:") } }) {
            fallback = RelayFallback.TurnUnavailable
            return false
        }
        var peer: DataPeer? = null
        try {
            val created = create({ packet ->
                if (selected.isNotEmpty() && selected != "relay") {
                    if (!stepTwo.isCompleted) stop(RelayFailure("SECURE_CHANNEL_FAILED"))
                    else if (!input.trySend(EncryptedPacket(packet, null)).isSuccess) stop(RelayFailure("SLOW_CONSUMER"))
                }
            }, {
                if (selected.isNotEmpty() && selected != "relay") stop(RelayFailure("CONNECTION_FAILED"))
            })
            peer = created
            val path = withTimeoutOrNull(rtcTimeoutMs) {
                created.negotiate(servers, turn, signals, ::signal) ?: if (turn) "turn" else "p2p"
            } ?: run {
                fallback = if (turn) RelayFallback.TurnTimeout else RelayFallback.DirectTimeout
                return false
            }
            ensureLive()
            if ((path == "turn") != turn || !created.live) {
                fallback = if (turn) RelayFallback.TurnFailed else RelayFallback.DirectFailed
                return false
            }
            val wire = if (path == "lan" && "lan" !in paths) "p2p" else path
            if (wire !in paths || wire == "relay") {
                fallback = RelayFallback.UnknownPath
                return false
            }
            selected = wire
            rtc = created
            signal("transport.selected", buildJsonObject { put("transport", wire) })
            if (!created.live) throw RelayFailure("CONNECTION_FAILED")
            peer = null
            return true
        } catch (_: RtcUnavailable) {
            fallback = if (turn) RelayFallback.TurnFailed else RelayFallback.DirectFailed
            return false
        } catch (_: LinkageError) {
            fallback = RelayFallback.NoWebRtc
            return false
        } finally {
            didOpen = peer?.opened == true
            peer?.close()
        }
    }

    private suspend fun selectRelay() {
        ensureLive()
        if ("relay" !in paths) throw RelayFailure("CAPABILITY_NOT_SUPPORTED")
        if ("relayEndpoint" in accepted || "relayTicket" in accepted) {
            enforce("transport.relay.attach" in negotiated)
            val endpoint = verifyDataUrl(accepted.str("relayEndpoint"), gateway)
            val socket = RelaySocket.open(account.api.http, endpoint)
            data = socket
            if (stopped.get() != null) socket.close()
            socket.limits = control?.limits ?: throw RelayFailure("CONNECTION_FAILED")
            ensureLive()
            socket.send("relay.attach", buildJsonObject {
                put("connectionId", connectionId)
                put("deviceId", device)
                put("peerDeviceId", host)
                put("ticket", accepted.str("relayTicket"))
            }, dataSocket = true)
            val ready = withTimeoutOrNull(10_000L) { expect(socket, "relay.ready", true) }
                ?: throw RelayFailure("CONNECTION_FAILED")
            enforce(ready.str("connectionId") == connectionId &&
                ("relayEpoch" !in accepted || ready["epoch"] == accepted["relayEpoch"]) &&
                ("deviceId" !in ready || ready.str("deviceId") == device) &&
                ("peerDeviceId" !in ready || ready.str("peerDeviceId") == host))
            task {
                while (true) {
                    val frame = socket.read(dataSocket = true)
                    when (frame.type) {
                        "ping" -> socket.send("pong", frame.payload, true)
                        "relay" -> relay(frame.payload)
                        "secure.handshake" -> handshakeResponse(frame.payload)
                        "relay.detach", "error", "relay.ready" -> throw RelayFailure("CONNECTION_FAILED")
                    }
                }
            }
        }
        selected = "relay"
        signal("transport.selected", buildJsonObject { put("transport", "relay") })
    }

    private fun handshakeResponse(p: JsonObject) {
        enforce(p.str("connectionId") == connectionId && p.str("targetDeviceId") == device && p.num("step") == 2L &&
            handshaking.get() && stepTwo.complete(fromBase64Url(p.str("data"))))
    }

    private fun relay(p: JsonObject) {
        ensureLive()
        enforce(p.str("connectionId") == connectionId && p.str("targetDeviceId") == device && stepTwo.isCompleted)
        val ciphertext = fromBase64Url(p.str("ciphertext"))
        enforce(ciphertext.size in 16..MAX_NOISE_MESSAGE_BYTES)
        if (!input.trySend(EncryptedPacket(ciphertext, p.num("counter"))).isSuccess) throw RelayFailure("SLOW_CONSUMER")
    }

    override suspend fun handshake(stepOne: ByteArray): ByteArray {
        enforce(handshaking.compareAndSet(false, true))
        signal("secure.handshake", buildJsonObject {
            put("step", 1)
            put("data", toBase64Url(stepOne))
        })
        return stepTwo.await()
    }

    override fun secureReady() {
        ensureLive()
        val rtcPath = rtc != null
        if (!rtcPath && data == null) return
        if ((if (rtcPath) RTC_RESUME else RELAY_RESUME) !in negotiated) return
        val ticket = accepted[if (rtcPath) "recoveryTicket" else "relayRecoveryTicket"].text() ?: return
        val active = RelayLease(connectionId, ticket)
        lease = active
        task {
            while (true) {
                active.checkValid()
                control?.let { socket ->
                    active.renew()?.let { socket.send("connection.lease.request", it) }
                }
                delay(1000L)
            }
        }
    }

    override suspend fun send(ciphertext: ByteArray, counter: Long) {
        ensureLive()
        rtc?.let { it.send(ciphertext); return }
        val socket = data ?: control ?: throw RelayFailure("CONNECTION_FAILED")
        socket.drain()
        ensureLive()
        socket.send("relay", targeted(buildJsonObject {
            put("counter", counter)
            put("ciphertext", toBase64Url(ciphertext))
        }), dataSocket = socket === data)
    }

    override suspend fun receive(): EncryptedPacket = input.receive().also { ensureLive() }

    private fun stop(reason: RelayFailure) {
        if (!stopped.compareAndSet(null, reason)) return
        stepTwo.completeExceptionally(reason)
        input.close(reason)
        signals.close(reason)
        scope.cancel()
        if (lease != null) {
            try { control?.send("connection.lease.close", buildJsonObject { put("connectionId", connectionId) }) }
            catch (_: Exception) { }
        }
        control?.close()
        data?.close()
        rtc?.close()
    }

    override fun close() = stop(RelayFailure("CLIENT_CLOSED"))
}
