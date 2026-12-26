// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.noise.fromBase64Url
import java.net.URI
import java.util.UUID
import kotlinx.serialization.json.*

internal const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
internal const val CONTROL_BYTES = 64 * 1024
internal const val RELAY_BYTES = 1024 * 1024
internal const val LEASE_MS = 300_000L
internal val TRANSFER_ID = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
internal val TRANSPORTS = listOf("lan", "p2p", "turn", "relay")
internal val EMPTY = JsonObject(emptyMap())

internal fun uuid7(): String {
    val entropy = UUID.randomUUID()
    return UUID(
        (System.currentTimeMillis() shl 16) or 0x7000L or (entropy.mostSignificantBits and 0xfffL),
        entropy.leastSignificantBits,
    ).toString()
}

// No raw frames or server-supplied error text in exceptions or diagnostics.
internal fun invalid(): Nothing = throw DshProtocolException("INVALID_MESSAGE")
internal fun enforce(valid: Boolean) { if (!valid) invalid() }
internal fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: invalid()
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.number(): Long? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
internal fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
internal fun JsonObject.str(key: String, max: Int = Int.MAX_VALUE): String =
    this[key].text()?.takeIf { it.isNotEmpty() && it.length <= max } ?: invalid()
internal fun JsonObject.num(key: String, min: Long = 0, max: Long = MAX_SAFE_INTEGER): Long =
    this[key].number()?.takeIf { it in min..max } ?: invalid()
internal fun JsonObject.key32(key: String): String = str(key, 43).also {
    enforce(it.length == 43 && fromBase64Url(it).size == 32)
}
internal fun JsonObject.capabilities(): Set<String> {
    val array = this["capabilities"] as? JsonArray ?: invalid()
    enforce(array.size <= 128)
    return array.map { it.text()?.takeIf(String::isNotEmpty) ?: invalid() }.toSet()
        .also { enforce(it.size == array.size) }
}

/** Reject deep trees and duplicate fields, including escaped spellings, before a parser can
 * collapse them. The JSON library still validates syntax. Never surface its input excerpts. */
internal fun wireObject(text: String): JsonObject {
    try {
        val fields = mutableListOf<MutableSet<String>?>()
        var i = 0
        while (i < text.length) {
            when (text[i++]) {
                '{' -> fields.add(HashSet())
                '[' -> fields.add(null)
                '}', ']' -> {
                    if (fields.isEmpty()) invalid()
                    fields.removeAt(fields.lastIndex)
                }
                '"' -> {
                    val start = i
                    var escaped = false
                    while (i < text.length && text[i] != '"') {
                        if (text[i++] == '\\') {
                            escaped = true
                            i++
                        }
                    }
                    if (i >= text.length) invalid()
                    val end = i++
                    val keys = fields.lastOrNull() ?: continue
                    while (i < text.length && text[i].isWhitespace()) i++
                    if (text.getOrNull(i) != ':') continue
                    val key = if (!escaped) text.substring(start, end)
                        else Json.parseToJsonElement(text.substring(start - 1, end + 1)).text() ?: invalid()
                    if (!keys.add(key)) invalid()
                }
            }
            if (fields.size > 128) invalid()
        }
        return Json.parseToJsonElement(text).obj()
    } catch (_: IllegalArgumentException) {
        invalid()
    }
}

internal fun envelope(type: String, payload: JsonObject, id: String = uuid7()) = buildJsonObject {
    put("v", 1)
    put("id", id)
    put("type", type)
    put("timestamp", System.currentTimeMillis())
    put("payload", payload)
}

internal class RelayFrame(val type: String, val payload: JsonObject) {
    companion object {
        fun parse(json: JsonObject): RelayFrame {
            enforce(json.size == 5 && json.num("v") == 1L)
            json.str("id")
            json.num("timestamp", 1)
            return RelayFrame(json.str("type"), json["payload"].obj())
        }
    }
}

internal class ControlLimits(val control: Int = CONTROL_BYTES, val relay: Int = RELAY_BYTES) {
    fun decode(raw: String, dataSocket: Boolean = false): RelayFrame {
        enforce(raw.length <= RELAY_BYTES)
        val bytes = raw.encodeToByteArray().size
        enforce(bytes <= RELAY_BYTES)
        val frame = RelayFrame.parse(wireObject(raw))
        if (frame.type == "relay" || dataSocket) enforce(bytes <= minOf(RELAY_BYTES, relay))
        else enforce(bytes <= minOf(CONTROL_BYTES, control))
        if (!dataSocket || frame.type == "relay" || frame.type == "secure.handshake") {
            validateControl(frame.type, frame.payload)
        }
        return frame
    }

    fun encode(type: String, payload: JsonObject, dataSocket: Boolean = false): String {
        val raw = envelope(type, payload).toString()
        if (!dataSocket || type == "relay" || type == "secure.handshake") validateControl(type, payload)
        val max = if (dataSocket || type == "relay") minOf(RELAY_BYTES, relay) else minOf(CONTROL_BYTES, control)
        enforce(raw.length <= max && raw.encodeToByteArray().size <= max)
        return raw
    }
}

