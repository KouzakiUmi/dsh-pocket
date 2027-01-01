package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.i18n.AppStrings
import io.github.kouzakiumi.dsh_pocket.R
import android.content.Context
import io.github.kouzakiumi.dsh_pocket.files.saf.RootMaintenanceActiveException
import io.github.kouzakiumi.dsh_pocket.files.saf.SafSharePrefs
import io.github.kouzakiumi.dsh_pocket.performance.PerformancePolicy
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.kouzakiumi.dsh_pocket.phone.PhoneControl
import io.github.kouzakiumi.dsh_pocket.phone.DiagnosticsTool
import org.json.JSONArray
import org.json.JSONObject
import io.github.kouzakiumi.dsh_pocket.phone.skills.PhoneSkillStore
import io.github.kouzakiumi.dsh_pocket.phone.skills.PhoneSkillValidation
import io.github.kouzakiumi.dsh_pocket.phone.skills.PhoneSkillProblem
import io.github.kouzakiumi.dsh_pocket.phone.skills.PhoneSkillRoute
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

internal fun runtimeStatusEvent(status: Map<String, Any?>) = mapOf("type" to "status", "status" to status)

/**
 * Process-wide owner of the local runtime: install state, the DSH process, logs, and the
 * failure detection / safe mode around it.
 * The Flutter plugin and the foreground service both talk to this singleton.
 */
class RuntimeController private constructor(private val app: Context) : DshProcess.Listener {

    enum class Phase(val wire: String) {
        NOT_INSTALLED("notInstalled"), INSTALLING("installing"), INSTALLED("installed"),
        STARTING("starting"), RUNNING("running"), STOPPING("stopping"), ERROR("error");

        internal fun needsUnpack(current: Boolean, hasProcess: Boolean, resetting: Boolean): Boolean {
            if (this == INSTALLING || (current && this != ERROR && !resetting)) return false
            if (hasProcess || resetting || this == STARTING || this == RUNNING || this == STOPPING) {
                throw RuntimeUpgradeBlocked("running")
            }
            return true
        }
    }

