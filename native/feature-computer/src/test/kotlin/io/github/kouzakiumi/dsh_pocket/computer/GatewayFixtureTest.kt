package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.noise.fromBase64Url
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.nio.ByteBuffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

internal fun desktopVectors() = JSONObject(File(checkNotNull(System.getProperty("noise.desktop"))).readText())

class GatewayFixtureTest {
    private val vector = desktopVectors()
    private val link = vector.getJSONObject("link")
    private val parsed = link.getJSONObject("parsed")
    private val text = link.getString("text")

    @Test fun sharedGoldenLinkAndExactHelloAndReply() {
        assertEquals(true, isComputerPairOffer(text))
        val offer = checkNotNull(ComputerOffer.parse(text))
        assertEquals(parsed.getString("k"), offer.computer.key)
        assertEquals(parsed.getString("s"), offer.secret)
        assertEquals(parsed.getString("n"), offer.computer.name)
        val addresses = parsed.getJSONArray("a")
        assertEquals((0 until addresses.length()).map { addresses.getString(it) }, offer.computer.addresses)
        assertEquals(vector.getJSONObject("ids").getString("responder"), offer.computer.id)
        assertEquals(vector.getJSONObject("prologue").getString("text"), GATEWAY_PROTOCOL)
        assertFalse(offer.toString().contains(offer.secret))
        val handshakes = vector.getJSONArray("handshakes")
        val paired = handshakes.getJSONObject(0)
        assertEquals(paired.getString("hello"), hello("Phone", offer.secret).decodeToString())
        val peer = GatewayHost.read(paired.getString("reply").toByteArray(), offer.computer.id)
        assertEquals("Desk", peer.name)
        assertEquals("dsh-go-agents-auth=host-token", peer.cookie)
        assertFalse(peer.toString().contains("host-token"))
        val known = handshakes.getJSONObject(1)
        assertEquals(known.getString("hello"), hello("Phone", null).decodeToString())
        val refusal = assertThrows(ComputerFailure::class.java) {
            GatewayHost.read(known.getString("reply").toByteArray(), offer.computer.id)
        }
        assertEquals("unknown", refusal.code)
        assertEquals("identity", assertThrows(ComputerFailure::class.java) {
            GatewayHost.read(paired.getString("reply").toByteArray(), "different")
        }.code)
    }

    @Test fun wireHeaderAndFragmentedAndCoalescedFramesMatchDesktopFixture() {
        val records = vector.getJSONArray("transport")
        val output = ByteArrayOutputStream()
        for (i in 0 until records.length()) {
            val item = records.getJSONObject(i)
            val plain = fromBase64Url(item.getString("plaintext"))
            val header = ByteBuffer.wrap(plain)
            val type = Frame.entries[header.get().toInt()]
            val id = header.int
            assertArrayEquals(plain, encodeFrame(type, id, plain.copyOfRange(5, plain.size)))
            val ciphertext = fromBase64Url(item.getString("ciphertext"))
            val encoded = ByteArrayOutputStream()
            DataOutputStream(encoded).writeMessage(ciphertext)
            assertEquals(item.getString("framed"), encoded.toByteArray().joinToString("") { "%02x".format(it) })
            encoded.writeTo(output)
        }
        val fragments = object : ByteArrayInputStream(output.toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 3))
        }
        val input = DataInputStream(fragments)
        for (i in 0 until records.length()) {
            assertArrayEquals(fromBase64Url(records.getJSONObject(i).getString("ciphertext")), input.readMessage())
        }
        assertEquals(-1, input.read())
        assertThrows(EOFException::class.java) {
            DataInputStream(ByteArrayInputStream(byteArrayOf(0, 2, 1))).readMessage()
        }
        assertThrows(ComputerFailure::class.java) {
            DataInputStream(ByteArrayInputStream(byteArrayOf(0, 0))).readMessage()
        }
    }

    @Test fun exactAuthorityVersionAndCanonicalKeysAndBoundedExplicitAddresses() {
        val valid = text.substringBefore("&n=") + "&n=%E4%B9%A6%E6%88%BF+Desk&a=[fe80::1]:9000,junk,localhost:123,localhost:123"
        val offer = checkNotNull(ComputerOffer.parse(valid))
        assertEquals("书房 Desk", offer.computer.name)
        assertEquals(listOf("[fe80::1]:9000", "localhost:123"), offer.computer.addresses)
        for (bad in listOf(
            text.replace("dshgo", "https"), text.replace("pair?", "user@pair?"),
            text.replace("pair?", "pair:9000?"), text.replace("v=1", "v=2"),
            text.replace("&k=", "&k=bad"), text.replace("&s=", "&bad="),
            text.replace("&s=", "&s=="), text + "&v=1", text + "&k=x", text + "#extra",
            text.substringBefore("&a="), text.substringBefore("&a=") + "&a=localhost:0,1.2.3.4:99999",
        )) {
            assertNull(ComputerOffer.parse(bad))
            assertFalse(isComputerPairOffer(bad))
        }
    }
}
