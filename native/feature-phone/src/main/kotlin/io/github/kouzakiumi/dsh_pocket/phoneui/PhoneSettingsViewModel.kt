package io.github.kouzakiumi.dsh_pocket.phoneui

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class PhoneUiState(
    val snapshot: PhoneSnapshot? = null,
    val live: PhoneStatus? = null,
    val resumed: Boolean = false,
    val failed: Boolean = false,
    val streamFailed: Boolean = false,
    val loading: Boolean = false,
    val active: Set<PhoneChange> = emptySet(),
    val pending: PhoneChange? = null,
    val retained: Set<String> = emptySet(),
    val records: List<PhoneLog> = emptyList(),
    val historyFailed: Boolean = false,
    val shell: AndroidShell? = null,
    val shellFailed: Boolean = false,
    val notice: String? = null,
    val screen: PhoneResult? = null,
    val needsRestart: Boolean = false,
    val offerGuide: Boolean = false,
    val accessibilityAttemptFailed: Boolean = false,
    val skillsRevision: Long = 0,
) {
    val ready get() = resumed && !failed && !streamFailed && snapshot != null
    val idle get() = ready && active.isEmpty() && pending == null

    fun withStatus(next: PhoneStatus): PhoneUiState {
        if ((live?.statusRevision ?: 0) >= next.statusRevision) return this
        return copy(
            live = next,
            snapshot = snapshot?.copy(status = next),
            pending = pending?.takeIf { it.stillCurrent(next) },
            screen = screen?.takeIf { next.enabled && next.a11y.ready },
            offerGuide = offerGuide && next.enabled,
            accessibilityAttemptFailed = accessibilityAttemptFailed && next.enabled && !next.a11y.enabled,
        )
    }

    /** A pushed status may already be newer than a read started on resume. */
    fun withRead(data: PhoneSnapshot, engine: EngineState, returnedFromAccessibility: Boolean): PhoneUiState {
        val updated = withStatus(data.status)
        val status = updated.live ?: data.status
        return updated.copy(
            snapshot = data.copy(status = status, engine = engine),
            failed = false, loading = false, needsRestart = needsRestart && engine.running,
            accessibilityAttemptFailed = status.enabled && !status.a11y.enabled &&
                (returnedFromAccessibility || updated.accessibilityAttemptFailed),
        )
    }

    /** A change in status cannot make an old confirmation valid again. */
    private fun PhoneChange.stillCurrent(status: PhoneStatus): Boolean = when (this) {
        is PhoneChange.Master -> !status.enabled
        is PhoneChange.SelectOperator -> status.enabled && status.bridgeListening && !status.busy
        is PhoneChange.Policy -> edit !is PolicyEdit.Lift || !edit.enabled || !status.busy
        is PhoneChange.Shell -> status.enabled
        is PhoneChange.Mode -> status.enabled && channel in status.background.channels
        PhoneChange.PrepareRoot -> status.enabled && PhoneChannel.Root in status.background.channels
        is PhoneChange.Restore -> status.enabled &&
            (status.background.privileged?.grantPath ?: status.a11yKeeper.path) == expectedPath
        else -> true
    }

    fun canSubmit(change: PhoneChange): Boolean {
        if (!resumed || change in active) return false
        if (change is PhoneChange.Task && change.command == TaskCommand.Stop) {
            return live?.visibleTasks?.any { it.id == change.id } == true
        }
        if (change == PhoneChange.StopShell) return true
        val current = snapshot ?: return false
        if (!ready && !change.urgent || active.isNotEmpty() && !change.urgent) return false
        return when (change) {
            is PhoneChange.Master -> change.enabled != current.status.enabled && (!change.enabled || !current.engine.safeMode)
            is PhoneChange.Policy -> current.policies == change.before && change.before.allows(change.edit, current.status.busy)
            is PhoneChange.Shell -> shell == change.before && shell?.supported == true && (!change.enabled || current.status.enabled)
            is PhoneChange.Mode -> change.channel == PhoneChannel.Off ||
                current.status.enabled && current.status.background.androidOk && change.channel in current.status.background.channels
            is PhoneChange.Keep -> current.status.enabled && change.channel == current.status.background.current
            is PhoneChange.Acknowledge -> current.status.taskInterruption.canAcknowledge &&
                change.batchToken == current.status.taskInterruption.batchToken
            is PhoneChange.Task -> when (change.command) {
                TaskCommand.Resume -> current.status.recovery.any { it.id == change.id && it.canResume }
                TaskCommand.Cleanup -> current.status.recovery.any { it.id == change.id && it.canClean }
                else -> current.status.visibleTasks.any { it.id == change.id && it.active }
            }
            is PhoneChange.SelectOperator -> current.status.enabled && current.status.bridgeListening &&
                !current.status.busy && current.engine.phase == "running" && !current.engine.safeMode &&
                current.options.disclosureAccepted && !loading
            PhoneChange.ScreenRead -> idle && current.status.enabled && current.status.a11y.ready &&
                current.status.notifications && current.status.confirmationNotifications
            else -> true
        }
    }
}

