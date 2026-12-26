// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import java.io.Closeable
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString

internal fun verifyDataUrl(endpoint: String, server: String): String {
    val uri = try { URI(endpoint) } catch (_: Exception) { invalid() }
    enforce(uri.scheme in setOf("ws", "wss") && !uri.host.isNullOrBlank() && uri.userInfo == null &&
        uri.fragment == null && '%' !in uri.rawAuthority && '\\' !in endpoint)
    val origin = serverOrigin(uri.scheme.replaceFirst("ws", "http") + "://" + uri.rawAuthority)
    enforce(uri.scheme == "wss" || origin == server)
    return endpoint
}

private fun closeFailure(code: Int, reason: String): RelayFailure {
    val status = reason.trim()
    return when {
        code == 4003 -> RelayFailure("CONNECTION_REPLACED")
        code == 4004 || (code == 4001 && status == "DEVICE_REVOKED") -> RelayFailure("DEVICE_REVOKED")
        code == 4011 -> RelayFailure("UNSUPPORTED_VERSION")
        code == 4012 || (code == 4002 && status == "recovery authorization rejected") -> RelayFailure("RECOVERY_REJECTED")
        code == 4002 || (code == 4001 && status in setOf("AUTH_INVALID", "TOKEN_EXPIRED")) -> RelayFailure("AUTH_INVALID")
        code == 1013 && status == "rediscover gateway" -> RelayFailure("REDISCOVER_GATEWAY")
        else -> RelayFailure("CONNECTION_FAILED", retryable =
            code in setOf(1000, 1001, 1005, 1006, 1011, 1012, 1013) ||
                (code in setOf(4001, 4009) && status == "server shutdown") ||
                (code == 4009 && status == "heartbeat timeout") || (code == 4001 && status == "CONNECTION_FAILED"))
    }
}

internal class RelaySocket private constructor() : WebSocketListener(), Closeable {
    companion object {
        suspend fun open(http: OkHttpClient, url: String): RelaySocket {
            val listener = RelaySocket()
            try {
                listener.socket = http.newWebSocket(Request.Builder().url(url).build(), listener)
                withTimeoutOrNull(10_000L) { listener.ready.await() } ?: throw RelayFailure("CONNECTION_FAILED", retryable = true)
                return listener
            } catch (error: Throwable) {
                listener.close()
                throw error
            }
        }
    }

    private val ready = CompletableDeferred<Unit>()
    private val stopped = AtomicBoolean()
    private val buffered = AtomicInteger()
    private val input = Channel<String>(128)
    private var socket: WebSocket? = null
    @Volatile var limits = ControlLimits()
    val live get() = !stopped.get()

    override fun onOpen(webSocket: WebSocket, response: Response) {
        if (!live) webSocket.cancel() else ready.complete(Unit)
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) = fail(RelayFailure("INVALID_MESSAGE"))

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (text.length > RELAY_BYTES || buffered.addAndGet(text.length) > SECURE_BYTES ||
            !input.trySend(text).isSuccess) fail(RelayFailure("FRAME_TOO_LARGE"))
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = fail(closeFailure(code, reason))
    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = fail(closeFailure(code, reason))

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        val status = response?.code
        fail(when (status) {
            401 -> RelayFailure("AUTH_INVALID", status)
            403 -> RelayFailure("PERMISSION_DENIED", status)
            429 -> RelayFailure("RATE_LIMITED", status, true)
            else -> RelayFailure("CONNECTION_FAILED", status, true)
        })
    }

    private fun fail(cause: RelayFailure) {
        if (!stopped.compareAndSet(false, true)) return
        ready.completeExceptionally(cause)
        input.close(cause)
        socket?.cancel()
    }

    suspend fun read(dataSocket: Boolean = false): RelayFrame {
        val text = input.receive()
        buffered.addAndGet(-text.length)
        return limits.decode(text, dataSocket)
    }

    fun send(type: String, payload: JsonObject, dataSocket: Boolean = false) {
        if (!live || socket?.send(limits.encode(type, payload, dataSocket)) != true) {
            throw RelayFailure("CONNECTION_FAILED", retryable = true)
        }
    }

    suspend fun drain() {
        while (live && (socket?.queueSize() ?: 0L) > RELAY_BYTES) delay(10)
    }

    override fun close() {
        if (stopped.compareAndSet(false, true)) {
            input.cancel()
            if (!ready.isCompleted || socket?.close(1000, "") != true) socket?.cancel()
        }
    }
}

/** Only an acknowledgement matching the current pending request may rotate a recovery
 * ticket. Both clocks are checked even after the application has been suspended. */
internal class RelayLease(
    private val connection: String,
    private var ticket: String,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wall: () -> Long = System::currentTimeMillis,
) {
    private var sequence = 0L
    private var pending: String? = null
    private var sentAt = 0L
    private var sentWall = 0L
    private var until = elapsed() + LEASE_MS
    private var untilWall = wall() + LEASE_MS
    private var confirmed = false

    @Synchronized fun checkValid() {
        if (elapsed() >= until || wall() >= untilWall) throw RelayFailure("LEASE_EXPIRED")
    }

    @Synchronized fun detach(): String {
        checkValid()
        if (!confirmed) throw RelayFailure("RECOVERY_REJECTED")
        pending = null
        return ticket
    }

    @Synchronized fun renew(force: Boolean = false): JsonObject? {
        checkValid()
        val now = elapsed()
        val time = wall()
        if (pending != null && now - sentAt < 30_000 && time - sentWall < 30_000) return null
        if (!force && sequence != 0L && now - sentAt < 25_000) return null
        sentAt = now
        sentWall = time
        pending = (++sequence).toString()
        return buildJsonObject {
            put("connectionId", connection)
            put("requestId", pending)
            put("ticket", ticket)
        }
    }

    @Synchronized fun acknowledge(data: JsonObject): Boolean {
        checkValid()
        if (pending == null || data.str("connectionId") != connection || data.str("requestId") != pending ||
            data.num("leaseMs") != LEASE_MS || elapsed() - sentAt >= 30_000 || wall() - sentWall >= 30_000) return false
        ticket = data.str("ticket", 4096)
        confirmed = true
        pending = null
        until = sentAt + LEASE_MS
        untilWall = sentWall + LEASE_MS
        return true
    }
}
