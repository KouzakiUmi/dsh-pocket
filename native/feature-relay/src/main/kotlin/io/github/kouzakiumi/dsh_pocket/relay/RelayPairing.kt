// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.noise.fromBase64Url
import io.github.kouzakiumi.dsh_pocket.noise.toBase64Url
import io.github.kouzakiumi.dsh_pocket.noise.x25519
import java.net.URI
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString("") { "%02x".format(it) }

internal class Device(
    val id: String, val name: String, val role: String, val platform: String, val key: String,
) {
    val fingerprint get() = sha256(fromBase64Url(key)).chunked(4).joinToString(" ")

    fun matches(other: Device) = id == other.id && role == other.role && key == other.key

    fun descriptor(version: String? = null) = buildJsonObject {
        put("deviceId", id)
        put("name", name)
        put("role", role)
        put("platform", platform)
        put("identityKey", key)
        if (version != null) put("clientVersion", version)
    }

    companion object {
        fun parse(data: JsonObject, role: String): Device {
            val id = data.str("deviceId", 128)
            val name = data["name"].text() ?: invalid()
            val platform = data["platform"].text() ?: invalid()
            enforce(id.none(Char::isISOControl) && data.str("role") == role && name.length <= 256 && platform.length <= 64)
            return Device(id, name, role, platform, data.key32("identityKey"))
        }
    }
}

internal class PairingOffer(
    val server: String, val id: String, val expires: Long,
    val serverKey: String, val secret: String, val host: Device,
) {
    fun path(operation: String) = "/api/v1/device-pairing/sessions/$id/$operation"

    companion object {
        fun parse(
            input: JsonObject, server: String, ticket: String? = null, now: Long = System.currentTimeMillis(),
        ): PairingOffer {
            val id = input.str("sessionId")
            val secret = input.key32("scanSecret")
            val host = Device.parse(input["host"].obj(), "host")
            val key = input.key32("serverPublicKey")
            enforce(input.num("v") == 1L && TRANSFER_ID.matches(id) && host.key != key && (ticket == null || ticket == secret))
            val expires = input.num("expiresAt", 1)
            if (expires !in (now - 120_000)..(now + 600_000)) throw RelayFailure("PAIRING_EXPIRED")
            return PairingOffer(server, id, expires, key, secret, host)
        }
    }
}

internal class PairingScan private constructor(
    val server: String,
    private val ticket: String?,
    private val offer: PairingOffer?,
) {
    companion object {
        fun parse(raw: String, now: Long = System.currentTimeMillis()): PairingScan {
            try {
                enforce(raw.length <= 4096 && raw.encodeToByteArray().size <= 4096)
                val text = raw.trim()
                if (text.startsWith("{")) {
                    val body = wireObject(text)
                    val origin = body.str("serverUrl")
                    enforce(body.str("type") == "dsh.remote.pairing" && origin == serverOrigin(origin))
                    return PairingScan(origin, null, PairingOffer.parse(body, origin, now = now))
                }
                val uri = URI(text)
                enforce(uri.scheme in setOf("https", "http") && !uri.rawAuthority.isNullOrEmpty() && uri.userInfo == null &&
                    uri.rawPath == "/pair" && uri.rawQuery == null)
                val origin = serverOrigin(uri.scheme + "://" + uri.rawAuthority)
                val fragment = uri.rawFragment ?: invalid()
                enforce(fragment.startsWith("v1.") && fragment.length == 46)
                val ticket = fragment.substring(3)
                enforce(fromBase64Url(ticket).size == 32)
                return PairingScan(origin, ticket, null)
            } catch (e: Exception) {
                if (e is RelayFailure && e.code == "PAIRING_EXPIRED") throw e
                throw RelayFailure("PAIRING_SCAN_INVALID")
            }
        }
    }

    /** Called only after the user accepts the displayed origin. */
    suspend fun resolve(api: RelayServer): PairingOffer {
        if (server != api.origin) throw RelayFailure("PAIRING_SERVER_MISMATCH")
        val providers = try { api.request(PROVIDERS_PATH) } catch (e: RelayFailure) {
            if (e.status == 404) throw RelayFailure("PAIRING_UNSUPPORTED")
            throw e
        }
        val caps = providers["capabilities"] as? JsonObject
        if (providers["items"] !is JsonArray || caps?.get("devicePairing").text() != "dsh-pairing-v1") {
            throw RelayFailure("PAIRING_UNSUPPORTED")
        }
        if (offer != null) return offer
        if (caps?.get("devicePairingQr").text() != "fragment-ticket-v1" || ticket == null) {
            throw RelayFailure("PAIRING_UNSUPPORTED")
        }
        val raw = buildJsonObject { put("ticket", ticket) }.toString()
        val result = retryPairing(System.currentTimeMillis() + 30_000) {
            api.request("/api/v1/device-pairing/resolve", body = raw)
        }
        return PairingOffer.parse(result, server, ticket)
    }
}

internal fun pairingProofKey(privateKey: ByteArray, serverKey: String, session: String, side: String): ByteArray {
    require(side == "mobile" || side == "host")
    val secret = x25519(privateKey, fromBase64Url(serverKey))
    try {
        val parameters = HKDFParameters(secret, session.encodeToByteArray(), "dsh-pairing-v1/$side".encodeToByteArray())
        val generator = HKDFBytesGenerator(SHA256Digest())
        generator.init(parameters)
        return ByteArray(32).also { generator.generateBytes(it, 0, it.size) }
    } finally {
        secret.fill(0)
    }
}

