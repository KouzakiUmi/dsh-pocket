package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentQuotaSnapshotStoreTest {
    @Test fun persistsOnlyReportedQuotasRespectsFreshnessAndPrunesScopes(): Unit = runBlocking {
        AgentQuotaSnapshotStore.clearMemory()
        val prefs = mutableMapOf<String, String>()
        val now = Instant.parse("2026-12-30T10:00:00Z")
        val futureReset = now.plusSeconds(3600)
        val store = AgentQuotaSnapshotStore(
            hostKey = "local.local",
            readPref = { prefs[it] },
            writePref = { k, v -> prefs[k] = v; true },
            io = Dispatchers.Unconfined,
            nowMs = { now.toEpochMilli() },
        )
        val codexQuota = AgentAccountQuota(
            AgentAccountQuota.Status.Reported,
            listOf(
                AgentAccountQuota.Bucket(
                    "codex",
                    listOf(AgentAccountQuota.Window("five_hour", 0.42, futureReset)),
                    balance = "12.5",
                    unlimited = false,
                ),
            ),
        )
        store.save("codex", null, codexQuota, now)
        val mem = store.peek("codex", null)
        assertNotNull(mem)
        assertTrue(mem!!.isFresh(now.plusSeconds(60)))
        assertFalse(mem.isFresh(now.plusSeconds(301)))
        assertFalse(mem.isFresh(futureReset))

        AgentQuotaSnapshotStore.clearMemory()
        assertNull(store.peek("codex", null))
        val disk = store.load("codex", null)
        assertNotNull(disk)
        assertEquals(codexQuota, disk!!.value)
        assertEquals(now, disk.updatedAt)
        assertTrue("agent_quota_v1.local.local.codex" in prefs)

        // Saving a non-Reported status clears the stored snapshot.
        store.save("codex", null, AgentAccountQuota(AgentAccountQuota.Status.Denied), now)
        AgentQuotaSnapshotStore.clearMemory()
        assertNull(store.load("codex", null))

        // Scope pruning keeps the 6 most recently written channel scopes.
        for (idx in 1..7) {
            store.save(
                "codex",
                "ch-$idx",
                AgentAccountQuota(
                    AgentAccountQuota.Status.Reported,
                    listOf(AgentAccountQuota.Bucket("codex", emptyList(), "$idx", false)),
                ),
                now.plusSeconds(idx.toLong()),
            )
        }
        AgentQuotaSnapshotStore.clearMemory()
        assertNull(store.load("codex", "ch-1"))
        assertEquals("7", store.load("codex", "ch-7")?.value?.buckets?.single()?.balance)

        // AGY remainingAmount round-trips without inventing utilization.
        val agyQuota = AgentAccountQuota(
            AgentAccountQuota.Status.Reported,
            listOf(
                AgentAccountQuota.Bucket(
                    "Gemini",
                    listOf(AgentAccountQuota.Window("five_hour", null, futureReset, remainingAmount = 9L)),
                    balance = null,
                    unlimited = false,
                ),
            ),
        )
        store.save("acp:agy", null, agyQuota, now)
        AgentQuotaSnapshotStore.clearMemory()
        val loadedAgy = store.load("acp:agy", null)
        assertEquals(agyQuota, loadedAgy?.value)
    }
}
