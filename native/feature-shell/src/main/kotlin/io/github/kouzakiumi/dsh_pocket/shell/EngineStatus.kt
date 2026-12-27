package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only the public handoff phase is for display. The owner and marker stay in the runtime. */
enum class RootProgress(val wire: String) {
    Stopping("stopping"), CleanupRetry("cleanupRetry"), Slow("stopSlow"), Waiting("waiting"),
    Timeout("timeout"), Review("review");

    internal fun hint(s: L10n): String = when (this) {
        Stopping -> s.rootStopWaiting
        CleanupRetry -> s.rootCleanupRetry
        Slow -> s.rootStopSlow
        Waiting -> s.rootRestartWaiting
        Timeout -> s.rootRestartTimeout
        Review -> s.rootRestartReview
    }
}

/** No environment, access token, log text or login URL crosses this screen boundary. */
data class EngineReport(
    val phase: String,
    val abi: String?,
    val installed: String?,
    val bundled: String?,
    val safe: Boolean,
    val automatic: Boolean,
    val maintenance: Boolean,
    val rootProgress: RootProgress? = null,
    val generation: Int = 0,
    val files: EngineFiles = EngineFiles(),
) {
    fun actions(): List<EngineAction> = when {
        maintenance -> emptyList()
        rootProgress == RootProgress.Review && phase == "error" -> listOf(EngineAction.RECHECK)
        rootProgress != null -> emptyList()
        phase == "running" -> listOf(EngineAction.STOP)
        phase !in setOf("installed", "error", "notInstalled") || bundled.isNullOrBlank() -> emptyList()
        installed == null || installed != bundled || phase == "notInstalled" -> listOf(EngineAction.INSTALL)
        safe -> listOf(EngineAction.START, EngineAction.NORMAL)
        else -> listOf(EngineAction.START, EngineAction.SAFE)
    }

    internal fun statusLabel(strings: L10n): String = when (phase) {
        "notInstalled" -> strings.phoneEngineNotInstalled
        "installing" -> strings.phoneEngineInstalling
        "installed" -> if (safe) strings.phoneEngineStoppedSafe else strings.commonStopped
        "starting" -> if (safe) strings.phoneEngineStartingSafe else strings.phoneEngineStarting
        "running" -> if (safe) strings.phoneSafeMode else strings.shellCurrentlyRunning
        "stopping" -> strings.commonStopping
        else -> strings.phoneEngineError
    }

    companion object {
        fun from(status: Map<String, Any?>): EngineReport = EngineReport(
            phase = status["phase"] as? String ?: error("Missing runtime phase"),
            abi = status["abi"] as? String,
            installed = status["installedVersion"] as? String,
            bundled = status["bundledVersion"] as? String,
            safe = status["mode"] == "safe",
            automatic = status["autoSafe"] as? Boolean ?: error("Missing recovery preference"),
            maintenance = status["rootMaintenanceEnabled"] == true,
            rootProgress = RootProgress.entries.firstOrNull { it.wire == status["rootRestartStep"] },
            generation = status["engineGeneration"] as? Int ?: 0,
            files = EngineFiles.from(status),
        )
    }
}

enum class EngineAction {
    INSTALL, START, STOP, SAFE, NORMAL, RECHECK;

    internal fun label(strings: L10n, report: EngineReport) = when (this) {
        INSTALL -> if (report.installed == null) strings.phoneEngineInstallRuntime else strings.commonUpdate
        START -> if (report.safe) strings.phoneSafeStartSettings else strings.phoneEngineStart
        STOP -> strings.commonStop
        SAFE -> strings.phoneSafeStartSettings
        NORMAL -> strings.phoneSafeLeave
        RECHECK -> strings.rootRestartCheck
    }
}

/** Calls may block during the initial probe and are always dispatched off the main thread. */
interface EngineSettingsHost {
    fun read(): EngineReport
    fun observe(onChange: () -> Unit): () -> Unit
    fun automaticSafeMode(enabled: Boolean)
    suspend fun perform(action: EngineAction, expected: EngineReport)
}

