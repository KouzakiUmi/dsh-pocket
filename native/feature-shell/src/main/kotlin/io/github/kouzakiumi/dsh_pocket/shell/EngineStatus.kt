package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.LocalChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.systemMotionAllowed
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import kotlin.math.roundToInt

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
    val probation: Boolean = false,
    val rootProgress: RootProgress? = null,
    val generation: Int = 0,
    val files: EngineFiles = EngineFiles(),
    val dshVersion: String? = null,
    val nodeVersion: String? = null,
    val endpointAuthority: String? = null,
    val tidyingFiles: Boolean = false,
    val progress: Double? = null,
    val failureKind: String? = null,
    val capabilities: EngineCapabilities? = null,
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
            probation = status["safeState"] == "probation",
            rootProgress = RootProgress.entries.firstOrNull { it.wire == status["rootRestartStep"] },
            generation = status["engineGeneration"] as? Int ?: 0,
            files = EngineFiles.from(status),
            dshVersion = status["dshVersion"] as? String,
            nodeVersion = status["nodeVersion"] as? String,
            endpointAuthority = (status["baseUrl"] as? String)?.let { runCatching { URI(it).authority }.getOrNull() },
            tidyingFiles = status["tidyingFiles"] == true,
            progress = run {
                val raw = status["progress"]
                when (raw) {
                    is Number -> raw.toDouble().takeIf { it.isFinite() }
                    is Map<*, *> -> {
                        val done = (raw["done"] as? Number)?.toDouble()
                        val total = (raw["total"] as? Number)?.toDouble()
                        if (done != null && total != null && total > 0.0) (done / total).coerceIn(0.0, 1.0) else null
                    }
                    else -> null
                }
            },
            failureKind = (status["failure"] as? Map<*, *>)?.get("kind") as? String,
            capabilities = EngineCapabilities.from(status["capabilities"] as? Map<String, Any?>),
        )
    }
}

/** Runtime capabilities (Flutter RuntimeCapabilities): unknown fields simply omit their row. */
data class EngineCapabilities(
    val shellKind: String? = null,
    val shellCommands: Int? = null,
    val nodeScripts: String? = null,
    val marketInstall: String? = null,
    val backgroundPolicy: String? = null,
) {
    fun rows(strings: L10n): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        when (shellKind) {
            "virtual" -> out += strings.engineCapShell to (shellCommands?.let { strings.engineCapShellBuiltin(it.toLong()) } ?: strings.engineCapYes)
            "system" -> out += strings.engineCapShell to strings.engineCapShellSystem
            "none" -> out += strings.engineCapShell to strings.engineCapNone
        }
        when (nodeScripts) {
            "worker", "workerRebased", "process" -> out += strings.engineCapNodeScripts to strings.engineCapYes
            "none" -> out += strings.engineCapNodeScripts to strings.engineCapNone
        }
        when (marketInstall) {
            "supported" -> out += strings.engineCapMarket to strings.engineCapYes
            "unsupported" -> out += strings.engineCapMarket to strings.engineCapNone
        }
        when (backgroundPolicy) {
            "mayFreeze" -> out += strings.engineCapBackground to strings.engineCapMayFreeze
            "unrestricted" -> out += strings.engineCapBackground to strings.engineCapKeepsRunning
        }
        return out
    }

    companion object {
        fun from(map: Map<String, Any?>?): EngineCapabilities? {
            if (map == null) return null
            val caps = EngineCapabilities(
                shellKind = map["shellKind"] as? String,
                shellCommands = (map["shellCommands"] as? Number)?.toInt(),
                nodeScripts = map["nodeScripts"] as? String,
                marketInstall = map["marketInstall"] as? String,
                backgroundPolicy = map["backgroundPolicy"] as? String,
            )
            return caps.takeIf { it.shellKind != null || it.nodeScripts != null || it.marketInstall != null || it.backgroundPolicy != null }
        }
    }
}

enum class EngineRingTone { Ok, Busy, Warn, Error, Idle }

