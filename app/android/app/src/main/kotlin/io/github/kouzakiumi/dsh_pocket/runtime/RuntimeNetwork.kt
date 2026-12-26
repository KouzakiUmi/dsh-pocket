package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.core.platform.background.NetworkAccess
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController.Phase
import java.net.InetAddress
import java.util.concurrent.Executor

/** One per controller. The foreground service and the engine can each outlive the other. */
internal class RuntimeNetwork(
    private val postToService: ((ServiceWatch) -> Unit) -> Unit,
    private val phase: () -> Phase,
    private val currentRun: () -> Int?,
    private val worker: Executor,
    private val writeDns: (List<String>) -> Unit,
    private val log: (String) -> Unit,
    private val emitStatus: () -> Unit,
) {
    private val access = NetworkAccess()

    fun setRun(generation: Int?) {
        // Revoke immediately. Reconcile the latest run and service when the main looper catches up.
        if (access.setRun(generation)) postToService { it.sync(this) }
    }

    fun addStatus(status: MutableMap<String, Any?>, runtimePhase: Phase, generation: Int, attached: Boolean) {
        val snapshot = access.snapshot().takeIf {
            runtimePhase == Phase.RUNNING && attached && it.runId == generation && currentRun() == generation
        }
        status["networkRunId"] = snapshot?.runId
        status["networkBlocked"] = snapshot?.isBlocked == true
        status["networkBlockedAt"] = snapshot?.blockedAt
    }

    /** Captured by a single Android callback, including events delivered during registration. */
    inner class Callback(private val watch: NetworkAccess.Watch) {
        val isCurrent: Boolean get() = access.isCurrent(watch)

        fun onBlocked(blocked: Boolean, inForeground: Boolean, now: Long = System.currentTimeMillis()) {
            val line = access.onBlocked(watch, blocked, inForeground, now) ?: return
            log(line)
            emitStatus()
        }

        fun onDnsChanged(addresses: List<InetAddress>) {
            val generation = currentRun() ?: return
            if (!isCurrent) return
            val servers = GuestSetup.pickDns(addresses)
            worker.execute {
                val state = phase()
                if (state != Phase.STARTING && state != Phase.RUNNING) return@execute
                // A queued update may outlive its registration even within the same engine run.
                // Startup writes resolv.conf on this same serial worker.
                if (currentRun() == generation && isCurrent) writeDns(servers)
            }
        }

        fun retire() {
            if (access.reset(watch)) emitStatus()
        }
    }

    private fun startCallback(): Callback? {
        val watch = access.startWatch() ?: return null
        // A replacement service may have retired the old watch before its onDestroy arrives.
        if (phase() == Phase.RUNNING) emitStatus()
        return Callback(watch)
    }

    /** One per service, main looper only. A successful registration supplies its own cleanup. */
    class ServiceWatch(private val register: (Callback) -> () -> Unit) {
        private var callback: Callback? = null
        private var unregister: (() -> Unit)? = null

        fun sync(network: RuntimeNetwork) {
            if (callback?.isCurrent == true) return
            close()
            val next = network.startCallback() ?: return
            unregister = runCatching { register(next) }.getOrElse {
                next.retire()
                return
            }
            callback = next
        }

        fun close() {
            callback?.retire()
            callback = null
            unregister?.let { runCatching(it) }
            unregister = null
        }
    }
}
