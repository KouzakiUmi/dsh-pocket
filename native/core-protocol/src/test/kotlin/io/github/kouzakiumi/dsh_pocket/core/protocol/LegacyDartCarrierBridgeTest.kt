package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.math.BigInteger
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LegacyDartCarrierBridgeTest {
    @Test fun bridgeForwardsMetadataCallsAndFrames() = runBlocking {
        val gateway = FakeGateway()
        val bridge = LegacyDartCarrierBridge(gateway)
        assertEquals("legacy-test", bridge.kind)
        assertEquals("2.3.22", bridge.hostVersion)
        assertEquals(setOf("harness.terminal.v1"), bridge.peerCapabilities)

        val result = bridge.call("session/list", buildJsonObject {
            put("limit", 1)
            put("enabled", true)
            put("nested", buildJsonObject { put("name", "lemon") })
        }, Duration.parse("2s"))
        assertEquals("ok", (result as DshRpcResult.Ok).value?.jsonPrimitive?.content)
        assertEquals("session/list", gateway.lastEndpoint)
        assertEquals(Duration.parse("2s"), gateway.lastTimeout)
        assertEquals("1", gateway.lastArgs["limit"].toString())
        assertEquals(JsonPrimitive(true), gateway.lastArgs["enabled"])
        assertEquals(buildJsonObject { put("name", "lemon") }, gateway.lastArgs["nested"])

        val link = bridge.openLink()
        val frames = LinkedBlockingQueue<JsonObject>()
        val losses = LinkedBlockingQueue<Pair<DshCarrierLostException, Throwable?>>()
        link.start({ frames.add(it) }, { failure, cause -> losses.add(failure to cause) })

        gateway.link.emit(DshWire.item("s1", buildJsonObject { put("n", 2) }))
        val frame = frames.poll(5, TimeUnit.SECONDS)!!
        assertEquals("item", frame.string("type"))
        assertEquals(2, frame["value"]!!.jsonObject["n"]!!.jsonPrimitive.content.toInt())

        link.open("s1", "session/follow", buildJsonObject { put("args", buildJsonObject {}) })
        link.sendItem("s1", JsonPrimitive(3))
        link.endUplink("s1")
        link.cancel("s1")
        assertEquals("open", gateway.link.sent[0]["type"])
        assertEquals("session/follow", gateway.link.sent[0]["endpoint"])
        assertEquals(3, gateway.link.sent[1]["value"].toString().toInt())
        assertEquals("end", gateway.link.sent[2]["type"])
        assertEquals("cancel", gateway.link.sent[3]["type"])

        gateway.link.lose("legacy closed", null)
        assertEquals("legacy closed", losses.poll(5, TimeUnit.SECONDS)!!.first.message)
        link.close(1000, "done")
        bridge.close()
        assertTrue(gateway.closed)
    }

    @Test fun bridgeHonorsAllowListAndUplinkSupport() = runBlocking {
        val gateway = FakeGateway().apply {
            allowed = setOf("\$events")
            uplink = false
        }
        val bridge = LegacyDartCarrierBridge(gateway)
        val refused = bridge.call("session/list")
        assertTrue(refused is DshRpcResult.Error)
        assertEquals("METHOD_NOT_ALLOWED", (refused as DshRpcResult.Error).error.code)
        assertNull(gateway.lastEndpoint)

        val link = bridge.openLink()
        val refusals = mutableListOf<JsonObject>()
        link.start({ refusals.add(it) }, { _, _ -> })
        link.open("denied", "session/follow", buildJsonObject {})
        assertEquals("error", refusals.single().string("type"))
        assertEquals("denied", refusals.single().string("streamId"))
        try {
            link.sendItem("s1", JsonPrimitive(1))
            throw AssertionError("expected unsupported uplink")
        } catch (_: UnsupportedOperationException) {
            // Expected.
        }
        link.endUplink("s1")
        assertTrue(gateway.link.sent.isEmpty())
        link.close(1000, "done")
    }

    @Test fun bridgeCloseClosesActiveLinkAndSuppressesLateLoss() = runBlocking {
        val gateway = FakeGateway()
        val bridge = LegacyDartCarrierBridge(gateway)
        val link = bridge.openLink()
        val losses = LinkedBlockingQueue<Pair<DshCarrierLostException, Throwable?>>()
        link.start({}, { failure, cause -> losses.add(failure to cause) })

        bridge.close()
        bridge.close()
        assertEquals(1001, gateway.link.closeCode)
        assertEquals(1, gateway.link.closeCount)
        gateway.link.lose("late legacy loss", null)
        assertNull(losses.poll(200, TimeUnit.MILLISECONDS))
    }

    @Test fun bridgePreservesIntegerBoundaries() = runBlocking {
        val gateway = FakeGateway()
        val bridge = LegacyDartCarrierBridge(gateway)
        bridge.call("session/list", buildJsonObject {
            put("intMax", Int.MAX_VALUE)
            put("intMin", Int.MIN_VALUE)
            put("longMax", Long.MAX_VALUE)
            put("longMin", Long.MIN_VALUE)
        })
        assertEquals(JsonPrimitive(Int.MAX_VALUE), gateway.lastArgs["intMax"])
        assertEquals(JsonPrimitive(Int.MIN_VALUE), gateway.lastArgs["intMin"])
        assertEquals(JsonPrimitive(Long.MAX_VALUE), gateway.lastArgs["longMax"])
        assertEquals(JsonPrimitive(Long.MIN_VALUE), gateway.lastArgs["longMin"])
    }

    @Test fun bridgeForwardsSynchronousStartEvents() = runBlocking {
        val gateway = FakeGateway()
        val bridge = LegacyDartCarrierBridge(gateway)
        val link = bridge.openLink()
        gateway.link.frameOnStart = DshWire.item("s1", JsonPrimitive(1))
        gateway.link.lossOnStart = "early loss" to null

        val frames = LinkedBlockingQueue<JsonObject>()
        val losses = LinkedBlockingQueue<Pair<DshCarrierLostException, Throwable?>>()
        link.start({ frames.add(it) }, { failure, cause -> losses.add(failure to cause) })
        assertEquals("item", frames.poll(5, TimeUnit.SECONDS)!!.string("type"))
        assertEquals("early loss", losses.poll(5, TimeUnit.SECONDS)!!.first.message)
        bridge.close()
    }

    @Test fun bridgeRejectsValuesOutsideDartCodec() = runBlocking {
        val gateway = FakeGateway()
        val bridge = LegacyDartCarrierBridge(gateway)
        try {
            bridge.call("session/list", buildJsonObject {
                put("big", BigInteger("9223372036854775808"))
            })
            fail("expected DshProtocolException")
        } catch (_: DshProtocolException) {
            // Expected.
        }
        try {
            bridge.call("session/list", buildJsonObject {
                put("infinite", JsonPrimitive(Double.POSITIVE_INFINITY))
            })
            fail("expected DshProtocolException")
        } catch (_: DshProtocolException) {
            // Expected.
        } finally {
            bridge.close()
        }
    }

    @Test fun bridgeCloseContinuesAfterLinkFailure() = runBlocking {
        val linkFailure = IllegalStateException("link close failed")
        val gatewayFailure = IllegalStateException("gateway close failed")
        val gateway = FakeGateway().apply {
            link.closeError = linkFailure
            closeError = gatewayFailure
        }
        val bridge = LegacyDartCarrierBridge(gateway)
        bridge.openLink()
        try {
            bridge.close()
            fail("expected link close failure")
        } catch (expected: IllegalStateException) {
            assertSame(linkFailure, expected)
            assertSame(gatewayFailure, expected.suppressed.single())
        }
        assertEquals(1, gateway.link.closeCount)
        assertTrue(gateway.closed)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private class FakeGateway : LegacyDartGateway {
        override val kind = "legacy-test"
        override val hostVersion = "2.3.22"
        override val peerCapabilities = setOf("harness.terminal.v1")
        var uplink = true
        var allowed: Set<String>? = null
        var lastEndpoint: String? = null
        var lastArgs: JsonObject = buildJsonObject {}
        var lastTimeout: Duration? = null
        var closed = false
        var closeError: Throwable? = null
        val link = FakeLink()

        override val supportsUplink: Boolean get() = uplink
        override fun allowsEndpoint(endpoint: String): Boolean = allowed?.contains(endpoint) ?: true

        override suspend fun call(
            endpoint: String,
            args: JsonObject,
            timeout: Duration?,
        ): DshRpcResult {
            lastEndpoint = endpoint
            lastArgs = args
            lastTimeout = timeout
            return DshRpcResult.Ok(JsonPrimitive("ok"))
        }

        override suspend fun openLink(options: DshMuxOptions): LegacyDartMuxLink = link
        override suspend fun close() {
            closed = true
            closeError?.let { throw it }
        }
    }

    private class FakeLink : LegacyDartMuxLink {
        val sent = mutableListOf<Map<String, Any?>>()
        var frameOnStart: JsonObject? = null
        var lossOnStart: Pair<String, Throwable?>? = null
        var closeCode: Int? = null
            private set
        var closeCount = 0
            private set
        var closeError: Throwable? = null
        private var onFrame: ((JsonObject) -> Unit)? = null
        private var onLost: ((String, Throwable?) -> Unit)? = null

        override fun start(
            onFrame: (JsonObject) -> Unit,
            onLost: (String, Throwable?) -> Unit,
        ) {
            this.onFrame = onFrame
            this.onLost = onLost
            frameOnStart?.let(onFrame)
            lossOnStart?.let { (message, cause) -> onLost(message, cause) }
        }

        fun emit(frame: JsonObject) {
            onFrame!!.invoke(frame)
        }

        fun lose(message: String, cause: Throwable?) {
            onLost!!.invoke(message, cause)
        }

        override fun open(streamId: String, endpoint: String, payload: JsonObject) {
            sent.add(mapOf("type" to "open", "streamId" to streamId, "endpoint" to endpoint, "payload" to payload))
        }

        override fun sendItem(streamId: String, value: JsonElement?) {
            sent.add(mapOf("type" to "item", "streamId" to streamId, "value" to value))
        }

        override fun endUplink(streamId: String) {
            sent.add(mapOf("type" to "end", "streamId" to streamId))
        }

        override fun cancel(streamId: String) {
            sent.add(mapOf("type" to "cancel", "streamId" to streamId))
        }

        override suspend fun close(code: Int, reason: String) {
            closeCode = code
            closeCount++
            closeError?.let { throw it }
        }
    }
}
