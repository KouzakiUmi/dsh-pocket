package io.github.kouzakiumi.dsh_pocket.ssh

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class TestTransport(
    val key: HostPin = fixturePin,
    var endpoint: DshEndpoint = DshEndpoint(4000, "process", "/home/fixture"),
) : SshTransport {
    @Volatile override var connected = false
    val closed = AtomicInteger()
    val actions = CopyOnWriteArrayList<ManagedAction>()
    val probed = CompletableDeferred<Int>()
    val installed = CompletableDeferred<Unit>()
    var authenticated = false

    override suspend fun authenticate(host: SshHost, secrets: SshSecrets, verify: suspend (HostPin) -> Unit) {
        verify(key)
        authenticated = true
        connected = true
    }

    override suspend fun managed(host: SshHost, action: ManagedAction): DshEndpoint {
        actions.add(action)
        return endpoint
    }

    override suspend fun probe(port: Int) { probed.complete(port) }
    override fun forward(socket: Socket, port: Int, released: () -> Unit) {
        installed.complete(Unit)
        released()
    }
    override fun close() { connected = false; closed.incrementAndGet() }
}

class SshForwardTest {
    @Test fun rejectedOrChangedFingerprintNeverAuthenticatesOrStartsDsh(): Unit = runBlocking {
        for (saved in listOf(null, fixturePin.copy(fingerprint = "previous"))) {
            val transport = TestTransport()
            var prompts = 0
            val error = runCatching {
                SshConnector({ transport }).open(fixtureHost.copy(pin = saved), fixturePassword, {
                    prompts++
                    failSsh(Problem.TRUST_CANCELLED)
                }) { error("unexpected handoff") }
            }.exceptionOrNull() as SshFailure
            assertEquals(if (saved == null) Problem.TRUST_CANCELLED else Problem.KEY_CHANGED, error.reason)
            assertEquals(if (saved == null) 1 else 0, prompts)
            assertFalse(transport.authenticated)
            assertTrue(transport.actions.isEmpty())
            assertEquals(1, transport.closed.get())
        }
    }

    @Test fun attachDoesNotRunExecAndDeclinedHandoffClosesTheListener(): Unit = runBlocking {
        val transport = TestTransport()
        val host = fixtureHost.copy(attachOnly = true, remotePort = 7777, viewOrigin = fixtureHost.viewTarget)
        val supplied = SshSecrets(password = "fixture", attachToken = "once")
        val history = mutableListOf<SshStep>()
        var given: SshForward? = null
        val connector = SshConnector({ transport }, { _, remote, token ->
            assertEquals(host.remotePort, remote)
            assertEquals("once", token)
            "dsh-auth-id=cookie"
        })
        val thread = Thread.currentThread()
        assertFalse(connector.open(host, supplied, { assertEquals(fixturePin, it) }, progress = { history.add(it) }) {
            assertTrue(Thread.currentThread() === thread)
            assertTrue(it.current())
            assertEquals(fixtureHost.id, it.id)
            assertEquals(host.viewId, it.viewId)
            assertEquals("dsh-auth-id=cookie", it.cookie)
            given = it
            false
        })
        assertEquals(listOf(SshStep.CONNECT, SshStep.TUNNEL, SshStep.LOGIN), history)
        assertTrue(transport.actions.isEmpty())
        assertEquals(host.remotePort, transport.probed.await())
        assertFalse(given!!.current())
        assertEquals(1, transport.closed.get())
        val error = runCatching { connector.open(host, supplied, {}, restart = true) { true } }.exceptionOrNull()
        assertEquals(Problem.ATTACH, (error as SshFailure).reason)
        assertTrue(transport.actions.isEmpty())
    }

    @Test fun cancellationWhileLoggingInClosesTheSocketBeforePublication(): Unit = runBlocking {
        val transport = TestTransport()
        val pending = CompletableDeferred<Unit>()
        val login = SshConnector({ transport }, { _, _, _ -> pending.complete(Unit); awaitCancellation() })
        val attempt = launch {
            login.open(fixtureHost, fixturePassword, {}) { error("cancelled login was published") }
        }
        withTimeout(5_000) { pending.await() }
        attempt.cancelAndJoin()
        assertEquals(1, transport.closed.get())
    }

    @Test fun failedLoginDoesNotRetryRestartOrExposeHttpErrors(): Unit = runBlocking {
        val transport = TestTransport()
        val count = AtomicInteger()
        val connector = SshConnector({ transport }, { _, _, _ ->
            count.incrementAndGet()
            throw DshHttpException(401, "private-response")
        })
        val error = runCatching {
            connector.open(fixtureHost, fixturePassword, {}) { error("failed login was published") }
        }.exceptionOrNull() as SshFailure
        assertEquals(Problem.TOKEN, error.reason)
        assertFalse(error.stackTraceToString().contains("private-response"))
        assertEquals(1, count.get())
        assertEquals(listOf(ManagedAction.OPEN), transport.actions.toList())
        assertEquals(1, transport.closed.get())
    }

