package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSessionSnapshotStoreTest {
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