    fun interface EventSink {
        fun emit(event: Map<String, Any?>)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dsh-runtime") }
    private val sinks = LinkedHashSet<EventSink>()
    private val statusPublishLock = Any()
    private val logDir = File(app.filesDir, "runtime/logs")
    private val runtimeLogs = RuntimeLogs(
        File(logDir, "dsh.log"), SystemClock::elapsedRealtime,
        post = { action -> main.post { action() } },
        deliver = { entries ->
            val event = mapOf("type" to "logs", "entries" to entries.map { it.toMap() })
            val targets = synchronized(sinks) { sinks.toList() }
            targets.forEach { it.emit(event) }
        },
    )
    private val lkgFile = File(app.filesDir, "runtime/lkg/lkg.json")
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val safShare = SafSharePrefs.get(app)
    private val workspaceRecovery = WorkspaceRecoveryMode(prefs.getBoolean(K_WORKSPACE_RECOVERY, false))
    private val serviceRecovery = RuntimeServiceRecovery(
        RuntimeServiceRecovery.Snapshot.decode(prefs.getInt(K_SERVICE_RECOVERY, -1)),
    ) { snapshot ->
        runCatching {
            val edit = prefs.edit()
            if (snapshot == null) edit.remove(K_SERVICE_RECOVERY) else edit.putInt(K_SERVICE_RECOVERY, snapshot.encode())
            edit.apply()
            true
        }.getOrElse {
            note("[dsh-app] service recovery hint update failed; system recreation disabled")
            false
        }
    }

    val manifest: RuntimeManifest by lazy { RuntimeManifest.load(app) }
    private val installer by lazy { RuntimeInstaller(app, manifest, ::note) }
    private val initialProbe = InitialProbeGate()
    internal val isInitialProbeReady: Boolean get() = initialProbe.isReady
    @Volatile private var process: DshProcess? = null
    @Volatile private var lastLaunch: LaunchDiagnostics? = null
    /** The start in progress is turning PRoot's fake hard links into real files (see [L2sMigration]). */
    @Volatile private var tidyingFiles = false

    @Volatile var phase: Phase = Phase.NOT_INSTALLED
        private set
    @Volatile private var baseUrl: String? = null
    @Volatile private var token: String? = null
    @Volatile private var error: String? = null
    @Volatile private var pendingEnv: Map<String, String> = emptyMap()
    @Volatile private var pendingPhoneStorage = false
    @Volatile private var pendingPersonalRoot = false
    private var awaitingServiceStart = false
    /** Whether the managed AGENTS.md tells the model about ```dsh-ui views (settings, on by default). */
    @Volatile private var pendingVisualReplies = true

    // Safe mode and failure detection. State that must survive the app being killed lives in [prefs].
    @Volatile private var safeState = SafeState.parse(prefs.getString(K_SAFE_STATE, null))
    @Volatile private var safeReason: String? = prefs.getString(K_SAFE_REASON, null)
    @Volatile private var strikes = prefs.getInt(K_STRIKES, 0)
    /** Latest unexpected exit; the failure card shows it until a later run gets going. */
    @Volatile private var failure: RunFailure? = readFailure(K_FAILURE)

    /** Latest failure of the main profile (normal mode): what safe mode is there to fix. */
    @Volatile private var mainFailure: RunFailure? = readFailure(K_MAIN_FAILURE)

    /** Mode of the current (or last) launched process. */
    @Volatile private var runSafe = false
    @Volatile private var runGen = 0
    @Volatile private var stopGen = -1
    @Volatile private var resetting = false
    private val restartHandoff = RootRestartHandoff<DshProcess>(SystemClock::elapsedRealtime)
    private val rootMarkerReview = RootMarkerReview()
    @Volatile private var rootRestartStep: String? = null
    @Volatile private var cleanupRetry = false
    // Revoke local GitHub access and phone drafts at the stop request, before ACTION_STOP arrives.
    @Volatile private var localAccessStoppedGeneration = -1
    internal val pocketGithub = PocketGithubBridge(android.os.Process.myUid(), ::PocketGithubSocket)

    private fun retireLocalAccess(generation: Int) {
        localAccessStoppedGeneration = maxOf(localAccessStoppedGeneration, generation)
        network.setRun(null)
        pocketGithub.setRun(null)
    }

    // Retire skill writes at the stop request, before the Service receives ACTION_STOP.
    // This gate does not change process lifecycle or A5's ownership/launch decisions.
    private val managedSkillGate = ManagedSkillRuntimeGate()
    private val managedSkills = ManagedSkillQueue(
        execute = { action -> worker.execute { action() } },
        deliver = { action ->
            if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post { action() }
        },
    )
    private val autoRestarts = ArrayDeque<Long>()
    @Volatile private var readyAt: Long? = null
    @Volatile private var healthyAt: Long? = null

    /** The main profile as it was when the current normal run booted; becomes the LKG when healthy. */
    @Volatile private var bootProfile: ProfileSnapshot? = null
    private val runTail = ArrayDeque<String>()
    internal val network = RuntimeNetwork(
        postToService = { refresh -> main.post { DshService.activeNetworkWatch?.let(refresh) } },
        phase = { phase },
        currentRun = {
            val gen = runGen
            gen.takeIf { !resetting && stopGen < gen && localAccessStoppedGeneration < gen && runGen == gen }
        },
        worker = worker,
        writeDns = { servers -> noteDns(GuestSetup.writeResolvConf(installer.rootfs, servers), DnsConfigSource.NETWORK) },
        log = { line -> log(line, "system") },
        emitStatus = ::emitStatus,
    )
    private val dnsLog = DnsConfigLog()

    /** Start → spawn → listening, logged in one line when DSH comes up. */
    private val timeline = StartupTimeline.forThisProcess()

    /** The process being started or running is a safe-mode one. */
    val safeRun: Boolean get() = runSafe

    init {
        worker.execute {
            try {
                var probedError: String? = null
                val probedPhase = try {
                    if (installer.isCurrent()) Phase.INSTALLED else Phase.NOT_INSTALLED
                } catch (e: Exception) {
                    probedError = "manifest: ${e.message}"
                    Phase.ERROR
                }
                synchronized(this) {
                    if (!initialProbe.isReady && phase == Phase.NOT_INSTALLED && error == null) {
                        error = probedError
                        phase = probedPhase
                    }
                }
            } finally {
                initialProbe.complete()
            }
        }
        if (safShare.state.rootMaintenanceEnabled) {
            serviceRecovery.clear()
            worker.execute {
                synchronized(this) { safShare.state.beginRootChange() }
                try {
                    checkMaintenanceStopped()
                    safShare.state.confirmRootStopped()
                } catch (e: Exception) {
                    note("[dsh-app] root maintenance is waiting for runtime cleanup: ${e.message}")
                } finally {
                    safShare.state.endRootChange()
                    SafSharePrefs.notifyRootsChanged(app)
                    emitStatus()
                }
            }
        }
    }

    fun addSink(sink: EventSink) = synchronized(sinks) { sinks += sink }
    fun removeSink(sink: EventSink) = synchronized(sinks) { sinks -= sink }

    internal fun shouldAutoStart(autoStart: Boolean): Boolean {
        initialProbe.await()
        return !safShare.state.runtimeBlocked &&
            LaunchStart.shouldStart(autoStart, phase.wire, safeState.wire, autoSafe(), strikes)
    }

    internal fun awaitInitialProbe() = initialProbe.await()

    /** Capture one app-owned daemon. The check is also used from the session transport
     * thread, so it only reads volatile state and never waits on the runtime monitor. */
    @Synchronized
    internal fun <T> withRunningEngine(create: (String, String, () -> Boolean) -> T): T? {
        val owner = process ?: return null
        val generation = runGen
        val url = baseUrl ?: return null
        val credential = token ?: return null
        fun current() = phase == Phase.RUNNING && !resetting &&
            stopGen < generation && localAccessStoppedGeneration < generation &&
            baseUrl == url && token == credential && process === owner && runGen == generation
        if (!current() || rootMaintenanceBlocksRuntime()) return null
        return create(url, credential, ::current)
    }

    fun status(): Map<String, Any?> {
        initialProbe.await()
        return statusSnapshot()
    }

    /** Reads status without blocking on [initialProbe]; safe while holding this controller's monitor. */
    internal fun statusSnapshot(): Map<String, Any?> {
        val direct = directEngine()
        val tawc = tawcEngine()
        // A status query can race a restart. Never combine an old endpoint with a new run's block.
        val generation = runGen
        val runtimePhase = phase
        val url = baseUrl
        val credential = token
        return mutableMapOf<String, Any?>(
            "abi" to (runCatching { manifest.abi }.getOrNull() ?: Build.SUPPORTED_ABIS.firstOrNull()),
            "bundledVersion" to runCatching { manifest.runtimeVersion }.getOrNull(),
            "installedVersion" to runCatching { installer.installedVersion() }.getOrNull(),
            "dshVersion" to runCatching { manifest.dshVersion }.getOrNull(),
            "nodeVersion" to runCatching { manifest.nodeVersion }.getOrNull(),
            "phase" to runtimePhase.wire,
            // Bind a confirmation to one local run without sharing the service owner or its login.
            "engineGeneration" to generation,
            "baseUrl" to url,
            "token" to credential,
            "managedSkillGeneration" to managedSkillGate.generationFor(credential),
            // Only an exact, currently attached native Root run can advertise this optional bridge.
            "rootRestartOwner" to if (process?.rootManaged == true && !resetting && phase in setOf(Phase.RUNNING, Phase.STOPPING)) serviceRecovery.runStopOwner else null,
            "rootRestartStep" to if (cleanupRetry) "cleanupRetry" else rootRestartStep,
            "error" to error,
            "mode" to if (currentModeSafe()) "safe" else "normal",
            "safeState" to safeState.wire,
            "safeReason" to safeReason,
            "strikes" to strikes,
            "autoSafe" to autoSafe(),
            "workspaceRecovery" to workspaceRecovery.enabled,
            "safShareAvailable" to true,
            "workspaceShareEnabled" to safShare.state.workspaceEnabled,
            "rootMaintenanceEnabled" to safShare.state.rootMaintenanceEnabled,
            "documentsAuthority" to SafSharePrefs.authority(app),
            "failure" to failure?.toMap(),
            "mainFailure" to mainFailure?.toMap(),
            "healthyAt" to healthyAt,
            "personalRootEnabled" to personalRootEnabled(),
            "directEngineEnabled" to direct.enabled,
            "directEngineAvailable" to direct.available,
            "directEngineActive" to (process?.executionMode == "direct"),
            "directEngineFallbackReason" to lastLaunch?.fallbackReason,
            "tawcEngineEnabled" to tawc.enabled,
            "tawcEngineAvailable" to tawc.available,
            "tawcEngineActive" to (process?.executionMode == "tawcroot"),
            "tawcRecoveryAvailable" to (failure?.prootCompatibilityFailure == true && !currentModeSafe() &&
                tawc.saved != true && tawc.available),
            "currentExecutionMode" to process?.executionMode,
            "launchSelectedMode" to lastLaunch?.selectedMode,
            "launchSpawned" to (lastLaunch?.spawned == true),
            "launchFailureReason" to lastLaunch?.failureReason,
            "tidyingFiles" to tidyingFiles,
        ).apply { network.addStatus(this, runtimePhase, generation, process != null) }
    }

    private fun personalRootEnabled() = personalRootEnabled(app)

    /** Shared by home starts and App auto-start; turning off restores the ordinary launch preference. */
    @Synchronized fun setPersonalRoot(enabled: Boolean) {
        check(process == null && phase !in setOf(Phase.STARTING, Phase.RUNNING, Phase.STOPPING, Phase.INSTALLING) && !resetting) { "stop the engine before changing its launch method" }
        PersonalRootSession.requireIdle(File(app.filesDir, "runtime"))
        prefs.edit().putBoolean(K_PERSONAL_ROOT, enabled).apply()
        emitStatus()
    }

    private fun directEngine() = DirectLaunch.Preference(
        saved = if (prefs.contains(K_DIRECT_ENGINE)) prefs.getBoolean(K_DIRECT_ENGINE, false) else null,
        available = directEngineAvailable(),
        failedRuntime = prefs.getString(K_DIRECT_FAILED, null),
        runtime = runCatching { manifest.runtimeVersion }.getOrNull(),
    )
    private fun tawcEngine(): DirectLaunch.Preference {
        val available = tawcEngineUnavailable() == null
        return DirectLaunch.Preference(
            // Only an explicit non-Root preference selects tawcroot. Fresh installs use PRoot.
            saved = prefs.getBoolean(K_TAWC_ENGINE, false),
            available = available,
            failedRuntime = prefs.getString(K_TAWC_FAILED, null),
            runtime = runCatching { manifest.runtimeVersion }.getOrNull(),
        )
    }
    private fun tawcEngineUnavailable(): String? =
        TawcrootLaunch.unavailable(app.applicationInfo.nativeLibraryDir, android.os.Build.VERSION.SDK_INT)

    private fun directEngineAvailable(): Boolean = runCatching {
        manifest.raw.optJSONObject("directEngine")?.optInt("schema") == 2
    }.getOrDefault(false)

    /**
     * An App-local option, on by default; a running process never changes its execution world.
     * Any explicit choice also forgets an earlier failed Direct launch, so turning it on tries again.
     */
    @Synchronized fun setDirectEngine(enabled: Boolean) {
        check(process == null && phase !in setOf(Phase.STARTING, Phase.RUNNING, Phase.STOPPING, Phase.INSTALLING) && !resetting) { "stop the engine before changing its launch method" }
        check(!enabled || directEngineAvailable()) { "this bundled runtime does not support direct launch" }
        val edit = prefs.edit().putBoolean(K_DIRECT_ENGINE, enabled).remove(K_DIRECT_FAILED)
        if (enabled) edit.putBoolean(K_TAWC_ENGINE, false)
        edit.apply()
        emitStatus()
    }

    /**
     * Optional non-Root tawcroot launch; same rules as [setDirectEngine]. Only one
     * of the two is on at a time. Turning it on forgets an earlier failed tawcroot start.
     */
    @Synchronized fun setTawcEngine(enabled: Boolean) {
        check(process == null && phase !in setOf(Phase.STARTING, Phase.RUNNING, Phase.STOPPING, Phase.INSTALLING) && !resetting) { "stop the engine before changing its launch method" }
        check(!enabled || !personalRootEnabled()) { "turn off Root before selecting tawcroot" }
        check(!enabled || tawcEngineUnavailable() == null) { "this build does not include tawcroot" }
        val edit = prefs.edit().putBoolean(K_TAWC_ENGINE, enabled).remove(K_TAWC_FAILED)
        if (enabled) edit.putBoolean(K_DIRECT_ENGINE, false)
        edit.apply()
        emitStatus()
    }

    /** Selects a separate workspace index for the next launch; never opens either index here. */
    fun setWorkspaceRecovery(enabled: Boolean, onDone: (Throwable?) -> Unit) {
        worker.execute {
            try {
                try {
                    checkRecoveryWrite(mainProfileOnly = false)
                } catch (e: Exception) {
                    // A failed observation is not proof that the old writer has stopped.
                    throw if (e is RuntimeNotStoppedException) e
                    else RuntimeNotStoppedException().apply { initCause(e) }
                }
                workspaceRecovery.set(enabled) { next ->
                    prefs.edit().putBoolean(K_WORKSPACE_RECOVERY, next).commit()
                }
                emitStatus()
                main.post { onDone(null) }
            } catch (e: Throwable) {
                main.post { onDone(e) }
            }
        }
    }

    fun setWorkspaceShare(enabled: Boolean, onDone: (Throwable?) -> Unit) {
        val closing = if (enabled) null else safShare.state.requestClose("workspace")
        try {
            worker.execute {
                val error = try {
                    safShare.setWorkspace(enabled)
                    null
                } catch (e: Throwable) { e }
                finally { closing?.close() }
                val publishError = runCatching { emitStatus() }.exceptionOrNull()
                main.post { onDone(error ?: publishError) }
            }
        } catch (error: Throwable) {
            closing?.close()
            main.post { onDone(error) }
        }
    }

    fun setRootMaintenance(enabled: Boolean, onDone: (Throwable?) -> Unit) {
        val closing = if (enabled) null else safShare.state.requestClose("rootfs")
        try {
            worker.execute {
                val error = try {
                    // Do not hold the controller monitor during the UID sweep or preference IO.
                    // The barrier refuses starts until the checked state has been committed.
                    val fenced = synchronized(this) {
                        safShare.state.beginRootChange(enabled) {
                            if (!maintenanceStopped()) throw RuntimeNotStoppedException()
                        }
                    }
                    try {
                        safShare.setRootMaintenance(enabled,
                            checkStopped = ::checkMaintenanceStopped,
                            onEnabled = { synchronized(this) { serviceRecovery.clear() } },
                        )
                    } finally { if (fenced) safShare.state.endRootChange() }
                    null
                } catch (e: Throwable) { e }
                finally { closing?.close() }
                val publishError = runCatching {
                    SafSharePrefs.notifyRootsChanged(app)
                    emitStatus()
                }.exceptionOrNull()
                main.post { onDone(error ?: publishError) }
            }
        } catch (error: Throwable) {
            closing?.close()
            main.post { onDone(error) }
        }
    }

    @Synchronized fun isRootfsSafeForMaintenance(): Boolean =
        safShare.state.rootMaintenanceReady && maintenanceStopped()

    internal fun rootMaintenanceBlocksRuntime(): Boolean = safShare.state.runtimeBlocked

    private fun maintenanceStopped(): Boolean = process == null && !resetting && phase !in setOf(
        Phase.STARTING, Phase.RUNNING, Phase.STOPPING, Phase.INSTALLING,
    )

    private fun checkMaintenanceStopped() {
        try {
            checkRecoveryWrite(mainProfileOnly = false)
            synchronized(this) {
                if (!maintenanceStopped()) throw RuntimeNotStoppedException()
            }
        } catch (e: Exception) {
            throw if (e is RuntimeNotStoppedException) e
            else RuntimeNotStoppedException().apply { initCause(e) }
        }
    }

    /** While a process is up: its mode; otherwise the mode the next start will use. */
    private fun currentModeSafe(): Boolean {
        val active = process != null || phase == Phase.STARTING || phase == Phase.RUNNING || phase == Phase.STOPPING
        return if (active) runSafe else safeState == SafeState.ON
    }

    // Run only on the serial worker. Never remove a marker or start a new supervisor here.
    private fun waitForPreviousRootSession() = checkPreviousRootSession(
        probe = { PersonalRootSession.markerState(installer.baseDir) },
    ) { delay ->
        log("[dsh-app] previous root session still reserved; next check in ${delay}ms (up to 4 retries)", "system")
        cleanupRetry = true
        try {
            emitStatus()
            Thread.sleep(delay)
        } finally {
            cleanupRetry = false
            emitStatus()
        }
    }

    /** Shared by the Flutter channel and the native engine page. Never wait for the probe
     * while holding the maintenance monitor. Only the owner of the unpack can end its service. */
    internal fun installWithService(dropKept: Boolean, onDone: (Throwable?) -> Unit): String? {
        awaitInitialProbe()
        synchronized(this) {
            if (rootMaintenanceBlocksRuntime()) return "root_maintenance_active"
            if (phase == Phase.INSTALLING) return "install_busy"
            val version = runCatching { installer.installedVersion() }.getOrElse {
                onDone(it)
                return null
            }
            val unpack = runCatching {
                phase.needsUnpack(version == manifest.runtimeVersion, process != null, resetting)
            }.getOrElse {
                onDone(it)
                return null
            }
            if (!unpack) {
                if (phase == Phase.NOT_INSTALLED) setPhase(Phase.INSTALLED)
                onDone(null)
                return null
            }
            // ACTION_INSTALL takes over the engine notification and background protection.
            // Only an accepted unpack owns that service transition and its matching DONE.
            val intent = Intent(app, DshService::class.java).setAction(DshService.ACTION_INSTALL)
                .putExtra("upgrade", version != null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent)
            else app.startService(intent)
            install(dropKept) { error ->
                val finish = runCatching {
                    app.startService(
                        Intent(app, DshService::class.java).setAction(DshService.ACTION_INSTALL_DONE)
                            .putExtra(DshService.EXTRA_INSTALL_OK, error == null),
                    )
                }
                onDone(error ?: finish.exceptionOrNull())
            }
            return null
        }
    }

    /** [dropKept]: give up what a reset kept but cannot be put back (see [KeepFailed]). */
    @Synchronized fun install(dropKept: Boolean = false, onDone: (Throwable?) -> Unit) {
        if (safShare.state.runtimeBlocked) return onDone(RootMaintenanceActiveException())
        val version = runCatching { installer.installedVersion() }.getOrElse { return onDone(it) }
        val current = version == manifest.runtimeVersion
        val unpack = runCatching {
            phase.needsUnpack(current, process != null, resetting)
        }.getOrElse { return onDone(it) }
        if (!unpack) {
            if (phase == Phase.NOT_INSTALLED) setPhase(Phase.INSTALLED)
            return onDone(null)
        }
        setPhase(Phase.INSTALLING)
        worker.execute {
            try {
                if (!current && !dropKept && version != null &&
                    waitForPreviousRootSession() != PersonalRootSession.Companion.MarkerState.ABSENT) {
                    throw IllegalStateException(PersonalRootSession.CLEANUP_REQUIRED)
                }
                PersonalRootSession.requireIdle(installer.baseDir)
                log("[dsh-app] unpacking runtime ${manifest.runtimeVersion} (${manifest.abi})", "system")
                val started = System.currentTimeMillis()
                if (installer.rootfs.exists() &&
                    !DshProcess(app, manifest, installer.rootfs, this).killStrays()) {
                    throw RuntimeUpgradeBlocked("running")
                }
                if (dropKept) log("[dsh-app] installing without what could not be kept", "system")
                safShare.withRootMutation {
                    installer.install(dropKept) { done, total ->
                        emit(mapOf("type" to "progress", "step" to "extract", "done" to done, "total" to total))
                    }
                }
                log("[dsh-app] runtime ready in ${(System.currentTimeMillis() - started) / 1000}s", "system")
                error = null
                // A new runtime may well fix what failed before.
                strikes = 0
                failure = null
                prefs.edit().putInt(K_STRIKES, 0).remove(K_FAILURE).apply()
                setPhase(Phase.INSTALLED)
                main.post { onDone(null) }
            } catch (e: Throwable) {
                error = "install failed: ${e.message}"
                log("[dsh-app] ${error}", "system")
                setPhase(Phase.ERROR)
                main.post { onDone(e) }
            }
        }
    }

    /**
     * Starts the foreground service, which calls [startProcess]. [mode] is "safe", "normal"
     * (leaving safe mode starts a two-minute trial) or null to keep the current mode.
     */
    @Synchronized fun start(
        env: Map<String, String>,
        phoneStorage: Boolean = false,
        mode: String? = null,
        visualReplies: Boolean = pendingVisualReplies,
        personalRoot: Boolean? = null,
    ) {
        safShare.state.requireRuntimeAvailable()
        if (phase == Phase.RUNNING || phase == Phase.STARTING) {
            serviceRecovery.request(RuntimeServiceRecovery.Snapshot(phoneStorage, visualReplies), env.isNotEmpty(), newStart = false)
            return
        }
        check(process == null && phase != Phase.STOPPING && phase != Phase.INSTALLING && !resetting) {
            "stop the engine before starting another session"
        }
        val marker = PersonalRootSession.markerState(File(app.filesDir, "runtime"))
        // Only defer a cold launch with a known reservation. Explicit restart reviews stay manual.
        val deferCleanup = phase == Phase.INSTALLED && runGen == 0 && rootRestartStep == null &&
            marker == PersonalRootSession.Companion.MarkerState.PRESENT
        if (!deferCleanup && (marker != PersonalRootSession.Companion.MarkerState.ABSENT || rootRestartStep == "review")) {
            if (rootRestartStep != "review") rootMarkerReview.begin(marker)
            rootRestartStep = "review"
            error = "root session requires review before restarting or changing runtime"
            setPhase(Phase.ERROR)
            throw IllegalStateException("root cleanup not confirmed")
        }
        pendingEnv = env.toMap()
        restartHandoff.cancel()
        rootRestartStep = null
        serviceRecovery.request(RuntimeServiceRecovery.Snapshot(phoneStorage, visualReplies), pendingEnv.isNotEmpty())
        if (pendingEnv.isNotEmpty()) note("[dsh-app] temporary launch environment; system service recreation disabled")
        val next = SafePolicy.onStartRequest(safeState, mode)
        check(personalRoot != true || next != SafeState.ON) { "personal root is unavailable in safe mode" }
        pendingPersonalRoot = RuntimeLaunchRoute.personalRoot(personalRoot ?: personalRootEnabled(), next == SafeState.ON)
        pendingPhoneStorage = phoneStorage
        pendingVisualReplies = visualReplies
        if (next != safeState) {
            setSafeState(next, if (next == SafeState.ON) SafePolicy.REASON_MANUAL else safeReason)
        }
        runSafe = next == SafeState.ON
        // Reserve before posting the service intent: a duplicate call must not replace this owner/env.
        awaitingServiceStart = true
        setPhase(Phase.STARTING)
        val intent = Intent(app, DshService::class.java).setAction(DshService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent) else app.startService(intent)
        } catch (e: Exception) {
            serviceRecovery.clear()
            awaitingServiceStart = false
            publishStartupFailure(e.message ?: e.javaClass.simpleName, ownerReleased = true)
            throw e
        }
    }

