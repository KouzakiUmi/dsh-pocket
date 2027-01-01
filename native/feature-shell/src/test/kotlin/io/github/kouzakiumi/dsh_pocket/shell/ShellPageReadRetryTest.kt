package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ShellPageReadRetryTest {
    private class Peer(val failure: DshRemoteException) : DshCarrier {
        override val kind = "fixture"
        var calls = 0
        override fun allowsEndpoint(endpoint: String) = true
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no feed")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            assertEquals("dsBot/call", endpoint)
            assertEquals(JsonPrimitive("hello"), args["endpoint"])
            if (++calls == 1) return DshRpcResult.Error(failure)
            return DshRpcResult.Ok(buildJsonObject {
                put("ok", true)
                putJsonObject("value") { put("api", 1) }
            })
        }
    }

    @Test fun helloRecoversWhileTheSameLoginOwnsThePage(): Unit = runBlocking {
        for (leave in listOf(false, true)) {
            val peer = Peer(DshRemoteException("gateway/not-ready", "starting"))
            var live = true
            val client = BotClient(peer) { live }
            withContext(HostReadDelay {
                assertEquals(250L, it)
                if (leave) live = false
            }) {
                val result = runCatching { client.startupHello { true } }
                if (leave) assertTrue(result.exceptionOrNull() is DshClosedException)
                else assertEquals(JsonPrimitive(1), result.getOrThrow()["api"])
            }
            assertEquals(if (leave) 1 else 2, peer.calls)
        }
    }

    @Test fun absentBotOrDeniedCallDoesNotWait(): Unit = runBlocking(HostReadDelay { fail("unexpected delay") }) {
        for (code in listOf("gateway/invocation-unavailable", "METHOD_NOT_ALLOWED", "unauthorized")) {
            val failure = DshRemoteException(code, "unavailable", buildJsonObject { put("endpoint", "dsBot/call") })
            val peer = Peer(failure)
            val client = BotClient(peer) { true }
            assertSame(failure, runCatching { client.startupHello { true } }.exceptionOrNull())
            assertEquals(1, peer.calls)
        }
    }
}