internal fun engineRingTone(report: EngineReport): EngineRingTone = when (report.phase) {
    "notInstalled" -> EngineRingTone.Idle
    "installing", "starting" -> EngineRingTone.Busy
    "running" -> if (report.safe) EngineRingTone.Warn else EngineRingTone.Ok
    "stopping" -> EngineRingTone.Busy
    "installed" -> EngineRingTone.Idle
    "error" -> if (report.rootProgress in setOf(RootProgress.Review, RootProgress.Timeout, RootProgress.Slow)) EngineRingTone.Warn else EngineRingTone.Error
    else -> EngineRingTone.Idle
}

internal fun engineDetailText(report: EngineReport, strings: L10n, liveProgress: Double? = null): String {
    report.rootProgress?.let { return it.hint(strings) }
    if (report.maintenance) return strings.fileSharingEngineLocked
    val address = report.endpointAuthority?.takeIf { it.isNotBlank() } ?: strings.commonThisPhone
    return when (report.phase) {
        "running" -> if (report.safe) strings.phoneEngineSafeAt(address) else strings.phoneEngineRunningAt(address)
        "starting" -> when {
            report.tidyingFiles -> strings.phoneEngineTidyingFilesEllipsis
            report.safe -> strings.phoneEngineStartingSafeEllipsis
            else -> strings.phoneEngineStartingEllipsis
        }
        "stopping" -> strings.phoneEngineStoppingEllipsis
        "installed" -> if (report.safe) strings.phoneEngineStoppedNextSafe else strings.commonStopped
        "installing" -> (liveProgress ?: report.progress)?.let { strings.phoneEngineInstallPercent((it * 100).roundToInt().toLong()) }
            ?: strings.phoneEngineInstallingRuntime
        "notInstalled" -> strings.phoneEngineRuntimeNotInstalled
        "error" -> EngineFailureKind.entries.firstOrNull { it.key == report.failureKind }?.title(strings) ?: strings.phoneEngineErrorSeeLogs
        else -> report.statusLabel(strings)
    }
}

private val runtimeBuild = Regex("""^(r\d+)-.*-([0-9a-f]{8,})$""")

internal fun shortRuntimeVersion(version: String?): String {
    if (version.isNullOrBlank()) return "—"
    val build = runtimeBuild.matchEntire(version) ?: return version
    return build.groupValues[1] + " · " + build.groupValues[2].take(8)
}

private val heroNumberUnitRegex = Regex("""^([0-9][0-9.,:]*)(\s*)([^0-9\s.,:+\-].*)$""")

/** Flutter PageHero HeroStat regex: versions like 0.2.1-rc.2 or prefixed v0.2.1 stay whole. */
internal fun heroNumberUnit(value: String): Pair<String, String>? {
    val m = heroNumberUnitRegex.find(value.trim()) ?: return null
    return m.groupValues[1] to (m.groupValues[2] + m.groupValues[3])
}

private val EngineStandardEasing = CubicBezierEasing(.2f, 0f, 0f, 1f)

