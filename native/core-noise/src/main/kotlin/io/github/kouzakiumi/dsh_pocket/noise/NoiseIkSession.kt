// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote/lib/src/crypto/noise_ik.dart. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.noise

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter

const val NOISE_IK_PROTOCOL = "Noise_IK_25519_ChaChaPoly_SHA256"
const val MAX_NOISE_MESSAGE_BYTES = 65535
private const val TAG = 16
private val EMPTY = byteArrayOf()

enum class NoiseRole { INITIATOR, RESPONDER }

/**
 * Only the fixed DSH IK suite. Both parties pin the other's static key.
 * Calls serialize counter updates. A transport must additionally preserve send order.
 * The internal ephemeral key supplier is only for deterministic fixture replays.
 */
class NoiseIkSession internal constructor(
    private val role: NoiseRole,
    localPrivateKey: String,
    localPublicKey: String,
    remotePublicKey: String,
    prologue: ByteArray,
    private val newEphemeral: () -> X25519KeyPair,
) : Closeable {
    constructor(
        role: NoiseRole,
        localPrivateKey: String,
        localPublicKey: String,
        remotePublicKey: String,
        prologue: ByteArray,
    ) : this(role, localPrivateKey, localPublicKey, remotePublicKey, prologue, { X25519KeyPair.generate() })

    private val initiator = role == NoiseRole.INITIATOR
    private val peer = decodeKey(remotePublicKey)
    private val local = X25519KeyPair.checked(localPrivateKey, localPublicKey)
    private val state = HandshakeState(prologue, if (initiator) peer else local.publicBytes)
    private var ephemeral: X25519KeyPair? = null
    private var remoteEphemeral: ByteArray? = null
    private var step = 0
    private var sending: CipherState? = null
    private var receiving: CipherState? = null
    @Volatile var isDestroyed: Boolean = false
        private set
    val complete: Boolean @Synchronized get() = sending != null
    internal val sendingCounter: Long @Synchronized get() = sending?.counter ?: 0
    internal val receivingCounter: Long @Synchronized get() = receiving?.counter ?: 0

    @Synchronized
    fun writeHandshake(payload: ByteArray = EMPTY): ByteArray {
        handshakeTurn(writing = true)
        return failClosed {
            requireMessageSize(payload.size, 0, MAX_NOISE_MESSAGE_BYTES - if (initiator) 96 else 48)
            val e = newEphemeral().also { ephemeral = it }
            state.mixHash(e.publicBytes)
            val header = if (initiator) {
                // -> e, es, s, ss
                state.mixKey(e.agree(peer))
                val encryptedStatic = state.seal(local.publicBytes)
                state.mixKey(local.agree(peer))
                e.publicBytes + encryptedStatic
            } else {
                // <- e, ee, se
                state.mixKey(e.agree(checkNotNull(remoteEphemeral)))
                state.mixKey(e.agree(peer))
                e.publicBytes
            }
            val message = header + state.seal(payload)
            advance()
            message
        }
    }

    @Synchronized
    fun readHandshake(message: ByteArray): ByteArray {
        handshakeTurn(writing = false)
        return failClosed {
            requireMessageSize(message.size, if (initiator) 48 else 96)
            val e = message.copyOfRange(0, 32)
            remoteEphemeral = e
            state.mixHash(e)
            val offset = if (initiator) {
                state.mixKey(checkNotNull(ephemeral).agree(e))
                state.mixKey(local.agree(e))
                32
            } else {
                state.mixKey(local.agree(e))
                val actual = state.open(message.copyOfRange(32, 80))
                if (!MessageDigest.isEqual(actual, peer)) throw NoiseSessionError("PEER_IDENTITY_MISMATCH")
                state.mixKey(local.agree(peer))
                80
            }
            val payload = state.open(message.copyOfRange(offset, message.size))
            advance()
            payload
        }
    }

    @Synchronized
    fun encrypt(plaintext: ByteArray): ByteArray {
        live()
        val cipher = sending ?: throw NoiseSessionError("NOISE_NOT_READY")
        requireMessageSize(plaintext.size, 0, MAX_NOISE_MESSAGE_BYTES - TAG)
        return failClosed { cipher.applyAead(true, EMPTY, plaintext) }
    }

    @Synchronized
    fun decrypt(ciphertext: ByteArray): ByteArray {
        live()
        val cipher = receiving ?: throw NoiseSessionError("NOISE_NOT_READY")
        return failClosed {
            requireMessageSize(ciphertext.size, TAG)
            cipher.applyAead(false, EMPTY, ciphertext)
        }
    }

    private fun live() {
        if (isDestroyed) throw NoiseSessionError("NOISE_DESTROYED")
    }

    private fun handshakeTurn(writing: Boolean) {
        live()
        if (complete) throw NoiseSessionError("NOISE_ALREADY_READY")
        if (((step == 0) == initiator) != writing) throw NoiseSessionError("NOISE_HANDSHAKE_ORDER")
    }

    private fun requireMessageSize(length: Int, min: Int, max: Int = MAX_NOISE_MESSAGE_BYTES) {
        if (length !in min..max) throw NoiseSessionError("NOISE_MESSAGE_INVALID")
    }

    private inline fun <T> failClosed(body: () -> T): T = try {
        body()
    } catch (e: Exception) {
        close()
        throw e
    }

    private fun advance() {
        if (++step != 2) return
        val (first, second) = state.split()
        sending = if (initiator) first else second
        receiving = if (initiator) second else first
        clearHandshake()
    }

    private fun clearHandshake() {
        ephemeral?.close()
        ephemeral = null
        remoteEphemeral = null
        local.close()
        state.close()
    }

    @Synchronized
    override fun close() {
        if (isDestroyed) return
        isDestroyed = true
        clearHandshake()
        sending?.close()
        receiving?.close()
        sending = null
        receiving = null
    }
}

