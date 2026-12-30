package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentQuotaSnapshotStoreTest {
    private val token = "a32e169c-a4bb-4133-a9b7-7564ecf94509"
    private fun scope(id: Int = 0, backend: String = "codex", account: String = token) = checkNotNull(
        AgentQuotaScope.from(backend, "3aee4768-d3f7-486e-a15a-00000000000$id", account),
    )

    @Test fun aDelayedDiskReadCannotRestoreARevokedOrSupersededSnapshot(): Unit = runBlocking {
        for (replacement in listOf(null, "8")) {
            AgentQuotaSnapshotStore.clearMemory()
            val prefs = mutableMapOf("agent_quota_v1.local.codex" to """{"":{"at":1}}""")
            val started = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            var delayRead = false
            val store = AgentQuotaSnapshotStore(
                hostKey = "local",
                readPref = { key ->
                    val old = prefs[key]
                    if (delayRead && key.startsWith("agent_quota_v2.")) {
                        delayRead = false
                        started.complete(Unit)
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    old
                },
                writePref = { key, value -> prefs[key] = value; true },
                removePref = { prefs.remove(it) != null },
            )
            fun quota(amount: String) = AgentAccountQuota(AgentAccountQuota.Status.Reported,
                listOf(AgentAccountQuota.Bucket("codex", emptyList(), amount, false)))
            store.save(scope(), quota("4"))
            assertFalse("agent_quota_v1.local.codex" in prefs)
            AgentQuotaSnapshotStore.clearMemory()
            delayRead = true
            val read = async { store.load(scope()) }
            withTimeout(5_000) { started.await() }
            val write = async(start = CoroutineStart.UNDISPATCHED) {
                if (replacement == null) store.clear(scope()) else store.save(scope(), quota(replacement))
            }
            release.countDown()
            assertEquals(replacement, read.await()?.value?.buckets?.single()?.balance)
            write.await()
            assertEquals(replacement, store.peek(scope())?.value?.buckets?.single()?.balance)
            AgentQuotaSnapshotStore.clearMemory()
            assertEquals(replacement, store.load(scope())?.value?.buckets?.single()?.balance)
        }
    }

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
        store.save(scope(), codexQuota, now)
        val mem = store.peek(scope())
        assertNotNull(mem)
        assertTrue(mem!!.isFresh(now.plusSeconds(60)))
        assertFalse(mem.isFresh(now.plusSeconds(301)))
        assertFalse(mem.isFresh(futureReset))

        AgentQuotaSnapshotStore.clearMemory()
        assertNull(store.peek(scope()))
        val disk = store.load(scope())
        assertNotNull(disk)
        assertEquals(codexQuota, disk!!.value)
        assertEquals(now, disk.updatedAt)
        assertTrue("agent_quota_v2.local.local.codex" in prefs)
        assertNull(store.load(scope(1)))
        assertNull(store.load(scope(account = token.replaceFirst('a', 'b'))))
        assertNull(AgentQuotaScope.from("codex", scope().instance, null))
        assertNull(AgentQuotaScope.from("codex", scope().instance, "same channel name"))
        assertNull(AgentQuotaScope.from("codex", null, token))
        val other = AgentQuotaSnapshotStore("other", { prefs[it] }, { k, v -> prefs[k] = v; true })
        assertNull(other.load(scope()))

        // Saving a non-Reported status clears the stored snapshot.
        store.save(scope(), AgentAccountQuota(AgentAccountQuota.Status.Denied), now)
        AgentQuotaSnapshotStore.clearMemory()
        assertNull(store.load(scope()))

        // Scope pruning keeps the 6 most recently written process scopes.
        for (idx in 1..7) {
            store.save(
                scope(idx),
                AgentAccountQuota(
                    AgentAccountQuota.Status.Reported,
                    listOf(AgentAccountQuota.Bucket("codex", emptyList(), "$idx", false)),
                ),
                now.plusSeconds(idx.toLong()),
            )
        }
        AgentQuotaSnapshotStore.clearMemory()
        assertNull(store.load(scope(1)))
        assertEquals("7", store.load(scope(7))?.value?.buckets?.single()?.balance)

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
        store.save(scope(backend = "acp:agy"), agyQuota, now)
        AgentQuotaSnapshotStore.clearMemory()
        val loadedAgy = store.load(scope(backend = "acp:agy"))
        assertEquals(agyQuota, loadedAgy?.value)
    }
}