@Composable
private fun EngineRing(tone: EngineRingTone, diameter: Dp = 56.dp, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    val targetColor = when (tone) {
        EngineRingTone.Ok, EngineRingTone.Busy -> scheme.primary
        EngineRingTone.Warn -> colors.warning
        EngineRingTone.Error -> colors.danger
        EngineRingTone.Idle -> scheme.outline
    }
    val motion = LocalChatPreferences.current.animations && systemMotionAllowed()
    val animatedColor = if (motion) animateColorAsState(
        targetColor, tween(240, easing = EngineStandardEasing), label = "engineRingColor",
    ) else null
    val spin = if (motion && tone == EngineRingTone.Busy) {
        rememberInfiniteTransition(label = "engineRingBusy").animateFloat(
            0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "rotation",
        )
    } else null
    val breath = if (motion && tone == EngineRingTone.Ok) {
        rememberInfiniteTransition(label = "engineRingOk").animateFloat(
            1f, .55f, infiniteRepeatable(tween(2400, easing = EngineStandardEasing), RepeatMode.Reverse),
            label = "breath",
        )
    } else null
    val strokeWidth = 2.5.dp
    val strokePx = with(androidx.compose.ui.platform.LocalDensity.current) { strokeWidth.toPx() }
    val iconSize = (diameter.value * 0.43f).roundToInt()
    Box(modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val ringColor = animatedColor?.value ?: targetColor
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = ringColor.copy(alpha = 0.16f), startAngle = 0f, sweepAngle = 360f, useCenter = false,
                topLeft = Offset(inset, inset), size = arcSize, style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            when (tone) {
                EngineRingTone.Ok -> drawArc(
                    color = ringColor.copy(alpha = ringColor.alpha * (breath?.value ?: 1f)), startAngle = -90f, sweepAngle = 360f, useCenter = false,
                    topLeft = Offset(inset, inset), size = arcSize, style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                EngineRingTone.Busy -> rotate(spin?.value ?: 0f) {
                    drawArc(
                        color = ringColor, startAngle = -90f, sweepAngle = 90f, useCenter = false,
                        topLeft = Offset(inset, inset), size = arcSize, style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
                EngineRingTone.Warn, EngineRingTone.Error -> drawArc(
                    color = ringColor, startAngle = -90f, sweepAngle = 360f, useCenter = false,
                    topLeft = Offset(inset, inset), size = arcSize, style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                EngineRingTone.Idle -> Unit
            }
        }
        DshGlyph(0xe077, size = iconSize,
            color = if (tone == EngineRingTone.Idle) colors.textTertiary else animatedColor?.value ?: targetColor)
    }
}

@Composable
private fun EngineHeroStat(value: String, label: String, tag: String) {
    val colors = DshThemeTokens.colors
    Column(Modifier.testTag(tag), horizontalAlignment = Alignment.Start) {
        val split = heroNumberUnit(value)
        if (split == null) {
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            val figure = androidx.compose.ui.text.buildAnnotatedString {
                pushStyle(androidx.compose.ui.text.SpanStyle(fontFeatureSettings = "tnum"))
                append(split.first)
                pop()
                pushStyle(androidx.compose.ui.text.SpanStyle(
                    fontSize = MaterialTheme.typography.labelMedium.fontSize,
                    color = colors.textTertiary, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
                ))
                append(split.second)
                pop()
            }
            Text(figure, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    /** Optional capability snapshot; Android's bundled runtime has none (same as Flutter). */
    fun readCapabilities(): EngineCapabilities? = null
    /** Optional install progress subscription; returns an unsubscribe callback. */
    fun observeProgress(onProgress: (Double?) -> Unit): () -> Unit = { {} }
}

@Composable
private fun EngineActionCapsule(
    iconCode: Int,
    label: String,
    enabled: Boolean,
    primary: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = DshThemeTokens.isDark
    val bg = when {
        primary && enabled -> scheme.primary
        primary -> scheme.primary.copy(alpha = 0.12f)
        else -> scheme.onSurface.copy(alpha = if (dark) 0.08f else 0.06f)
    }
    val fg = when {
        primary && enabled -> scheme.onPrimary
        else -> scheme.onSurface
    }
    Box(
        modifier = modifier
            .alpha(if (enabled || busy) 1f else 0.42f)
            .testTag(tag)
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled && !busy, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(16.dp), color = fg, strokeWidth = 2.dp)
            } else {
                DshGlyph(iconCode, size = 18, color = fg)
            }
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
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
    var capabilities by remember(host) { mutableStateOf<EngineCapabilities?>(null) }
    var liveProgress by remember(host) { mutableStateOf<Double?>(null) }
    LaunchedEffect(host, busy) {
        if (!busy) {
            capabilities = withContext(Dispatchers.IO) { runCatching { host.readCapabilities() }.getOrNull() }
        }
    }
    androidx.lifecycle.compose.LifecycleStartEffect(host) {
        val unsubscribe = host.observeProgress { value -> liveProgress = value }
        onStopOrDispose { unsubscribe() }
    }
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
    fun startOrRecheck(action: EngineAction) {
        if (!busy && !dirty && (!failed || action == EngineAction.RECHECK) && sessionOwner?.connecting != true &&
            report?.actions()?.contains(action) == true) {
            command = action
            refresh()
        }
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
        } else if (setup == LaunchPage.Home && login.maySignInLocally && snapshot.phase == "running" && !snapshot.safe) {
            login.connectManaged(automatic = !manualStart)
        }
    }
    val pending = confirm
    if (pending != null && snapshot != null) {
        val label = pending.label(strings, snapshot)
        DshConfirmDialog(
            modifier = Modifier.testTag("engine-action-confirm"),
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
                if (!busy && !failed && !dirty && sessionOwner?.connecting != true && confirm == pending &&
                    pending in snapshot.actions()) {
                    confirm = null
                    command = pending
                    refresh()
                }
            },
        )
    }
    val needsRetry = failed || inspectionFailed
    DshSettingsScaffold(
        title = strings.phoneEngineTitle,
        actions = {
            if (busy) {
                CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(18.dp), strokeWidth = 2.dp)
            } else if (!needsRetry) {
                IconButton(onClick = ::refresh, modifier = Modifier.testTag("engine-refresh")) {
                    ChatGlyph(0xe024, strings.webRefresh)
                }
            }
        },
        onNavigateBack = back,
        backContentDescription = strings.commonBack,
        showLargeTitle = false,
    ) {
        val current = report
        item(key = "engine-hero") {
            if (current != null) {
                val tone = engineRingTone(current)
                val subtitle = engineDetailText(current, strings, liveProgress)
                val heroTitle = strings.phoneEngineLocal
                val danger = tone == EngineRingTone.Error || current.rootProgress == RootProgress.Review ||
                    current.rootProgress == RootProgress.Timeout
                val heroSubColor = if (danger) DshThemeTokens.colors.danger else DshThemeTokens.colors.textTertiary
                Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 4.dp, end = 24.dp, bottom = 20.dp).testTag("engine-hero")) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        EngineRing(tone = tone, modifier = Modifier.testTag("engine-hero-ring"))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(heroTitle, style = MaterialTheme.typography.headlineSmall, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.semantics { heading() }.testTag("engine-hero-title"))
                            Spacer(Modifier.height(2.dp))
                            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = heroSubColor,
                                maxLines = if (current.rootProgress != null || current.maintenance) 4 else 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("engine-hero-subtitle"))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.weight(1f)) {
                            EngineHeroStat(if (current.dshVersion.isNullOrBlank()) "—" else "v${current.dshVersion}", "DSH", "engine-hero-dsh")
                        }
                        Box(Modifier.weight(1f)) {
                            EngineHeroStat(if (current.nodeVersion.isNullOrBlank()) "—" else "v${current.nodeVersion}", "Node.js", "engine-hero-node")
                        }
                    }
                }
            }
        }
        val actions = current?.actions().orEmpty()
        if (current != null && !current.maintenance) item(key = "engine-capsules") {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // A stopped, outdated installation needs the same update action as a missing runtime.
                val install = EngineAction.INSTALL in actions ||
                    (current.phase == "notInstalled" && current.rootProgress == null)
                val review = current.rootProgress == RootProgress.Review
                val cancelRestart = current.allows(EngineRecovery.CancelRestart)
                when {
                    install -> EngineActionCapsule(
                        iconCode = 0xe02d, label = EngineAction.INSTALL.label(strings, current),
                        enabled = canRecover && !dirty && EngineAction.INSTALL in actions,
                        primary = true, busy = false, onClick = { confirm = EngineAction.INSTALL },
                        modifier = Modifier.weight(1f), tag = "engine-capsule-install",
                    )
                    review -> EngineActionCapsule(
                        iconCode = 0xe024, label = strings.rootRestartCheck,
                        enabled = !busy && !dirty && sessionOwner?.connecting != true && EngineAction.RECHECK in actions,
                        primary = false, busy = false, onClick = { startOrRecheck(EngineAction.RECHECK) },
                        modifier = Modifier.weight(1f), tag = "engine-recheck",
                    )
                    cancelRestart -> EngineActionCapsule(
                        iconCode = 0xe0e7, label = strings.rootRestartCancel,
                        enabled = canRecover && !dirty && host is EngineRecoveryHost,
                        primary = false, busy = false, onClick = { recover(EngineRecovery.CancelRestart) },
                        modifier = Modifier.weight(1f), tag = "engine-cancel-restart",
                    )
                    else -> {
                        EngineActionCapsule(
                            iconCode = 0xe0e5,
                            label = if (current.phase == "error") strings.phoneEngineStartAgain else strings.phoneEngineStart,
                            enabled = canRecover && !dirty && EngineAction.START in actions,
                            primary = EngineAction.START in actions,
                            busy = current.phase == "starting" || current.phase == "installing",
                            onClick = { startOrRecheck(EngineAction.START) },
                            modifier = Modifier.weight(1f), tag = "engine-capsule-start",
                        )
                        EngineActionCapsule(
                            iconCode = 0xe0e7, label = strings.commonStop,
                            enabled = canRecover && !dirty && EngineAction.STOP in actions,
                            primary = false, busy = current.phase == "stopping", onClick = { confirm = EngineAction.STOP },
                            modifier = Modifier.weight(1f), tag = "engine-capsule-stop",
                        )
                        EngineActionCapsule(
                            iconCode = 0xe039, label = strings.phoneEngineRestart,
                            enabled = canRecover && !dirty && host is EngineRecoveryHost && current.allows(EngineRecovery.Restart),
                            primary = false, busy = false, onClick = { recover(EngineRecovery.Restart) },
                            modifier = Modifier.weight(1f), tag = "engine-capsule-restart",
                        )
                    }
                }
            }
        }
        if (needsRetry) item(key = "engine-retry") {
            DshSettingsSection {
                DshSettingsRow(strings.commonRetry, subtitle = repairError ?: strings.phoneEngineError,
                    enabled = !busy, showChevron = false, onClick = ::refresh)
            }
        }
        if (current?.maintenance == true && host is RootMaintenanceHost) item(key = "engine-maintenance") {
            DshSettingsSection {
                RootMaintenanceBanner(host, strings, busy || login?.connecting == true, failed) { restart ->
                    if (!busy && login?.connecting != true) {
                        leaveMaintenance = restart
                        refresh()
                    }
                }
            }
        }
        if (login != null && current?.phase == "running" && !current.maintenance && current.rootProgress == null) {
            item(key = "engine-chat") {
                DshSettingsSection {
                    DshSettingsRow(
                        title = when {
                            login.connecting -> strings.chatConnecting
                            setup == LaunchPage.Key -> strings.hubSettingsProviders
                            else -> strings.shellChatList
                        },
                        subtitle = if (login.localLoginFailed) strings.remoteErrSignIn else strings.commonSignIn,
                        enabled = !busy && !failed && !login.connecting,
                        modifier = Modifier.testTag("engine-open-chat"),
                        onClick = { login.connectManaged(configure = setup == LaunchPage.Key, expectedSafe = current.safe) },
                    )
                    if (setup == LaunchPage.Key) DshSettingsRow(strings.commonLater,
                        enabled = !busy && !login.connecting, onClick = skipKey)
                }
            }
        }
        if (current != null) item(key = "engine-startup") {
            DshSettingsSection(title = strings.hubEngineStartup) {
                DshSettingsRow(
                    strings.phoneSafeAutoSettings, modifier = settingFocus("phoneSafeAutoSettings").testTag("engine-auto-safe"),
                    subtitle = strings.phoneSafeAutoSettingsHint,
                    trailing = { DshSwitch(checked = current.automatic, onCheckedChange = null, enabled = !busy, mergeWithRowSemantics = true) },
                    enabled = !busy && !failed,
                    onClick = {
                        if (!busy) {
                            requested = !current.automatic
                            refresh()
                        }
                    },
                )
                // START / STOP / INSTALL / RECHECK are exclusively handled by the hero controls.
                actions.firstOrNull { it == EngineAction.SAFE || it == EngineAction.NORMAL }?.let { action ->
                    val preflight = action == EngineAction.SAFE && host is EngineRepairHost
                    DshSettingsRow(
                        title = action.label(strings, current),
                        modifier = settingFocus("phoneSafeStartSettings").testTag("engine-" + action.name.lowercase()),
                        subtitle = if (action == EngineAction.SAFE) strings.phoneSafeStartSettingsHint else strings.phoneSafeNormalSettingsHint,
                        enabled = canRecover && !dirty && (!preflight || repairs != null),
                        onClick = {
                            if (preflight && !repairs?.hazards.isNullOrEmpty()) {
                                pendingRepair = SafeRepair.Move(checkNotNull(repairs).hazards)
                            } else confirm = action
                        },
                    )
                }
            }
        }
        if (current != null) {
            val available = repairs
            if (host is EngineRepairHost && available != null) item(key = "engine-recovery") {
                EngineSafeMode(host, strings, current, available, canRecover,
                    ask = { if (!busy && !dirty) pendingRepair = it }, run = ::recover,
                    draft = if (onRepairDraft != null && identity != null && sessionOwner?.managedLocal == true &&
                        sessionOwner.safeMode) ({
                        if (!busy && !dirty && identity == sessionOwner.loginIdentity && sessionOwner.managedLocal &&
                            sessionOwner.safeMode) onRepairDraft(ShellEntry.Repair(identity, available.draft(strings)))
                    }) else null)
            }
            if (host is EngineRepairHost && current.hasRuntime) item(key = "engine-logs") {
                Box(Modifier.padding(horizontal = DshSettingsMetrics.inset)) { EngineLogCard(host, strings) }
            }
        }
        if (onDiagnostics != null || onRemote != null) item(key = "engine-more") {
            DshSettingsSection(title = strings.commonMore) {
                if (onDiagnostics != null) DshSettingsRow(
                    strings.phoneEngineDiagnostics, subtitle = strings.phoneEngineDiagnosticsHint, onClick = onDiagnostics,
                )
                if (onRemote != null) DshSettingsRow(
                    title = strings.remoteManageHosts,
                    subtitle = if (login?.remoteLost == true) strings.chatDisconnected else strings.catalogRemoteSummary,
                    enabled = !busy && login?.connecting != true,
                    modifier = Modifier.testTag("engine-remote"), onClick = onRemote,
                )
            }
        }
        if (current == null) return@DshSettingsScaffold
        item(key = "engine-runtime") {
            DshSettingsSection(title = strings.phoneEngineRuntime) {
                val installed = current.installed?.takeIf { it.isNotBlank() }
                val bundled = current.bundled?.takeIf { it.isNotBlank() }
                if (installed != null && bundled != null && installed != bundled) {
                    DshSettingsValueRow(strings.hubPluginInstalledVersion, shortRuntimeVersion(installed))
                    DshSettingsValueRow(strings.pluginsBundledVersion, shortRuntimeVersion(bundled))
                } else {
                    DshSettingsValueRow(strings.commonVersion, shortRuntimeVersion(installed ?: bundled))
                }
                DshSettingsValueRow(strings.phoneEngineArchitecture, current.abi ?: "—")
                (capabilities ?: current.capabilities)?.rows(strings)?.forEach { (label, value) ->
                    DshSettingsValueRow(label, value)
                }
            }
        }
        if (host is EngineRecoveryHost) item(key = "engine-files") {
            EngineFileSettings(host, strings, current, canRecover,
                ask = { if (!busy && !dirty) pendingRepair = it }, run = ::recover)
        }
    }
}
