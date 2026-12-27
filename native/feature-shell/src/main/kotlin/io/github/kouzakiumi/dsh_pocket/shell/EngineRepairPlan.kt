package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

interface EngineRepairHost : EngineRecoveryHost {
    suspend fun inspect(expected: EngineReport): EngineRepairPlan
    fun failureLog(expected: EngineReport): List<String>
    fun engineLogs(): kotlinx.coroutines.flow.Flow<List<String>>
}

sealed interface SafeRepair : EngineRecovery {
    data class Profile(val safe: Boolean) : SafeRepair
    data class Move(val hazards: List<EngineHazard>) : SafeRepair
    data class Disable(val plugins: List<String>) : SafeRepair
    data class Restore(val plan: EngineRestorePlan) : SafeRepair
    data object Tawc : SafeRepair
}

/** Only the paths enumerated by SafeMode.preflight are eligible. Never accept a path from an editor. */
data class EngineHazard(val path: String, val patch: Boolean)

data class EngineRestorePlan(
    val at: Long?, val disable: List<String>, val changed: List<String>, val enable: List<String>,
    val patchChanged: Boolean, val useful: Boolean,
) {
    companion object {
        fun from(data: Map<String, Any?>): EngineRestorePlan? {
            if (data["available"] != true) return null
            return EngineRestorePlan((data["at"] as? Number)?.toLong(), data.names("disable"),
                data.names("changed"), data.names("enable"), data["patchChanged"] == true, data["empty"] == false)
        }
    }
}

private fun Map<*, *>.names(key: String): List<String> =
    (get(key) as? List<*>)?.filterIsInstance<String>().orEmpty()

enum class EngineFailureKind(val key: String) {
    Launch("launchFailed"), Startup("startupFailed"), Early("crashedEarly"), Late("crashedLate"),
    Killed("killed"), Full("noSpace");

    internal fun title(s: L10n) = when (this) {
        Launch -> s.phoneFailureLaunch
        Startup -> s.phoneFailureStartup
        Early -> s.phoneFailureCrashedEarly
        Late -> s.phoneFailureCrashedLate
        Killed -> s.phoneFailureKilled
        Full -> s.commonStorageFull
    }
}

/** The confirmation surface sees names and classification only. Raw errors, logs and keys stay on the host. */
data class EngineRepairPlan(
    val thirdParty: List<String>, val hazards: List<EngineHazard>, val restore: EngineRestorePlan?,
    val failure: EngineFailureKind?, val failedSafe: Boolean, val reason: String?,
    val suspects: List<String>, val requires: List<String>, val tawc: Boolean,
    val showFailure: Boolean,
) {
    fun matches(request: SafeRepair): Boolean = when (request) {
        is SafeRepair.Restore -> restore == request.plan && request.plan.useful
        is SafeRepair.Disable -> thirdParty.isNotEmpty() && thirdParty == request.plugins
        is SafeRepair.Move -> hazards.isNotEmpty() && hazards == request.hazards
        is SafeRepair.Profile -> true
        SafeRepair.Tawc -> tawc
    }

    internal fun explanation(s: L10n, safe: Boolean): String = when {
        safe && reason == "auto" -> if (suspects.isEmpty()) s.phoneSafeReasonStartup else
            s.phoneSafeReasonPlugins(suspects.take(2).joinToString(s.phoneListSeparator))
        safe && reason == "probation" -> s.phoneSafeReasonProbation
        safe -> s.phoneSafeReasonManual
        failure == EngineFailureKind.Killed -> s.phoneFailureKilledHint
        failure == EngineFailureKind.Full -> s.phoneFailureNoSpaceHint
        failure == EngineFailureKind.Launch -> if (tawc) s.phoneFailureTawcHint else s.phoneFailureLaunchHint
        suspects.isNotEmpty() -> s.phoneFailurePlugins(suspects.take(2).joinToString(s.phonePluginQuoteSeparator))
        requires.isNotEmpty() -> s.phoneFailureRequired(requires.take(3).joinToString(s.phoneListSeparator))
        else -> s.phoneFailureFatal
    }

    internal fun draft(s: L10n): String {
        val what = when (failure) {
            null -> s.stateSafeManualEntry
            EngineFailureKind.Startup -> s.stateSafeStartupFailed
            EngineFailureKind.Early -> s.stateSafeCrashedEarly
            EngineFailureKind.Late -> s.stateSafeCrashedLate
            EngineFailureKind.Killed -> s.stateSafeKilled
            EngineFailureKind.Launch -> s.phoneFailureLaunch
            EngineFailureKind.Full -> s.commonStorageFull
        }
        val issue = when {
            failure == null || failure == EngineFailureKind.Launch -> what
            suspects.isNotEmpty() -> s.stateSafeSuspectPlugins(what, suspects.take(3).joinToString(s.stateListSeparator))
            requires.isNotEmpty() -> s.stateSafePreflightFailed(what, requires.take(3).joinToString(s.stateListSeparator))
            else -> what
        }
        return s.stateSafeRepairPrompt(issue)
    }

    companion object {
        fun from(raw: Map<String, Any?>, plugins: List<String>, hazards: List<EngineHazard>,
                 restore: EngineRestorePlan?): EngineRepairPlan {
            val failure = (raw["failure"] ?: raw["mainFailure"]) as? Map<*, *> ?: emptyMap<String, Any?>()
            return EngineRepairPlan(plugins, hazards, restore,
                EngineFailureKind.entries.firstOrNull { it.key == failure["kind"] }, failure["safeMode"] == true,
                raw["safeReason"]?.takeIf { it == "auto" || it == "probation" } as? String,
                (failure.names("suspects") + failure.names("recent")).distinct(), failure.names("requiredRows"),
                raw["tawcRecoveryAvailable"] == true && raw["personalRootEnabled"] != true,
                raw["failure"] != null && raw["phase"] in setOf("error", "installed") &&
                    !(raw["phase"] == "error" && (raw["error"] as? String)?.trim()?.startsWith("start failed:") == true))
        }
    }
}
