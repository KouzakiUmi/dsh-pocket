package io.github.kouzakiumi.dsh_pocket.ssh

import io.github.kouzakiumi.dsh_pocket.core.protocol.ExecHostChannel
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

private class FixtureCommand : SshCommand {
    val stdout = Channel<ByteArray>(Channel.UNLIMITED)
    val stderr = Channel<ByteArray>(Channel.UNLIMITED)
    val input = CompletableDeferred<ByteArray>()
    val consumed = CompletableDeferred<Unit>()
    val ended = CompletableDeferred<Unit>()
    val exit = CompletableDeferred<Int>()
    val closed = CompletableDeferred<Unit>()
    override suspend fun read(stderr: Boolean, buffer: ByteArray): Int {
        val bytes = (if (stderr) this.stderr else stdout).receiveCatching().getOrNull() ?: return -1
        bytes.copyInto(buffer)
        return bytes.size
    }
    override suspend fun write(bytes: ByteArray) {
        input.complete(bytes)
        consumed.await()
    }
    override suspend fun eof() { ended.complete(Unit) }
    override suspend fun exitCode(): Int = exit.await()
    override suspend fun close() { closed.complete(Unit) }
}

private class BridgeFixture : ExecHostChannel {
    val book = BookFixture()
    val host = fixtureHost.copy(pin = fixturePin)
    val saved = MutableStateFlow(emptyMap<String, SavedExecProfile>())
    val updates = Channel<ExecHostUpdate>(Channel.UNLIMITED)
    val commands = Channel<Pair<String, FixtureCommand>>(Channel.UNLIMITED)
    val received = Channel<JsonObject>(Channel.UNLIMITED)
    val emitted = Channel<JsonObject>(Channel.UNLIMITED)
    var pin = fixturePin
    var logins = 0
    var retired = 0
    override val active = true
    override suspend fun receive(): JsonObject = received.receive()
    override fun send(frame: JsonObject) { check(emitted.trySend(frame).isSuccess) }
    fun peer() = object : SshExecTransport {
        override var connected = false
        override suspend fun authenticate(host: SshHost, secrets: SshSecrets, verify: suspend (HostPin) -> Unit) {
            logins++
            verify(pin)
            check(secrets.password == fixturePassword.password)
            connected = true
        }
        override suspend fun execute(command: String): SshCommand =
            FixtureCommand().also { commands.send(command to it) }
        override fun close() { retired++; connected = false }
    }

    suspend fun engine(frame: String) { received.send(Json.parseToJsonElement(frame).jsonObject) }
    suspend fun next(kind: String): JsonObject = emitted.receive().also {
        assertEquals(kind, it.getValue("type").jsonPrimitive.content)
    }

    suspend fun open(id: String = "one", hostId: String = host.id) {
        engine("""{"type":"open","hostId":"$hostId","id":"$id","command":"fixture bytes"}""")
    }

    suspend fun run(
        trusted: Boolean = true, timeout: Long = 3_000L,
        test: suspend BridgeFixture.(Deferred<Throwable?>) -> Unit,
    ) = coroutineScope {
        book.book.save(null, if (trusted) host else fixtureHost, fixturePassword)
        saved.value = book.book.execProfiles().first()
        val running = async {
            runCatching {
                ExecHostBridge(this@BridgeFixture, saved, { updates.trySend(it) }, ::peer, timeout).run()
            }.exceptionOrNull()
        }
        try {
            engine("""{"type":"ready","v":1}""")
            val published = next("hosts").getValue("hosts").jsonArray.single().jsonObject
            assertEquals(setOf("id", "name", "host", "port", "user", "hostKeyType", "hostKeyFingerprint"), published.keys)
            assertFalse(published.toString().contains(fixturePassword.password))
            val initial = updates.receive()
            assertEquals(1, initial.count)
            assertTrue(initial.rosterChanged)
            test(running)
        } finally { running.cancelAndJoin() }
    }
}

class ExecHostBridgeTest {
    @Test(timeout = 10_000) fun metadataNeverOpensUnpinnedOrUnknownHosts(): Unit = runBlocking {
        BridgeFixture().run(trusted = false) {
            book.vault.rejectRead = "remote.ssh.ssh-test.password"
            open()
            assertEquals("EXEC_HOST_SSH_HOST_KEY_UNTRUSTED", next("error")["code"]?.jsonPrimitive?.content)
            open("two", "absent")
            assertEquals("EXEC_HOST_SSH_HOST_REMOVED", next("error")["code"]?.jsonPrimitive?.content)
            assertEquals(0, logins)
        }
    }

