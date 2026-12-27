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
import kotlinx.coroutines.sync.Mutex

/** Owns the user-confirmed sequence even if its originating page is popped during a stop.
 * No guest RPC, remote login or unscoped service STOP is involved. */
internal class PocketEngineRecovery(private val app: Context) : EngineRecoveryHost {
    private val runtime get() = RuntimeController.get(app)
    private val prefs by lazy { FlutterSharedPrefsStore(app) }
    private val writing = Mutex()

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
