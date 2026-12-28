package io.github.kouzakiumi.dsh_pocket

import android.os.PowerManager
import io.github.kouzakiumi.dsh_pocket.runtime.LaunchStart
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.shell.EngineAction
import io.github.kouzakiumi.dsh_pocket.shell.EngineLaunchHost
import io.github.kouzakiumi.dsh_pocket.shell.EngineLaunchOptions
import io.github.kouzakiumi.dsh_pocket.shell.EngineRepairHost
import io.github.kouzakiumi.dsh_pocket.shell.LaunchMethod
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import io.github.kouzakiumi.dsh_pocket.shell.EngineReport
import io.github.kouzakiumi.dsh_pocket.shell.RootMaintenanceHost
import io.github.kouzakiumi.dsh_pocket.shell.ManagedEngineRun

/** The preview may inspect the runtime. Only a StandaloneChatHost may sign in to it. */
internal class PocketEngineSettings(context: android.content.Context) : RootMaintenanceHost, EngineLaunchHost,
    EngineRepairHost by PocketEngineRecovery(context.applicationContext) {
    private val applicationContext = context.applicationContext
    override fun currentRun(): ManagedEngineRun? {
        val controller = runtime
        controller.awaitInitialProbe()
        return controller.withRunningEngine { url, token, current ->
            val status = controller.statusSnapshot()
            val runId = (status["networkRunId"] as? Int)?.takeIf { it > 0 }
            ManagedEngineRun(url, token, status["mode"] != "normal", readNetworkBlock = {
                val exempt = applicationContext.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(applicationContext.packageName)
                if (runId == null || exempt != false) null else {
                    val live = controller.statusSnapshot()
                    (live["networkBlockedAt"] as? Long)?.takeIf { live["networkRunId"] == runId }
                }
            }, direct = status["directEngineActive"] == true, ownsProcess = current)
        }
    }

    private val runtime get() = RuntimeController.get(applicationContext)
    override fun read() = EngineReport.from(runtime.status())
    override fun readAtLaunch(): EngineReport {
        if (LaunchStart.decided != null) return read()
        val initial = read()
        if (initial.phase != "installed" || initial.safe || initial.maintenance || initial.rootProgress != null) {
            return initial
        }
        // The launch worker posts its decision to main. Wait on the observer's IO thread only.
        // On timeout expose manual controls. A later start is still delivered by observe().
        LaunchStart.awaitDecision(1_000L)
        return read()
    }

    override fun observe(onChange: () -> Unit): () -> Unit {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        var active = true
        var subscribed: RuntimeController? = null
        val sink = RuntimeController.EventSink { event ->
            if (active && event["type"] == "status") onChange()
        }
        RuntimeController.withReady(applicationContext) { controller ->
            main.post {
                if (active) {
                    subscribed = controller
                    controller.addSink(sink)
                    onChange()
                }
            }
        }
        return {
            active = false
            subscribed?.removeSink(sink)
        }
    }
    override fun automaticSafeMode(enabled: Boolean) = runtime.setAutoSafe(enabled)

    override fun launchOptions() = EngineLaunchOptions.from(runtime.status())

    override fun changeLaunch(expected: EngineLaunchOptions, method: LaunchMethod, enabled: Boolean): EngineLaunchOptions {
        val controller = runtime
        controller.awaitInitialProbe()
        return synchronized(controller) {
            val live = EngineLaunchOptions.from(controller.statusSnapshot())
            check(live == expected && live.canChange(method) && live.checked(method) != enabled &&
                !controller.rootMaintenanceBlocksRuntime())
            when (method) {
                LaunchMethod.Root -> controller.setPersonalRoot(enabled)
                LaunchMethod.Direct -> controller.setDirectEngine(enabled)
                LaunchMethod.Tawc -> controller.setTawcEngine(enabled)
            }
            EngineLaunchOptions.from(controller.statusSnapshot()).also { current ->
                check(current.checked(method) == enabled)
            }
        }
    }

    override fun openMaintenanceFiles(activity: android.app.Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed && runtime.isRootfsSafeForMaintenance() &&
            io.github.kouzakiumi.dsh_pocket.files.saf.SafDocumentsUi.open(applicationContext, activity, "rootfs")

    override suspend fun disableMaintenance(expected: EngineReport) {
        val controller = runtime
        controller.awaitInitialProbe()
        suspendCoroutine<Unit> { done ->
            synchronized(controller) {
                check(expected.maintenance && EngineReport.from(controller.statusSnapshot()) == expected)
                // Retire open documents and revoke SAF grants through the original runtime barrier.
                controller.setRootMaintenance(false) { failure ->
                    if (failure == null) done.resume(Unit) else done.resumeWithException(failure)
                }
            }
        }
    }

    override suspend fun perform(action: EngineAction, expected: EngineReport) {
        val controller = runtime
        controller.awaitInitialProbe()
        fun validate() {
            val live = EngineReport.from(controller.statusSnapshot())
            check(live == expected && action in live.actions() && !controller.rootMaintenanceBlocksRuntime())
        }
        if (action == EngineAction.INSTALL) {
            return suspendCoroutine { done ->
                val blocked = synchronized(controller) {
                    validate()
                    controller.installWithService(dropKept = false) { failure ->
                        if (failure == null) done.resume(Unit) else done.resumeWithException(failure)
                    }
                }
                if (blocked != null) done.resumeWithException(IllegalStateException(blocked))
            }
        }
        synchronized(controller) {
            validate()
            if (action == EngineAction.RECHECK) {
                // This only observes the existing marker. Even success requires a separate start decision.
                check(controller.recheckRootCleanup())
            } else if (action == EngineAction.STOP) {
                controller.stop()
            } else {
                val mode = when (action) {
                    EngineAction.SAFE -> "safe"
                    EngineAction.NORMAL -> "normal"
                    else -> null
                }
                LaunchStart.startWithPreferences(applicationContext, controller, mode)
            }
        }
    }
}