    @Test(timeout = 10_000) fun changedKeysAndUnreadableCredentialsNeverReachACommand(): Unit = runBlocking {
        BridgeFixture().run {
            pin = pin.copy(fingerprint = "changed")
            open()
            assertEquals("EXEC_HOST_SSH_HOST_KEY_CHANGED", next("error")["code"]?.jsonPrimitive?.content)
            book.vault.rejectRead = "remote.ssh.ssh-test.password"
            open("two")
            val error = next("error")
            assertFalse(error.toString().contains("ciphertext"))
            assertEquals("EXEC_HOST_SSH_CONNECT_FAILED", error["code"]?.jsonPrimitive?.content)
            assertTrue(commands.tryReceive().isFailure)
        }
    }

    @Test(timeout = 10_000) fun outputWaitsForBothAcksInputWaitsForConsumptionAndTheLoginIsReused(): Unit = runBlocking {
        BridgeFixture().run {
            open()
            next("opened")
            val (text, command) = commands.receive()
            assertEquals("fixture bytes", text)
            engine("""{"type":"stdin","id":"one","seq":0,"data":"AP8="}""")
            assertArrayEquals(byteArrayOf(0, -1), command.input.await())
            assertTrue(emitted.tryReceive().isFailure)
            command.consumed.complete(Unit)
            assertEquals("stdin", next("ack")["stream"]?.jsonPrimitive?.content)
            engine("""{"type":"eof","id":"one"}""")
            command.ended.await()
            val bytes = ByteArray(32768) { it.toByte() }
            command.stdout.send(bytes)
            command.stdout.close()
            assertArrayEquals(bytes, Base64.getDecoder().decode(next("stdout").getValue("data").jsonPrimitive.content))
            command.stderr.send(byteArrayOf(1))
            command.stderr.close()
            command.exit.complete(7)
            next("stderr")
            engine("""{"type":"ack","id":"one","stream":"stderr","seq":0}""")
            engine("""{"type":"status","hostId":"ssh-test","phase":"ready"}""")
            val phase = updates.receive()
            assertEquals("ready", phase.phases[host.id])
            assertFalse(phase.rosterChanged)
            assertTrue(emitted.tryReceive().isFailure)
            engine("""{"type":"ack","id":"one","stream":"stdout","seq":0}""")
            assertEquals(7, next("exit").getValue("code").jsonPrimitive.int)
            command.closed.await()
            open("two")
            next("opened")
            assertEquals(1, logins)
            engine("""{"type":"cancel","id":"two"}""")
            assertEquals("EXEC_HOST_SSH_CHANNEL_CLOSED", next("error")["code"]?.jsonPrimitive?.content)
            commands.receive().second.closed.await()
        }
    }

    @Test(timeout = 10_000) fun renamingKeepsTheLoginButCredentialChangesRetireEveryOldRequest(): Unit = runBlocking {
        BridgeFixture().run { running ->
            open()
            next("opened")
            val command = commands.receive().second
            val renamed = host.copy(name = "Home")
            book.book.save(host, renamed, fixturePassword)
            saved.value = book.book.execProfiles().first()
            assertTrue(next("hosts").toString().contains("Home"))
            assertFalse(command.closed.isCompleted)
            book.book.save(renamed, renamed, SshSecrets(password = "rotated"))
            saved.value = book.book.execProfiles().first()
            command.closed.await()
            assertNotNull(running.await())
            assertEquals(1, retired)
            assertTrue(emitted.tryReceive().isFailure)
        }
    }

    @Test(timeout = 10_000) fun wrongInputSequenceEndsTheGenerationWithoutReplaying(): Unit = runBlocking {
        BridgeFixture().run { running ->
            open()
            next("opened")
            val command = commands.receive().second
            engine("""{"type":"stdin","id":"one","seq":1,"data":"AQ=="}""")
            assertNotNull(running.await())
            command.closed.await()
            assertFalse(command.input.isCompleted)
            assertEquals(1, logins)
        }
    }

    @Test(timeout = 10_000) fun outputWithoutAcknowledgmentFailsInsteadOfReportingSuccess(): Unit = runBlocking {
        BridgeFixture().run(timeout = 500L) {
            open()
            next("opened")
            val command = commands.receive().second
            command.stdout.send(byteArrayOf(1))
            next("stdout")
            assertEquals("EXEC_HOST_SSH_CHANNEL_CLOSED", next("error")["code"]?.jsonPrimitive?.content)
            command.closed.await()
        }
    }
}
