package io.github.kouzakiumi.dsh_pocket.ssh

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import java.io.Closeable
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.session.Session
import org.apache.sshd.common.util.net.SshdSocketAddress
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.command.AbstractCommandSupport
import org.apache.sshd.server.forward.StaticDecisionForwardingFilter
import org.apache.sshd.server.forward.TcpForwardingFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ephemeral, loopback-only SSH and DSH servers. No external identities, files or shell execution. */
private class LocalSshFixture : Closeable {
    val http = MockWebServer()
    private val serverKey = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val clientKey by lazy {
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }
    val pin = HostPin("ecdsa-sha2-nistp256", KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey.public))
    val authCount = AtomicInteger()
    val execCount = AtomicInteger()
    val promptCount = AtomicInteger()
    @Volatile var browserPort: Int? = null
    val ssh = SshServer.setUpDefaultServer()

    init {
        http.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (browserPort != null && request.getHeader("Host") == "$LOOPBACK:$browserPort" &&
                    request.method == "GET" && request.requestUrl?.queryParameter("token") == "one+token") {
                    return MockResponse().setResponseCode(303)
                        .addHeader("Set-Cookie", "dsh-auth-browser=local; HttpOnly; Path=/")
                }
                if (request.getHeader("Host") != "$LOOPBACK:${http.port}") return MockResponse().setResponseCode(403)
                if (request.method == "GET" && request.requestUrl?.queryParameter("token") == "one+token") {
                    return MockResponse().setResponseCode(303)
                        .addHeader("Set-Cookie", "dsh-auth-fixture=accepted; HttpOnly; Path=/")
                }
                if (request.path == "/api/session/list" && request.getHeader("Cookie") == "dsh-auth-fixture=accepted") {
                    val id = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject["rpcId"]
                    return MockResponse().setHeader("Content-Type", "application/json")
                        .setBody("""{"type":"server-response","rpcId":$id,"result":{"ok":true,"value":[]}}""")
                }
                return MockResponse().setResponseCode(401)
            }
        }
        http.start(InetAddress.getByName(LOOPBACK), 0)
        ssh.setHost(LOOPBACK)
        ssh.setPort(0)
        ssh.setKeyPairProvider(KeyPairProvider.wrap(serverKey))
        ssh.setPasswordAuthenticator { user, password, _ ->
            authCount.incrementAndGet()
            user == fixtureHost.user && password == "fixture-secret"
        }
        ssh.setPublickeyAuthenticator { user, key, _ ->
            authCount.incrementAndGet()
            user == fixtureHost.user && key.encoded.contentEquals(clientKey.public.encoded)
        }
        ssh.setForwardingFilter(object : StaticDecisionForwardingFilter(false) {
            override fun canConnect(
                type: TcpForwardingFilter.Type, address: SshdSocketAddress, session: Session,
            ) = type == TcpForwardingFilter.Type.Direct && address.hostName == LOOPBACK && address.port == http.port
        })
        ssh.setCommandFactory { _, command ->
            execCount.incrementAndGet()
            object : AbstractCommandSupport(command, null) {
                override fun run() {
                    try {
                        if (command == "binary fixture") {
                            outputStream.write(inputStream.readBytes())
                            outputStream.flush()
                            errorStream.write(byteArrayOf(9))
                            errorStream.flush()
                            onExit(3)
                            return
                        }
                        val script = inputStream.bufferedReader().readText()
                        val tag = script.lineSequence().single { it.startsWith("TAG=DSHAPP_") }.drop(4)
                        if (!script.contains("--host 127.0.0.1 --port 0 --no-open")) error("missing loopback flags")
                        outputStream.write(
                            ("banner\n$tag home /home/fixture\n$tag started " +
                                "dsh web: http://$LOOPBACK:${http.port}/?token=one%2Btoken\n").toByteArray(),
                        )
                        outputStream.flush()
                        onExit(0)
                    } catch (_: Exception) {
                        onExit(1)
                    }
                }
            }
        }
        ssh.start()
    }

    val host get() = fixtureHost.copy(port = ssh.port, attachOnly = true, remotePort = http.port)
    val auth = SshSecrets(password = "fixture-secret", attachToken = "one+token")

    fun clientIdentity(): SshSecrets {
        val body = Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(clientKey.private.encoded)
        return SshSecrets(privateKey = "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----")
    }

    override fun close() {
        try { ssh.stop(true) } finally { http.shutdown() }
    }
}

class SshLocalFixtureTest {
    @Test(timeout = 30_000) fun executionChannelsPreserveBinaryStdinStderrAndNonZeroExit(): Unit = runBlocking {
        LocalSshFixture().use { fixture ->
            val ssh = JschTransport()
            try {
                ssh.authenticate(fixture.host.copy(pin = fixture.pin), fixture.auth) { assertEquals(fixture.pin, it) }
                val channel = ssh.execute("binary fixture")
                try {
                    val bytes = byteArrayOf(0, -1, 7)
                    channel.write(bytes)
                    channel.eof()
                    val received = ByteArray(3)
                    assertEquals(3, channel.read(false, received))
                    assertTrue(received.contentEquals(bytes))
                    assertEquals(1, channel.read(true, received))
                    assertEquals(9, received.first().toInt())
                    assertEquals(3, channel.exitCode())
                    assertEquals(0, fixture.http.requestCount)
                } finally { channel.close() }
            } finally { ssh.close() }
        }
    }

