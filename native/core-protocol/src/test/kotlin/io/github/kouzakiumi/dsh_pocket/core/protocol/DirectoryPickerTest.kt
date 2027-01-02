package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryPickerTest {
    @Test fun creationIsBoundToTheCurrentListingAndRelayGrantWithASingleName(): Unit = runBlocking {
        val writes = mutableListOf<JsonObject>()
        var allowed = false
        var access = true
        val relay = object : DshCarrier {
            override val kind = "remote-relay"
            override fun allowsEndpoint(endpoint: String) = endpoint == "directoryPicker/list" || access
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                if (endpoint == "directoryPicker/list") return DshRpcResult.Ok(Json.parseToJsonElement(
                    """{"path":"/work","canCreateDirectory":$allowed}""",
                ))
                assertEquals("directoryPicker/createDirectory", endpoint)
                writes += args
                return DshRpcResult.Ok(kotlinx.serialization.json.JsonPrimitive("/work/New project"))
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
        }
        val picker = DirectoryPicker(relay)
        val denied = picker.list()
        assertFalse(picker.canCreate(denied))
        assertTrue(runCatching { picker.create(denied, "bad") }.exceptionOrNull() is DshRemoteException)
        allowed = true
        val old = picker.list()
        val current = picker.list()
        assertFalse(picker.canCreate(old))
        assertFalse(DirectoryPicker(relay).canCreate(current))
        assertTrue(picker.canCreate(current))
        for (invalid in listOf("", ".", "..", "a/b", "a\\b", "x\n")) {
            assertTrue(runCatching { picker.create(current, invalid) }.exceptionOrNull() is IllegalArgumentException)
        }
        access = false
        assertTrue(runCatching { picker.create(current, "New project") }.exceptionOrNull() is DshRemoteException)
        assertTrue(writes.isEmpty())
        access = true
        assertEquals("/work/New project", picker.create(current, "New project"))
        assertEquals(Json.parseToJsonElement("""{"path":"/work","name":"New project"}"""), writes.single())
    }

    private class Host : DshCarrier {
        override val kind = "test"
        var enabled = true
        val requests = mutableListOf<JsonObject>()
        var result: DshRpcResult = DshRpcResult.Ok(null)

        override fun allowsEndpoint(endpoint: String) = enabled && endpoint == "directoryPicker/list"

        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            assertEquals("directoryPicker/list", endpoint)
            requests += args
            return result
        }

        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No directory stream")
    }

    @Test fun homeOmitsPathAndNavigationUsesExactHostPaths(): Unit = runBlocking {
        val host = Host()
        val picker = DirectoryPicker(host)
        host.result = DshRpcResult.Ok(Json.parseToJsonElement("""
            {"path":"/home/u","home":"/home/u","crumbs":[
              {"name":"/","path":"/"},{"name":"home","path":"/home"},{"name":"u","path":"/home/u"}
            ],"entries":[
              {"name":"external","path":"/mnt/My Drive"},
              {"name":"internal","path":"/home/u/internal","hidden":true},
              {"name":"bad","path":"relative"}
            ],"truncated":true}
        """))
        val home = picker.list()
        assertEquals(JsonObject(emptyMap()), host.requests.single())
        assertEquals("/home/u", home.path)
        assertEquals(home.path, home.home)
        assertEquals(listOf("/", "/home", "/home/u"), home.crumbs.map { it.path })
        assertEquals(listOf("external", "internal"), home.entries.map { it.name })
        assertTrue(home.entries.last().hidden)
        assertTrue(home.truncated)
        host.result = DshRpcResult.Ok(Json.parseToJsonElement("""{"path":"/mnt/My Drive"}"""))
        val child = picker.list(home.entries.first().path)
        assertEquals(JsonObject(mapOf("path" to JsonPrimitive("/mnt/My Drive"))), host.requests.last())
        assertEquals(child.path, child.crumbs.single().path)
        assertTrue(child.entries.isEmpty())
        assertFalse(child.truncated)
    }

    @Test fun rejectsRelativeAndControlPathsBeforeDispatchAndOnReadback(): Unit = runBlocking {
        val host = Host()
        val picker = DirectoryPicker(host)
        for (path in listOf("/", "/home/u", "C:/", "d:\\Users\\me")) {
            assertTrue(isAbsoluteHostDirectory(path))
        }
        for (path in listOf("", " ", "relative", "C:relative", "/bad\u0000name", "/bad\nname", "~/user")) {
            assertFalse(isAbsoluteHostDirectory(path))
            assertTrue(runCatching { picker.list(path) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(host.requests.isEmpty())
        for (value in listOf("null", "{}", """{"path":"../relative"}""", """{"path":"/","entries":{}}""")) {
            host.result = DshRpcResult.Ok(Json.parseToJsonElement(value))
            assertTrue(runCatching { picker.list() }.exceptionOrNull() is DshProtocolException)
        }
    }

    @Test fun unsupportedRoutesDoNotDispatchAndAnExplicitRefusalIsNotRetried(): Unit = runBlocking {
        val host = Host()
        val picker = DirectoryPicker(host)
        host.enabled = false
        val denied = runCatching { picker.list() }.exceptionOrNull()
        assertEquals("directory-picker/unavailable", (denied as DshRemoteException).code)
        assertTrue(host.requests.isEmpty())
        host.enabled = true
        val refusal = DshRemoteException("directory-picker/unreadable", "test")
        host.result = DshRpcResult.Error(refusal)
        assertSame(refusal, runCatching { picker.list() }.exceptionOrNull())
        assertEquals(1, host.requests.size)
    }

    @Test fun listRetriesStartupUnavailableErrorFromRpcEnvelope(): Unit = runBlocking {
        var calls = 0
        val host = object : DshCarrier {
            override val kind = "test"
            override fun allowsEndpoint(endpoint: String) = endpoint == "directoryPicker/list"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                return if (++calls == 1) {
                    DshRpcResult.Error(DshRemoteException("gateway/not-ready", "starting"))
                } else {
                    DshRpcResult.Ok(Json.parseToJsonElement("""{"path":"/home/u"}"""))
                }
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No directory stream")
        }
        val level = withContext(HostReadDelay { }) { DirectoryPicker(host).list() }
        assertEquals("/home/u", level.path)
        assertEquals(2, calls)
    }
}