internal fun proof(key: ByteArray, path: String, raw: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    return toBase64Url(mac.doFinal("POST\n$path\n${sha256(raw.encodeToByteArray())}".encodeToByteArray()))
}

private suspend fun retryPairing(deadline: Long, action: suspend () -> JsonObject): JsonObject {
    var backoff = 1000L
    while (true) {
        try { return action() } catch (e: RelayFailure) {
            if (!e.retryable || System.currentTimeMillis() + backoff > deadline) throw e
            delay(backoff)
            backoff = minOf(15_000, backoff * 2)
        }
    }
}

internal class PairingProgress(val code: String?, val approved: Boolean, val expires: Long)

/** Bind every status, proof and eventual token to the original offer and mobile identity. */
internal suspend fun claimPairing(
    api: RelayServer,
    identity: RelayIdentity,
    offer: PairingOffer,
    onProgress: suspend (PairingProgress) -> Unit,
    commit: suspend (JsonObject) -> Unit,
    pollMs: Long = 2500L,
    profile: suspend () -> String,
) {
    if (offer.server != api.origin) throw RelayFailure("PAIRING_SERVER_MISMATCH")
    if (System.currentTimeMillis() > offer.expires + 120_000) throw RelayFailure("PAIRING_EXPIRED")
    val mobile = identity.device
    if (offer.host.id == mobile.id || offer.host.key == mobile.key || offer.serverKey == mobile.key) {
        throw RelayFailure("PAIRING_IDENTITY_MISMATCH")
    }
    val privateKey = fromBase64Url(identity.privateKey)
    val key = try { pairingProofKey(privateKey, offer.serverKey, offer.id, "mobile") } finally { privateKey.fill(0) }
    var shouldCancel = false

    suspend fun submit(operation: String, body: String = "{}"): JsonObject {
        val path = offer.path(operation)
        return api.request(path, body = body, proof = proof(key, path, body))
    }
    try {
        val original = profile()
        enforce(original.length in 1..256 && original.none(Char::isISOControl))
        val claim = buildJsonObject {
            put("scanSecret", offer.secret)
            put("device", mobile.descriptor())
            put("deepseekUserId", original)
        }.toString()
        val claimed = retryPairing(offer.expires) {
            if (shouldCancel && original != profile()) throw RelayFailure("PAIRING_ACCOUNT_CONFLICT")
            shouldCancel = true
            submit("claim", claim)
        }
        val code = claimed.str("verificationCode")
        val expires = claimed.num("expiresAt", 1)
        enforce(claimed.str("state") == "claimed" && code.matches(Regex("[0-9]{8}")))
        onProgress(PairingProgress(code, false, expires))
        var deadline = offer.expires + 300_000L
        var wait = pollMs
        while (true) {
            delay(wait)
            if (System.currentTimeMillis() > deadline + 120_000) throw RelayFailure("PAIRING_EXPIRED")
            val status = try { submit("mobile/status") } catch (e: RelayFailure) {
                if (e.code == "PAIRING_NOT_FOUND") throw RelayFailure("PAIRING_EXPIRED")
                if (!e.retryable) throw e
                wait = minOf(15_000L, wait * 2)
                continue
            }
            wait = pollMs
            if (status.num("v") != 1L || status.str("sessionId") != offer.id ||
                !offer.host.matches(Device.parse(status["host"].obj(), "host")) ||
                !mobile.matches(Device.parse(status["mobile"].obj(), "client")) ||
                ("serverPublicKey" in status && status["serverPublicKey"].text() != offer.serverKey)) {
                throw RelayFailure("PAIRING_IDENTITY_MISMATCH")
            }
            status["recoverUntil"].number()?.let { deadline = minOf(it, offer.expires + 300_000L) }
            when (status.str("state")) {
                "created", "claimed" -> Unit
                "approved" -> onProgress(PairingProgress(null, true, expires))
                "failed" -> throw RelayFailure(when (val reason = status["failureReason"].text()) {
                    "PAIRING_ACCOUNT_CONFLICT", "PAIRING_DEVICE_CONFLICT" -> reason
                    else -> "PAIRING_CODE_REJECTED"
                })
                "cancelled" -> throw RelayFailure("PAIRING_CANCELLED")
                "expired" -> throw RelayFailure("PAIRING_EXPIRED")
                "completed" -> {
                    val credentials = status["credentials"].obj()
                    if (!mobile.matches(Device.parse(credentials["device"].obj(), "client")) ||
                        credentials.str("accountKind") !in setOf("device_only", "standard") ||
                        credentials["inboundOnly"].flag() != false || credentials["pairingRestricted"].flag() == null) {
                        throw RelayFailure("PAIRING_IDENTITY_MISMATCH")
                    }
                    currentCoroutineContext().ensureActive()
                    if (original != profile()) throw RelayFailure("PAIRING_ACCOUNT_CONFLICT")
                    shouldCancel = false
                    commit(credentials)
                    return
                }
                else -> invalid()
            }
        }
    } finally {
        if (shouldCancel) withContext(NonCancellable) {
            withTimeoutOrNull(3000L) { try { submit("mobile/cancel") } catch (_: Exception) { } }
        }
        key.fill(0)
    }
}