private class HandshakeState(prologue: ByteArray, responder: ByteArray) : Closeable {
    // The suite name is exactly 32 bytes. Noise initializes h and ck with it verbatim.
    private var hash = NOISE_IK_PROTOCOL.toByteArray().also { check(it.size == 32) }
    private var chain = hash.copyOf()
    private var cipher: CipherState? = null

    init {
        mixHash(prologue)
        mixHash(responder)
    }

    fun mixHash(bytes: ByteArray) {
        hash = MessageDigest.getInstance("SHA-256").apply { update(hash) }.digest(bytes)
    }

    private fun derive(input: ByteArray): Pair<ByteArray, ByteArray> {
        val keys = ByteArray(64)
        try {
            val kdf = HKDFBytesGenerator(SHA256Digest())
            kdf.init(HKDFParameters(input, chain, EMPTY))
            kdf.generateBytes(keys, 0, keys.size)
            return keys.copyOfRange(0, 32) to keys.copyOfRange(32, 64)
        } finally {
            input.fill(0)
            keys.fill(0)
        }
    }

    fun mixKey(shared: ByteArray) {
        val (next, key) = derive(shared)
        chain.fill(0)
        chain = next
        cipher?.close()
        cipher = CipherState(key)
    }

    fun seal(plain: ByteArray): ByteArray =
        checkNotNull(cipher).applyAead(true, hash, plain).also(::mixHash)

    fun open(encrypted: ByteArray): ByteArray =
        checkNotNull(cipher).applyAead(false, hash, encrypted).also { mixHash(encrypted) }

    fun split(): Pair<CipherState, CipherState> {
        val (first, second) = derive(EMPTY)
        return CipherState(first) to CipherState(second)
    }

    override fun close() {
        chain.fill(0)
        hash.fill(0)
        cipher?.close()
        cipher = null
    }
}

private class CipherState(private val key: ByteArray) : Closeable {
    var counter = 0L
        private set

    fun applyAead(encrypt: Boolean, associated: ByteArray, bytes: ByteArray): ByteArray {
        if (counter >= 0x3fff_ffff_ffff_ffffL) throw NoiseSessionError("NOISE_NONCE_EXHAUSTED")
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(4, counter).array()
        val aead = ChaCha20Poly1305()
        aead.init(encrypt, AEADParameters(KeyParameter(key), TAG * 8, nonce, associated))
        val result = ByteArray(aead.getOutputSize(bytes.size))
        try {
            val wrote = aead.processBytes(bytes, 0, bytes.size, result, 0)
            check(wrote + aead.doFinal(result, wrote) == result.size)
        } catch (_: InvalidCipherTextException) {
            result.fill(0)
            throw NoiseSessionError("NOISE_DECRYPT_FAILED")
        }
        counter++
        return result
    }

    override fun close() = key.fill(0)
}
