package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSessionSnapshotStoreTest {
    @Test fun staleOrMissingRejectionCannotInvalidateAnotherBackendOrItsPendingProbe() {
        val catalog = AgentSessionCatalog("host", { null }, { _, _ -> true }, Dispatchers.Unconfined)
        val first = AgentBackendInfo("claude", "Claude", false, true, catalogScope = "one")
        val other = first.copy(id = "codex")
        catalog.confirm(listOf(first, other), catalog.beginProbe())
        val old = checkNotNull(catalog[first.id])
        val retained = checkNotNull(catalog[other.id])
        val rows = listOf(first.copy(catalogScope = "two"), other)
        catalog.confirm(rows, catalog.beginProbe())
        val revision = catalog.revision
        val pending = catalog.beginProbe()
        catalog.reject("missing", null)
        catalog.reject(first.id, old)
        assertEquals(revision, catalog.revision)
        assertNotNull(catalog.confirm(rows, pending))
        catalog.reject(first.id, catalog[first.id])
        assertNull(catalog[first.id])
        catalog.confirm(listOf(other.copy(unchecked = true, installed = false)), catalog.beginProbe())
        assertEquals(other, retained.backend)
        assertTrue(retained.active && retained === catalog[other.id])
    }

    @Test fun livePollWithoutScopesKeepsOnlyListedBackendsAndRetiresAMissingGrant() {
        val catalog = AgentSessionCatalog("host", { null }, { _, _ -> true }, Dispatchers.Unconfined)
        val row = AgentBackendInfo("acp:agy", "Antigravity", false, true)
        val active = AgentLiveSession("acp:agy/past", "acp:agy", "past", "/work", "running", viaGateway = false)
        catalog.confirm(listOf(row), catalog.beginProbe())
        val store = checkNotNull(catalog[row.id])
        // only:[] skips detection but still lists registered backends, including unchecked ones.
        val unchecked = row.copy(installed = false, unchecked = true)
        val slow = catalog.beginProbe()
        catalog.confirm(listOf(unchecked), catalog.beginProbe(), listOf(active))
        catalog.confirm(listOf(row), slow)
        assertTrue(catalog[row.id] === store)
        assertEquals(row, store.backend)
        assertEquals(listOf(active), store.live)
        val pending = catalog.beginProbe()
        catalog.confirm(emptyList(), catalog.beginProbe(), listOf(active))
        assertTrue(!store.active)
        assertTrue(store.live.isEmpty())
        catalog.confirm(listOf(row), pending, listOf(active))
        assertNull(catalog[row.id])
    }

    @Test fun probesKeepTheNewestRosterAcrossColdStartAndASecondVisitInEitherCompletionOrder() {
        val checked = AgentBackendInfo("claude", "Claude", false, true, catalogScope = "a", canDelete = true)
        val fast = checked.copy(installed = false, unchecked = true, canDelete = false)
        val old = AgentLiveSession("claude/s1", "claude", "s1", "/w", "idle", instanceId = "i", catalogScope = "a")
        val active = old.copy(status = "running", instanceId = "j")
        for (quickFirst in listOf(true, false)) {
            val directory = AgentSessionCatalog("host", { null }, { _, _ -> true }, Dispatchers.Unconfined)
            val fullRead = directory.beginProbe()
            val quickRead = directory.beginProbe()
            fun full() = directory.confirm(listOf(checked), fullRead, listOf(old))
            fun quick() = directory.confirm(listOf(fast), quickRead, listOf(active))
            if (quickFirst) { quick(); full() } else { full(); quick() }
            val current = checkNotNull(directory["claude"])
            assertEquals(checked.copy(canDelete = false), current.backend)
            assertEquals(listOf(active), current.live)
            val stale = directory.beginProbe()
            val fresh = directory.beginProbe()
            directory.confirm(listOf(checked), fresh, emptyList())
            val accepted = directory.confirm(listOf(checked), stale, listOf(old))
            assertTrue(accepted?.live?.isEmpty() == true)
            assertTrue(current === directory["claude"] && current.live.isEmpty())
            directory.refuseProbe(stale)
            assertTrue(current.active)
        }
    }

    @Test fun aNewScopeCanReplaceTheFirstReplyButARejectedReadCannotAuthorizeOutstandingProbes() {
        val directory = AgentSessionCatalog("host", { null }, { _, _ -> true }, Dispatchers.Unconfined)
        val backend = AgentBackendInfo("claude", "Claude", false, true, catalogScope = "a")
        val first = directory.beginProbe()
        val later = directory.beginProbe()
        directory.confirm(listOf(backend), first)
        val prior = checkNotNull(directory["claude"])
        directory.confirm(listOf(backend.copy(catalogScope = "b")), later)
        assertTrue(!prior.active)
        assertEquals("b", directory["claude"]?.catalogScope)
        val delayed = directory.beginProbe()
        val denied = directory.beginProbe()
        directory.refuseProbe(denied)
        assertNull(directory.confirm(listOf(backend), delayed))
        assertNull(directory["claude"])
        assertNull(directory.latest)
        directory.confirm(listOf(backend), directory.beginProbe())
        assertEquals("a", directory["claude"]?.catalogScope)
    }

    @Test fun aRetainedProcessDoesNotBecomeCurrentWhenTheNextAccountReusesItsSessionId() {
        val directory = AgentSessionCatalog("host", { null }, { _, _ -> true }, Dispatchers.Unconfined)
        val backend = AgentBackendInfo("claude", "Claude", false, true, catalogScope = "official", canDelete = true)
        val running = AgentLiveSession.fromJson(kotlinx.serialization.json.Json.parseToJsonElement(
            """{"key":"claude/s1","backendId":"claude","sessionId":"s1","cwd":"/work","status":"running",
                "instanceId":"i","title":"Private","catalogScope":"official"}"""))
        directory.confirm(listOf(backend), directory.beginProbe(), listOf(running))
        val official = checkNotNull(directory["claude"])
        assertEquals("official", running.catalogScope)
        assertTrue(official.accepts(running))
        directory.confirm(listOf(backend.copy(unchecked = true, installed = false)), directory.beginProbe(), listOf(running))
        assertEquals(backend, official.backend)
        val before = directory.beginProbe()
        val api = backend.copy(catalogScope = "api", canDelete = false)
        val resumed = running.copy(catalogScope = "api", title = "Work", instanceId = "j")
        directory.confirm(listOf(api), before, listOf(running, resumed))
        directory.confirm(listOf(backend), before, listOf(running))
        val current = checkNotNull(directory["claude"])
        assertEquals(api, current.backend)
        assertEquals(listOf(resumed), current.live)
        assertTrue(!current.accepts(running) && !official.active && official.live.isEmpty())
        directory.reject("claude", current)
        assertNull(current.backend)
        assertTrue(current.live.isEmpty() && !current.accepts(resumed))
    }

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
        first.confirm(listOf(row("a")), first.beginProbe())
        val active = checkNotNull(first["claude"])
        assertNull(active.load("claude", null))
        active.save("claude", null, rows)
        first.confirm(listOf(row("a")), first.beginProbe())
        assertTrue(active === first["claude"])
        assertEquals(rows, active.peek("claude", null))
        val second = login()
        second.confirm(listOf(row("a")), second.beginProbe())
        val sameScope = checkNotNull(second["claude"])
        assertNull(sameScope.peek("claude", null))
        assertEquals(rows, sameScope.load("claude", null))
        val before = second.beginProbe()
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
        second.confirm(listOf(row("b")), second.beginProbe())
        assertNull(second["claude"]?.load("claude", null))
        second.retire()
        second.confirm(listOf(row("a")), second.beginProbe())
        assertNull(second["claude"])
    }

    @Test fun oldHostsOnlyReuseMemoryUntilTheGrantOrRouteIsReplaced(): Unit = runBlocking {
        var diskCalls = 0
        fun login() = AgentSessionCatalog("phone", { diskCalls++; null }, { _, _ -> diskCalls++; true }, Dispatchers.Unconfined)
        val backend = AgentBackendInfo("codex", "Codex", false, true)
        val first = login()
        first.confirm(listOf(backend), first.beginProbe())
        val rows = listOf(AgentSessionSummary("same", "Saved", "/work"))
        val store = checkNotNull(first["codex"])
        store.save("codex", null, rows)
        first.confirm(listOf(backend.copy(unchecked = true)), first.beginProbe())
        assertEquals(rows, first["codex"]?.load("codex", null))
        val second = login()
        second.confirm(listOf(backend), second.beginProbe())
        assertNull(second["codex"]?.load("codex", null))
        val key = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive("work"))
        }
        val kept = AgentLiveSession("codex/same", "codex", "same", "/work", "running", viaGateway = false)
        val current = kept.copy(activeChannel = key, viaGateway = true, instanceId = "another")
        first.confirm(listOf(backend.copy(activeChannel = key)), first.beginProbe(), listOf(kept, current))
        assertEquals(listOf(current), first["codex"]?.live)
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
