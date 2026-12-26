package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTransport
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SshForwardedLoginTest {
    @Test fun forwardedRpcFollowAndHistoryBypassProxiesButKeepRemotePings(): Unit = runBlocking {
        // Inspect the actual clients instead of mutating the process-wide ProxySelector.
        fun direct(owner: Any, field: String): OkHttpClient {
            val client = owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner) as OkHttpClient
            assertEquals(Proxy.NO_PROXY, client.proxy)
            return client
        }
        val local = "http://127.0.0.1:17718/"
        val authority = "127.0.0.1:3080"
        val rpc = HttpWsCarrier(local, hostHeader = authority)
        try {
            direct(rpc, "client")
            SessionTransport(local, hostHeader = authority, remotePingIntervalMs = 7777) {}.use {
                assertEquals(7777, direct(it, "client").pingIntervalMillis)
                direct(it, "pageClient")
            }
        } finally {
            rpc.close()
        }
    }

    @Test fun oneLoopbackGetHasTheRemoteAuthorityAndDoesNotFollowRedirects(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(
                MockResponse().setResponseCode(303)
                    .addHeader("Location", "/unexpected")
                    .addHeader("Set-Cookie", "other=skip")
                    .addHeader("Set-Cookie", "dsh-auth-1234=value=; Path=/; HttpOnly"),
            )
            assertEquals("dsh-auth-1234=value=", loginForwardedEngine(server.port, 1234, "a&b+c=✓"))
            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("GET", request.method)
            assertEquals("127.0.0.1:1234", request.getHeader("Host"))
            assertEquals("a&b+c=✓", request.requestUrl!!.queryParameter("token"))
            assertNull(request.getHeader("Cookie"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun invalidRemotePortOrMissingTokenCannotStartAnExchange(): Unit = runBlocking {
        for (invalid in listOf(-1, 0, 65536)) {
            val error = runCatching { loginForwardedEngine(17718, invalid, "fixture") }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertFalse(error!!.message.orEmpty().contains("fixture"))
        }
        assertTrue(runCatching { loginForwardedEngine(1, 22, "") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun explicitServerRetryCannotReplayTheLaunchToken(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Set-Cookie", "dsh-auth-extra=replayed"))
            val error = runCatching { loginForwardedEngine(server.port, 3080, "launch-fixture") }.exceptionOrNull()
            assertTrue(error is DshException)
            assertFalse(error!!.stackTraceToString().contains("launch-fixture"))
            assertEquals(1, server.requestCount)
        }
    }
}
