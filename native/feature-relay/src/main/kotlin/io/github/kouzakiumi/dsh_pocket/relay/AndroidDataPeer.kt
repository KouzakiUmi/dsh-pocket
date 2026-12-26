// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import android.content.Context
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import org.webrtc.*

private val relayCandidate = Regex("(?:^|\\s)typ\\s+relay(?:\\s|$)", RegexOption.IGNORE_CASE)

internal fun directSdp(sdp: String) = sdp.split('\n').filterNot {
    it.trimStart().startsWith("a=candidate:") && relayCandidate.containsMatchIn(it)
}.joinToString("\n")

private fun isLan(candidate: RTCStats): Boolean {
    val address = (candidate.members["address"] ?: candidate.members["ip"]) as? String ?: return true
    if (address.endsWith(".local")) return true
    if (address.startsWith("fd7a:115c:a1e0:", ignoreCase = true)) return false
    if (':' in address) return address == "::1" || address.startsWith("fc", true) ||
        address.startsWith("fd", true) || Regex("^fe[89ab]", RegexOption.IGNORE_CASE).containsMatchIn(address)
    val ip = address.split(".").map { it.toIntOrNull() ?: return false }
    if (ip.size != 4) return false
    return ip[0] == 10 || ip[0] == 127 || ip[0] == 192 && ip[1] == 168 ||
        ip[0] == 169 && ip[1] == 254 || ip[0] == 172 && ip[1] in 16..31
}

/** Keep only the path label. No SDP, candidate addresses or credentials enter logs. */
internal fun selectedPath(stats: Map<String, RTCStats>): String? {
    val selectedIds = stats.values.filter { it.type == "transport" }
        .mapNotNull { it.members["selectedCandidatePairId"] as? String }.distinct()
    val candidates = stats.values.filter { it.type == "candidate-pair" && it.members["state"] != "failed" }
    val pair = when {
        selectedIds.isNotEmpty() -> candidates.singleOrNull { it.id == selectedIds.singleOrNull() }
        candidates.any { it.members["selected"] == true } -> candidates.singleOrNull { it.members["selected"] == true }
        else -> candidates.singleOrNull { it.members["nominated"] == true && it.members["state"] == "succeeded" }
    } ?: return null
    val peers = listOf("localCandidateId", "remoteCandidateId").mapNotNull {
        (pair.members[it] as? String)?.let(stats::get)
    }
    if (peers.isEmpty()) return null
    if (peers.any { it.members["candidateType"] == "relay" }) return "turn"
    return if (peers.size == 2 && peers.all { (it.members["candidateType"] as? String) in setOf("host", "prflx") && isLan(it) }) {
        "lan"
    } else "p2p"
}

/** Data only. Offer generation, sends and disposal run serially off the main thread.
 * Never dispose a native peer inline in a WebRTC callback. */