    @Synchronized internal fun prepareServiceStart(recreated: Boolean): Boolean {
        if (safShare.state.runtimeBlocked) return false
        if (resetting || phase == Phase.INSTALLING || phase == Phase.STOPPING) return false
        val options = serviceRecovery.optionsForStart(recreated) ?: run {
            if (recreated) note("[dsh-app] service recreation skipped: no recoverable launch options")
            return false
        }
        pendingPhoneStorage = options.phoneStorage
        pendingVisualReplies = options.visualReplies
        return true
    }

    internal fun canRecreateService(): Boolean = !safShare.state.runtimeBlocked && serviceRecovery.canRecreate && !resetting &&
        phase in setOf(Phase.STARTING, Phase.RUNNING)

    @Synchronized internal fun clearServiceRecovery() = serviceRecovery.clear()

    // The attached Flutter engine owns collection; detaching it revokes only its callback.
    @Volatile private var diagnosticsRefresh: (() -> Boolean)? = null
    val diagnosticsTool = DiagnosticsTool {
        val callback = diagnosticsRefresh ?: throw DiagnosticsTool.Failure("diagnostics_unavailable")
        callback() && diagnosticsRefresh === callback
    }

    @Synchronized internal fun attachDiagnosticsRefresh(callback: () -> Boolean) { diagnosticsRefresh = callback }
    @Synchronized internal fun detachDiagnosticsRefresh(callback: () -> Boolean) {
        if (diagnosticsRefresh === callback) diagnosticsRefresh = null
    }

    /** Only an accepted App request may create a service-owned launch; null/redelivered intents cannot. */
    @Synchronized internal fun startRequestedProcess(): Boolean {
        if (!awaitingServiceStart || phase != Phase.STARTING) return false
        awaitingServiceStart = false
        return startProcess()
    }

    /**
     * Writes the app's diagnostics snapshot where the engine's agent can read it
     * (`$DSH_HOME/dsh-app/diagnostics.md`). A few KB on the platform thread, after the
     * engine came up or when the person asks from 设置 → 诊断. Null when the runtime is
     * not installed or the write failed.
     */
    @Synchronized fun publishDiagnostics(markdown: String, manual: Boolean = false, collectedAt: Any? = null, sections: Any? = null): Map<String, Any?>? = try {
        if (safShare.state.runtimeBlocked || !installer.isCurrent()) null
        else {
            val file = GuestSetup.writeDiagnostics(installer.rootfs, markdown, safe = currentModeSafe(), manual = manual)
            diagnosticsTool.published(collectedAt, sections, manual)
            mapOf("path" to file.absolutePath, "bytes" to file.length())
        }
    } catch (_: Exception) {
        null
    }

    fun stop() {
        synchronized(this) {
            if (stopAttachedRoot()) return
            cancelRootRestart()
            serviceRecovery.clear()
            retireLocalAccess(runGen)
            // ACTION_STOP can be delayed or rejected. Withdraw the run ID from existing listeners now.
            if (phase == Phase.RUNNING) emitStatus()
        }
        managedSkillGate.stop(runGen)
        val intent = Intent(app, DshService::class.java).setAction(DshService.ACTION_STOP)
        app.startService(intent)
    }

    /** The engine screen and the notification take this same stop-only path. A manual stop cancels
     * any pending restart. Keep the App foreground until the supervisor itself has exited. */
    @Synchronized internal fun stopAttachedRoot(): Boolean {
        val p = process ?: return false
        if (!p.rootManaged || resetting || phase !in setOf(Phase.RUNNING, Phase.STARTING, Phase.STOPPING)) return false
        cancelRootRestart()
        val gen = runGen
        val owner = serviceRecovery.runStopOwner
        retireLocalAccess(gen)
        managedSkillGate.stop(gen)
        if (stopProcess(gen, owner) && rootRestartStep == null) {
            rootRestartStep = "stopping"
            emitStatus()
            main.postDelayed({ synchronized(this@RuntimeController) {
                if (runGen == gen && process === p && phase == Phase.STOPPING && rootRestartStep == "stopping") {
                    rootRestartStep = "stopSlow"
                    emitStatus()
                }
            } }, 15_000L)
        }
        return true
    }

    private fun cancelRootRestart() {
        restartHandoff.cancel()
        if (rootRestartStep == "waiting") {
            rootRestartStep = null
            emitStatus()
        }
    }

    /** Never deletes a marker, takes a Root lock, or starts the engine. The user may explicitly start afterwards. */
    @Synchronized internal fun recheckRootCleanup(): Boolean {
        if (rootRestartStep != "review" || phase != Phase.ERROR || resetting || process != null || awaitingServiceStart) return false
        if (!rootMarkerReview.recheck(PersonalRootSession.markerState(File(app.filesDir, "runtime")))) return false
        if (!runCatching { installer.isCurrent() }.getOrDefault(false)) return false
        rootRestartStep = null
        error = null
        setPhase(Phase.INSTALLED)
        log("[dsh-app] previously observed reservation released; explicit start required", "system")
        return true
    }

    /** Flutter's method response means that the exact request was accepted, not that a new engine is ready.
     * Keep the current foreground Service during cleanup, so its normal protection is not torn down mid-handoff. */
    @Synchronized internal fun requestRootRestart(owner: String, mode: String?, storage: Boolean, visual: Boolean): Boolean {
        val p = process ?: return false
        if (!p.rootManaged || resetting || phase !in setOf(Phase.RUNNING, Phase.STOPPING) || rootRestartStep == "timeout" ||
            owner != serviceRecovery.runStopOwner || owner != serviceRecovery.stopOwner || mode !in setOf(null, "normal", "safe")) return false
        val previous = restartHandoff.pending
        val ticket = restartHandoff.arm(owner, p, RootRestartHandoff.Request(mode, storage, visual)) ?: return false
        if (previous === ticket) return true
        val gen = runGen
        // No service intent is needed to make this already-attached process stop. Register before signalling it.
        rootRestartStep = "waiting"
        retireLocalAccess(gen)
        managedSkillGate.stop(gen)
        if (!stopProcess(gen, owner, fromRootRestart = true)) { cancelRootRestart(); return false }
        log("[dsh-app] explicit root restart: waiting for this run's supervisor", "system")
        main.postDelayed({ synchronized(this) {
            if (gen == runGen && process === p && restartHandoff.expire(ticket)) {
                rootRestartStep = "timeout"
                log("[dsh-app] explicit root restart expired; owner retained; no replacement requested", "system")
                emitStatus()
            }
        } }, RootRestartHandoff.MAX_WAIT_MS)
        return true
    }

    /** Private bundled-skill transaction; never falls back to a different executor/root. */
    internal fun installManagedSkill(owner: ManagedSkillOwner, raw: Any?, onDone: (Map<String, Any?>) -> Unit) {
        val request = ManagedSkillRequest.parse(raw)
        val run = request?.let { managedSkillGate.capture(owner, it.expectedToken, it.expectedGeneration) }
        if (request == null || run == null) {
            onDone(mapOf("result" to null, "current" to false, "reason" to if (request == null) "invalid" else "stale"))
            return
        }
        managedSkills.submit(owner, request, installer.rootfs, current = {
            managedSkillGate.current(run) && phase == Phase.RUNNING && runGen == run.runtimeGeneration &&
                stopGen < run.runtimeGeneration && !resetting && token == run.token
        }, onDone = onDone)
    }

