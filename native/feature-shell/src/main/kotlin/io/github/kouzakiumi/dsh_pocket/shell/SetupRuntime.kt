package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** The model, not an individual step, owns the one install/start attempt. A rotation,
 * appearance change or permissions intent must not cancel it or initiate a second install. */
internal class SetupRuntime(private val host: ManagedEngineHost, private val scope: CoroutineScope) {
    var report by mutableStateOf<EngineReport?>(null)
        private set
    private var setupFailed by mutableStateOf(false)
    private var observationFailed by mutableStateOf(false)
    val failed get() = setupFailed || observationFailed
    var active by mutableStateOf(false)
        private set
    private var attempted = false
    private var generation = 0L

    /** A report from the retiring process cannot authorize the next sign-in. */
    fun retireReport() {
        generation++
        report = null
        setupFailed = false
        observationFailed = false
    }

    suspend fun watch() {
        val refresh = Channel<Unit>(Channel.CONFLATED)
        val stop = host.observe { refresh.trySend(Unit) }
        try {
            refresh.trySend(Unit)
            var initial = true
            for (ignored in refresh) {
                val ticket = generation
                val next = try {
                    withContext(Dispatchers.IO) { if (initial) host.readAtLaunch() else host.read() }
                } catch (c: CancellationException) { throw c }
                catch (_: Exception) {
                    if (ticket == generation && !active) {
                        observationFailed = true
                        report = null
                    }
                    continue
                }
                initial = false
                if (ticket == generation) {
                    report = next
                    observationFailed = false
                }
            }
        } finally {
            stop()
            refresh.close()
        }
    }

    fun resumeSetup(
        current: EngineReport, page: LaunchPage, choosing: Boolean, beside: Boolean, declined: Boolean,
        autoStart: Boolean,
    ) {
        if (declined || current.maintenance || current.rootProgress != null || current.phase == "installing") return
        if (!beside && (page != LaunchPage.Runtime || choosing)) return
        // A persisted safe profile describes the next start. A bundled upgrade must still
        // finish unpacking before either manual start option can be reached.
        ensure(start = !current.safe && (beside || autoStart))
    }

    fun ensure(
        retry: Boolean = false, start: Boolean = true, release: EngineReport? = null, recheck: EngineReport? = null,
    ) {
        if (active || (attempted && !retry)) return
        attempted = true
        active = true
        setupFailed = false
        observationFailed = false
        generation++
        scope.launch {
            try {
                if (recheck != null) {
                    val checked = withContext(Dispatchers.IO) {
                        check(release == null && EngineAction.RECHECK in recheck.actions() && host.read() == recheck)
                        host.perform(EngineAction.RECHECK, recheck)
                        host.read()
                    }
                    report = checked
                    setupFailed = checked.rootProgress != null || !checked.finishedSetup
                    // Keep attempted true. A subsequent resumeAfterInstall() cannot launch on a review receipt.
                    return@launch
                }
                var current = withContext(Dispatchers.IO) {
                    if (release == null) host.read() else (host as RootMaintenanceHost).leaveMaintenance(release)
                }
                report = current
                if (release != null && !start) {
                    // An exit-only choice must never install or launch anything. A pending
                    // upgrade retains its explicit retry action.
                    setupFailed = current.phase == "error" || EngineAction.INSTALL in current.actions()
                    return@launch
                }
                if (EngineAction.INSTALL in current.actions()) {
                    current = withContext(Dispatchers.IO) {
                        host.perform(EngineAction.INSTALL, current)
                        host.read()
                    }
                    report = current
                }
                if (start && (current.phase == "installed" || release != null) && (!current.safe || release != null) &&
                    EngineAction.START in current.actions()) {
                    current = withContext(Dispatchers.IO) {
                        host.perform(EngineAction.START, current)
                        host.read()
                    }
                    report = current
                }
                if (current.phase == "installing") attempted = false
                setupFailed = current.maintenance || current.phase in setOf("error", "notInstalled")
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) {
                // Another lifecycle owner may have started this exact engine in the meantime.
                val live = withContext(Dispatchers.IO) { runCatching { host.read() }.getOrNull() }
                report = live
                setupFailed = live == null || live.phase !in setOf("starting", "running", "installing")
            } finally {
                generation++
                active = false
            }
        }
    }

    fun resumeAfterInstall() {
        if (report?.phase == "installed" && !active && !failed && !attempted) ensure()
    }
}

internal data class SetupFootprint(val memory: Long?, val free: Long?, val unpacked: Long?) {
    private val required = unpacked?.let { (it * 115 + 99) / 100 }
    val lowStorage = required != null && free != null && free < required
    val lowMemory = memory != null && memory < 5120
    val roundedRequired = required?.let { (it + 49) / 50 * 50 }
    val roundedSize = unpacked?.let { (it + 25) / 50 * 50 }
    val suggestRemote = lowMemory || lowStorage

    companion object {
        fun from(info: Map<String, Any?>): SetupFootprint {
            fun read(section: String, key: String) = ((info[section] as? Map<*, *>)?.get(key) as? Number)?.toLong()
            return SetupFootprint(read("device", "memoryMb"), read("device", "freeStorageMb"),
                read("manifest", "uncompressedBytes")?.takeIf { it > 0 }?.let { (it + 524288) / 1048576 })
        }
    }
}

internal val EngineReport.finishedSetup: Boolean
    get() = !maintenance && rootProgress == null && installed != null && installed == bundled &&
        phase in setOf("installed", "starting", "running")

internal fun setupStepIndex(page: LaunchPage, beside: Boolean, choosing: Boolean): Int = when {
    page == LaunchPage.Runtime && choosing -> 1
    !beside -> 0
    page == LaunchPage.Slim -> 2
    page == LaunchPage.Appearance -> 3
    page == LaunchPage.Access -> 4
    page == LaunchPage.Key -> 5
    else -> 0
}
