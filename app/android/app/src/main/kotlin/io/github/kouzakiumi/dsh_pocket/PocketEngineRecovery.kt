package io.github.kouzakiumi.dsh_pocket

import android.app.Activity
import android.content.Context
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.files.saf.*
import io.github.kouzakiumi.dsh_pocket.runtime.*
import io.github.kouzakiumi.dsh_pocket.shell.*
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex

/** Owns the user-confirmed sequence even if its originating page is popped during a stop.
 * No guest RPC, remote login or unscoped service STOP is involved. */
internal class PocketEngineRecovery(private val app: Context) : EngineRepairHost {
    private val runtime get() = RuntimeController.get(app)
    private val prefs by lazy { FlutterSharedPrefsStore(app) }
    private val writing = Mutex()

    override suspend fun inspect(expected: EngineReport): EngineRepairPlan {
        runtime.awaitInitialProbe()
        verify(expected)
        check(expected.hasRuntime && !expected.maintenance && expected.rootProgress == null)
        val plugins = suspendCoroutine<List<String>> { done -> runtime.thirdPartyPlugins { done.resume(it) } }
        val hazards = suspendCoroutine<List<EngineHazard>> { done ->
            runtime.safePreflight { rows ->
                done.resume(rows.mapNotNull { entry ->
                    val path = entry["path"] as? String ?: return@mapNotNull null
                    if (path in SafeMode.MOVABLE) EngineHazard(path, entry["kind"] == "homePatch") else null
                })
            }
        }
        val restore = suspendCoroutine<EngineRestorePlan?> { done ->
            runtime.lastKnownGoodStatus { done.resume(EngineRestorePlan.from(it)) }
        }
        return synchronized(runtime) {
            verify(expected)
            EngineRepairPlan.from(runtime.statusSnapshot(), plugins, hazards, restore)
        }
    }

    override fun failureLog(expected: EngineReport): List<String> {
        verify(expected)
        val source = runtime.failureLog().ifEmpty { runtime.diagnosticLogs().takeLast(300) }
        val guard = LogRedactor()
        val lines = source.map { LogRedactor.redact(guard.line(it)).take(4096) }
        verify(expected)
        return lines
    }

    override fun engineLogs(): Flow<List<String>> = callbackFlow<Unit> {
        val sink = RuntimeController.EventSink { event -> if (event["type"] == "logs") trySend(Unit) }
        runtime.addSink(sink)
        trySend(Unit)
        awaitClose { runtime.removeSink(sink) }
    }.conflate().map { runtime.diagnosticLogs() }.flowOn(Dispatchers.IO)

    override fun openEngineFiles(activity: Activity, expected: EngineReport): Boolean {
        if (activity.isFinishing || activity.isDestroyed || !expected.showSharing) return false
        val scope = when {
            expected.maintenance && runtime.isRootfsSafeForMaintenance() -> "rootfs"
            !expected.maintenance && expected.files.shared -> "workspace"
            else -> return false
        }
        // DocumentsUI queries the provider for the current scope. Never grant an arbitrary tree here.
        return SafDocumentsUi.open(app, activity, scope)
    }

    override suspend fun recover(expected: EngineReport, request: EngineRecovery) {
        currentCoroutineContext().ensureActive()
        check(expected.allows(request) && writing.tryLock())
        try {
            withContext(NonCancellable + Dispatchers.IO) {
                runtime.awaitInitialProbe()
                synchronized(runtime) { verify(expected) }
                when (request) {
                    EngineRecovery.CancelRestart -> synchronized(runtime) {
                        verify(expected)
                        check(runtime.stopAttachedRoot())
                    }
                    EngineRecovery.Restart -> restart(expected)
                    is SafeRepair -> repair(expected, request)
                    EngineRecovery.Share -> write(expected) {
                        runtime.setWorkspaceShare(!expected.files.shared, it)
                    }
                    EngineRecovery.Maintenance -> {
                        val ready = if (expected.maintenance) expected else stopAndWait(expected)
                        write(ready) { runtime.setRootMaintenance(!expected.maintenance, it) }
                    }
                    EngineRecovery.Index -> {
                        val ready = stopAndWait(expected)
                        val changed = ready.files.copy(rescue = !ready.files.rescue)
                        write(ready) { runtime.setWorkspaceRecovery(changed.rescue, it) }
                        start(ready.copy(files = changed), null, RecoveryFailure.IndexRestart)
                    }
                    is EngineRecovery.Reset, EngineRecovery.Uninstall -> reset(stopAndWait(expected), request)
                }
            }
        } catch (_: RuntimeNotStoppedException) {
            throw EngineRecoveryFailure(RecoveryFailure.Stop)
        } catch (_: RootMaintenanceActiveException) {
            throw EngineRecoveryFailure(RecoveryFailure.Locked)
        } catch (_: SafShareSaveException) {
            throw EngineRecoveryFailure(RecoveryFailure.ShareSave)
        } catch (_: WorkspaceRecoverySaveException) {
            throw EngineRecoveryFailure(RecoveryFailure.IndexSave)
        } finally {
            writing.unlock()
        }
    }