internal fun PhoneChange.needsConfirmation(snapshot: PhoneSnapshot): Boolean = when (this) {
    is PhoneChange.Master -> enabled && !snapshot.options.disclosureAccepted
    is PhoneChange.SelectOperator -> true
    is PhoneChange.Policy -> when (edit) {
        is PolicyEdit.Confirm -> edit.mode == Confirmation.Always
        is PolicyEdit.Rule -> edit.next.ordinal > before.rule(edit.pkg).ordinal
        is PolicyEdit.Always -> edit.enabled
        is PolicyEdit.Allow -> edit.add
        is PolicyEdit.Lift -> edit.enabled
        else -> false
    }
    is PhoneChange.Shell -> enabled && (!before.enabled || backend != before.backend)
    is PhoneChange.Mode -> channel == PhoneChannel.Root
    is PhoneChange.Restore, PhoneChange.PrepareRoot -> true
    else -> false
}

/** The composition owns one store per host/connection. A stale dialog cannot target a later store. */
internal class PhoneSettingsViewModel(val host: PhoneSettingsHost) : ViewModel() {
    private val mutable = MutableStateFlow(PhoneUiState())
    val state = mutable.asStateFlow()
    private var ui: PhoneUiState
        get() = mutable.value
        set(value) { mutable.value = value }
    private var observer: Job? = null
    private var attach: Job? = null
    private var foreground = 0L
    private var readRequest = 0L
    private var logRequest = 0L
    private var shellRequest = 0L
    private var engineEvent = 0L
    private var actionId = 0L
    private var shellVisible = false
    private var accessibilityLaunch: Long? = null

    fun openedAccessibility() {
        accessibilityLaunch = foreground
    }

