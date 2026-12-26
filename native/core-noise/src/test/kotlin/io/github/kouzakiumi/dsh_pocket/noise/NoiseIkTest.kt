package io.github.kouzakiumi.dsh_pocket.noise

import java.io.File
import java.nio.ByteBuffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NoiseIkTest {
    private fun fixture(name: String) = JSONObject(File(checkNotNull(System.getProperty("noise.$name"))).readText())
    private val remote = fixture("remote")
    private val vector = remote.getJSONArray("vectors").getJSONObject(0)
    private val prologue = vector.getJSONObject("prologue").let {
        createNoisePrologue(it.getString("connectionId"), it.getString("hostDeviceId"), it.getString("clientDeviceId"))
    }

    private fun session(
        role: NoiseRole,
        source: JSONObject = vector,
        binding: ByteArray = prologue,
        pinned: String? = null,
    ): NoiseIkSession {
        val local = if (role == NoiseRole.INITIATOR) "initiator" else "responder"
        val remote = if (role == NoiseRole.INITIATOR) "responder" else "initiator"
        val statics = source.getJSONObject("staticKeys")
        val keys = statics.getJSONObject(local)
        return NoiseIkSession(
            role, keys.getString("privateKey"), keys.getString("publicKey"),
            pinned ?: statics.getJSONObject(remote).getString("publicKey"), binding,
        ) {
            X25519KeyPair.fromPrivateKey(fromBase64Url(source.getJSONObject("ephemeralPrivateKeys").getString(local)))
        }
    }

    @Test fun dartBothRolesReproduceEveryHandshakeTransportByteAndCounter() {
        assertEquals(NOISE_IK_PROTOCOL, remote.getString("suite"))
        assertEquals(1, remote.getInt("fixtureFormatVersion"))
        assertEquals(vector.getJSONObject("prologue").getString("bytes"), toBase64Url(prologue))
        session(NoiseRole.INITIATOR).use { client ->
            session(NoiseRole.RESPONDER).use { host ->
                fun counters(expected: JSONObject) {
                    assertEquals(expected.getLong("initiatorSending"), client.sendingCounter)
                    assertEquals(expected.getLong("initiatorReceiving"), client.receivingCounter)
                    assertEquals(expected.getLong("responderSending"), host.sendingCounter)
                    assertEquals(expected.getLong("responderReceiving"), host.receivingCounter)
                }
                val handshake = vector.getJSONObject("handshake")
                fun transfer(leg: String, from: NoiseIkSession, to: NoiseIkSession) {
                    val record = handshake.getJSONObject(leg)
                    val bytes = from.writeHandshake(fromBase64Url(record.getString("payload")))
                    assertEquals(record.getString("message"), toBase64Url(bytes))
                    assertEquals(record.getString("payload"), toBase64Url(to.readHandshake(bytes)))
                }
                transfer("message1", client, host)
                transfer("message2", host, client)
                assertTrue(client.complete && host.complete)
                counters(vector.getJSONObject("countersAfterHandshake"))
                val transport = vector.getJSONArray("transport")
                for (i in 0 until transport.length()) {
                    val frame = transport.getJSONObject(i)
                    val (from, to) = if (frame.getString("sender") == "initiator") client to host else host to client
                    val plain = fromBase64Url(frame.getString("plaintext"))
                    val cipher = from.encrypt(plain)
                    assertEquals(frame.getString("ciphertext"), toBase64Url(cipher))
                    assertArrayEquals(plain, to.decrypt(cipher))
                    counters(frame.getJSONObject("countersAfter"))
                }
            }
        }
    }

    @Test fun javascriptDesktopSuccessAndRefusalAndAllTransportFrames() {
        val source = fixture("desktop")
        val binding = source.getJSONObject("prologue").getString("text").toByteArray()
        val handshakes = source.getJSONArray("handshakes")
        for (i in 0 until handshakes.length()) {
            val handshake = handshakes.getJSONObject(i)
            session(NoiseRole.INITIATOR, source, binding).use { client ->
                val hello = client.writeHandshake(handshake.getString("hello").toByteArray())
                assertEquals(handshake.getString("message1"), toBase64Url(hello))
                assertEquals(handshake.getString("framed1"), framed(hello))
                val message = fromBase64Url(handshake.getString("message2"))
                assertEquals(handshake.getString("framed2"), framed(message))
                assertEquals(handshake.getString("reply"), client.readHandshake(message).decodeToString())
                if (i == 0) {
                    val frames = source.getJSONArray("transport")
                    for (n in 0 until frames.length()) {
                        val frame = frames.getJSONObject(n)
                        val cipher = fromBase64Url(frame.getString("ciphertext"))
                        val plain = fromBase64Url(frame.getString("plaintext"))
                        assertEquals(frame.getString("framed"), framed(cipher))
                        if (frame.getString("sender") == "initiator") {
                            assertArrayEquals(cipher, client.encrypt(plain))
                        } else {
                            assertArrayEquals(plain, client.decrypt(cipher))
                        }
                    }
                }
            }
        }
    }

    private fun framed(message: ByteArray) =
        ByteBuffer.allocate(message.size + 2).putShort(message.size.toShort()).put(message).array()
            .joinToString("") { "%02x".format(it) }

    @Test fun identityAndChannelBindingsAreMandatory() {
        val bogus = toBase64Url(ByteArray(32))
        assertEquals("66687AADF862", identityFingerprint(bogus))
        assertThrows(IllegalArgumentException::class.java) { createNoisePrologue("a\u0000b", "host", "client") }
        expect("INVALID_KEY") { fromBase64Url(bogus + "=") }
        expect("INVALID_KEY") { x25519(ByteArray(32) { 7 }, ByteArray(32)) }
        expect("INVALID_KEY") { NoiseIkSession(NoiseRole.INITIATOR, bogus, bogus, bogus, prologue) }
        session(NoiseRole.INITIATOR).use { client ->
            val message = client.writeHandshake()
            session(NoiseRole.RESPONDER, pinned = bogus).use { host ->
                expect("PEER_IDENTITY_MISMATCH") { host.readHandshake(message) }
                assertTrue(host.isDestroyed)
            }
            session(NoiseRole.RESPONDER, binding = "other".toByteArray()).use { host ->
                expect("NOISE_DECRYPT_FAILED") { host.readHandshake(message) }
                assertTrue(host.isDestroyed)
            }
        }
    }

    @Test fun orderLimitsAndReplayFailClosed() {
        session(NoiseRole.INITIATOR).use { client ->
            session(NoiseRole.RESPONDER).use { host ->
                expect("NOISE_HANDSHAKE_ORDER") { host.writeHandshake() }
                expect("NOISE_NOT_READY") { host.encrypt(byteArrayOf()) }
                host.readHandshake(client.writeHandshake())
                client.readHandshake(host.writeHandshake())
                expect("NOISE_ALREADY_READY") { client.writeHandshake() }
                expect("NOISE_MESSAGE_INVALID") { host.encrypt(ByteArray(MAX_NOISE_MESSAGE_BYTES - 15)) }
                val limit = ByteArray(MAX_NOISE_MESSAGE_BYTES - 16) { it.toByte() }
                val cipher = host.encrypt(limit)
                assertArrayEquals(limit, client.decrypt(cipher))
                expect("NOISE_DECRYPT_FAILED") { client.decrypt(cipher) }
                assertTrue(client.isDestroyed)
                assertFalse(client.complete)
                expect("NOISE_DESTROYED") { client.decrypt(cipher) }
            }
        }
    }

    private fun expect(code: String, body: () -> Unit) {
        assertEquals(code, assertThrows(NoiseSessionError::class.java) { body() }.code)
    }
}
