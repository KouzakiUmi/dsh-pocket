package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class LocalEngineLoginTest {
    @Test fun exchangesTokenForAuthorityBoundCookie(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(303)
                    .addHeader("Set-Cookie", "dsh-auth-test=v1.payload.signature; Max-Age=2592000; Path=/; HttpOnly; SameSite=Strict"),
            )
            val cookie = loginLocalEngine(server.port, "launch-token")
            assertEquals("dsh-auth-test=v1.payload.signature", cookie)

            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("GET", request.method)
            assertEquals("/", request.requestUrl!!.encodedPath)
            assertEquals("launch-token", request.requestUrl!!.queryParameter("token"))
            assertEquals("127.0.0.1:${server.port}", request.getHeader("Host"))
            assertNull(request.getHeader("Cookie"))
        }
    }

    @Test fun accepts302WithoutFollowingRedirect(): Unit = runBlocking {
        MockWebServer().use { primary ->
            MockWebServer().use { secondary ->
                primary.enqueue(
                    MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", secondary.url("/").toString())
                        .addHeader("Set-Cookie", "dsh-auth-test=redirect-cookie; Path=/"),
                )
                val cookie = loginLocalEngine(primary.port, "launch-token")
                assertEquals("dsh-auth-test=redirect-cookie", cookie)
                assertEquals(1, primary.requestCount)
                assertEquals(0, secondary.requestCount)
            }
        }
    }

    @Test fun rejects401WithoutLeakingTokenOrBody(): Unit = runBlocking {
        val token = "secret-launch-token"
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("rejected $token"))
            try {
                loginLocalEngine(server.port, token)
                fail("expected DshHttpException")
            } catch (expected: DshHttpException) {
                assertEquals(401, expected.statusCode)
                assertEquals("", expected.body)
                assertNull(expected.cause)
                assertFalse(expected.message.orEmpty().contains(token))
                assertFalse(expected.stackTraceToString().contains(token))
            }
        }
    }

    @Test fun rejectsUnexpectedStatusWithoutLeakingBody(): Unit = runBlocking {
        val secret = "response-body-secret"
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(500).setBody(secret))
            try {
                loginLocalEngine(server.port, "launch-token")
                fail("expected DshHttpException")
            } catch (expected: DshHttpException) {
                assertEquals(500, expected.statusCode)
                assertEquals("", expected.body)
                assertFalse(expected.stackTraceToString().contains(secret))
            }
        }
    }

    @Test fun requiresDshAuthCookie(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(303)
                    .addHeader("Set-Cookie", "unrelated=value; Path=/"),
            )
            try {
                loginLocalEngine(server.port, "launch-token")
                fail("expected DshProtocolException")
            } catch (expected: DshProtocolException) {
                assertFalse(expected.message.orEmpty().contains("launch-token"))
            }
        }
    }

    @Test fun validatesPortAndTokenBeforeNetwork(): Unit = runBlocking {
        for (port in listOf(-1, 0, 65536)) {
            try {
                loginLocalEngine(port, "launch-token")
                fail("expected IllegalArgumentException for port $port")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        try {
            loginLocalEngine(3080, "")
            fail("expected IllegalArgumentException for empty token")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test fun ignoresSystemProxySelector(): Unit = runBlocking {
        val previous = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = listOf(
                Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)),
            )

            override fun connectFailed(uri: URI, sa: SocketAddress, ioe: java.io.IOException) = Unit
        })
        try {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse().setResponseCode(303).addHeader("Set-Cookie", "dsh-auth-test=direct; Path=/"),
                )
                assertEquals("dsh-auth-test=direct", loginLocalEngine(server.port, "launch-token"))
            }
        } finally {
            ProxySelector.setDefault(previous)
        }
    }

    @Test fun doesNotRetryConnectionFailure(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(
                MockResponse().setResponseCode(303).addHeader("Set-Cookie", "dsh-auth-test=retried; Path=/"),
            )
            try {
                loginLocalEngine(server.port, "launch-token")
                fail("expected DshTransportException")
            } catch (_: DshTransportException) {
                // Expected.
            }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun usesFirstAuthCookieAndSkipsMalformedCookies(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(303)
                    .addHeader("Set-Cookie", "malformed")
                    .addHeader("Set-Cookie", "other=value; Path=/")
                    .addHeader("Set-Cookie", "dsh-auth-first=one; Path=/")
                    .addHeader("Set-Cookie", "dsh-auth-second=two; Path=/"),
            )
            assertEquals("dsh-auth-first=one", loginLocalEngine(server.port, "launch-token"))
        }
    }
}