    @Test fun retainsSameEndpointWithoutReplayAndRetiresChangedTokenOrPort(): Unit = runBlocking {
        for (different in listOf(DshEndpoint(4000, "replacement"), DshEndpoint(4001, "process"))) {
            val host = fixtureHost.copy(pin = fixturePin, workingDirectory = "~/work")
            val book = BookFixture().book
            book.save(null, host, fixturePassword)
            val first = TestTransport()
            val same = TestTransport()
            val replacement = TestTransport(endpoint = different)
            val sequence = ConcurrentLinkedQueue(listOf(first, same, replacement))
            val logins = AtomicInteger()
            val connector = SshConnector({ sequence.remove() }, { _, _, _ ->
                logins.incrementAndGet()
                "dsh-auth-id=active"
            }, listOf(1L))
            lateinit var forward: SshForward
            connector.open(host, fixturePassword, { error("known key") }, restart = true, origin = book.origin(host)) {
                forward = it
                true
            }
            try {
                val local = forward.localPort
                assertEquals("/home/fixture/work", forward.workingDirectory)
                assertTrue(forward.current())
                assertEquals(listOf(ManagedAction.RESTART), first.actions.toList())
                first.connected = false
                assertEquals(4000, withTimeout(5_000) { same.probed.await() })
                withTimeout(5_000) {
                    while (!same.installed.isCompleted) {
                        Socket(LOOPBACK, local).use { it.getInputStream().read() }
                        delay(20)
                    }
                }
                assertEquals(listOf(ManagedAction.RESUME), same.actions.toList())
                assertEquals(local, forward.localPort)
                assertTrue(forward.current())
                same.connected = false
                withTimeout(5_000) { forward.lost.first { it } }
                assertFalse(forward.current())
                assertFalse(replacement.probed.isCompleted)
                assertEquals(1, logins.get())
            } finally {
                forward.close()
                forward.close()
            }
            for (link in listOf(first, same, replacement)) assertEquals(1, link.closed.get())
        }
    }

    @Test fun browserRefusesAReplacedManagedProcessAndDiscardsALateLogin(): Unit = runBlocking {
        val host = fixtureHost.copy(pin = fixturePin)
        val book = BookFixture().book
        book.save(null, host, fixturePassword)
        val session = TestTransport()
        val initial = session.endpoint
        val entered = CompletableDeferred<Int>()
        val response = CompletableDeferred<String>()
        val connector = SshConnector({ session }, { _, _, _ -> "dsh-auth-id=native" }, webLogin = { port, token ->
            assertEquals(initial.token, token)
            entered.complete(port)
            response.await()
        })
        lateinit var forward: SshForward
        connector.open(host, fixturePassword, { error("already pinned") }, origin = book.origin(host)) {
            forward = it
            true
        }
        try {
            for (changed in listOf(DshEndpoint(4000, "replacement"), DshEndpoint(4001, initial.token))) {
                session.endpoint = changed
                val result = runCatching { withTimeout(3_000) { forward.webCookie() } }.exceptionOrNull()
                assertEquals(Problem.STALE, (result as SshFailure).reason)
                assertFalse(entered.isCompleted)
            }
            session.endpoint = initial
            val pending = async { runCatching { forward.webCookie() } }
            assertEquals(forward.localPort, withTimeout(5_000) { entered.await() })
            book.remove(host)
            response.complete("dsh-auth-web=late")
            assertTrue(pending.await().isFailure)
            assertEquals("dsh-auth-id=native", forward.cookie)
            assertEquals(listOf(ManagedAction.OPEN) + List(3) { ManagedAction.RESUME }, session.actions.toList())
        } finally {
            response.cancel()
            forward.close()
        }
    }

    @Test fun removingAnActiveHostRevokesItsLoginAndRejectsLatePinning(): Unit = runBlocking {
        val book = BookFixture().book
        book.save(null, fixtureHost, fixturePassword)
        val first = TestTransport()
        val link = SshConnector({ first }, { _, _, _ -> "dsh-auth-id=one" })
        lateinit var forward: SshForward
        link.open(fixtureHost, fixturePassword, { book.pin(fixtureHost, it) }, origin = book.origin(fixtureHost)) {
            forward = it
            true
        }
        try {
            book.remove(book.hosts().single())
            assertFalse(forward.current())
            withTimeout(4_000) { forward.lost.first { it } }
            assertTrue(runCatching { book.pin(fixtureHost, fixturePin) }.isFailure)
        } finally {
            forward.close()
        }
        assertEquals(1, first.closed.get())
    }
}