    private fun snapshot() = EngineReport.from(runtime.statusSnapshot())
    private fun verify(expected: EngineReport) {
        check(snapshot() == expected)
    }

    private suspend fun write(expected: EngineReport, change: ((Throwable?) -> Unit) -> Unit) =
        suspendCoroutine<Unit> { result ->
            synchronized(runtime) {
                verify(expected)
                change { error ->
                    if (error == null) result.resume(Unit) else result.resumeWithException(error)
                }
            }
        }

    private suspend fun stopAndWait(expected: EngineReport): EngineReport {
        if (expected.phase == "running") {
            synchronized(runtime) {
                verify(expected)
                check(runtime.withRunningEngine { _, _, current -> current() } == true)
                if (!runtime.stopAttachedRoot()) check(runtime.stopProcess())
            }
            if (withTimeoutOrNull(20_000) {
                    while (runtime.phase == RuntimeController.Phase.STOPPING) delay(100)
                    true
                } != true) throw RuntimeNotStoppedException()
        }
        return synchronized(runtime) {
            val ready = snapshot()
            val idle = if (expected.phase == "running") expected.copy(phase = "installed") else expected
            if (ready != idle || ready.phase !in setOf("installed", "error") ||
                runtime.rootMaintenanceBlocksRuntime() || ready.rootProgress != null ||
                PersonalRootSession.markerState(File(app.filesDir, "runtime")) !=
                    PersonalRootSession.Companion.MarkerState.ABSENT) throw RuntimeNotStoppedException()
            ready
        }
    }

    private suspend fun restart(expected: EngineReport, mode: String? = null) {
        synchronized(runtime) {
            verify(expected)
            val root = runtime.statusSnapshot()["rootRestartOwner"] as? String
            if (root != null) {
                // A refused ticket is final. A second, generic restart could target another run.
                check(runtime.requestRootRestart(root, mode,
                    storage = prefs.boolean("phone_storage") == true && PhoneStorage.isGranted(app),
                    visual = prefs.boolean("visual_replies") != false))
                return
            }
        }
        start(stopAndWait(expected), mode, RecoveryFailure.Restart)
    }

    private suspend fun repair(expected: EngineReport, request: SafeRepair) {
        if (request is SafeRepair.Profile) {
            restart(expected, if (request.safe) "safe" else "normal")
            return
        }
        // A repair can outlive its dialog. A changed set of plugins or a newer backup requires a new choice.
        check(inspect(expected).matches(request))
        val inactiveProfile = expected.safe && expected.phase == "running" &&
            (request is SafeRepair.Restore || request is SafeRepair.Disable)
        val ready = if (inactiveProfile) expected else stopAndWait(expected)
        if (ready != expected) check(inspect(ready).matches(request))
        when (request) {
            is SafeRepair.Move -> write(ready) { done ->
                runtime.moveAside(request.hazards.map { it.path }) { _, error -> done(error) }
            }
            is SafeRepair.Restore -> write(ready) { done ->
                runtime.restoreLastKnownGood(approved = { EngineRestorePlan.from(it) == request.plan }) { _, error ->
                    done(error)
                }
            }
            is SafeRepair.Disable -> write(ready) { done ->
                runtime.disableThirdPartyPlugins(request.plugins) { _, error -> done(error) }
            }
            SafeRepair.Tawc -> synchronized(runtime) {
                verify(ready)
                val raw = runtime.statusSnapshot()
                check(raw["tawcRecoveryAvailable"] == true && EngineLaunchOptions.from(raw).canChange(LaunchMethod.Tawc))
                runtime.setTawcEngine(true)
            }
            is SafeRepair.Profile -> error("Profile changes have no file operation")
        }
        val mode = if (request is SafeRepair.Move) "safe" else "normal"
        try {
            restart(ready, mode)
        } catch (_: Exception) {
            throw EngineRecoveryFailure(RecoveryFailure.Restart)
        }
    }

    private fun start(ready: EngineReport, mode: String?, failure: RecoveryFailure) {
        try {
            synchronized(runtime) {
                verify(ready)
                check(EngineAction.START in ready.actions())
                LaunchStart.startWithPreferences(app, runtime, mode)
            }
        } catch (_: Exception) {
            throw EngineRecoveryFailure(failure)
        }
    }

    private suspend fun reset(ready: EngineReport, request: EngineRecovery) {
        val keep = buildSet {
            if (request is EngineRecovery.Reset) {
                if (request.uiSkills) add(ResetKeep.UI_AND_SKILLS)
                if (request.plugins) add(ResetKeep.PLUGINS_AND_SETTINGS)
            } else check(request == EngineRecovery.Uninstall)
        }
        resetLocalRuntime(prefs, request == EngineRecovery.Uninstall, originalIntact = {
            val now = snapshot()
            ready.installed != null && now.installed == ready.installed && now.generation == ready.generation
        }) {
            write(ready) { runtime.reset(keep, it) }
        }
    }
}