    fun resume(activity: Activity?) {
        foreground++
        ui = ui.copy(resumed = true, streamFailed = false)
        observer?.cancel()
        observer = viewModelScope.launch {
            try {
                host.events().collect { change ->
                    when (change) {
                        is PhoneEvent.Status -> {
                            val old = ui.live
                            ui = ui.withStatus(change.value)
                            if (old != null && old.visibleTasks.any { task ->
                                    ui.live?.visibleTasks?.none { it.id == task.id } == true
                                }) readHistory()
                        }
                        is PhoneEvent.Engine -> {
                            engineEvent++
                            ui = ui.copy(
                                snapshot = ui.snapshot?.copy(engine = change.value),
                                pending = ui.pending?.takeUnless {
                                    it is PhoneChange.Master && change.value.safeMode ||
                                        it is PhoneChange.SelectOperator && (change.value.safeMode || change.value.phase != "running")
                                },
                                needsRestart = ui.needsRestart && change.value.running,
                            )
                        }
                        PhoneEvent.SkillsChanged -> ui = ui.copy(skillsRevision = ui.skillsRevision + 1)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ui = ui.copy(streamFailed = true, pending = null)
            }
        }
        attach?.cancel()
        if (activity != null) attach = viewModelScope.launch {
            try {
                host.attach(activity)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ui = ui.copy(streamFailed = true, pending = null)
            }
        }
        refresh()
    }

    fun pause() {
        foreground++
        observer?.cancel()
        attach?.cancel()
        ui = ui.copy(resumed = false, pending = null, screen = null, offerGuide = false)
    }

    override fun onCleared() {
        pause()
        host.retire()
    }

    fun refresh() {
        if (!ui.resumed) return
        val request = ++readRequest
        val runtime = engineEvent
        val owner = foreground
        ui = ui.copy(loading = true, pending = null)
        viewModelScope.launch {
            try {
                val data = host.read()
                if (owner != foreground || request != readRequest) return@launch
                val engine = if (runtime == engineEvent) data.engine else ui.snapshot?.engine ?: data.engine
                val returned = accessibilityLaunch?.let { it != owner } == true
                ui = ui.withRead(data, engine, returned)
                if (returned) accessibilityLaunch = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (request == readRequest && owner == foreground) {
                    ui = ui.copy(loading = false, failed = true, pending = null)
                }
            }
        }
        readHistory()
        if (shellVisible) readShell()
    }

    fun setShellVisible(visible: Boolean) {
        shellVisible = visible
        if (visible && ui.resumed) readShell()
    }

    private fun readShell() {
        val request = ++shellRequest
        val owner = foreground
        viewModelScope.launch {
            try {
                val result = host.shell()
                if (owner == foreground && request == shellRequest) {
                    ui = ui.copy(shell = result, shellFailed = !result.supported,
                        pending = ui.pending?.takeUnless { it is PhoneChange.Shell && it.before != result })
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (owner == foreground && request == shellRequest) {
                    ui = ui.copy(shellFailed = true, shell = null, pending = null)
                }
            }
        }
    }

    private fun readHistory() {
        val request = ++logRequest
        val owner = foreground
        viewModelScope.launch {
            try {
                val entries = host.history()
                if (request == logRequest && owner == foreground) ui = ui.copy(records = entries, historyFailed = false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (request == logRequest && owner == foreground) ui = ui.copy(historyFailed = true)
            }
        }
    }

    fun dismiss() {
        if (PhoneChange.ScreenRead in ui.active) actionId++
        ui = ui.copy(pending = null, screen = null, notice = null, offerGuide = false)
    }
    fun notice(value: String?) { ui = ui.copy(notice = value) }

    fun request(change: PhoneChange, strings: L10n) {
        if (ui.pending != null && !change.urgent || !ui.canSubmit(change)) return
        val current = ui.snapshot
        if (current != null && change.needsConfirmation(current)) {
            ui = ui.copy(pending = change, notice = null)
        } else perform(change, strings)
    }

    fun confirm(change: PhoneChange, strings: L10n) {
        if (ui.pending !== change) return
        ui = ui.copy(pending = null)
        if (!ui.canSubmit(change)) return
        perform(if (change is PhoneChange.Master) change.copy(consent = true) else change, strings)
    }

    private fun perform(change: PhoneChange, strings: L10n) {
        val owner = foreground
        val id = ++actionId
        ui = ui.copy(active = ui.active + change, pending = null, notice = null)
        viewModelScope.launch {
            val reply = try {
                host.apply(change)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                PhoneResult(false)
            } finally {
                ui = ui.copy(active = ui.active - change)
            }
            if (reply.ok && change is PhoneChange.Policy && change.edit is PolicyEdit.Rule) {
                ui = ui.copy(retained = ui.retained + change.edit.pkg)
            }
            if (owner == foreground && id == actionId) {
                val switching = (change as? PhoneChange.Master)?.takeIf { reply.ok }
                ui = ui.copy(
                    notice = strings.feedback(change, reply, ui.snapshot?.engine),
                    screen = if (change == PhoneChange.ScreenRead && ui.live?.a11y?.ready == true) reply else null,
                    needsRestart = ui.needsRestart || switching != null && ui.snapshot?.engine?.running == true &&
                        ui.snapshot?.engine?.safeMode == false,
                    offerGuide = switching?.enabled == true &&
                        ui.snapshot?.options?.backgroundGuideSeen == false,
                )
            }
            if (ui.resumed) refresh()
        }
    }
}

private fun L10n.feedback(change: PhoneChange, result: PhoneResult, engine: EngineState?): String? {
    if (change == PhoneChange.ScreenRead) return null
    if (result.pending) return if ((change as? PhoneChange.Restore)?.expectedPath == "suiPermission") {
        a11yRestoreWaitingSui
    } else a11yRestoreWaiting
    if (!result.ok) return result.reason?.takeIf { it.isNotBlank() } ?: result.errorCode?.let { shellError(it) } ?: when (change) {
        is PhoneChange.Master -> if (change.enabled) phoneEnableFailed else phoneDisableFailed
        is PhoneChange.Task -> when (change.command) {
            TaskCommand.Stop -> phoneStopFailed
            TaskCommand.Cleanup -> phoneCleanupRetryFailed
            else -> phoneResumeTaskFailed
        }
        is PhoneChange.Policy -> when (change.edit) {
            is PolicyEdit.Allow, is PolicyEdit.Always -> phoneAlwaysAllowSaveFailed
            is PolicyEdit.Rule -> phoneAppRulesSaveFailed
            else -> phoneConfirmSaveFailed
        }
        is PhoneChange.Acknowledge, PhoneChange.RetryStorage -> phoneInterruptionActionFailed
        else -> phoneActionFailedLater
    }
    return when (change) {
        is PhoneChange.Master -> when {
            change.enabled && engine?.running == true -> pluginsEnabledRestartLocal
            change.enabled -> phoneControlEnabledPending
            engine?.running == true && !engine.safeMode -> pluginsDisabledRestartLocal
            else -> phoneDisabled
        }
        is PhoneChange.Mode -> if (change.channel == PhoneChannel.Off) phoneDndDisabled else phoneDndEnabled
        is PhoneChange.Pairing -> if (change.target == SetupTarget.Dnd) phoneDndPairingNotificationSent else null
        is PhoneChange.Pair -> if (change.target == SetupTarget.Dnd) phoneDndPairedConnect else null
        is PhoneChange.Policy -> when (val edit = change.edit) {
            is PolicyEdit.Lift -> if (edit.enabled) phoneUnlockOnNotice(label(edit.item)) else phoneUnlockOffNotice(label(edit.item))
            else -> commonSaved
        }
        is PhoneChange.SelectOperator, PhoneChange.ClearOperator -> commonSaved
        PhoneChange.StopShell -> commonStopped
        else -> null
    }
}
