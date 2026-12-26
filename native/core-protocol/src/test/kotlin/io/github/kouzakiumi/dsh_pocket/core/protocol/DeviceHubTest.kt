package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class DeviceHubTest {
    private class Host : DshCarrier {
        override val kind = "test"
        var allowed = true
        var calls = 0
        var response: DshRpcResult = DshRpcResult.Ok(null)
        override fun allowsEndpoint(endpoint: String) = allowed && endpoint == "deviceHub/list"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls++
            assertEquals("deviceHub/list", endpoint)
            assertTrue(args.isEmpty())
            assertEquals(3.seconds, timeout)
            return response
        }
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected presence stream")
    }

    @Test fun resolvesOnlyTheAuthenticatedTopLevelHostId(): Unit = runBlocking {
        val host = Host()
        for (invalid in listOf("null", "[]", "{}", """{"currentDeviceId":"phone","devices":[{"hostId":"other"}]}""",
            """{"hostId":" "}""", """{"hostId":42}""", """{"hostId":"../other"}""", """{"hostId":"a\nb"}""")) {
            host.response = DshRpcResult.Ok(Json.parseToJsonElement(invalid))
            assertNull(host.preferenceHostId())
        }
        host.response = DshRpcResult.Ok(Json.parseToJsonElement("""{"hostId":"host-A_1","currentDeviceId":"phone"}"""))
        assertEquals("host-A_1", host.preferenceHostId())
    }

    @Test fun anUnsupportedOrRefusedIdentityHasNoFallbackAndNoRetry(): Unit = runBlocking {
        val host = Host()
        host.allowed = false
        assertNull(host.preferenceHostId())
        assertEquals(0, host.calls)
        host.allowed = true
        host.response = DshRpcResult.Error(DshRemoteException("gateway/method-not-found", "unsupported"))
        assertNull(host.preferenceHostId())
        assertEquals(1, host.calls)
    }
}
