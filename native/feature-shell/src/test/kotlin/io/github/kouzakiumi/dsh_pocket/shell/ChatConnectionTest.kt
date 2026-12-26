package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCreated
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ChatConnectionTest {
    @Test(timeout = 20_000) fun sessionReaderUsesTheLoginAuthorityAndCookieUntilThePortIsRetired(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val lost = MutableStateFlow(false)
            var releases = 0
            val login = ChatConnection.forwarded(RemoteProfile("ssh", "box"), server.port, 3080,
                "dsh-auth-3080=spec", lost, { true }, { releases++ })
            assertNull(login.run)
            assertNull(login.defaultCwd)
            assertFalse(login.toString().contains("spec"))
            server.enqueue(MockResponse().setResponseCode(403))
            login.reader("s", 1) { true }.use {
                val upgrade = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("/api/remote.mux", upgrade.path)
                assertEquals("127.0.0.1:3080", upgrade.getHeader("Host"))
                assertEquals("dsh-auth-3080=spec", upgrade.getHeader("Cookie"))
                lost.value = true
                assertFalse(login.current())
                assertThrows(IllegalArgumentException::class.java) { login.reader("s", 2) { true } }
            }
            login.close()
            login.close()
            assertEquals(1, releases)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun noMainReaderForAnAgentOnlyMachineAndNoLocalProfileForRemoteConnections(): Unit = runBlocking {
        for ((kind, id) in listOf("local" to "local", "computer" to "this", "ssh" to " ", "relay" to "bad\nid")) {
            assertThrows(IllegalArgumentException::class.java) { RemoteProfile(kind, id) }
        }
        val login = ChatConnection.forwarded(RemoteProfile("computer", "desktop"), 7000, 7001,
            "agents=only", MutableStateFlow(false), { true }, {}, hasDsh = false)
        assertFalse(login.hasDsh)
        assertThrows(IllegalArgumentException::class.java) { login.reader("s", 3) { true } }
        login.close()
        assertFalse(login.current())
    }

    @Test fun relayHasNoImplicitHttpFallbackAndTheOwningSessionIsReleasedOnce(): Unit = runBlocking {
        val lost = MutableStateFlow(false)
        var closed = 0
        val carrier = HttpWsCarrier("http://127.0.0.1:1/")
        val login = ChatConnection.relay("device", carrier, lost, { true }) { closed++; carrier.close() }
        assertSame(carrier, login.carrier)
        assertEquals("relay", login.remote?.kind)
        assertNull(login.run)
        val bindings = SessionBindings()
        assertEquals(login.binding(bindings), login.binding(bindings))
        login.close()
        login.close()
        assertEquals(1, closed)
        assertThrows(IllegalArgumentException::class.java) { login.reader("s", 4) { true } }
    }

    @Test fun remoteDefaultDirectoriesNeverInheritTheAndroidGuestPath(): Unit = runBlocking {
        for (path in listOf(null, "/home/guest", "C:\\Users\\Guest")) {
            val calls = mutableListOf<Pair<String?, String?>>()
            val value = createInWorkspace("old", {}, defaultCwd = path) { id, cwd ->
                calls.add(id to cwd)
                if (id != null) throw DshRemoteException("workspace/not-found", "removed")
                SessionCreated("new")
            }
            assertEquals("new", value.sessionId)
            assertEquals(listOf("old" to null, null to path), calls)
            createInWorkspace(null, {}, defaultCwd = path) { id, cwd ->
                assertNull(id)
                assertEquals(path, cwd)
                SessionCreated("other")
            }
        }
    }
}
