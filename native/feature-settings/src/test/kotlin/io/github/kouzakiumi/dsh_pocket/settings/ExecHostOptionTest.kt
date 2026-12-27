package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ExecHostOptionTest {
    private val strings = L10n.forTag("zh")
    private class Engine : DshCarrier {
        override val kind = "fixture"
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var denied = ""
        var failure: DshRemoteException? = null
        var after: () -> Unit = {}
        var online = true
        override fun allowsEndpoint(endpoint: String) = endpoint != denied
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected subscription")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            calls.add(endpoint to args)
            after()
            failure?.let { return DshRpcResult.Error(it) }
            val raw = when (endpoint) {
                "execHostOption/state" ->
                    """{"hosts":[{"handle":"ssh-build","displayName":"构建机"}],"selection":null}"""
                "execHostOption/listDirectories" ->
                    """{"path":"/home/me/api","home":"/home/me","root":"/","crumbs":[{"path":"/","name":"/"}],
                    "directories":[{"name":".git","path":"/home/me/api/.git"},
                    {"name":"hidden","path":"/home/me/api/hidden","hidden":true}],"truncated":true}"""
                "execHostOption/setSelection" -> """{"host":"ssh-build","cwd":"/home/me/api"}"""
                "execHostOption/clearSelection" -> "null"
                else -> error(endpoint)
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(raw))
        }
        fun option(writable: Boolean = true) = ExecHostOption(PresetHost(this) { online }, "s") { writable }
    }

    @Test fun homeDirectoryIsOmittedAndOnlyTheCurrentRemoteListingCanBeCommitted(): Unit = runBlocking {
        val engine = Engine()
        val client = engine.option()
        val initial = checkNotNull(client.load())
        val machine = initial.hosts.single()
        assertEquals("这台手机", initial.label(strings, true))
        val home = client.folders(machine, null)
        assertTrue(home.truncated)
        assertTrue(home.entries.all { it.hidden })
        assertEquals("""{"handle":"ssh-build"}""", engine.calls.last().second.toString())
        val here = client.folders(machine, "/home/me/api")
        assertTrue(runCatching { client.save(machine, home) }.isFailure)
        assertTrue(runCatching { client.save(machine.copy(), here) }.isFailure)
        assertEquals("构建机 · api", client.save(machine, here).label(strings, true))
        assertEquals("""{"sessionId":"s","handle":"ssh-build","cwd":"/home/me/api"}""", engine.calls.last().second.toString())
        assertTrue(runCatching { client.save(machine, here) }.isFailure)
        assertNull(client.save(null, null).selection)
        assertEquals("""{"sessionId":"s"}""", engine.calls.last().second.toString())
        assertEquals(5, engine.calls.size)
    }

    @Test fun unsupportedAndReadonlyHostsCannotWriteAndTheOldLoginCannotDeliverAResult(): Unit = runBlocking {
        val engine = Engine()
        engine.denied = "execHostOption/state"
        assertNull(engine.option().load())
        assertTrue(engine.calls.isEmpty())
        engine.denied = ""
        val client = engine.option(false)
        val machine = checkNotNull(client.load()).hosts.single()
        assertTrue(runCatching { client.folders(machine, null) }.isFailure)
        assertTrue(runCatching { client.save(null, null) }.isFailure)
        assertEquals(1, engine.calls.size)
        engine.failure = DshRemoteException("gateway/invocation-unavailable", "", buildJsonObject {
            put("endpoint", "execHostOption/state")
        })
        assertNull(engine.option().load())
        engine.failure = DshRemoteException("execHostOption/refused", "")
        assertTrue(runCatching { client.load() }.exceptionOrNull() === engine.failure)
        engine.failure = null
        engine.after = { engine.online = false }
        assertTrue(runCatching { client.load() }.isFailure)
    }

    @Test fun noCredentialOrServerTextBecomesTheErrorHeadline() {
        fun problem(message: String) = execFailure(strings, DshRemoteException("execHostOption/unavailable", message))
        assertEquals(strings.execHostErrHostKey, problem("Host key verification failed"))
        assertEquals(strings.execHostErrAuth, problem("Permission denied (publickey)"))
        assertEquals(strings.execHostErrNetwork, problem("Network is unreachable"))
        assertEquals(strings.execHostErrPrepare, problem("Could not download tar"))
        assertEquals(strings.execHostErrRefused, execFailure(strings, DshRemoteException("execHostOption/refused", "private")))
    }
}
