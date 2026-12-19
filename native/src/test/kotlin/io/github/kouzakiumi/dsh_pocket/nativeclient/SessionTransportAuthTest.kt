package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionTransportAuthTest {
    private fun runAuthScenario(status: Int) {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(status))
            val peer = SessionPeer(server)
            val updates = LinkedBlockingQueue<String>()
            SessionTransport(server.url("/").toString(), "dsh-auth-test=old", retryDelayMs = 20,
                onAuthRequired = { updates.add("refused") }) {
                updates.add(it.transcript.title ?: "missing")
            }.use { transport ->
                transport.subscribe(SessionWatch("s1"))
                assertEquals("refused", updates.poll(5, TimeUnit.SECONDS))
                assertEquals("dsh-auth-test=old", server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Cookie"))
                assertNull(server.takeRequest(250, TimeUnit.MILLISECONDS))
                transport.resume("dsh-auth-test=new")
                peer.ready()
                assertEquals("dsh-auth-test=new", server.takeRequest(5, TimeUnit.SECONDS)?.getHeader("Cookie"))
                peer.item(peer.follow("s1"), JSONObject().put("type", "snapshot").put("cursor", 3)
                    .put("header", JSONObject().put("id", "s1"))
                    .put("projections", JSONObject().put("values", JSONObject().put("title", "Resumed"))))
                assertEquals("Resumed", updates.poll(5, TimeUnit.SECONDS))
                assertEquals(2, server.requestCount)
            }
        }
    }

    @Test fun handshake401PausesUntilNewCookie() = runAuthScenario(401)
    @Test fun handshake403PausesUntilNewCookie() = runAuthScenario(403)

    @Test fun webSocketDoesNotFollowCrossOrigin302Redirect() {
        MockWebServer().use { primary ->
            MockWebServer().use { secondary ->
                primary.enqueue(
                    MockResponse()
                        .setResponseCode(302)
                        .setHeader("Location", secondary.url("/api/remote.mux").toString()),
                )
                SessionTransport(
                    baseUrl = primary.url("/").toString(),
                    cookie = "dsh-auth-test=fake-token",
                    retryDelayMs = 5_000,
                ) {}.use { transport ->
                    transport.subscribe(SessionWatch("s1"))
                    val first = primary.takeRequest(5, TimeUnit.SECONDS)
                    assertNotNull(first)
                    assertEquals("/api/remote.mux", first!!.path)
                    assertEquals("dsh-auth-test=fake-token", first.getHeader("Cookie"))
                    assertNull(secondary.takeRequest(300, TimeUnit.MILLISECONDS))
                    assertEquals(0, secondary.requestCount)
                }
            }
        }
    }
}
