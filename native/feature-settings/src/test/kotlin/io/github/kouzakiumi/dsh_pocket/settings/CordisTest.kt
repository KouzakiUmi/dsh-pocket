package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class CordisTest {
    private val upgrade = """{
        "agentId":"owner","pluginId":"clock","currentPackageId":"v1","nextPackageId":"v2",
        "packages":[{"packageId":"v1","name":"Clock"},
            {"packageId":"v2","name":" Clock 2 ","purpose":" Zones ","hasHostHalf":true,"hasClientHalf":true}],
        "activeRun":{"pluginRunId":"old-run","packageId":"v1"},
        "latestRun":{"pluginRunId":"new-run","packageId":"v2","status":"failed",
            "error":{"phase":"client-render","message":"fixture","stack":"omitted"}}
    }"""
    private fun parse(raw: String) = requireNotNull(CordisPlugin.parse(Json.parseToJsonElement(raw).jsonObject))

    @Test fun shownVersionFailureAndActiveRunAreIndependent() {
        val row = parse(upgrade)
        assertEquals(CordisStatus.Failed, row.status)
        assertEquals(CordisFailure("client-render", "fixture"), row.failure)
        assertTrue(row.running)
        assertEquals("old-run", row.run)
        assertEquals("Clock 2", row.name)
        assertEquals(CordisPackage("v2", "Clock 2", "Zones", true, true), row.shown)
        val restored = parse(upgrade.replace("nextPackageId", "ignored"))
        assertEquals(CordisStatus.Running, restored.status)
        assertEquals("Clock", restored.name)
        assertNull(restored.failure)
        assertEquals(CordisStatus.Pending, parse(upgrade.replace("failed", "awaiting-approval")).status)
        assertEquals(CordisStatus.Starting, parse(upgrade.replace("activeRun", "ignored")
            .replace("failed", "starting-host")).status)
    }

    @Test fun stableApprovalOrderIsScopedToEachGroup() {
        val mine = parse(upgrade)
        val other = parse(upgrade.replace("owner", "elsewhere"))
        val pending = parse(upgrade.replace("clock", "pending").replace("failed", "awaiting-approval"))
        val next = parse("""{"agentId":"owner","pluginId":"empty"}""")
        assertEquals("empty", next.name)
        assertEquals(CordisStatus.Idle, next.status)
        val rows = listOf(other, mine, next, pending)
        assertEquals(listOf(listOf(pending, mine, next), listOf(other)), cordisGroups(rows, "owner"))
        assertEquals(listOf(listOf(pending, other, mine, next)), cordisGroups(rows, null))
        assertNull(CordisPlugin.parse(Json.parseToJsonElement("""{"pluginId":"x"}""").jsonObject))
    }

    private class Host(var inventory: String) : DshCarrier {
        override val kind = "fixture"
        var denied: String? = null
        var observed: () -> Unit = {}
        val writes = mutableListOf<Pair<String, JsonObject>>()
        override fun allowsEndpoint(endpoint: String) = endpoint != denied
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected subscription")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            val value = when (endpoint) {
                "dynamicCordisRunner/inventory" -> {
                    observed()
                    inventory
                }
                "dynamicCordisRunner/stopFromPanel" -> {
                    writes += endpoint to args
                    """{"ok":false,"reason":"not-running"}"""
                }
                "dynamicCordisRunner/undefineFromPanel" -> {
                    writes += endpoint to args
                    """{"ok":true}"""
                }
                else -> error(endpoint)
            }
            return DshRpcResult.Ok(Json.parseToJsonElement(value))
        }
    }

    @Test fun inventoryRetriesOnlyWhileTheHostIsLive(): Unit = runBlocking {
        val host = Host("[$upgrade]")
        var reads = 0
        var live = true
        val client = CordisClient(PresetHost(host) { live }, false)
        host.observed = {
            if (++reads != 2) throw DshRemoteException("gateway/not-ready", "cold")
        }
        kotlinx.coroutines.withContext(HostReadDelay { assertEquals(250L, it) }) {
            assertEquals(parse(upgrade), client.inventory().single())
        }
        kotlinx.coroutines.withContext(HostReadDelay { live = false }) {
            assertTrue(runCatching { client.inventory() }.exceptionOrNull() is DshClosedException)
        }
        assertEquals(3, reads)
        assertTrue(host.writes.isEmpty())
    }

    @Test fun panelCallsTargetTheOwningSessionAndPluginEvenWithSharedIds() = runBlocking {
        val other = upgrade.replace("owner", "other")
        val host = Host("[$other,$upgrade]")
        val client = CordisClient(PresetHost(host) { true }, false)
        val row = client.inventory().last()
        assertTrue(client.change(row, CordisAction.Stop) { true })
        assertTrue(client.change(row, CordisAction.Remove) { true })
        val args = Json.parseToJsonElement("""{"agentId":"owner","pluginId":"clock"}""").jsonObject
        assertEquals(listOf(CordisAction.Stop.endpoint to args, CordisAction.Remove.endpoint to args), host.writes)
    }

    @Test fun relayRevocationChangedInventoryAndExpiredDialogNeverWrite() = runBlocking {
        val host = Host("[$upgrade]")
        val source = PresetHost(host) { true }
        val row = parse(upgrade)
        assertFalse(CordisClient(source, true).supported)
        val client = CordisClient(source, false)
        host.denied = "dynamicCordisRunner/inventory"
        assertFalse(client.supported)
        host.denied = CordisAction.Remove.endpoint
        assertFalse(client.change(row, CordisAction.Remove) { true })
        host.denied = null
        host.inventory = host.inventory.replace("old-run", "different-run")
        assertFalse(client.change(row, CordisAction.Stop) { true })
        host.inventory = "[$upgrade,$upgrade]"
        assertTrue(runCatching { client.inventory() }.exceptionOrNull() is DshProtocolException)
        host.inventory = "[$upgrade]"
        var open = true
        host.observed = { open = false }
        assertFalse(client.change(row, CordisAction.Remove) { open })
        host.observed = source::retire
        assertTrue(runCatching { client.change(row, CordisAction.Stop) { true } }.isFailure)
        assertTrue(host.writes.isEmpty())
    }
}
