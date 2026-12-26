// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote/lib/src/crypto/noise_ik.dart. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.noise

import java.io.Closeable
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.bouncycastle.math.ec.rfc7748.X25519

class NoiseSessionError(val code: String) : IOException(code)

fun toBase64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

fun fromBase64Url(value: String): ByteArray {
    val bytes = try {
        Base64.getUrlDecoder().decode(value)
    } catch (_: IllegalArgumentException) {
        throw NoiseSessionError("INVALID_KEY")
    }
    if (toBase64Url(bytes) != value) {
        bytes.fill(0)
        throw NoiseSessionError("INVALID_KEY")
    }
    return bytes
}

internal fun decodeKey(value: String): ByteArray {
    if (value.length != 43) throw NoiseSessionError("INVALID_KEY")
    return fromBase64Url(value)
}

fun identityFingerprint(publicKeyBase64Url: String): String =
    MessageDigest.getInstance("SHA-256").digest(decodeKey(publicKeyBase64Url))
        .take(6).joinToString("") { "%02X".format(it) }

fun createNoisePrologue(connectionId: String, hostDeviceId: String, clientDeviceId: String): ByteArray {
    require(listOf(connectionId, hostDeviceId, clientDeviceId).all { it.isNotEmpty() && '\u0000' !in it })
    return ("DSH-REMOTE\u0000v=1\u0000connection=$connectionId\u0000host=$hostDeviceId\u0000client=$clientDeviceId")
        .toByteArray()
}

/** The caller owns the returned shared secret and must clear it after use. */
fun x25519(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
    if (privateKey.size != 32 || publicKey.size != 32) throw NoiseSessionError("INVALID_KEY")
    val secret = ByteArray(32)
    if (!X25519.calculateAgreement(privateKey, 0, publicKey, 0, secret, 0)) {
        secret.fill(0)
        throw NoiseSessionError("INVALID_KEY")
    }
    return secret
}

/** A raw DSH identity. Never install a process-wide JCA provider on Android. */
class X25519KeyPair private constructor(private val secret: ByteArray) : Closeable {
    private var closed = false
    internal val publicBytes = ByteArray(32).also { X25519.generatePublicKey(secret, 0, it, 0) }
    val publicKeyBase64Url: String get() = toBase64Url(publicBytes)
    val privateKeyBase64Url: String
        @Synchronized get() {
            check(!closed)
            return toBase64Url(secret)
        }

    @Synchronized
    internal fun agree(peer: ByteArray): ByteArray {
        check(!closed)
        return x25519(secret, peer)
    }

    @Synchronized
    override fun close() {
        closed = true
        secret.fill(0)
    }

    companion object {
        private val random = SecureRandom()

        fun generate(): X25519KeyPair = X25519KeyPair(ByteArray(32).also(random::nextBytes))

        fun fromPrivateKey(privateKey: ByteArray): X25519KeyPair {
            if (privateKey.size != 32) throw NoiseSessionError("INVALID_KEY")
            return X25519KeyPair(privateKey.copyOf())
        }

        internal fun checked(privateKey: String, publicKey: String): X25519KeyPair {
            val expected = decodeKey(publicKey)
            val pair = X25519KeyPair(decodeKey(privateKey))
            if (!MessageDigest.isEqual(pair.publicBytes, expected)) {
                pair.close()
                throw NoiseSessionError("INVALID_KEY")
            }
            return pair
        }
    }
}
