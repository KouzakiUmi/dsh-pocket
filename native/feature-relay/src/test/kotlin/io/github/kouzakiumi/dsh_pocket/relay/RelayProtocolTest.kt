// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.noise.*
import java.io.File
import java.nio.ByteBuffer
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal fun fixture(path: String) = Json.parseToJsonElement(File(System.getProperty("relay.fixtures"), path).readText())

class RelayProtocolTest {
    @Test fun controlFramesMatchDartEnvelopePayloadAndSizeCases() {
        val groups = listOf("connect", "envelope", "errors", "handshake", "hello", "limits", "relay")
        for (group in groups) {
            for (row in fixture("protocol-v1/control/$group.json").obj().getValue("cases").jsonArray) {
                val case = row.obj()
                val input = case["input"].obj()
                val limits = input["limits"] as? JsonObject ?: EMPTY
                val codec = ControlLimits(
                    limits["maxControlFrameBytes"].number()?.toInt() ?: CONTROL_BYTES,
                    limits["maxRelayFrameBytes"].number()?.toInt() ?: RELAY_BYTES,
                )
                val accepted = runCatching {
                    when (case.str("operation")) {
                        "parseControlFrame" -> codec.decode(input.toString())
                        "parseRpcErrorPayload" -> validateError(input, rpc = true)
                        "encodeControlFrameWithLimits" -> {
                            val message = RelayFrame.parse(input["frame"].obj())
                            codec.encode(message.type, message.payload)
                        }
                        "decodeControlFrameWithLimits" -> codec.decode(input.str("data"))
                        else -> throw AssertionError(case.str("operation"))
                    }
                }.isSuccess
                assertEquals(case.str("name"), case["expect"].obj()["accepted"].flag(), accepted)
            }
        }
    }

    @Test fun gatewayAndPeerCapabilitiesUseSharedVectors() {
        for (element in fixture("protocol-v1/account/gateway-discovery.json").jsonArray) {
            val row = element.obj()
            assertEquals(row.str("name"), row["origin"].text(), runCatching {
                gatewayOrigin(row.str("server"), row["route"].obj())
            }.getOrNull())
        }
        val cases = fixture("protocol-v1/negotiation/capabilities.json").obj().getValue("cases").jsonArray
        for (row in cases.map { it.obj() }.filter { it.str("operation") == "acceptNegotiatedCapabilities" }) {
            val input = row["input"].obj()
            val offered = input.getValue("offered").jsonArray.map { it.text()!! }.toSet()
            val ack = buildJsonObject { input["negotiated"]?.let { put("capabilities", it) } }
            val value = runCatching { acceptedCapabilities(offered, ack) }.getOrNull()
            val expected = row["expect"].obj()
            assertEquals(row.str("name"), expected["accepted"].flag(), value != null)
            if (value != null) assertEquals(expected.getValue("value").jsonArray.map { it.text() }, value.toList())
        }
        assertTrue(runCatching { wireObject("""{"id":1,"\u0069d":2}""") }.isFailure)
        assertTrue(runCatching { wireObject("""{"x":{"key":1,"key":2}}""") }.isFailure)
        assertTrue(runCatching { wireObject("""{"x":[${"[".repeat(132)}0${"]".repeat(132)}]}""") }.isFailure)
    }

    @Test fun registrationAndTokenShapesMatchAccountFixtures() {
        val cases = fixture("protocol-v1/account/authorization.json").obj().getValue("cases").jsonArray
        for (row in cases.map { it.obj() }) {
            val input = row["input"].obj()
            val outcome = when (row.str("operation")) {
                "parseDeviceRegistrationRequest" -> runCatching { validateRegistration(input) }.isSuccess
                "parseDeviceTokenPair" -> runCatching { checkedTokens(input, fresh = false) }.isSuccess
                else -> continue // Host registration and browser exchange belong to the server.
            }
            assertEquals(row.str("name"), row["expect"].obj()["accepted"].flag(), outcome)
        }
    }

    @Test fun pairingProofMatchesIndependentMobileAndHostVectors() {
        val proofFixture = fixture("pairing/proof_v1.json").obj()
        val privateKey = fromBase64Url(proofFixture.str("devicePrivateKey"))
        for (row in proofFixture.getValue("vectors").jsonArray.map { it.obj() }) {
            val key = pairingProofKey(privateKey, proofFixture.str("serverPublicKey"),
                proofFixture.str("sessionId"), row.str("side"))
            assertEquals(row.str("proofKey"), toBase64Url(key))
            assertEquals(row.str("proof"), proof(key, row.str("path"), row.str("body")))
            key.fill(0)
        }
        privateKey.fill(0)
    }

    @Test fun binaryChunksAndBothFragmentLayersEnforceWireLengthsAndOrder() {
        val sample = fixture("protocol-v1/workspace/binary-read.json").obj()
        val bytes = sample.str("frameHex").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val message = RemoteMessage.decode(bytes)
        assertEquals("request-1", message.frame.payload.str("requestId"))
        assertArrayEquals(byteArrayOf(0, -1, 123), message.binary)
        bytes[5] = 2
        assertTrue(runCatching { RemoteMessage.decode(bytes) }.isFailure)
        for (rtc in listOf(false, true)) {
            val source = ByteArray(110_000) { it.toByte() }
            val fragments = RelayFragments(rtc).encode(source).toList()
            val header = ByteBuffer.wrap(fragments[0])
            assertEquals(if (rtc) 0x52544348 else 0x44534846, header.int)
            if (!rtc) assertEquals(1, header.get().toInt())
            assertEquals(1, header.int)
            val receiver = RelayFragments(rtc)
            assertTrue(runCatching { receiver.decode(fragments[1]) }.isFailure)
            assertNull(receiver.decode(fragments[0]))
            assertTrue(runCatching { receiver.decode(fragments[0]) }.isFailure)
            val complete = fragments.mapNotNull { receiver.decode(it) }.single()
            assertArrayEquals(source, complete)
        }
    }

    @Test fun onlyFreshMatchingLeaseAckAllowsRecovery() {
        var time = 0L
        var clock = 0L
        val lease = RelayLease("connection", "first", { time }, { clock })
        assertTrue(runCatching { lease.detach() }.isFailure)
        val req = lease.renew(force = true)!!
        fun ack(id: String) = buildJsonObject {
            put("requestId", id)
            put("ticket", "rotated")
            put("connectionId", "connection")
            put("leaseMs", LEASE_MS)
        }
        assertFalse(lease.acknowledge(ack("other")))
        assertTrue(lease.acknowledge(ack(req.str("requestId"))))
        assertEquals("rotated", lease.detach())
        time += 25_000L
        val next = lease.renew()!!
        clock += 30_000L
        assertFalse(lease.acknowledge(ack(next.str("requestId"))))
        clock = LEASE_MS
        assertTrue(runCatching { lease.checkValid() }.isFailure)
    }
}
