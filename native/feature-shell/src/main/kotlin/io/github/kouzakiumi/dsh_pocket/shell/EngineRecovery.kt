package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Activity
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ChatViewPrefs
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.sync.withLock

data class EngineFiles(
    val available: Boolean = false,
    val shared: Boolean = false,
    val rescue: Boolean = false,
) {
    companion object {
        fun from(raw: Map<String, Any?>) = EngineFiles(
            raw["safShareAvailable"] == true, raw["workspaceShareEnabled"] == true,
            raw["workspaceRecovery"] == true,
        )
    }
}

interface EngineRecoveryHost {
    /** Starts at most one confirmed local operation. The host rechecks the actual owner under its lock. */
    suspend fun recover(expected: EngineReport, request: EngineRecovery)
    fun openEngineFiles(activity: Activity, expected: EngineReport): Boolean
}

sealed interface EngineRecovery {
    data object Restart : EngineRecovery
    data object CancelRestart : EngineRecovery
    data object Share : EngineRecovery
    data object Maintenance : EngineRecovery
    data object Index : EngineRecovery
    data class Reset(val uiSkills: Boolean = true, val plugins: Boolean = false) : EngineRecovery
    data object Uninstall : EngineRecovery
}

val EngineReport.showSharing: Boolean
    get() = files.available && (phase != "notInstalled" || installed != null || maintenance || files.shared)

val EngineReport.hasRuntime: Boolean
    get() = phase != "notInstalled" && (installed != null || phase in setOf("error", "running"))

fun EngineReport.allows(request: EngineRecovery): Boolean {
    val stable = phase in setOf("running", "installed", "error") && rootProgress == null
    return when (request) {
        EngineRecovery.CancelRestart -> phase == "stopping" && rootProgress == RootProgress.Waiting && !maintenance
        EngineRecovery.Share -> showSharing && phase != "installing"
        EngineRecovery.Maintenance -> showSharing && phase != "installing" && (maintenance || stable)
        EngineRecovery.Restart -> phase == "running" && !maintenance && rootProgress == null
        EngineRecovery.Index -> stable && !maintenance && hasRuntime && installed != null && installed == bundled
        is SafeRepair -> stable && !maintenance && hasRuntime && installed != null && installed == bundled &&
            when (request) {
                is SafeRepair.Profile -> request.safe || safe
                is SafeRepair.Move -> request.hazards.isNotEmpty()
                is SafeRepair.Disable -> request.plugins.isNotEmpty()
                is SafeRepair.Restore -> request.plan.useful
                SafeRepair.Tawc -> !safe && phase == "error"
            }
        is EngineRecovery.Reset, EngineRecovery.Uninstall -> stable && !maintenance && hasRuntime
    }
}

enum class RecoveryFailure {
    Stop, Locked, ShareSave, IndexSave, IndexRestart, Restart;
}

class EngineRecoveryFailure(val kind: RecoveryFailure) : IllegalStateException()

internal fun EngineRecovery.errorMessage(s: L10n, cause: Exception): String =
    when ((cause as? EngineRecoveryFailure)?.kind) {
        RecoveryFailure.Stop -> s.phoneSafeStopIncomplete
        RecoveryFailure.Locked -> s.fileSharingEngineLocked
        RecoveryFailure.ShareSave -> s.fileSharingSaveFailed
        RecoveryFailure.IndexSave -> s.workspaceRecoverySaveFailed
        RecoveryFailure.IndexRestart -> s.workspaceRecoveryRestartIncomplete
        RecoveryFailure.Restart -> s.phoneSafeRestartIncomplete
        null -> when (this) {
            EngineRecovery.Uninstall -> s.localEnvUninstallFailed
            is EngineRecovery.Reset -> s.phoneEngineResetFailed
            EngineRecovery.Index -> s.workspaceRecoveryFailed
            is SafeRepair.Disable -> s.phoneSafeDisableThirdPartyFailed
            is SafeRepair.Restore -> s.phoneSafeRestoreFailed
            EngineRecovery.Share, EngineRecovery.Maintenance -> s.fileSharingErrorFailed
            else -> s.commonFailedTryAgain
        }
    }

/** Visiting Engine from a remote login must never clear its selection or change its sign-in preference.
 * A failed uninstall rolls back the decline only when the original runtime is known to remain. */
suspend fun resetLocalRuntime(
    store: PrefsStore, uninstall: Boolean, originalIntact: () -> Boolean, reset: suspend () -> Unit,
) {
    val prefs = OnboardingPrefs(store)
    val selection = ChatViewPrefs(store, "local", "local")
    val previous = viewPrefsLock.withLock { selection.loadSelection() }
    val declined = prefs.read().localDeclined
    if (uninstall) check(prefs.declineLocal(true))
    try {
        reset()
    } catch (failure: Throwable) {
        if (uninstall && !declined && originalIntact()) prefs.declineLocal(false)
        throw failure
    }
    viewPrefsLock.withLock { selection.clearSelectionIfCurrent(previous) }
}