internal class AndroidDataPeer(
    private val context: Context,
    private val receive: (ByteArray) -> Unit,
    private val failed: () -> Unit,
) : DataPeer {
    private companion object {
        private var initialized = false

        @Synchronized fun initialize(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
            )
            initialized = true
        }
    }

    private val native = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val closed = AtomicBoolean()
    private val broken = AtomicBoolean()
    private val inbound = RelayFragments(rtc = true)
    private val outbound = RelayFragments(rtc = true)
    private val localIce = Channel<IceCandidate>(128)
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    @Volatile private var channel: DataChannel? = null
    @Volatile override var opened = false
        private set
    override val live get() = opened && !closed.get() && !broken.get()

    private fun fail() {
        if (!closed.get() && broken.compareAndSet(false, true)) failed()
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            if (state == PeerConnection.IceConnectionState.FAILED || state == PeerConnection.IceConnectionState.CLOSED) fail()
        }
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            if (state == PeerConnection.PeerConnectionState.FAILED || state == PeerConnection.PeerConnectionState.CLOSED) fail()
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
        override fun onIceCandidate(candidate: IceCandidate) {
            if (!closed.get() && !localIce.trySend(candidate).isSuccess) fail()
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
        override fun onAddStream(stream: MediaStream) {}
        override fun onRemoveStream(stream: MediaStream) {}
        override fun onDataChannel(dataChannel: DataChannel) { fail() }
        override fun onRenegotiationNeeded() {}
    }

    private val dataObserver = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previousAmount: Long) {}
        override fun onStateChange() {
            if (closed.get()) return
            when (channel?.state()) {
                DataChannel.State.OPEN -> opened = true
                DataChannel.State.CLOSING, DataChannel.State.CLOSED -> fail()
                else -> Unit
            }
        }

        override fun onMessage(buffer: DataChannel.Buffer) {
            if (closed.get()) return
            try {
                val size = buffer.data.remaining()
                enforce(buffer.binary && size in 1..65535)
                val bytes = ByteArray(size)
                buffer.data.get(bytes)
                inbound.decode(bytes)?.let {
                    enforce(it.size in 16..65535)
                    receive(it)
                }
            } catch (_: Exception) {
                fail()
            }
        }
    }

    private suspend fun sdp(action: (SdpObserver) -> Unit): SessionDescription? {
        val result = CompletableDeferred<SessionDescription?>()
        action(object : SdpObserver {
            override fun onCreateSuccess(value: SessionDescription) { result.complete(value) }
            override fun onSetSuccess() { result.complete(null) }
            override fun onCreateFailure(error: String) { result.completeExceptionally(RtcUnavailable()) }
            override fun onSetFailure(error: String) { result.completeExceptionally(RtcUnavailable()) }
        })
        return result.await()
    }

    override suspend fun negotiate(
        servers: List<IceServer>, turn: Boolean,
        signals: Channel<RelayFrame>, signal: (String, JsonObject) -> Unit,
    ): String? = withContext(native) {
        try {
            initialize(context)
            val config = PeerConnection.RTCConfiguration(servers.mapNotNull { server ->
                val urls = server.urls.filter { turn || it.startsWith("stun:") || it.startsWith("stuns:") }
                if (urls.isEmpty()) return@mapNotNull null
                PeerConnection.IceServer.builder(urls).apply {
                    if (turn) {
                        server.username?.let { setUsername(it) }
                        server.credential?.let { setPassword(it) }
                    }
                }.createIceServer()
            }).apply {
                iceTransportsType = if (turn) PeerConnection.IceTransportsType.RELAY else PeerConnection.IceTransportsType.ALL
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            }
            val built = PeerConnectionFactory.builder().createPeerConnectionFactory()
            factory = built
            ensureActive()
            val pc = built.createPeerConnection(config, observer) ?: throw RtcUnavailable()
            peer = pc
            val data = pc.createDataChannel("dsh", DataChannel.Init().apply { ordered = true }) ?: throw RtcUnavailable()
            channel = data
            data.registerObserver(dataObserver)
            // There are no media tracks, sources, audio focus changes or camera requests.
            val offer = sdp { pc.createOffer(it, MediaConstraints()) } ?: throw RtcUnavailable()
            sdp { pc.setLocalDescription(it, offer) }
            signal("signal.offer", buildJsonObject { put("sdp", if (turn) offer.description else directSdp(offer.description)) })
            var answered = false
            val early = mutableListOf<IceCandidate>()
            while (!opened) {
                ensureActive()
                if (broken.get() || closed.get()) throw RtcUnavailable()
                while (true) {
                    val candidate = localIce.tryReceive().getOrNull() ?: break
                    if (!turn && relayCandidate.containsMatchIn(candidate.sdp)) continue
                    signal("signal.ice", buildJsonObject {
                        putJsonObject("candidate") {
                            put("candidate", candidate.sdp)
                            put("sdpMid", candidate.sdpMid)
                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                        }
                    })
                }
                val frame = withTimeoutOrNull(40L) { signals.receive() } ?: continue
                when (frame.type) {
                    "signal.answer" -> if (!answered) {
                        val answer = frame.payload.str("sdp")
                        val value = SessionDescription(SessionDescription.Type.ANSWER, if (turn) answer else directSdp(answer))
                        sdp { pc.setRemoteDescription(it, value) }
                        answered = true
                        early.forEach { pc.addIceCandidate(it) }
                        early.clear()
                    }
                    "signal.ice" -> {
                        val ice = frame.payload["candidate"].obj()
                        val value = ice["candidate"].text() ?: continue
                        if (!turn && relayCandidate.containsMatchIn(value)) continue
                        val line = ice["sdpMLineIndex"].number()?.takeIf { it in 0..65535 }?.toInt() ?: 0
                        val candidate = IceCandidate(ice["sdpMid"].text(), line, value)
                        if (answered) pc.addIceCandidate(candidate)
                        else {
                            if (early.size >= 128) throw RtcUnavailable()
                            early.add(candidate)
                        }
                    }
                }
            }
            var path: String? = null
            for (attempt in 0 until 6) {
                if (attempt > 0) delay(50)
                val report = CompletableDeferred<String?>()
                pc.getStats { report.complete(selectedPath(it.statsMap)) }
                path = withTimeoutOrNull(250L) { report.await() } ?: path
                if (path != null && path != "p2p") break
            }
            path
        } catch (e: CancellationException) {
            throw e
        } catch (e: RelayFailure) {
            throw e
        } catch (_: Exception) {
            throw RtcUnavailable()
        }
    }

    override suspend fun send(ciphertext: ByteArray) = withContext(native) {
        val data = channel ?: throw RtcUnavailable()
        for (part in outbound.encode(ciphertext)) {
            while (live && data.bufferedAmount() > RELAY_BYTES) delay(10L)
            if (!live || !data.send(DataChannel.Buffer(ByteBuffer.wrap(part), true))) throw RtcUnavailable()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        localIce.cancel()
        CoroutineScope(native).launch {
            try {
                runCatching { channel?.unregisterObserver() }
                runCatching { channel?.close() }
                runCatching { channel?.dispose() }
                channel = null
                runCatching { peer?.close() }
                runCatching { peer?.dispose() }
                peer = null
                runCatching { factory?.dispose() }
                factory = null
            } finally {
                native.close()
            }
        }
    }
}