    internal fun cancelManagedSkill(owner: ManagedSkillOwner, requestId: String? = null) {
        managedSkills.cancel(owner, requestId)
    }

    /** Original Runtime/root captured at the trusted local button request, never after queueing.
     * This is a read origin, not an invocation or permission to execute a phone action. */
    internal class PhoneSkillOrigin internal constructor(
        internal val runtime: RuntimeController,
        internal val generation: Int,
        internal val root: File,
    )

    @Synchronized internal fun capturePhoneSkillOrigin(): PhoneSkillOrigin? =
        if (phase == Phase.RUNNING && !runSafe && !resetting && stopGen < runGen &&
            localAccessStoppedGeneration < runGen) PhoneSkillOrigin(this, runGen, installer.rootfs) else null

    // Read-only generation fence for physical action gates; never acquires the Runtime monitor.
    // The final generation read rejects mixed fields across an unexpected-exit/restart.
    internal fun phoneSkillOriginCurrent(origin: PhoneSkillOrigin): Boolean =
        origin.runtime === this && phase == Phase.RUNNING && !runSafe && !resetting &&
            runGen == origin.generation && stopGen < origin.generation &&
            localAccessStoppedGeneration < origin.generation && runGen == origin.generation

    /** One rootfs owner for native UI mutations, learned-skill reads, reset and publication. */
    internal fun <T> phoneSkills(origin: PhoneSkillOrigin?, work: (PhoneSkillStore) -> T):
        CompletableFuture<T> {
        val result = CompletableFuture<T>()
        worker.execute {
            try {
                if (safShare.state.runtimeBlocked || resetting || origin != null && !phoneSkillOriginCurrent(origin)) {
                    throw PhoneSkillProblem("unavailable", "Runtime retired.")
                }
                val store = PhoneSkillStore(phoneSkillRoot(installer.baseDir), File(app.filesDir, "phone-skills"),
                    PhoneSkillValidation::clean,
                    PhoneSkillValidation::redactLegacy)
                result.complete(work(store))
            } catch (e: Exception) { result.completeExceptionally(e) }
        }
        return result
    }

    /** Return an exact prepared invocation to this worker even after retirement. A false flag
     * permits memory-only close, never storage access. No replacement store/root is constructed. */
    internal fun <T> completePhoneSkill(origin: PhoneSkillOrigin, work: (Boolean) -> T): CompletableFuture<T> {
        val result = CompletableFuture<T>()
        worker.execute {
            try { result.complete(work(phoneSkillOriginCurrent(origin))) }
            catch (e: Exception) { result.completeExceptionally(e) }
        }
        return result
    }

    /** Uses the existing rootfs worker. The only descriptor input is the native reviewed table;
     * private UI/JSON never supplies it. An empty table has no executable App registration.
     * Caller keeps this same origin for pending/claim checks, outside registry/Tasks locks. */
    internal fun readPhoneSkillBundle(origin: PhoneSkillOrigin, name: String, revision: String?,
        descriptors: Map<String, PhoneSkillRoute.Descriptor>,
        onDone: (PhoneSkillBundleReader.Read) -> Unit) {
        val reviewed = java.util.Collections.unmodifiableMap(LinkedHashMap(descriptors))
        worker.execute {
            val result = if (!phoneSkillOriginCurrent(origin)) {
                PhoneSkillBundleReader.Read.Rejected(PhoneSkillBundleReader.Reason.UNAVAILABLE)
            } else PhoneSkillBundleReader.read(origin.root, name, revision, reviewed)
            main.post {
                onDone(if (phoneSkillOriginCurrent(origin)) result
                    else PhoneSkillBundleReader.Read.Rejected(PhoneSkillBundleReader.Reason.UNAVAILABLE))
            }
        }
    }