internal fun acceptedCapabilities(offered: Set<String>, ack: JsonObject): Set<String> {
    val selected = if ("capabilities" in ack) ack.capabilities() else setOf("transport.relay")
    if (!offered.containsAll(selected)) throw RelayFailure("CAPABILITY_NOT_SUPPORTED")
    return selected
}

internal fun validateError(p: JsonObject, rpc: Boolean) {
    if (rpc) p.str("requestId")
    else if ("connectionId" in p) p.str("connectionId")
    p.str("code")
    p.str("message")
    if ("retryable" in p) enforce(p["retryable"].flag() != null)
}

private fun validateControl(type: String, p: JsonObject) {
    fun optionalText(key: String) {
        if (key in p) enforce(p[key].text() != null)
    }
    fun transports() {
        val list = p["preferredTransports"] as? JsonArray ?: invalid()
        enforce(list.size in 1..4 && list.all { it.text() in TRANSPORTS })
    }
    fun target() {
        p.str("connectionId")
        p.str("targetDeviceId")
    }
    when (type) {
        "hello" -> {
            enforce(p.str("role") in setOf("host", "client"))
            p.str("deviceId")
            p.str("accessToken")
            val protocols = p["protocols"] as? JsonArray ?: invalid()
            enforce(protocols.size in 1..16 && protocols.all { (it.number() ?: -1) in 0..MAX_SAFE_INTEGER } &&
                protocols.toSet().size == protocols.size)
            p.capabilities()
            optionalText("clientVersion")
            optionalText("harnessVersion")
            if ("recoveryTickets" in p) {
                val tickets = p["recoveryTickets"] as? JsonArray ?: invalid()
                enforce(tickets.size <= 64 && tickets.all { (it.text()?.length ?: 0) in 1..4096 })
            }
        }
        "hello.ack" -> {
            enforce(p.num("protocol") == 1L)
            p.str("serverVersion")
            p.str("connectionSessionId")
            p.num("heartbeatIntervalMs", 1)
            p.num("maxControlFrameBytes", 1, CONTROL_BYTES.toLong())
            p.num("maxRelayFrameBytes", 1, RELAY_BYTES.toLong())
            if ("capabilities" in p) p.capabilities()
            if ("webrtcEnabled" in p) enforce(p["webrtcEnabled"].flag() != null)
            if ("webrtcFallbackTimeoutMs" in p) p.num("webrtcFallbackTimeoutMs", 1)
        }
        "connect.request" -> {
            p.str("hostDeviceId")
            transports()
        }
        "connect.incoming", "connect.accepted" -> {
            p.str("connectionId")
            if (type == "connect.incoming") {
                p.str("clientDeviceId")
                p.key32("clientIdentityKey")
                enforce(p.str("authorization") == "account")
                transports()
            } else {
                if ("webrtcFallbackTimeoutMs" in p) p.num("webrtcFallbackTimeoutMs", 1, Int.MAX_VALUE.toLong())
                if ("parallelConnections" in p) enforce(p["parallelConnections"].flag() != null)
            }
            for (key in listOf("relayRecoveryTicket", "recoveryTicket")) if (key in p) p.str(key, 4096)
            if ("relayEndpoint" in p) {
                val uri = try { URI(p.str("relayEndpoint")) } catch (_: Exception) { invalid() }
                enforce(uri.isAbsolute && !uri.host.isNullOrEmpty())
            }
            if ("relayNodeId" in p) p.str("relayNodeId")
            if ("relayEpoch" in p) p.num("relayEpoch")
            if ("relayTicket" in p) p.str("relayTicket")
        }
        "connect.rejected" -> {
            p.str("connectionId")
            optionalText("code")
            optionalText("message")
        }
        "relay", "secure.handshake" -> {
            target()
            if (type == "relay") {
                p.num("counter")
                fromBase64Url(p.str("ciphertext"))
            } else {
                p.num("step", 1, 2)
                fromBase64Url(p.str("data"))
            }
        }
        "signal.answer", "signal.offer" -> {
            target()
            p.str("sdp")
        }
        "signal.ice" -> {
            target()
            val ice = p["candidate"].obj()
            if ("candidate" in ice) enforce(ice["candidate"].text() != null)
            for (key in listOf("sdpMid", "usernameFragment")) {
                if (key in ice && ice[key] != JsonNull) enforce(ice[key].text() != null)
            }
        }
        "transport.selected" -> {
            target()
            enforce(p.str("transport") in TRANSPORTS)
            if ("turnNode" in p) p.str("turnNode", 253)
        }
        "connection.lease.request", "connection.lease.ack" -> {
            p.str("connectionId", 128)
            p.str("requestId", 128)
            p.str("ticket", 4096)
            if (type == "connection.lease.ack") enforce(p.num("leaseMs") == LEASE_MS)
        }
        "connection.lease.close" -> p.str("connectionId", 128)
        "ping", "pong" -> p.str("nonce")
        "error" -> validateError(p, false)
        else -> invalid()
    }
}
