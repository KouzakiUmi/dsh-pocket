package io.github.kouzakiumi.dsh_pocket.phoneui

import android.app.Activity
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

interface PhoneChecksHost {
    suspend fun read(): PhoneCheck
    suspend fun start(activity: Activity, profile: String): PhoneCheck
    suspend fun cancel(handle: String): PhoneCheck
    suspend fun startTrace(activity: Activity): TraceStart
    suspend fun trace(handle: String): TraceTiming
    suspend fun cancelTrace(handle: String): Boolean
    suspend fun save(uri: String, report: PhoneCheck, strings: L10n)
    fun stop()
}

internal val profiles = listOf("probe_b", "target_c1", "target_c2")
private val checkStages = listOf(
    "device", "channel", "display", "input_probe", "launch", "tree", "tap", "scroll",
    "back", "text_ascii", "text_zh", "capture", "continuity", "main", "ocr", "cleanup",
)

@Serializable
data class CheckStep(
    val stage: String, val state: String, val observed: Boolean, val reason: String? = null, val durationMs: Long? = null,
) {
    internal fun verified(profile: String): CheckStep {
        val covered = when (stage) {
            "device", "channel", "display", "cleanup" -> profile in profiles
            "input_probe" -> profile == "probe_b"
            "launch", "tree", "tap", "main" -> profile == "target_c1" || profile == "target_c2"
            "text_ascii", "text_zh", "capture", "continuity", "ocr" -> profile == "target_c2"
            else -> false
        }
        if (!covered) return CheckStep(stage, "not_run", false)
        val valid = when {
            durationMs != null && durationMs < 0 -> false
            state == "pass" && (!observed || reason != null) -> false
            state == "not_run" && observed -> false
            stage == "main" -> state == "not_run" && reason == null ||
                state == "fail" && observed && (reason == "targetWrongMain" ||
                    profile == "target_c2" && reason == "mainSamplesChanged") ||
                state == "unknown" && profile == "target_c2" && (reason == "mainSamplesIncomplete" ||
                    observed && reason == "mainSamplesUnchanged")
            stage == "ocr" -> state == "not_run" && reason == "notInstalled"
            else -> state in setOf("not_run", "running", "pass", "fail", "skipped", "unknown", "cancelled")
        }
        return if (valid) this else CheckStep(stage, "unknown", false, "invalidResponse")
    }
}

@Serializable
data class PhoneCheck(
    val v: Int, val accepted: Boolean, val state: String, val profile: String, val steps: List<CheckStep>,
    val runHandle: String? = null, val reason: String? = null, val coverage: String,
) {
    init {
        require(v == 1 && coverage == "partial" && profile in profiles)
        require(state in setOf("idle", "running", "cleaning", "done", "cancelled"))
        require(!active || !runHandle.isNullOrBlank())
    }
    val active get() = state == "running" || state == "cleaning"

    internal val verifiedSteps get() = checkStages.map { stage ->
        (steps.singleOrNull { it.stage == stage } ?: CheckStep(stage, "unknown", false, "invalidResponse"))
            .verified(profile)
    }

    /** Export fixed enum projections and elapsed times only. Never export run IDs, screen data or errors. */
    fun report(strings: L10n) = with(strings) {
        buildString {
            appendLine("# $phoneSelfCheckTitle")
            appendLine(phoneSelfCheckPartial)
            appendLine(phoneSelfCheckReportProfile(profile))
            appendLine(scopeFor(profile))
            appendLine(phoneSelfCheckRunState(state))
            reason?.let { appendLine(phoneSelfCheckReason(checkReason(it))) }
            appendLine()
            for (step in verifiedSteps) {
                append("- ").append(phoneSelfCheckStage(step.stage)).append(" · ")
                append(phoneSelfCheckStepState(step.state))
                step.reason?.let { append(" · ").append(phoneSelfCheckReason(checkReason(it))) }
                step.durationMs?.let { append(" · ").append(it).append(" ms") }
                appendLine()
            }
        }
    }
}

internal fun L10n.scopeFor(profile: String) = when (profile) {
    "target_c2" -> phoneSelfCheckTargetC2Scope
    "target_c1" -> phoneSelfCheckTargetScope
    else -> phoneSelfCheckScope
}

internal fun checkReason(reason: String): String = when (reason) {
    "busy", "selfCheckAlreadyStarted" -> "busy"
    "unsupported", "unsupportedPeer", "inputApiUnavailable" -> "unsupported"
    "cancelled", "retired" -> "cancelled"
    "phoneDisabled" -> "disabled"
    "locked", "timeout" -> reason
    "identityChanged" -> "identity"
    "invalidResponse", "invalidArguments", "invalid" -> "invalid"
    "displayUnsupported", "displayMissing" -> "display"
    "inputWindowNotReady", "inputUnconfirmed", "inputRejected" -> "input"
    "cleanupFailed", "releasePending", "releaseUnconfirmed", "releaseFailed", "releaseQueryFailed",
    "releaseReceiptRequired", "inputProbeCleanupFailed" -> "cleanup"
    "systemOperationDenied" -> "denied"
    "targetUnavailable" -> "target_unavailable"
    "targetChanged" -> "target_changed"
    "targetCleanupPending" -> "target_cleanup"
    "targetWrongMain" -> "target_main"
    "targetReadbackMismatch" -> "target_readback"
    "treeCleanupPending" -> "tree_cleanup"
    "targetLaunchDenied" -> "target_launch"
    "targetFrameUnavailable" -> "frame_unavailable"
    "targetFrameMismatch" -> "frame_mismatch"
    "targetContinuityUnconfirmed" -> "continuity"
    "mainSamplesChanged" -> "main_changed"
    "mainSamplesUnchanged" -> "main_unchanged"
    "mainSamplesIncomplete" -> "main_incomplete"
    "notInstalled" -> "not_installed"
    "unavailable", "channelUnavailable", "deviceUnavailable" -> "unavailable"
    else -> "other"
}

@Serializable
data class TraceStart(
    val v: Int, val accepted: Boolean, @SerialName("run_handle") val handle: String? = null,
    val reason: String? = null,
)

@Serializable
data class TraceRead(
    val index: Int, val persisted: Boolean, val outcome: String? = null,
    @SerialName("duration_ms") val duration: Long? = null,
)

@Serializable
data class TraceTiming(
    val v: Int, val kind: String, val state: String, val active: Boolean, val reason: String? = null,
    @SerialName("run_handle") val handle: String,
    @SerialName("completed_reads") val completed: Int,
    val reads: List<TraceRead>,
    @SerialName("elapsed_ms") val elapsed: Long? = null,
    @SerialName("sum_ms") val sum: Long? = null,
    @SerialName("remainder_ms") val remainder: Long? = null,
    @SerialName("timing_consistent") val timingConsistent: Boolean? = null,
    @SerialName("all_positive") val allPositive: Boolean? = null,
) {
    init {
        require(v == 1 && kind == "local_read_trace" && completed in 0..3)
        require(reads.map { it.index } == listOf(0, 1, 2))
    }
    val result get() = when {
        active -> "running"
        state == "cancelled" -> "cancelled"
        timingConsistent == false -> "fail"
        state == "done" && timingConsistent == true && reason == null && completed == 3 &&
            reads.all { it.persisted && it.outcome == "success" && (it.duration ?: -1L) >= 0L } &&
            sum != null && remainder != null && remainder >= 0 && elapsed == sum + remainder &&
            sum == reads.sumOf { it.duration ?: 0 } -> "pass"
        else -> "unknown"
    }
}
