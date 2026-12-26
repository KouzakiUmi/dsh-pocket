package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController.Phase
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.Executor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Drive the controller's network path with deterministic main/worker queues and a fake Android registrar. */
class RuntimeNetworkRestartTest {
    @get:Rule val rootfs = TemporaryFolder()
    private val resolver get() = File(rootfs.root, "etc/resolv.conf")
    private val main = ArrayDeque<(RuntimeNetwork.ServiceWatch) -> Unit>()
    private val worker = ArrayDeque<Runnable>()
    private val registered = mutableListOf<RuntimeNetwork.Callback>()
    private val unregistered = mutableListOf<RuntimeNetwork.Callback>()
    private val service = RuntimeNetwork.ServiceWatch(::register)
    private val logs = mutableListOf<String>()
    private val events = mutableListOf<Map<String, Any?>>()
    private var generation = 7
    private var phase = Phase.STARTING

    private val network = RuntimeNetwork(
        postToService = { main.addLast(it) },
        phase = { phase },
        currentRun = { generation },
        worker = Executor { worker.addLast(it) },
        writeDns = { servers ->
            val report = GuestSetup.writeResolvConf(rootfs.root, servers) { from, to ->
                Files.move(File(from).toPath(), File(to).toPath(), REPLACE_EXISTING)
            }
            assertEquals(DnsConfigOutcome.WRITTEN, report.outcome)
        },
        log = { logs.add(it) },
        emitStatus = ::emitStatus,
    )

    private fun register(callback: RuntimeNetwork.Callback): () -> Unit {
        registered.add(callback)
        return { unregistered.add(callback) }
    }

    private fun refreshService() {
        while (main.isNotEmpty()) main.removeFirst()(service)
    }

    private fun drainWorker() {
        while (worker.isNotEmpty()) worker.removeFirst().run()
    }

    private fun RuntimeNetwork.Callback.dns(last: Byte) {
        onDnsChanged(listOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, last))))
    }

    private fun status(run: Int = generation, attached: Boolean = phase == Phase.RUNNING) =
        mutableMapOf<String, Any?>("phase" to phase.wire).apply {
            network.addStatus(this, phase, run, attached)
        }

    private fun emitStatus() {
        events.add(runtimeStatusEvent(status()))
    }

    private fun start(): RuntimeNetwork.Callback {
        network.setRun(generation)
        refreshService()
        phase = Phase.RUNNING
        emitStatus()
        return registered.single()
    }

    @Test fun automaticRestartReplacesTheWatchWithoutAnotherServiceStart() {
        val old = start()
        old.onBlocked(true, false, 1_700_000_000_123L)
        old.dns(1)
        assertEquals(1, worker.size)

        // onExit revokes the old callback before the main looper can unregister it.
        network.setRun(null)
        phase = Phase.STARTING
        emitStatus()
        old.onBlocked(false, true)
        refreshService()
        assertEquals(listOf(old), unregistered)

        // The delayed startProcess reuses the same service, with no ACTION_START.
        network.setRun(++generation)
        emitStatus()
        refreshService()
        assertEquals(2, registered.size)
        val current = registered.last()
        assertNotSame(old, current)
        drainWorker()
        assertFalse(resolver.exists())
        current.dns(3)
        drainWorker()
        val startupDns = resolver.readText()
        assertTrue(startupDns.contains("nameserver 10.0.0.3\n"))
        phase = Phase.RUNNING
        emitStatus()

        old.onBlocked(true, false)
        old.dns(2)
        drainWorker()
        assertEquals(startupDns, resolver.readText())
        current.onBlocked(true, false, 1_700_000_010_123L)
        current.dns(5)
        drainWorker()
        val runningDns = resolver.readText()
        assertTrue(runningDns.contains("nameserver 10.0.0.5\n"))
        old.onBlocked(false, true)
        old.dns(4)
        drainWorker()
        assertEquals(runningDns, resolver.readText())
        current.onBlocked(false, true)
        assertEquals(3, logs.size)
        assertFlutterFrames()

        service.close()
        service.close()
        assertEquals(listOf(old, current), unregistered)
    }

    /** Flutter replays these exact status fields through its StandardMethodCodec and RuntimeBridge. */
    private fun assertFlutterFrames() {
        val frames = JSONArray(checkNotNull(javaClass.getResource("/runtime_network_restart.json")).readText())
        assertEquals(frames.length(), events.size)
        for (index in events.indices) {
            val frame = frames.getJSONObject(index)
            val fields = frame.getJSONObject("status")
            val expected = fields.keys().asSequence().associateWith { key ->
                fields.get(key).takeUnless { it === JSONObject.NULL }
            }
            assertEquals("frame $index", mapOf("type" to frame.getString("type"), "status" to expected), events[index])
        }
    }

    @Test fun delayedStopRefreshAndRepeatedStartsRegisterTheLatestRunOnce() {
        val old = start()
        network.setRun(null)
        network.setRun(++generation)
        network.setRun(generation)
        old.onBlocked(true, false)
        assertFalse(old.isCurrent)
        assertTrue(logs.isEmpty())
        refreshService()
        service.sync(network)
        assertEquals(listOf(old), unregistered)
        assertEquals(2, registered.size)
        // When the new engine is already ready, registration republishes its clean status once.
        assertEquals(listOf(runtimeStatusEvent(status())), events.drop(1))
        val current = registered.last()
        current.onBlocked(true, false, 123L)
        service.sync(network)
        assertEquals(2, registered.size)
        assertEquals(123L, status()["networkBlockedAt"])
        assertNull(status(run = generation - 1)["networkRunId"])
        assertNull(status(attached = false)["networkBlockedAt"])
    }

    @Test fun lateServiceDestructionAndQueuedDnsCannotAffectAReplacementInTheSameRun() {
        val old = start()
        old.onBlocked(true, false, 123L)
        old.dns(1)
        val replacement = RuntimeNetwork.ServiceWatch(::register)
        replacement.sync(network)
        val current = registered.last()
        assertNotSame(old, current)
        assertNull(status()["networkBlockedAt"])
        current.onBlocked(true, false, 456L)
        drainWorker()
        assertFalse(resolver.exists())
        service.close()
        assertTrue(current.isCurrent)
        assertEquals(456L, status()["networkBlockedAt"])
        replacement.close()
        assertNull(status()["networkBlockedAt"])
        assertEquals(listOf(old, current), unregistered)
    }

    @Test fun failedRegistrationRetiresSynchronousCallbacksAndAllowsRetry() {
        var reject = true
        val retrying = RuntimeNetwork.ServiceWatch { callback ->
            if (reject) {
                callback.onBlocked(true, false, 123L)
                callback.dns(1)
                error("registration refused")
            }
            register(callback)
        }
        network.setRun(generation)
        phase = Phase.RUNNING
        main.removeFirst()(retrying)
        assertEquals(1, logs.size)
        assertNull(status()["networkBlockedAt"])
        drainWorker()
        assertFalse(resolver.exists())
        reject = false
        retrying.sync(network)
        registered.single().onBlocked(true, false, 456L)
        assertEquals(456L, status()["networkBlockedAt"])
    }
}