@Composable
internal fun EngineStatus(
    host: EngineSettingsHost, strings: L10n, login: ChatHostModel? = null,
    onRemote: (() -> Unit)? = null, onDiagnostics: (() -> Unit)? = null,
    setup: LaunchPage? = null, refreshSetup: () -> Unit = {}, skipKey: () -> Unit = {},
    sessionOwner: ChatHostModel? = login, onReset: () -> Unit = refreshSetup,
    onRepairDraft: ((ShellEntry.Repair) -> Unit)? = null,
    back: () -> Unit,
) {
    var revision by remember(host) { mutableIntStateOf(0) }
    var requested by remember(host) { mutableStateOf<Boolean?>(null) }
    var confirm by remember(host) { mutableStateOf<EngineAction?>(null) }
    var command by remember(host) { mutableStateOf<EngineAction?>(null) }
    var leaveMaintenance by remember(host) { mutableStateOf<Boolean?>(null) }
    var manualStart by rememberSaveable(host) { mutableStateOf(false) }
    var report by remember(host) { mutableStateOf<EngineReport?>(null) }
    var failed by remember(host) { mutableStateOf(false) }
    var busy by remember(host) { mutableStateOf(true) }
    var dirty by remember(host) { mutableStateOf(false) }
    val identity = sessionOwner?.loginIdentity
    var pendingRepair by remember(host, identity, report) { mutableStateOf<EngineRecovery?>(null) }
    var repair by remember(host) { mutableStateOf<EngineRecovery?>(null) }
    var repairError by remember(host) { mutableStateOf<String?>(null) }
    val canRecover = !busy && !failed && sessionOwner?.connecting != true

    LaunchedEffect(host, revision) {
        val write = requested
        val action = command
        val restart = leaveMaintenance
        val change = repair
        repairError = null
        if ((action != null && action != EngineAction.STOP && action != EngineAction.RECHECK) ||
            restart == true) manualStart = true
        val expected = report
        try {
            val current = withContext(Dispatchers.IO) {
                if (change != null) (host as EngineRecoveryHost).recover(checkNotNull(expected), change)
                if (restart != null) {
                    val released = (host as RootMaintenanceHost).leaveMaintenance(checkNotNull(expected))
                    if (restart && EngineAction.START in released.actions()) host.perform(EngineAction.START, released)
                }
                if (action == EngineAction.INSTALL) login?.beginSetup(expected?.installed == null)
                if (action != null) host.perform(action, checkNotNull(expected))
                if (write != null) host.automaticSafeMode(write)
                host.read()
            }
            report = current
            failed = write != null && current.automatic != write
            if (change is EngineRecovery.Reset) onReset()
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            if (change != null) repairError = change.errorMessage(strings, error)
            if (restart != null || action != null || change != null) {
                report = withContext(Dispatchers.IO) { runCatching { host.read() }.getOrNull() } ?: report
            }
            failed = true
        } finally {
            command = null
            repair = null
            leaveMaintenance = null
            requested = null
            busy = false
        }
    }
    fun refresh() {
        if (busy) return
        busy = true
        revision++
    }
    fun recover(request: EngineRecovery) {
        if (!busy && !failed && !dirty && sessionOwner?.connecting != true &&
            sessionOwner?.loginIdentity == identity && report?.allows(request) == true) {
            pendingRepair = null
            repair = request
            refresh()
        }
    }
    // A runtime event only invalidates the displayed snapshot. A change during a
    // command schedules one read after it finishes, never a second command.
    androidx.lifecycle.compose.LifecycleStartEffect(host) {
        val unsubscribe = host.observe { dirty = true }
        if (!busy) dirty = true
        onStopOrDispose { unsubscribe() }
    }
    LaunchedEffect(dirty, busy) {
        if (dirty && !busy) {
            dirty = false
            confirm = null
            pendingRepair = null
            if (!failed) refresh()
        }
    }
    val snapshot = report
    var repairs by remember(host, snapshot) { mutableStateOf<EngineRepairPlan?>(null) }
    var inspectionFailed by remember(host, snapshot) { mutableStateOf(false) }
    LaunchedEffect(host, snapshot, revision, busy) {
        if (host is EngineRepairHost && !busy && !failed && snapshot?.hasRuntime == true &&
            !snapshot.maintenance && snapshot.rootProgress == null &&
            snapshot.phase in setOf("running", "installed", "error")) {
            try {
                repairs = withContext(Dispatchers.IO) { host.inspect(snapshot) }
                inspectionFailed = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                inspectionFailed = true
                repairs = null
            }
        }
    }
    val question = pendingRepair
    if (question != null && snapshot != null && canRecover && !dirty) {
        EngineRecoveryDialog(strings, snapshot, question, dismiss = { pendingRepair = null }) {
            if (question == pendingRepair) recover(it)
        }
    }
    LaunchedEffect(snapshot, setup, busy, failed) {
        if (login == null || snapshot == null || busy || failed || snapshot.maintenance ||
            snapshot.rootProgress != null) return@LaunchedEffect
        if ((setup == LaunchPage.Runtime || setup == LaunchPage.Finishing) && snapshot.installed != null &&
            snapshot.bundled == snapshot.installed && snapshot.phase in setOf("installed", "starting", "running")) {
            refreshSetup()
        } else if (setup == LaunchPage.Home && login.firstLogin && snapshot.phase == "running" && !snapshot.safe) {
            login.connectManaged(automatic = !manualStart)
        }
    }
    val pending = confirm
    if (pending != null && snapshot != null) {
        val label = pending.label(strings, snapshot)
        DshConfirmDialog(
            title = when (pending) {
                EngineAction.STOP -> strings.phoneEngineStopTitle
                EngineAction.NORMAL -> strings.phoneSafeLeaveTitle
                else -> label
            },
            message = when (pending) {
                EngineAction.STOP -> strings.phoneEngineStopBody
                EngineAction.NORMAL -> strings.phoneSafeLeaveBody
                EngineAction.INSTALL -> if (snapshot.installed == null) strings.shellRuntimeFirstSetup
                    else strings.shellRuntimeFilesKept
                else -> strings.phoneSafeStartSettingsHint
            },
            confirmLabel = label,
            dismissLabel = strings.commonCancel,
            destructive = pending == EngineAction.STOP,
            onDismiss = { confirm = null },
            onConfirm = {
                if (!busy && confirm == pending) {
                    confirm = null
                    command = pending
                    refresh()
                }
            },
        )
    }
    DshSettingsScaffold(
        title = strings.phoneEngineTitle,
        onNavigateBack = back,
        backContentDescription = strings.commonBack,
    ) {
        item {
            DshSettingsSection {
                if (busy) LinearProgressIndicator()
                if (onDiagnostics != null) DshSettingsRow(
                    strings.phoneEngineDiagnostics, subtitle = strings.phoneEngineDiagnosticsHint, onClick = onDiagnostics,
                )
                if (onRemote != null) DshSettingsRow(
                    title = strings.remoteManageHosts,
                    subtitle = strings.catalogRemoteSummary,
                    enabled = !busy && login?.connecting != true,
                    modifier = Modifier.testTag("engine-remote"), onClick = onRemote,
                )
                DshSettingsRow(if (failed) strings.commonRetry else strings.webRefresh,
                    subtitle = repairError ?: if (failed || inspectionFailed) strings.phoneEngineError else null,
                    enabled = !busy,
                    showChevron = false, onClick = ::refresh)
            }
        }
        val current = report ?: return@DshSettingsScaffold
        item {
            DshSettingsSection(title = strings.phoneEngineRuntime) {
                DshSettingsValueRow(strings.webEngineStatus, current.statusLabel(strings), Modifier.testTag("engine-phase"))
                current.rootProgress?.let {
                    DshSettingsRow(it.hint(strings), Modifier.testTag("engine-root-progress"),
                        danger = it == RootProgress.Review || it == RootProgress.Timeout)
                }
                current.abi?.let { DshSettingsValueRow(strings.phoneEngineArchitecture, it) }
                current.installed?.let { DshSettingsValueRow(strings.hubPluginInstalledVersion, it) }
                current.bundled?.let { DshSettingsValueRow(strings.commonVersion, it) }
                if (current.maintenance && host is RootMaintenanceHost) {
                    RootMaintenanceBanner(host, strings, busy || login?.connecting == true, failed) { restart ->
                        if (!busy && login?.connecting != true) {
                            leaveMaintenance = restart
                            refresh()
                        }
                    }
                } else if (current.maintenance) DshSettingsRow(strings.fileSharingEngineLocked)
                if (login != null && current.phase == "running" && !current.maintenance && current.rootProgress == null) {
                    DshSettingsRow(
                        title = when {
                            login.connecting -> strings.chatConnecting
                            setup == LaunchPage.Key -> strings.hubSettingsProviders
                            else -> strings.shellChatList
                        },
                        subtitle = if (login.loginFailed) strings.remoteErrSignIn else strings.commonSignIn,
                        enabled = !busy && !failed && !login.connecting,
                        modifier = Modifier.testTag("engine-open-chat"),
                        onClick = { login.connectManaged(configure = setup == LaunchPage.Key) },
                    )
                    if (setup == LaunchPage.Key) DshSettingsRow(strings.commonLater,
                        enabled = !busy && !login.connecting, onClick = skipKey)
                }
                current.actions().forEach { action ->
                    val preflight = action == EngineAction.SAFE && host is EngineRepairHost
                    DshSettingsRow(
                        title = action.label(strings, current),
                        modifier = Modifier.testTag("engine-" + action.name.lowercase()),
                        enabled = !busy && (!failed || action == EngineAction.RECHECK) && sessionOwner?.connecting != true &&
                            (!preflight || repairs != null),
                        onClick = {
                            if (!busy && (!failed || action == EngineAction.RECHECK)) {
                                if (preflight && !repairs?.hazards.isNullOrEmpty()) {
                                    pendingRepair = SafeRepair.Move(checkNotNull(repairs).hazards)
                                } else if (action == EngineAction.START || action == EngineAction.RECHECK) {
                                    command = action
                                    refresh()
                                } else confirm = action
                            }
                        },
                    )
                }
                if (host is EngineRecoveryHost) {
                    if (current.allows(EngineRecovery.Restart)) DshSettingsRow(
                        strings.phoneEngineRestart, Modifier.testTag("engine-restart"),
                        enabled = canRecover, onClick = { recover(EngineRecovery.Restart) })
                    if (current.allows(EngineRecovery.CancelRestart)) DshSettingsRow(
                        strings.rootRestartCancel, Modifier.testTag("engine-cancel-restart"),
                        enabled = canRecover, onClick = { recover(EngineRecovery.CancelRestart) })
                }
            }
        }
        item {
            DshSettingsSection {
                DshSettingsRow(
                    strings.phoneSafeAutoSettings, modifier = settingFocus("phoneSafeAutoSettings").testTag("engine-auto-safe"),
                    subtitle = strings.phoneSafeAutoSettingsHint,
                    trailing = { Switch(checked = current.automatic, onCheckedChange = null, enabled = !busy) },
                    enabled = !busy && !failed,
                    onClick = {
                        if (!busy) {
                            requested = !current.automatic
                            refresh()
                        }
                    },
                )
            }
        }
        val available = repairs
        if (host is EngineRepairHost && available != null) item {
            EngineSafeMode(host, strings, current, available, canRecover,
                ask = { if (!busy && !dirty) pendingRepair = it }, run = ::recover,
                draft = if (onRepairDraft != null && identity != null && sessionOwner?.managedLocal == true &&
                    sessionOwner.safeMode) ({
                    if (!busy && !dirty && identity == sessionOwner.loginIdentity && sessionOwner.managedLocal &&
                        sessionOwner.safeMode) onRepairDraft(ShellEntry.Repair(identity, available.draft(strings)))
                }) else null)
        }
        if (host is EngineRepairHost && current.hasRuntime) item {
            EngineLogCard(host, strings)
        }
        if (host is EngineRecoveryHost) item {
            EngineFileSettings(host, strings, current, canRecover,
                ask = { if (!busy && !dirty) pendingRepair = it }, run = ::recover)
        }
    }
}
