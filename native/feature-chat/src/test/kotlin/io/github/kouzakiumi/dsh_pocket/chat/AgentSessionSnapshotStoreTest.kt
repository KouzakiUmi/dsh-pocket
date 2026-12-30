package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSessionSnapshotStoreTest {
    @Test fun snapshotsNeedTheSameConfirmedScopeAndNeverReadLegacyRowsOnAnAuthorizedRoute(): Unit = runBlocking {
        AgentSessionSnapshotStore.clearMemory()
        val prefs = mutableMapOf<String, String>()
        fun login() = AgentSessionCatalog("ssh.host", { prefs[it] }, { k, v -> prefs[k] = v; true }, Dispatchers.Unconfined)
        fun row(scope: String?) = AgentBackendInfo("claude", "Claude", false, true, catalogScope = scope)
        val rows = listOf(AgentSessionSummary("id", "Private", "/work"))
        val legacy = AgentSessionSnapshotStore("ssh.host", { prefs[it] }, { k, v -> prefs[k] = v; true }, Dispatchers.Unconfined)
        legacy.save("claude", null, rows)
        val first = login()
        assertNull(first["claude"])
        first.confirm(listOf(row("a")), first.revision)
        val active = checkNotNull(first["claude"])
        assertNull(active.load("claude", null))
        active.save("claude", null, rows)
        first.confirm(listOf(row("a")), first.revision)
        assertTrue(active === first["claude"])
        assertEquals(rows, active.peek("claude", null))
        val second = login()
        second.confirm(listOf(row("a")), second.revision)
        val sameScope = checkNotNull(second["claude"])
        assertNull(sameScope.peek("claude", null))
        assertEquals(rows, sameScope.load("claude", null))
        val before = second.revision
        second.confirm(listOf(row("b")), before)
        second.confirm(listOf(row("a")), before)
        val changed = checkNotNull(second["claude"])
        assertEquals("b", changed.catalogScope)
        assertNull(changed.load("claude", null))
        assertNull(sameScope.peek("claude", null))
        changed.save("claude", null, rows.map { it.copy(title = "Current") })
        sameScope.save("claude", null, rows)
        AgentSessionSnapshotStore.clearMemory()
        assertEquals("Current", changed.load("claude", null)?.single()?.title)
        second.reject("claude", changed)
        second.confirm(listOf(row("b")), second.revision)
        assertNull(second["claude"]?.load("claude", null))
        second.retire()
        second.confirm(listOf(row("a")), second.revision)
        assertNull(second["claude"])
    }

    @Test fun oldHostsOnlyReuseMemoryUntilTheGrantOrRouteIsReplaced(): Unit = runBlocking {
        var diskCalls = 0
        fun login() = AgentSessionCatalog("phone", { diskCalls++; null }, { _, _ -> diskCalls++; true }, Dispatchers.Unconfined)
        val backend = AgentBackendInfo("codex", "Codex", false, true)
        val first = login()
        first.confirm(listOf(backend), first.revision)
        val rows = listOf(AgentSessionSummary("same", "Saved", "/work"))
        val store = checkNotNull(first["codex"])
        store.save("codex", null, rows)
        first.confirm(listOf(backend.copy(unchecked = true)), first.revision)
        assertEquals(rows, first["codex"]?.load("codex", null))
        val second = login()
        second.confirm(listOf(backend), second.revision)
        assertNull(second["codex"]?.load("codex", null))
        val key = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive("work"))
        }
        first.confirm(listOf(backend.copy(activeChannel = key)), first.revision)
        assertNull(first["codex"]?.load("codex", null))
        assertNull(store.peek("codex", null))
        assertEquals(0, diskCalls)
    }

    @Test fun changesReachEveryFolderButOnlyTheConfirmedHostAndBackend() = runBlocking {
        AgentSessionSnapshotStore.clearMemory()
        val prefs = mutableMapOf<String, String>()
        fun store(host: String) = AgentSessionSnapshotStore(host, { prefs[it] },
            { k, v -> prefs[k] = v; true }, Dispatchers.Unconfined)
        val home = store("phone")
        val remote = store("ssh")
        val rows = listOf(AgentSessionSummary("a", "Old", "/work"), AgentSessionSummary("b", "Kept", "/work"))
        home.save("claude", "/work", rows)
        home.save("claude", null, rows)
        home.save("codex", "/work", rows)
        remote.save("claude", "/work", rows)
        home.change("claude", "a", "Updated")
        assertEquals("Updated", home.peek("claude", "/work")?.first()?.title)
        assertEquals("Updated", home.peek("claude", null)?.first()?.title)
        AgentSessionSnapshotStore.clearMemory()
        assertEquals("Updated", home.load("claude", null)?.first()?.title)
        home.change("claude", "a", null)
        assertEquals(rows.drop(1), home.peek("claude", null))
        AgentSessionSnapshotStore.clearMemory()
        assertEquals(rows.drop(1), home.load("claude", "/work"))
        assertEquals(rows.drop(1), home.load("claude", null))
        assertEquals(rows, home.load("codex", "/work"))
        assertEquals(rows, remote.load("claude", "/work"))
    }

    @Test fun persistsFlutterCompatibleSchemaAndPrunesRowsAndScopes(): Unit = runBlocking {
        AgentSessionSnapshotStore.clearMemory()
        val prefs = mutableMapOf<String, String>()
        var clock = 100L
        val store = AgentSessionSnapshotStore(
            hostKey = "local.local",
            readPref = { prefs[it] },
            writePref = { k, v -> prefs[k] = v; true },
            io = Dispatchers.Unconfined,
            nowMs = { clock++ },
        )
        val rows = (1..120).map { i ->
            AgentSessionSummary("s$i", "Chat $i", "/work/a", Instant.ofEpochMilli(1000L + i), "m1")
        }
        store.save("codex", "/work/a", rows)
        val mem = store.peek("codex", "/work/a")
        assertNotNull(mem)
        assertEquals(120, mem!!.size)
        assertEquals("s120", mem.first().id)

        AgentSessionSnapshotStore.clearMemory()
        assertNull(store.peek("codex", "/work/a"))
        val disk = store.load("codex", "/work/a")!!
        assertEquals(100, disk.size)
        assertEquals("s120", disk.first().id)
        assertTrue("agent_sessions_v1.local.local.codex" in prefs)

        for (idx in 1..7) {
            store.save("codex", "/work/$idx", listOf(AgentSessionSummary("id$idx", "T$idx", "/work/$idx")))
        }
        AgentSessionSnapshotStore.clearMemory()
        assertNull(store.load("codex", "/work/a"))
        assertNotNull(store.load("codex", "/work/7"))
    }
}