    @Test fun passwordFirstTrustAttachAndRealCarrierShareOneLoopbackLogin(): Unit = runBlocking {
        LocalSshFixture().use { fixture ->
            var accepted: SshForward? = null
            SshConnector().open(fixture.host, fixture.auth, {
                assertEquals(0, fixture.authCount.get())
                assertEquals(fixture.pin, it)
                fixture.promptCount.incrementAndGet()
            }) { accepted = it; true }
            val forward = checkNotNull(accepted)
            try {
                assertTrue(forward.current())
                assertEquals(fixture.http.port, forward.remotePort)
                assertEquals(1, fixture.promptCount.get())
                assertEquals(1, fixture.authCount.get())
                assertEquals(0, fixture.execCount.get())
                assertEquals("dsh-auth-fixture=accepted", forward.cookie)
                val carrier = HttpWsCarrier(
                    "http://$LOOPBACK:${forward.localPort}/", forward.cookie, "$LOOPBACK:${forward.remotePort}",
                )
                try {
                    assertTrue(carrier.call("session/list") is DshRpcResult.Ok)
                } finally {
                    carrier.close()
                }
                assertEquals(2, fixture.http.requestCount)
                assertEquals("GET", fixture.http.takeRequest(5, TimeUnit.SECONDS)!!.method)
                assertEquals("POST", fixture.http.takeRequest(5, TimeUnit.SECONDS)!!.method)
            } finally {
                forward.close()
            }
            assertFalse(forward.current())
        }
    }

    @Test fun webLoginUsesTheBrowserAuthorityOnlyOnDemandAndDoesNotRunExecForAttach(): Unit = runBlocking {
        LocalSshFixture().use { fixture ->
            val saved = fixture.host.copy(pin = fixture.pin)
            val book = BookFixture().book
            book.save(null, saved, fixture.auth)
            lateinit var forward: SshForward
            SshConnector().open(saved, fixture.auth, { error("already pinned") }, origin = book.origin(saved)) {
                forward = it
                true
            }
            try {
                assertEquals(1, fixture.http.requestCount)
                fixture.browserPort = forward.localPort
                assertEquals("dsh-auth-browser=local", forward.webCookie())
                assertEquals("dsh-auth-fixture=accepted", forward.cookie)
                assertEquals(0, fixture.execCount.get())
                val native = checkNotNull(fixture.http.takeRequest(5, TimeUnit.SECONDS))
                val browser = checkNotNull(fixture.http.takeRequest(5, TimeUnit.SECONDS))
                assertEquals("$LOOPBACK:${forward.remotePort}", native.getHeader("Host"))
                assertEquals("$LOOPBACK:${forward.localPort}", browser.getHeader("Host"))
                assertNull(browser.getHeader("Cookie"))
            } finally {
                forward.close()
            }
            assertTrue(runCatching { forward.webCookie() }.isFailure)
            assertEquals(2, fixture.http.requestCount)
        }
    }

    @Test fun changedKeyAndDismissedPromptCannotReachUserAuth(): Unit = runBlocking {
        LocalSshFixture().use { fixture ->
            for (pinned in listOf(fixturePin, null)) {
                val error = runCatching {
                    SshConnector().open(fixture.host.copy(pin = pinned), fixture.auth, {
                        fixture.promptCount.incrementAndGet()
                        failSsh(Problem.TRUST_CANCELLED)
                    }) { error("unexpected handoff") }
                }.exceptionOrNull() as SshFailure
                assertEquals(if (pinned == null) Problem.TRUST_CANCELLED else Problem.KEY_CHANGED, error.reason)
            }
            assertEquals(1, fixture.promptCount.get())
            assertEquals(0, fixture.authCount.get())
            assertEquals(0, fixture.execCount.get())
            assertEquals(0, fixture.http.requestCount)
        }
    }

    @Test fun privateKeyAndManagedBootstrapUseTheVerifiedSession(): Unit = runBlocking {
        LocalSshFixture().use { fixture ->
            val host = fixture.host.copy(
                privateKey = true, attachOnly = false, workingDirectory = "~/work", pin = fixture.pin,
            )
            val taken = SshConnector().open(host, fixture.clientIdentity(), { error("already pinned") }) {
                assertEquals("/home/fixture/work", it.workingDirectory)
                assertEquals("dsh-auth-fixture=accepted", it.cookie)
                false
            }
            assertFalse(taken)
            assertTrue(fixture.authCount.get() >= 1)
            assertEquals(1, fixture.execCount.get())
            assertEquals(1, fixture.http.requestCount)
        }
    }
}