    /** User-selected phone draft only. Lock order: Controller -> write; no IO under either. */
    internal fun savePhoneSkill(write: PhoneSkillWrite, onDone: (PhoneSkillInstallResult) -> Unit) {
        val origin = capturePhoneSkillOrigin()?.let(write::bindSaveOrigin)
        if (origin == null) {
            val result = PhoneSkillInstallResult.Refused.STALE
            write.finish(result)
            main.post { onDone(result) }
            return
        }
        try { worker.execute {
            fun current(): Boolean = phoneSkillOriginCurrent(origin)
            var result: PhoneSkillInstallResult? = null
            try {
                val bundle = write.bundle
                result = if (bundle == null) PhoneSkillInstaller.install(origin.root, write.document,
                    canStage = { synchronized(this) { current() && write.canStage() } },
                    beginCommit = { synchronized(this) { current() && write.beginCommit() } },
                ) else when (val saved = PhoneSkillBundleInstaller.install(origin.root, bundle,
                    canStage = { synchronized(this) { current() && write.canStage() } },
                    beginCommit = { synchronized(this) { current() && write.beginCommit() } },
                )) {
                    is PhoneSkillBundleInstaller.Result.Saved -> PhoneSkillInstallResult.BundleSaved(saved.identity)
                    is PhoneSkillBundleInstaller.Result.Unverified -> PhoneSkillInstallResult.BundleUnverified(
                        saved.identity, saved.publication, saved.code)
                    PhoneSkillBundleInstaller.Result.Refused.STALE -> PhoneSkillInstallResult.Refused.STALE
                    PhoneSkillBundleInstaller.Result.Refused.NO_HOME -> PhoneSkillInstallResult.Refused.NO_HOME
                    PhoneSkillBundleInstaller.Result.Refused.CONFLICT -> PhoneSkillInstallResult.Refused.CONFLICT
                    PhoneSkillBundleInstaller.Result.Refused.IO, PhoneSkillBundleInstaller.Result.Refused.INVALID -> PhoneSkillInstallResult.Refused.IO
                }
            } finally {
                // Physical completion precedes any UI callback. A permit already consumed is
                // not proof of zero publication when the operation fails without a result.
                val finished = result ?: write.bundle?.takeIf { write.phase() == PhoneSkillWrite.Phase.COMMITTING }?.let {
                    PhoneSkillInstallResult.BundleUnverified(it.identity, PhoneSkillBundleInstaller.Publication.UNKNOWN,
                        PhoneSkillBundleInstaller.Verification.VERIFICATION_UNAVAILABLE)
                } ?: PhoneSkillInstallResult.Refused.IO
                write.finish(finished)
                main.post { onDone(finished) }
            }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Submission failed: this job cannot enter the reader/installer.
            val result = PhoneSkillInstallResult.Refused.IO
            write.finish(result)
            main.post { onDone(result) }
        }
    }

    /** Original worker/root only. Completion runs in the physical job's finally, NOT on main.
     * The caller clears its Receipt pin there before separately delivering UI callbacks. */
    internal fun checkPhoneSkillSave(binding: PhoneSkillWrite.SaveBinding,
        publication: PhoneSkillBundleInstaller.Publication, onDone: (PhoneSkillInstallResult) -> Unit) {
        fun unverified(code: PhoneSkillBundleInstaller.Verification) =
            PhoneSkillInstallResult.BundleUnverified(binding.identity, publication, code)
        try { worker.execute {
            var result: PhoneSkillInstallResult = unverified(PhoneSkillBundleInstaller.Verification.VERIFICATION_UNAVAILABLE)
            try {
                val origin = binding.origin
                result = if (origin == null || !phoneSkillOriginCurrent(origin)) {
                    unverified(PhoneSkillBundleInstaller.Verification.ORIGIN_UNAVAILABLE)
                } else {
                    val identity = binding.identity
                    val read = PhoneSkillBundleReader.read(origin.root, identity.name, identity.revision, binding.descriptors)
                    when {
                        !phoneSkillOriginCurrent(origin) -> unverified(PhoneSkillBundleInstaller.Verification.ORIGIN_UNAVAILABLE)
                        read is PhoneSkillBundleReader.Read.Accepted && PhoneSkillBundleInstaller.matches(identity, read) ->
                            PhoneSkillInstallResult.BundleSaved(identity)
                        read is PhoneSkillBundleReader.Read.Rejected && read.reason == PhoneSkillBundleReader.Reason.IO ->
                            unverified(PhoneSkillBundleInstaller.Verification.VERIFICATION_UNAVAILABLE)
                        else -> unverified(PhoneSkillBundleInstaller.Verification.BUNDLE_INVALID)
                    }
                }
            } finally { onDone(result) }
        } } catch (_: java.util.concurrent.RejectedExecutionException) {
            onDone(unverified(PhoneSkillBundleInstaller.Verification.ORIGIN_UNAVAILABLE))
        }
    }

    internal fun attachManagedSkillOwner(): ManagedSkillOwner {
        val owner = ManagedSkillOwner()
        // Gate attachment and the last unretired real ready share a short lock.
        // Do not replay a phase/token observation across onReady or retirement.
        managedSkillGate.attach(owner)?.let { managedSkills.cancel(it) }
        return owner
    }

    internal fun detachManagedSkillOwner(owner: ManagedSkillOwner) {
        managedSkillGate.detach(owner)
        managedSkills.cancel(owner)
    }

    private data class PreparedLaunch(
        val environment: Map<String, String>, val storage: Boolean, val phone: Boolean,
        val searchOverlay: Boolean, val authOverlay: Boolean, val speechOverlay: Boolean,
        val siwcStore: SiwcStoreBridge?,
    )

    /** Worker-only: the App launch and the personal root export use the same preparation.
     * [repairLabels] allows one root repair pass when preparation hits access-denied files the
     * earlier root sessions left behind; normal launches never spawn su. */
    private fun prepareLaunch(safe: Boolean, repairLabels: Boolean = false, enableSiwc: Boolean = true): PreparedLaunch {
        try {
            installer.cleanupCommittedUpgrade()
        } catch (e: Exception) {
            // The new engine is ready; a later start can retry only the retired payload.
            log("[dsh-app] completed engine cleanup failed: ${e.message}", "system")
        }
        var dns = GuestSetup.writeResolvConf(app, installer.rootfs)
        if (repairLabels && dns.outcome == DnsConfigOutcome.FAILED) {
            log("[dsh-app] personal root: label repair after resolv.conf update failed, retrying", "system")
            if (SELinuxLabelRepair.run(app.filesDir)) dns = GuestSetup.writeResolvConf(app, installer.rootfs)
        }
        noteDns(dns, DnsConfigSource.START)
        val storage = pendingPhoneStorage && PhoneStorage.isGranted(app) && PhoneStorage.binds().isNotEmpty()
        PhoneStorage.syncShortcut(installer.rootfs, storage)
        if (io.github.kouzakiumi.dsh_pocket.BuildConfig.ROOT_RELEASE) {
            if (!safe) {
                LocalWebDefaults.write(installer.rootfs)
                try {
                    GuestSetup.ensureToolPython(installer.rootfs)
                } catch (e: java.io.IOException) {
                    log("[dsh-app] cannot prepare /usr/bin/python3 for tools: ${e.message}", "system")
                }
                PocketGitGuest.install(app, installer.rootfs)
            }
            if (PocketPlugins.installIfNew(installer.rootfs, safe) { app.assets.open(PocketPlugins.ASSET) }) {
                log("[dsh-app] initialized web profile with bundled plugins", "system")
            } else {
                // Plugin delivery is advisory. Retry interrupted updates on the next normal start.
                val upgrade = runCatching {
                    PocketPlugins.upgrade(installer.rootfs, safe, open = { app.assets.open(PocketPlugins.ASSET) },
                        quotaRepair = PocketPlugins.bundledQuotaRepair)
                }.getOrNull()
                if (upgrade != null && upgrade.outcome !in setOf(
                        PocketPlugins.Outcome.CURRENT, PocketPlugins.Outcome.NO_PROFILE, PocketPlugins.Outcome.SAFE)) {
                    log("[dsh-app] bundled plugins: $upgrade", "system")
                }
            }
        }
        val phone = PhoneControl.get(app).prepareLaunch(installer.rootfs, safe) { log(it, "system") }
        val searchOverlay = !safe && SessionSearchGuest.writeFiles(installer.rootfs)
        if (!safe && !searchOverlay) log("[dsh-app] message search overlay not written; searching matches titles only", "system")
        // The release still needs model windows, but must not mount subscription sign-in.
        val windowsOnly = io.github.kouzakiumi.dsh_pocket.BuildConfig.ROOT_RELEASE
        val authOverlay = !safe && AppAuthGuest.writeFiles(app, installer.rootfs, windowsOnly)
        if (!safe && !authOverlay) log("[dsh-app] model window overlay not written", "system")
        val speechOverlay = !safe && SpeechGuest.writeFiles(installer.rootfs)
        if (!safe && !speechOverlay) log("[dsh-app] voice input overlay not written; the voice model keeps DSH's defaults", "system")
        if (pendingPhoneStorage && !storage) log("[dsh-app] phone storage requested but permission not granted", "system")
        val env = LinkedHashMap<String, String>()
        env["TZ"] = java.util.TimeZone.getDefault().id
        env.putAll(pendingEnv)
        workspaceRecovery.applyEnvironment(env)
        PerformancePolicy.applyEngineEnvironment(app, env, manifest.launchArgv, manifest.launchEnv)
        if (safe) {
            SafeMode.prepare(installer.rootfs, briefing())
            env.putAll(SafeMode.GUEST_ENV)
            bootProfile = null
            log("[dsh-app] safe mode: booting profile ${SafeMode.PROFILE} rebuilt from the web template, plugins off", "system")
        } else {
            val migrated = ProfilePatchMigration.migrate(installer.rootfs)
            if (migrated.isNotEmpty()) {
                log("[dsh-app] migrated deprecated DSH 0.3 config key(s): ${migrated.joinToString(", ")}", "system")
            }
            bootProfile = try { LastKnownGood.read(installer.rootfs) } catch (_: Exception) { null }
        }
        // Only the installed native endpoint may advertise SIWC for this launch.
        env.remove(SiwcStoreBridge.ENV)
        val mountSiwc = !windowsOnly && enableSiwc && authOverlay
        val launchStore = if (mountSiwc && AppAuthGuest.writeSiwcFiles(app, installer.rootfs)) {
            try { SiwcStoreBridge.start(app) } catch (_: Exception) { null }
        } else null
        if (launchStore != null) env[SiwcStoreBridge.ENV] = launchStore.endpoint
        else if (mountSiwc) log("[dsh-app] OpenAI SIWC secure storage not mounted", "system")
        return PreparedLaunch(env, storage, phone, searchOverlay, authOverlay, speechOverlay, launchStore)
    }

    /** Developer entrypoint: prepare a stopped runtime without spawning or claiming a root session.
     * Returns only the private file path and non-secret metadata. Runtime ownership is unchanged. */
    fun exportPersonalRootPlan(port: Int, onDone: (Map<String, Any?>?, Throwable?) -> Unit) {
        worker.execute {
            var preparedBridge = false
            try {
                safShare.state.requireRuntimeAvailable()
                require(port in 1024..65535) { "invalid root session port" }
                check(installer.isCurrent()) { "runtime not installed" }
                check(safeState != SafeState.ON) { "root export is unavailable in safe mode" }
                // Inspecting a root workload through the App sweep is not an ownership protocol.
                // Export only from an explicitly idle App, never clean processes on its behalf.
                synchronized(this) {
                    if (process != null || resetting || DshService.isRunning ||
                        phase !in setOf(Phase.INSTALLED, Phase.ERROR)) throw RuntimeNotStoppedException()
                }
                PersonalRootSession.requireIdle(File(app.filesDir, "runtime"))
                preparedBridge = true
                val prepared = prepareLaunch(safe = false, repairLabels = true, enableSiwc = false)
                val planner = DshProcess(app, manifest, installer.rootfs, this)
                val plan = planner.prepareDirectPlanForRoot(PersonalRootPlan.nonSecretEnvironment(prepared.environment), port,
                    if (prepared.storage) PhoneStorage.binds() else emptyList(), prepared.phone,
                    prepared.searchOverlay, prepared.authOverlay, prepared.speechOverlay)
                // A main-thread start can invalidate an export queued on the same worker.
                val result = synchronized(this) {
                    if (process != null || resetting || DshService.isRunning ||
                        phase !in setOf(Phase.INSTALLED, Phase.ERROR)) throw RuntimeNotStoppedException()
                    val file = PersonalRootPlan.write(File(app.filesDir, "runtime"), installer.rootfs, plan)
                    mapOf("path" to file.path, "uid" to android.os.Process.myUid(), "port" to port,
                        "runtimeVersion" to manifest.runtimeVersion)
                }
                main.post { onDone(result, null) }
            } catch (e: Throwable) {
                main.post { onDone(null, e) }
            } finally {
                // A rejected export must not disturb the active engine's phone bridge.
                if (preparedBridge) PhoneControl.get(app).onEngineStopped()
            }
        }
    }

    @Synchronized private fun startProcess(): Boolean {
        if (safShare.state.runtimeBlocked) return false
        if (process != null || phase == Phase.INSTALLING || phase == Phase.STOPPING) return true
        serviceRecovery.beginRun()
        lastLaunch = null
        val problem = try {
            if (installer.isCurrent()) null else "runtime not installed"
        } catch (e: Exception) {
            "runtime check failed: ${e.message}"
        }
        if (problem != null) {
            error = problem
            setPhase(Phase.ERROR)
            DshService.stopSelfIfRunning(app, runGen, serviceRecovery.runStopOwner)
            return false
        }
        baseUrl = null
        token = null
        error = null
        val safe = safeState == SafeState.ON
        val personalRoot = pendingPersonalRoot
        runSafe = safe
        val gen = ++runGen
        network.setRun(gen)
        readyAt = null
        healthyAt = null
        synchronized(runTail) { runTail.clear() }
        setPhase(Phase.STARTING)
        timeline.requested()
        worker.execute {
            var launched: DshProcess? = null
            var siwcStore: SiwcStoreBridge? = null
            try {
                if (gen == 1) {
                    val state = waitForPreviousRootSession()
                    synchronized(this@RuntimeController) {
                        if (gen != runGen || stopGen >= gen || resetting || phase != Phase.STARTING) return@execute
                        if (state != PersonalRootSession.Companion.MarkerState.ABSENT) {
                            rootMarkerReview.begin(state)
                            rootRestartStep = "review"
                            throw IllegalStateException(PersonalRootSession.CLEANUP_REQUIRED)
                        }
                    }
                }
                PersonalRootSession.requireIdle(installer.baseDir)
                val prepared = prepareLaunch(safe, repairLabels = personalRoot, enableSiwc = !personalRoot)
                val storage = prepared.storage
                val phone = prepared.phone
                val env = prepared.environment
                val searchOverlay = prepared.searchOverlay
                val authOverlay = prepared.authOverlay
                val speechOverlay = prepared.speechOverlay
                siwcStore = prepared.siwcStore
                // startProcess advances runGen under this same monitor. Publish only while
                // this queued launch still owns that generation; once published, its non-null
                // process prevents another start from advancing the generation underneath it.
                val p = synchronized(this@RuntimeController) {
                    if (stopGen >= gen || gen != runGen) null
                    else DshProcess(
                        app, manifest, installer.rootfs,
                        object : DshProcess.Listener by this@RuntimeController {
                            override fun onExit(source: DshProcess, code: Int, expected: Boolean) {
                                siwcStore?.close()
                                this@RuntimeController.onExit(source, code, expected)
                            }

                            override fun onLog(line: String, stream: String, storageLine: String) {
                                if (stream != "system") {
                                    synchronized(runTail) {
                                        if (gen == runGen) {
                                            runTail.addLast(storageLine)
                                            while (runTail.size > CrashClassifier.TAIL_LINES) runTail.removeFirst()
                                        }
                                    }
                                }
                                this@RuntimeController.onLog(line, stream, storageLine)
                            }
                        },
                    ).also {
                        launched = it
                        lastLaunch = it.launchDiagnostics
                        process = it
                    }
                } ?: run {
                    siwcStore?.close()
                    PhoneControl.peek()?.onEngineStopped()
                    return@execute
                }
                timeline.spawned()
                val direct = directEngine()
                val tawc = tawcEngine()
                val launchEnv = if (personalRoot) PersonalRootPlan.nonSecretEnvironment(env) else env
                if (launchEnv.size != env.size) log("[dsh-app] personal root: secret environment omitted; using guest credentials", "system")
                p.start(launchEnv, if (storage) PhoneStorage.binds() else emptyList(), safe, phone, direct.requested, direct.failed, searchOverlay, authOverlay, speechOverlay,
                    tawcEngine = tawc.saved == true, tawcFailed = tawc.failed, personalRoot = personalRoot) { _ ->
                    // SafeMode.prepare writes its own briefing; leave the original home untouched.
                    if (!safe) GuestSetup.writeAgentsMd(
                        installer.rootfs, storage, phone && PhoneControl.switchedOn(app), pendingVisualReplies,
                        // prepareBuilder may have fallen back from tawcroot to PRoot.
                        launchMode = checkNotNull(p.launchDiagnostics.selectedMode),
                        nativeLocale = if (AppStrings.isEnglish(app)) "en" else "zh-CN",
                    )
                }
                if (phone) PhoneControl.get(app).launched(p.phoneMounted)
            } catch (e: Throwable) {
                siwcStore?.close()
                // Keep ownership while the old UID sweep runs, including a
                // failure after spawning but before the waiter was allocated.
                launched?.launchDiagnostics?.failed("startFailed")
                launched?.let { p -> p.failStart(e.message ?: e.javaClass.simpleName); p.awaitExit() }
                synchronized(this) {
                    if (gen != runGen) return@execute
                    process = null
                    PhoneControl.peek()?.onEngineStopped()
                    val failedProcess = launched
                    if (failedProcess != null &&
                        SafePolicy.tawcStartExceptionFailed(e, failedProcess.tawc, failedProcess.tawcLaunchAttempted) &&
                        stopGen < gen && !resetting) {
                        // A tawcroot start that threw: the same fallback as onExit's, unless
                        // onExit (through awaitExit) already took it.
                        val runtime = manifest.runtimeVersion
                        if (prefs.getString(K_TAWC_FAILED, null) != runtime) {
                            prefs.edit().putString(K_TAWC_FAILED, runtime).apply()
                            log("[dsh-app] tawcroot launch failed (${e.message ?: e.javaClass.simpleName}); starting again with compatible launch", "system")
                            error = null
                            setPhase(Phase.STARTING)
                            scheduleRestart("with compatible launch")
                        }
                        return@execute
                    }
                    val startupError = launched?.startupError
                    if (startupError == null && stopGen >= gen) {
                        // A cancelled preparation can throw before a waiter exists.
                        if (!resetting && phase == Phase.STOPPING) setPhase(Phase.INSTALLED)
                        return@execute
                    }
                    publishStartupFailure(startupError ?: e.message ?: e.javaClass.simpleName, ownerReleased = true)
                    log("[dsh-app] $error", "system")
                    if (!resetting) DshService.stopSelfIfRunning(app, gen, serviceRecovery.runStopOwner)
                }
            }
        }
        return true
    }

    @Synchronized internal fun stopProcess(expectedGeneration: Int? = null, expectedOwner: String? = null, fromRootRestart: Boolean = false): Boolean {
        // An automatic stop can arrive after a new request but before its START is consumed.
        // Check under the same monitor that accepts starts and advances runGen.
        if (!RuntimeServiceRecovery.acceptsStop(expectedGeneration, runGen, expectedOwner, serviceRecovery.stopOwner)) return false
        if (phase == Phase.INSTALLING) return false
        LaunchStart.cancelPending()
        // The dedicated restart path is the only caller allowed to retain a handoff.
        if (!fromRootRestart) cancelRootRestart()
        serviceRecovery.clear()
        awaitingServiceStart = false
        stopGen = runGen
        val p = process
        if (p == null) {
            if (phase == Phase.STARTING) {
                // The launch is still queued on the worker: finish the stop behind it.
                setPhase(Phase.STOPPING)
                worker.execute {
                    val launched = process
                    if (launched != null) launched.stop() else if (!resetting && phase == Phase.STOPPING) setPhase(Phase.INSTALLED)
                }
            } else if (!resetting && phase != Phase.NOT_INSTALLED && phase != Phase.ERROR) {
                // Keep ERROR: the service's own stop after a crash must not hide the failure.
                setPhase(Phase.INSTALLED)
            }
            return true
        }
        setPhase(Phase.STOPPING)
        p.stop()
        return true
    }

    private fun noteDns(report: DnsConfigReport, source: DnsConfigSource) {
        dnsLog.line(report, source, System.currentTimeMillis(), SystemClock.elapsedRealtime())?.let { log(it, "system") }
    }

    /** A line of the app's own into the runtime log. */
    internal fun note(line: String) = log(line, "system")

    /**
     * Stops DSH and waits for it to exit, then deletes the runtime with everything in /root except
     * [keep], which the next install puts back.
     */
    @Synchronized fun reset(keep: Set<ResetKeep> = emptySet(), onDone: (Throwable?) -> Unit) {
        if (safShare.state.runtimeBlocked) return onDone(RootMaintenanceActiveException())
        if (phase == Phase.INSTALLING) return onDone(RuntimeUpgradeBlocked("running"))
        cancelRootRestart()
        serviceRecovery.clear()
        stopGen = runGen
        resetting = true
        setPhase(Phase.STOPPING)
        worker.execute {
            try {
                process?.let { p ->
                    p.stop()
                    check(p.awaitExit(15_000)) { "runtime stop incomplete; retry reset after cleanup" }
                }
                // A finished waiter may have reported incomplete cleanup. Captured identities
                // outlive its launcher; do not retire their rootfs while any still remain.
                val cleanup = DshProcess(app, manifest, installer.rootfs, this).reapStrays()
                check(cleanup.complete) { "runtime stop incomplete; retry reset after cleanup" }
                lastLaunch = null
                try {
                    check(runtimeLogs.pauseDisk()) { "log reset pause timed out" }
                    safShare.withRootMutation { installer.reset(keep.flatMap { it.paths }) }
                } finally {
                    runtimeLogs.resumeDisk()
                }
                if (keep.isNotEmpty()) log("[dsh-app] reset keeps ${keep.joinToString { it.wire }}", "system")
                // The runtime is gone. Its safe-mode and failure record goes with it, in
                // memory first: the edit below drops the same keys from the preference
                // cache even when its commit, or the rollback's, fails.
                synchronized(this) {
                    // A fresh start: even kept plugins get a clean slate (auto safe mode still guards it).
                    strikes = 0
                    failure = null
                    mainFailure = null
                    safeState = SafeState.OFF
                    safeReason = null
                }
                workspaceRecovery.set(false) { next ->
                    val edit = prefs.edit().remove(K_SAFE_STATE).remove(K_SAFE_REASON).remove(K_STRIKES).remove(K_FAILURE)
                        .remove(K_MAIN_FAILURE).remove(K_MOVED)
                    if (next) edit.putBoolean(K_WORKSPACE_RECOVERY, true) else edit.remove(K_WORKSPACE_RECOVERY)
                    edit.commit()
                }
                synchronized(this) {
                    baseUrl = null
                    token = null
                    error = null
                    resetting = false
                    setPhase(Phase.NOT_INSTALLED)
                }
                main.post { onDone(null) }
            } catch (e: Throwable) {
                log("[dsh-app] reset failed: ${e.message}", "system")
                // Still stopping while the old process hasn't exited (its exit report moves the
                // phase on); otherwise the runtime is either still whole or gone.
                val installed = runCatching { installer.isCurrent() }.getOrDefault(false)
                synchronized(this) {
                    resetting = false
                    setPhase(when {
                        process != null -> Phase.STOPPING
                        installed -> Phase.INSTALLED
                        else -> Phase.NOT_INSTALLED
                    })
                }
                main.post { onDone(e) }
            }
        }
    }

    fun recentLogs(lines: Int): List<String> = runtimeLogs.recent(lines)
    internal fun diagnosticLogs(): List<String> = runtimeLogs.diagnostics()
    fun logSnapshot(lines: Int): Map<String, Any?> = runtimeLogs.snapshot(lines).toMap()

    // ── Safe mode / last known good (called by RuntimePlugin) ───────────────────────

    fun autoSafe(): Boolean = prefs.getBoolean(K_AUTO_SAFE, true)

    fun setAutoSafe(enabled: Boolean) {
        prefs.edit().putBoolean(K_AUTO_SAFE, enabled).apply()
        emitStatus()
    }

    /** Hides the failure card; the strike count stays. */
    fun clearFailure() {
        failure = null
        prefs.edit().remove(K_FAILURE).apply()
        emitStatus()
    }

    /** Output around the failure on the card, else around the main profile's last failure (tokens masked). */
    fun failureLog(): List<String> {
        val name = when {
            failure != null -> LATEST_FAILURE_LOG
            mainFailure != null -> MAIN_FAILURE_LOG
            else -> return emptyList()
        }
        return try {
            File(logDir, name).readLines()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** What [restoreLastKnownGood] would change: `{available, at, disable, enable, changed, patchChanged, empty}`. */
    fun lastKnownGoodStatus(onDone: (Map<String, Any?>) -> Unit) {
        worker.execute {
            val result: Map<String, Any?> = try {
                val lkg = LastKnownGood.load(lkgFile)
                val current = LastKnownGood.read(installer.rootfs)
                if (lkg == null || current == null) {
                    mapOf("available" to false, "at" to lkg?.at)
                } else {
                    LkgPlan.of(lkg.snapshot, current).toMap() + mapOf("available" to true, "at" to lkg.at)
                }
            } catch (e: Exception) {
                mapOf("available" to false, "error" to e.message)
            }
            main.post { onDone(result) }
        }
    }

    /** Puts the main profile's bundle list and settings layer back to the last good run's. */
    fun restoreLastKnownGood(
        approved: (Map<String, Any?>) -> Boolean = { true },
        onDone: (Map<String, Any?>?, Throwable?) -> Unit,
    ) {
        worker.execute {
            try {
                safShare.state.requireRuntimeAvailable()
                checkRecoveryWrite(mainProfileOnly = true)
                val lkg = LastKnownGood.load(lkgFile) ?: throw IllegalStateException(AppStrings.get(app, R.string.safe_no_good_config))
                val plan = LastKnownGood.restore(installer.rootfs, lkg.snapshot, SafeMode.stamp(),
                    AppStrings.get(app, R.string.safe_config_missing), AppStrings.get(app, R.string.safe_config_busy)) {
                    approved(it.toMap() + mapOf("available" to true, "at" to lkg.at))
                }
                log(
                    "[dsh-app] restored the last good plugin set from ${SafeMode.formatTime(lkg.at)}: " +
                        "disabled ${plan.disable}, enabled ${plan.enable}, settings layer ${if (plan.patchChanged) "restored" else "unchanged"}",
                    "system",
                )
                main.post { onDone(plan.toMap(), null) }
            } catch (e: Throwable) {
                log("[dsh-app] restoring the last good plugin set failed: ${e.message}", "system")
                main.post { onDone(null, e) }
            }
        }
    }

    fun bundledPluginUpdates(onDone: (Map<String, String>) -> Unit) {
        worker.execute {
            val updates = if (!io.github.kouzakiumi.dsh_pocket.BuildConfig.ROOT_RELEASE || currentModeSafe() ||
                safShare.state.runtimeBlocked) emptyMap() else runCatching {
                PocketPlugins.pnpmUpdates(installer.rootfs, File(app.filesDir, "pocket-plugin-pins")) {
                    app.assets.open(PocketPlugins.ASSET)
                }
            }.getOrDefault(emptyMap())
            main.post { onDone(updates) }
        }
    }

    /** Currently enabled third-party bundles in profile `web` (read-only preview). */
    fun thirdPartyPlugins(onDone: (List<String>) -> Unit) {
        worker.execute {
            val names = try {
                LastKnownGood.readThirdPartyBundles(installer.rootfs)
            } catch (_: Exception) {
                emptyList()
            }
            main.post { onDone(names) }
        }
    }

    /** Disables enabled third-party bundles in profile `web` without uninstalling packages. */
    fun disableThirdPartyPlugins(expected: List<String>? = null, onDone: (List<String>?, Throwable?) -> Unit) {
        worker.execute {
            try {
                safShare.state.requireRuntimeAvailable()
                checkRecoveryWrite(mainProfileOnly = true)
                val disabled = LastKnownGood.disableThirdPartyBundles(
                    installer.rootfs,
                    AppStrings.get(app, R.string.safe_config_missing),
                    AppStrings.get(app, R.string.safe_config_busy),
                    expected = expected,
                )
                check(expected == null || disabled == expected) { "The confirmed plugins are no longer enabled" }
                if (disabled.isNotEmpty()) {
                    log("[dsh-app] disabled third-party plugin(s) for recovery: ${disabled.joinToString(", ")}", "system")
                }
                main.post { onDone(disabled, null) }
            } catch (e: Throwable) {
                log("[dsh-app] disabling third-party plugins failed: ${e.message}", "system")
                main.post { onDone(null, e) }
            }
        }
    }

    /** Home-level files that would also break the safe profile. */
    fun safePreflight(onDone: (List<Map<String, Any?>>) -> Unit) {
        worker.execute {
            val hazards = try {
                SafeMode.preflight(installer.rootfs, AppStrings.get(app, R.string.safe_patch_hazard)) { names ->
                    val lang = AppStrings.context(app).resources.configuration.locales[0].language
                    val sep = if (lang == "zh" || lang == "ja") "、" else ", "
                    AppStrings.get(app, R.string.safe_env_hazard, names.joinToString(sep))
                }.map { it.toMap() }
            } catch (_: Exception) {
                emptyList()
            }
            main.post { onDone(hazards) }
        }
    }

    /** Renames the given preflight files to `.off-<time>`; the briefing tells the agent about it. */
    fun moveAside(paths: List<String>, onDone: (List<Map<String, Any?>>?, Throwable?) -> Unit) {
        worker.execute {
            try {
                safShare.state.requireRuntimeAvailable()
                checkRecoveryWrite(mainProfileOnly = false)
                val outcome = SafeMode.moveAside(installer.rootfs, paths, SafeMode.stamp())
                val moved = outcome.moved
                if (moved.isNotEmpty()) {
                    val record = JSONArray(movedAside() + moved.map { (from, to) -> "$from → $to" })
                    prefs.edit().putString(K_MOVED, record.toString()).apply()
                    moved.forEach { (from, to) -> log("[dsh-app] moved $from aside to $to", "system") }
                }
                outcome.failure?.let { throw it }
                main.post { onDone(moved.map { (from, to) -> mapOf("from" to from, "to" to to) }, null) }
            } catch (e: Throwable) {
                main.post { onDone(null, e) }
            }
        }
    }

    /** Worker-only: another physical launch or disk action cannot interleave with the write. */
    private fun checkRecoveryWrite(mainProfileOnly: Boolean) {
        val state = synchronized(this) {
            RuntimeRecoveryGate.State(phase, process != null, runSafe, resetting)
        }
        RuntimeRecoveryGate.check(state, mainProfileOnly) {
            // onExit can follow an incomplete sweep; inspect the shared captured identities again.
            DshProcess(app, manifest, installer.rootfs, this).killStrays()
        }
    }

    private fun movedAside(): List<String> = try {
        val array = JSONArray(prefs.getString(K_MOVED, null) ?: "[]")
        List(array.length()) { array.getString(it) }
    } catch (_: Exception) {
        emptyList()
    }

    private fun briefing(): SafeMode.Briefing {
        val lkg = LastKnownGood.load(lkgFile)
        val log = try {
            File(logDir, MAIN_FAILURE_LOG).readLines()
        } catch (_: Exception) {
            emptyList()
        }
        val mainFailure = mainFailure
        return SafeMode.Briefing(
            failure = mainFailure,
            reason = safeReason,
            moved = movedAside(),
            lkgAt = lkg?.at,
            lkgBundles = lkg?.snapshot?.bundles ?: emptyList(),
            lkgVersions = lkg?.snapshot?.versions ?: emptyMap(),
            failureLog = if (mainFailure == null) emptyList() else log,
        )
    }

    private fun setSafeState(next: SafeState, reason: String?) {
        safeState = next
        safeReason = if (next == SafeState.OFF) null else reason
        val edit = prefs.edit().putString(K_SAFE_STATE, next.wire).putString(K_SAFE_REASON, safeReason)
        if (next == SafeState.OFF) edit.remove(K_MOVED)
        edit.apply()
    }

    /** Called two minutes after the login line if the same run is still up. */
    private fun onHealthy() {
        healthyAt = null
        if (runSafe) return
        val recovered = safeState == SafeState.PROBATION
        strikes = 0
        failure = null
        mainFailure = null
        prefs.edit().putInt(K_STRIKES, 0).remove(K_FAILURE).remove(K_MAIN_FAILURE).apply()
        if (safeState != SafeState.OFF) setSafeState(SafeState.OFF, null)
        val booted = bootProfile
        worker.execute {
            try {
                if (LastKnownGood.pinBooted(booted) { LastKnownGood.save(lkgFile, it, System.currentTimeMillis()) }) {
                    log("[dsh-app] DSH has been up for 2 minutes; recorded its plugin set as the last good one", "system")
                }
            } catch (e: Exception) {
                log("[dsh-app] could not record the last good plugin set: ${e.message}", "system")
            }
        }
        if (recovered) notice(AppStrings.get(app, R.string.safe_normal_recovered))
        emitStatus()
    }

    /** Bundles enabled or upgraded since the last good run: the first suspects of a new failure. */
    private fun recentChanges(): List<String> = try {
        val lkg = LastKnownGood.load(lkgFile)
        val current = bootProfile ?: LastKnownGood.read(installer.rootfs)
        if (lkg == null || current == null) {
            emptyList()
        } else {
            val plan = LkgPlan.of(lkg.snapshot, current)
            (plan.disable + plan.changed).distinct()
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun recordFailure(f: RunFailure, tail: List<String>) {
        // A later kill from outside says nothing about the profile: keep the plugin failure it followed.
        val main = !f.safeMode && (f.kind != FailureKind.KILLED || mainFailure == null)
        File(logDir, LATEST_FAILURE_LOG).delete()
        if (main) File(logDir, MAIN_FAILURE_LOG).delete()
        failure = f
        val json = JSONObject(f.toMap()).toString()
        val edit = prefs.edit().putString(K_FAILURE, json)
        if (main) {
            mainFailure = f
            edit.putString(K_MAIN_FAILURE, json)
        }
        edit.apply()
        try {
            logDir.mkdirs()
            val text = tail.joinToString("\n", postfix = "\n") { LogRedactor.redact(it) }
            File(logDir, LATEST_FAILURE_LOG).writeText(text)
            if (main) File(logDir, MAIN_FAILURE_LOG).writeText(text)
        } catch (_: Exception) {
        }
    }

    private fun readFailure(key: String): RunFailure? = try {
        prefs.getString(key, null)?.let { text ->
            val json = JSONObject(text)
            val kind = FailureKind.parse(json.optString("kind")) ?: return@let null
            fun list(name: String): List<String> {
                val array = json.optJSONArray(name) ?: return emptyList()
                return List(array.length()) { array.optString(it) }
            }
            RunFailure(
                kind = kind,
                exitCode = json.optInt("exitCode"),
                at = json.optLong("at"),
                safeMode = json.optBoolean("safeMode"),
                summary = if (json.isNull("summary")) null else json.optString("summary"),
                requiredRows = list("requiredRows"),
                suspects = list("suspects"),
                recent = list("recent"),
                diagnostics = if (json.isNull("diagnostics")) null else json.optString("diagnostics"),
                upSeconds = if (json.isNull("upSeconds")) null else json.optLong("upSeconds"),
                prootCompatibilityFailure = json.optBoolean("prootCompatibilityFailure"),
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun notice(text: String) = emit(mapOf("type" to "notice", "text" to text))

    // DshProcess.Listener

    override fun onLog(line: String, stream: String, storageLine: String) {
        log(line, stream, storageLine)
    }

    override fun onTidying(active: Boolean) {
        if (tidyingFiles == active) return
        tidyingFiles = active
        emitStatus()
    }

    override fun onStartupFailure(source: DshProcess) {
        // failStart holds the process monitor; stopProcess takes controller -> process.
        // Never take the controller monitor synchronously on that callback thread.
        main.post {
            synchronized(this) {
                if (source !== process) return@synchronized
                source.launchDiagnostics.failed("startFailed")
                publishStartupFailure(source.startupError, ownerReleased = false)
            }
        }
    }

    /** Local startup errors supersede only the latest card, not the main-profile history or strikes. */
    private fun publishStartupFailure(message: String?, ownerReleased: Boolean): Boolean {
        val next = StartupFailureState.of(message, ownerReleased, resetting) ?: return false
        error = next.error
        if (failure != null) {
            failure = null
            prefs.edit().remove(K_FAILURE).apply()
        }
        setPhase(next.phase)
        return true
    }

    @Synchronized override fun onReady(source: DshProcess, baseUrl: String, token: String) {
        // A late report from a stopped or replaced process.
        if (source !== process || phase == Phase.STOPPING || source.startupError != null ||
            stopGen >= runGen || resetting) return
        DshService.cancelStoppedAlert(app)
        this.baseUrl = baseUrl
        this.token = token
        if ((phase == Phase.STARTING || phase == Phase.RUNNING) &&
            stopGen < runGen && !resetting) {
            managedSkillGate.ready(runGen, token)
        }
        readyAt = SystemClock.elapsedRealtime()
        if (failure != null) {
            // This run got going, so the previous failure card is stale; strikes reset only when healthy.
            failure = null
            prefs.edit().remove(K_FAILURE).apply()
        }
        if (!runSafe) {
            // First boot creates the profile after startProcess reads it. Capture it before
            // RUNNING lets the app change it; a later disk read would not describe this boot.
            bootProfile = LastKnownGood.bootedAtReady(bootProfile) { LastKnownGood.read(installer.rootfs) }
        }
        if (!runSafe) healthyAt = System.currentTimeMillis() + SafePolicy.HEALTHY_MS
        log("[dsh-app] DSH is listening at $baseUrl${if (runSafe) " (safe mode)" else ""}", "system")
        timeline.ready()?.let { log(it, "system") }
        setPhase(Phase.RUNNING)
        PhoneControl.get(app).onEngineReady()
        val gen = runGen
        main.postDelayed({
            synchronized(this) {
                if (gen == runGen && phase == Phase.RUNNING && process != null) onHealthy()
            }
        }, SafePolicy.HEALTHY_MS)
    }

    @Synchronized override fun onExit(source: DshProcess, code: Int, expected: Boolean) {
        if (source !== process) return
        retireLocalAccess(runGen)
        try {
            if (source.startupError != null) source.launchDiagnostics.failed("startFailed")
            else if (!expected && stopGen < runGen) source.launchDiagnostics.failed("exit:$code")
            process = null
            PhoneControl.peek()?.onEngineStopped()
            baseUrl = null
            token = null
            healthyAt = null
            if (source.rootManaged) {
                // Neither a revoked grant nor a lost supervisor may trigger the normal App retry.
                stopGen = runGen
                val ticket = restartHandoff.pending
                val restart = restartHandoff.settle(serviceRecovery.runStopOwner, source, expected, code,
                    source.rootCleanupConfirmed, resetting || source.startupError != null)
                rootRestartStep = null
                if (restart == RootRestartHandoff.Result.LAUNCH && ticket != null) {
                    // Same monitor as stop/reset/start; never publish a transient idle phase for auto-start to race.
                    // start() still requires process==null and independently checks marker absence. Do not delete it.
                    phase = Phase.INSTALLED
                    error = null
                    try {
                        val req = ticket.request
                        start(emptyMap(), req.phoneStorage, req.mode, req.visualReplies)
                        log("[dsh-app] explicit root restart: previous owner released; replacement requested", "system")
                        return
                    } catch (_: Exception) {
                        error = "root restart could not start replacement; inspect engine status"
                        setPhase(Phase.ERROR)
                        log("[dsh-app] explicit root restart refused at replacement launch", "system")
                        DshService.stopSelfIfRunning(app, runGen, serviceRecovery.runStopOwner)
                        return
                    }
                }
                if (restart == RootRestartHandoff.Result.EXPIRED) log("[dsh-app] late cleanup: restart expired; no replacement requested", "system")
                if (!source.rootCleanupConfirmed) {
                    rootMarkerReview.begin(PersonalRootSession.markerState(File(app.filesDir, "runtime")))
                    rootRestartStep = "review"
                    error = "root session requires review before restarting or changing runtime"
                    if (!resetting) setPhase(Phase.ERROR)
                    log("[dsh-app] root session ended without cleanup confirmation (exit $code); no replacement requested", "system")
                    if (!resetting) DshService.postStoppedAlert(app)
                } else if (restart == RootRestartHandoff.Result.BLOCKED && source.startupError == null && !resetting) {
                    error = "root session stopped without an eligible restart; explicit start required"
                    setPhase(Phase.ERROR)
                    log("[dsh-app] root restart refused after confirmed cleanup (exit $code)", "system")
                    DshService.postStoppedAlert(app)
                } else if (publishStartupFailure(source.startupError, ownerReleased = true)) {
                    // A token/port deadline remains a launch error even when native stop succeeds.
                    if (!resetting) DshService.postStoppedAlert(app)
                } else if (code != 0) {
                    error = "root session failed (code $code); owned workload cleanup confirmed"
                    if (!resetting) { setPhase(Phase.ERROR); DshService.postStoppedAlert(app) }
                    log("[dsh-app] root session failed after confirmed cleanup; explicit start required", "system")
                } else {
                    error = null
                    if (!resetting) setPhase(Phase.INSTALLED)
                    log("[dsh-app] personal root session stopped; explicit start required", "system")
                }
                DshService.stopSelfIfRunning(app, runGen, serviceRecovery.runStopOwner)
                return
            }
            log("[dsh-app] DSH exited with code $code", "system")
            val tail = synchronized(runTail) { runTail.toList() }
            var f = CrashClassifier.classify(code, readyAt, SystemClock.elapsedRealtime(), System.currentTimeMillis(), tail, runSafe, source.direct)
            if (readyAt == null && !expected && stopGen < runGen &&
                SafePolicy.tawcLaunchFailed(f, source.tawc, source.tawcLaunchAttempted)) {
                // tawcroot never got DSH up: PRoot from now on with this runtime, no failure card,
                // no strike. A new runtime, or turning tawcroot on again, gives it another try.
                prefs.edit().putString(K_TAWC_FAILED, manifest.runtimeVersion).apply()
                log("[dsh-app] tawcroot launch failed (exit $code${source.startupError?.let { ": $it" } ?: ""}); starting again with compatible launch", "system")
                // A startup deadline already published its card and STOPPING: this retry replaces both.
                error = null
                setPhase(Phase.STARTING)
                scheduleRestart("with compatible launch")
                return
            }
            val startupError = source.startupError
            // A token deadline must not hide crash evidence already in the tail (#75); a silent
            // loader or a STOP that followed still ends as a plain startup failure.
            val classifyStartup = startupError != null && !expected && stopGen < runGen &&
                CrashClassifier.classifyAfterTokenTimeout(source.startupTokenTimedOut, f)
            if (!classifyStartup && publishStartupFailure(startupError, ownerReleased = true)) {
                // An accepted failure survives a later STOP. Reset still owns its final state.
                // Neither a deadline nor a local launch error is evidence against a plugin.
                if (!resetting) DshService.postStoppedAlert(app)
                DshService.stopSelfIfRunning(app, runGen, serviceRecovery.runStopOwner)
                return
            }
            if (expected || stopGen >= runGen) {
                if (!resetting && phase == Phase.STOPPING) setPhase(Phase.INSTALLED)
                DshService.stopSelfIfRunning(app, runGen, serviceRecovery.runStopOwner)
                return
            }
            if (SafePolicy.directLaunchFailed(f, source.direct)) {
                // Direct can't launch on this device: PRoot from now on with this runtime, no failure card,
                // no strike. A new runtime, or the user turning Direct on again, gives it another try.
                prefs.edit().putString(K_DIRECT_FAILED, manifest.runtimeVersion).apply()
                log("[dsh-app] direct launch failed (${f.summary}); starting again with compatible launch", "system")
                scheduleRestart("with compatible launch")
                return
            }
            if (!runSafe) f = f.copy(
                recent = recentChanges(),
                prootCompatibilityFailure = source.launchDiagnostics.selectedMode == "proot" &&
                    CrashClassifier.isProotCompatibilityFailure(f, tail),
            )
            val outcome = SafePolicy.onFailure(safeState, strikes, f, autoSafe(),
                AppStrings.get(app, R.string.safe_probation_failed), AppStrings.get(app, R.string.safe_auto_started))
            val now = SystemClock.elapsedRealtime()
            val delay = SafePolicy.autoRestartDelay(f.kind, code, readyAt?.let { now - it }, autoRestarts.toList(), now)
            if (!outcome.restartSafe && delay != null && DshService.isRunning) {
                // Exit alone cannot distinguish a system kill from a wrapper exiting on its own.
                autoRestarts.removeAll { now - it >= 600_000L }
                autoRestarts.addLast(now)
                val reason = f.summary ?: "unexpected exit"
                log("[dsh-app] $reason (code=$code, up=${f.upSeconds}s); restarting in ${delay / 1000}s", "system")
                scheduleRestart("after unexpected exit", delay)
                return
            }
            recordFailure(f, tail)
            strikes = outcome.strikes
            prefs.edit().putInt(K_STRIKES, strikes).apply()
            if (outcome.state != safeState) setSafeState(outcome.state, outcome.reason ?: safeReason)
            log("[dsh-app] classified as ${f.kind.wire}${if (f.safeMode) " (safe mode)" else ""}; consecutive failures: $strikes", "system")
            error = startupError?.let { "start failed: $it" } ?: "DSH exited unexpectedly (code $code)"
            if (outcome.restartSafe) {
                log("[dsh-app] restarting in safe mode", "system")
                outcome.notice?.let { notice(it) }
                scheduleRestart("in safe mode")
            } else {
                setPhase(Phase.ERROR)
                DshService.postStoppedAlert(app)
                DshService.stopSelfIfRunning(app, runGen, serviceRecovery.runStopOwner)
            }
        } finally {
            runtimeLogs.flush()
        }
    }

    /** The service can disappear during backoff. Re-enter through START in that case. */
    private fun scheduleRestart(how: String, delay: Long = 0L) {
        val gen = runGen
        if (phase != Phase.STARTING) setPhase(Phase.STARTING)
        main.postDelayed({
            synchronized(this) {
                if (phase != Phase.STARTING || process != null || gen != runGen || stopGen >= gen) return@postDelayed
                when (serviceRecovery.retryTarget(DshService.isRunning)) {
                    RuntimeServiceRecovery.Retry.NONE -> return@postDelayed
                    RuntimeServiceRecovery.Retry.PROCESS -> startProcess()
                    RuntimeServiceRecovery.Retry.SERVICE -> {
                        phase = Phase.INSTALLED
                        try {
                            start(pendingEnv, pendingPhoneStorage, personalRoot = pendingPersonalRoot)
                        } catch (e: Exception) {
                            error = "could not restart $how: ${e.message}"
                            log("[dsh-app] $error", "system")
                            setPhase(Phase.ERROR)
                        }
                    }
                }
            }
        }, delay)
    }

    private fun log(line: String, stream: String, storageLine: String = line) = runtimeLogs.accept(line, stream, storageLine)

    private fun setPhase(next: Phase) {
        if (next != Phase.STARTING && next != Phase.RUNNING) network.setRun(null)
        if (next == Phase.ERROR && serviceRecovery.canRecreate) note("[dsh-app] runtime failed; system service recreation disabled")
        if (next in setOf(Phase.INSTALLED, Phase.NOT_INSTALLED, Phase.INSTALLING, Phase.ERROR)) serviceRecovery.clear()
        if (next != Phase.RUNNING) {
            managedSkillGate.retire()
            pocketGithub.setRun(null)
        }
        phase = next
        if (next == Phase.RUNNING && !runSafe && localAccessStoppedGeneration < runGen) {
            pocketGithub.setRun(runGen)
        }
        emitStatus()
        main.post { AndroidBackgroundProtection.peek()?.refresh() }
        DshService.updateNotification(app)
        DshService.refreshWakeLock()
    }

    private fun emitStatus() = synchronized(statusPublishLock) {
        emit(runtimeStatusEvent(statusSnapshot()))
    }

    private fun emit(event: Map<String, Any?>) {
        val targets = synchronized(sinks) { sinks.toList() }
        if (targets.isEmpty()) return
        main.post { targets.forEach { it.emit(event) } }
    }

    companion object {
        private const val PREFS = "dsh_runtime"
        private const val K_SAFE_STATE = "safeState"
        private const val K_SAFE_REASON = "safeReason"
        private const val K_STRIKES = "strikes"
        private const val K_FAILURE = "failure"
        private const val K_MAIN_FAILURE = "mainFailure"
        private const val K_MOVED = "movedAside"
        private const val K_AUTO_SAFE = "autoSafe"
        private const val K_WORKSPACE_RECOVERY = "workspaceRecovery"
        private const val K_SERVICE_RECOVERY = "serviceRecoveryOptions"
        private const val K_PERSONAL_ROOT = "personalRootEnabled"
        private const val K_DIRECT_ENGINE = "directEngine"
        /** Runtime version Direct failed to launch with (see [SafePolicy.directLaunchFailed]). */
        private const val K_DIRECT_FAILED = "directEngineFailedRuntime"
        private const val K_TAWC_ENGINE = "tawcEngine"
        /** Runtime version tawcroot failed to start DSH with. */
        private const val K_TAWC_FAILED = "tawcEngineFailedRuntime"
        private const val MAIN_FAILURE_LOG = "failure-normal.log"
        private const val LATEST_FAILURE_LOG = "failure-latest.log"

        @Volatile private var instance: RuntimeController? = null
        private val prewarmExecutor by lazy {
            Executors.newSingleThreadExecutor { r -> Thread(r, "dsh-runtime-init").apply { isDaemon = true } }
        }

        internal fun personalRootEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(K_PERSONAL_ROOT, RuntimeLaunchRoute.rootEnabled(null))

        /** Current phase without instantiating the controller (null when never created yet). */
        fun peekPhase(): Phase? = instance?.phase

        /** Constructs the controller and completes its initial disk/manifest probe off the main thread. */
        internal fun withReady(context: Context, onReady: (RuntimeController) -> Unit) {
            val existing = instance
            if (existing != null && existing.isInitialProbeReady) {
                onReady(existing)
                return
            }
            val appContext = context.applicationContext
            prewarmExecutor.execute {
                val ctrl = get(appContext)
                ctrl.initialProbe.await()
                onReady(ctrl)
            }
        }

        fun get(context: Context): RuntimeController =
            instance ?: synchronized(this) {
                instance ?: RuntimeController(context.applicationContext).also { instance = it }
            }
    }
}

/**
 * Serializes cold-start disk/manifest readiness off the main thread so first status reads
 * wait for the real probe instead of observing stale NOT_INSTALLED.
 */
internal class InitialProbeGate {
    private val lock = Any()
    private val readyLatch = CountDownLatch(1)
    @Volatile var isReady: Boolean = false
        private set
    private val waiters = ArrayList<() -> Unit>()

    fun complete() {
        val callbacks = synchronized(lock) {
            if (isReady) return
            isReady = true
            val list = waiters.toList()
            waiters.clear()
            list
        }
        readyLatch.countDown()
        callbacks.forEach { it() }
    }

    fun whenReady(action: () -> Unit) {
        val immediate = synchronized(lock) {
            if (isReady) true
            else {
                waiters += action
                false
            }
        }
        if (immediate) action()
    }

    fun await() {
        if (isReady) return
        runCatching { readyLatch.await() }
    }
}

/** The same accepted local failure while cleaning, after exit, or while reset still owns the disk. */
internal data class StartupFailureState(val error: String, val phase: RuntimeController.Phase) {
    companion object {
        fun of(message: String?, ownerReleased: Boolean, resetting: Boolean): StartupFailureState? {
            if (message == null) return null
            val phase = if (ownerReleased && !resetting) RuntimeController.Phase.ERROR
                else RuntimeController.Phase.STOPPING
            return StartupFailureState("start failed: $message", phase)
        }
    }
}

internal class WorkspaceRecoverySaveException(cause: Throwable? = null) :
    IllegalStateException("could not save workspace recovery mode; retry before starting", cause)

/** Worker-owned changes; status and launch use only the last successfully committed value. */
internal class WorkspaceRecoveryMode(initial: Boolean) {
    @Volatile var enabled: Boolean = initial
        private set

    fun set(next: Boolean, persist: (Boolean) -> Boolean) {
        val previous = enabled
        try {
            if (!persist(next)) throw WorkspaceRecoverySaveException()
        } catch (error: Exception) {
            // SharedPreferences updates its memory cache even when commit returns false.
            // Best-effort rollback avoids a later unrelated edit persisting that failed change.
            // A failed rollback still does not change this runtime owner's confirmed value.
            runCatching { persist(previous) }
            throw if (error is WorkspaceRecoverySaveException) error else WorkspaceRecoverySaveException(error)
        }
        enabled = next
    }

    fun applyEnvironment(environment: MutableMap<String, String>) {
        environment["DSH_APP_WORKSPACE_RECOVERY"] = if (enabled) "1" else "0"
    }
}
