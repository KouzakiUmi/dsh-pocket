package io.github.kouzakiumi.dsh_pocket.phoneui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun LazyListScope.selfChecks(scope: PhoneScope, status: PhoneStatus) {
    item("checks", "diagnostics") { scope.CheckPanel(status) }
    item("trace", "timing") { scope.TracePanel(status) }
}

@Composable
private fun PhoneScope.CheckPanel(status: PhoneStatus): Unit = with(strings) {
    val checks = model.host.checks
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf(profiles.first()) }
    var snapshot by remember { mutableStateOf<PhoneCheck?>(null) }
    var failed by remember { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf<PhoneCheck?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val selected = save
        save = null
        if (uri != null && selected != null) scope.launch {
            try {
                checks.save(uri.toString(), selected, strings)
                model.notice(commonSaved)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                model.notice(phoneSelfCheckSaveFailed)
            }
        }
    }

    fun executeCheck(command: suspend () -> PhoneCheck) {
        if (pending) return
        pending = true
        request++
        scope.launch {
            try {
                snapshot = command()
                failed = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                pending = false
            }
        }
    }

    LaunchedEffect(checks, request, pending, state.resumed) {
        if (!state.resumed || pending) return@LaunchedEffect
        val ticket = request
        while (ticket == request && !pending) {
            val last = snapshot
            if (last != null && !last.accepted && !last.active) break
            if (last?.active == true) delay(600)
            try {
                val result = checks.read()
                if (ticket != request || pending) break
                check(last?.runHandle == null || last.runHandle != result.runHandle || last.profile == result.profile)
                snapshot = result
                failed = false
                if (!result.active) break
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
                break
            }
        }
    }
    val selected = snapshot
    val active = selected?.active == true
    DshSettingsSection(title = phoneSelfCheckPartial) {
        DshSettingsRow(phoneSelfCheckRunState(selected?.state ?: "idle"))
        val reason = selected?.reason ?: selected?.verifiedSteps
            ?.firstOrNull { it.state == "fail" || it.state == "unknown" }?.reason
        if (failed || reason != null) Paragraph(phoneSelfCheckReason(
            if (failed) "unavailable" else checkReason(checkNotNull(reason))), danger = true)
        if (active && selected?.runHandle != null) {
            DshSettingsRow(phoneSelfCheckCancel, Modifier.testTag("phone-check-cancel"),
                enabled = !pending, danger = true, onClick = { executeCheck { checks.cancel(selected.runHandle) } })
        } else {
            DshSettingsRow(phoneSelfCheckProfileChoice)
            profiles.forEach { value ->
                Choice(phoneSelfCheckProfile(value), value == profile, idle && !pending, "check-$value") { profile = value }
            }
            Paragraph(scopeFor(profile))
            DshSettingsRow(phoneSelfCheckStart, Modifier.testTag("phone-check-start"),
                enabled = idle && !pending && !failed && activity != null && status.enabled && !status.busy,
                onClick = { executeCheck { checks.start(checkNotNull(activity), profile) } })
        }
        DshSettingsRow(phoneSelfCheckRefresh, enabled = !pending, onClick = { executeCheck { checks.read() } })
        if (selected != null && selected.state != "idle") {
            DshSettingsDivider()
            Paragraph(phoneSelfCheckReportProfile(selected.profile))
            Paragraph(scopeFor(selected.profile))
            selected.verifiedSteps.forEach { step ->
                DshSettingsRow(phoneSelfCheckStage(step.stage),
                    subtitle = step.reason?.let { phoneSelfCheckReason(checkReason(it)) },
                    value = phoneSelfCheckStepState(step.state))
            }
            Paragraph(phoneSelfCheckReportHint)
            DshSettingsRow(phoneSelfCheckSave, Modifier.testTag("phone-check-save"), enabled = !pending && save == null,
                onClick = {
                    save = selected
                    try {
                        export.launch("dsh-phone-self-check.md")
                    } catch (_: Exception) {
                        save = null
                        model.notice(phoneSelfCheckSaveFailed)
                    }
                })
        }
    }
}

@Composable
private fun PhoneScope.TracePanel(status: PhoneStatus): Unit = with(strings) {
    val checks = model.host.checks
    val scope = rememberCoroutineScope()
    var trace by remember { mutableStateOf<TraceTiming?>(null) }
    var handle by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val current = handle
    LaunchedEffect(checks, state.resumed, current, revision, pending) {
        if (current == null || pending) return@LaunchedEffect
        try {
            if (!state.resumed) {
                checks.cancelTrace(current)
                return@LaunchedEffect
            }
            do {
                val result = checks.trace(current)
                if (handle != current) return@LaunchedEffect
                trace = result
                error = result.reason
                if (result.active) delay(500)
            } while (result.active)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            error = "unavailable"
        }
    }
    val report = trace
    val active = current != null && report?.active != false
    DshSettingsSection(title = "$phoneControlReadScreen ×3") {
        Paragraph(phoneTraceSelfCheckScope)
        Paragraph(phoneTraceSelfCheckTiming)
        DshSettingsRow(phoneSelfCheckStepState(when {
            pending -> "running"
            error != null -> "unknown"
            active -> "running"
            else -> report?.result ?: "not_run"
        }))
        error?.let { Paragraph(phoneSelfCheckReason(checkReason(it)), danger = true) }
        if (report != null) {
            fun ms(value: Long?) = value?.let { "$it ms" } ?: phoneSelfCheckStepState("unknown")
            fun verdict(value: Boolean?) = phoneSelfCheckStepState(when (value) {
                true -> "pass"
                false -> "fail"
                null -> "unknown"
            })
            report.reads.forEach { read ->
                val observed = if (read.persisted && read.outcome != null) read.outcome == "success" else null
                DshSettingsRow("t${read.index + 1} = ${ms(read.duration)}", value = verdict(observed))
            }
            Paragraph("T = ${ms(report.elapsed)} · Σ = ${ms(report.sum)} · R = ${ms(report.remainder)}")
            DshSettingsRow("Σ + R = T", value = verdict(report.timingConsistent))
            DshSettingsRow("t₁, t₂, t₃ > 0", value = verdict(report.allPositive))
        }
        if (active && current != null) {
            DshSettingsRow(phoneSelfCheckCancel, Modifier.testTag("phone-trace-cancel"), danger = true,
                enabled = !pending, onClick = {
                    if (!pending) {
                        pending = true
                        scope.launch {
                            try {
                                checks.cancelTrace(current)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                error = "unavailable"
                            } finally {
                                revision++
                                pending = false
                            }
                        }
                    }
                })
        } else {
            DshSettingsRow(phoneSelfCheckStart, Modifier.testTag("phone-trace-start"),
                enabled = activity != null && !pending && idle && status.enabled && status.a11y.ready && !status.busy,
                onClick = {
                    if (!pending) {
                        pending = true
                        scope.launch {
                            try {
                                val reply = checks.startTrace(checkNotNull(activity))
                                handle = reply.handle.takeIf { reply.accepted }
                                trace = null
                                error = reply.reason
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                error = "unavailable"
                            } finally {
                                pending = false
                            }
                        }
                    }
                })
        }
        if (current != null) DshSettingsRow(phoneSelfCheckRefresh, enabled = !pending, onClick = { revision++ })
    }
}
