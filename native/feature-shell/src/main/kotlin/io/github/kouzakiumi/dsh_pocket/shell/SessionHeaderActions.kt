package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.agent.headerAgents
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.hive.HiveHostView
import io.github.kouzakiumi.dsh_pocket.hive.roomSummaries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

@Composable
private fun HeaderKey(
    icon: Int, tag: String, label: String, count: Int, dot: Color?, hold: (() -> Unit)? = null, open: () -> Unit,
) {
    val surfaces = DshThemeTokens.surfaces
    val shape = DshThemeTokens.style.pillShape(44f)
    val chrome = DshThemeTokens.style.headerGlass(MaterialTheme.colorScheme, surfaces) ?: surfaces.chrome
    Surface(Modifier.height(44.dp).widthIn(min = 44.dp)
        .dshGlassSurface(shape, chrome, surfaces.blurEnabled)
        .combinedClickable(role = Role.Button, onClick = open, onLongClick = hold)
        .testTag(tag).semantics { contentDescription = label },
        shape = shape, color = Color.Transparent) {
        Box(contentAlignment = Alignment.Center) {
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ChatGlyph(icon, size = 18)
                if (count > 0) Text(count.toString(), style = MaterialTheme.typography.labelMedium)
            }
            if (dot != null) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(6.dp).background(dot, CircleShape))
        }
    }
}

@Composable
internal fun SessionHeaderAgents(
    model: ChatHostModel, chat: Conversation, s: L10n, onTeam: () -> Unit, onChildren: () -> Unit,
) {
    val state = remember(chat, model.hostSessions) { headerAgents(chat.id, model.hostSessions) }
    if (!state.team && state.children == 0) return
    val n = state.children.toLong()
    val label = when {
        state.team -> if (n > 0) s.botsTeamMemberCount(n) else s.botsAgentTeam
        state.running > 0 -> s.botsSubagentRunningCount(n, state.running.toLong())
        else -> s.botsSubagentCount(n)
    }
    HeaderKey(if (state.team) 0xe0c9 else 0xe0a3, "header-agents", label, state.children,
        MaterialTheme.colorScheme.primary.takeIf { state.running > 0 }) {
        if (model.selection === chat && headerAgents(chat.id, model.hostSessions) == state) {
            if (state.team) onTeam() else onChildren()
        }
    }
}

/**
 * Flutter chat composer banner slots for SafeModeBanner and RootMaintenanceBanner
 * (chat_screen.dart:2414-2416). Rendered unconditionally above the composer via ChatScreenCallbacks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatSessionComposerBanners(
    model: ChatHostModel,
    strings: L10n,
    onRepairDraft: ((ShellEntry.Repair) -> Unit)? = null,
    onEngineDetails: (() -> Unit)? = null,
) {
    val host = model.engine ?: return
    var report by remember(host) { mutableStateOf<EngineReport?>(null) }
    var repairPlan by remember(host) { mutableStateOf<EngineRepairPlan?>(null) }
    var busy by remember(host) { mutableStateOf(false) }
    var failed by remember(host) { mutableStateOf(false) }
    var dirty by remember(host) { mutableStateOf(true) }
    var repair by remember(host) { mutableStateOf<EngineRecovery?>(null) }
    var leaveMaintenance by remember(host) { mutableStateOf<Boolean?>(null) }
    var askLeaveSafe by remember(host) { mutableStateOf(false) }

    DisposableEffect(host) {
        val unsubscribe = host.observe { dirty = true }
        onDispose { unsubscribe() }
    }
    LaunchedEffect(host, dirty, busy) {
        if (!dirty || busy) return@LaunchedEffect
        dirty = false
        val next = withContext(Dispatchers.IO) { runCatching { host.read() }.getOrNull() }
        if (next != null) report = next
    }
    val snapForInspect = report
    LaunchedEffect(host, snapForInspect, busy, onRepairDraft != null) {
        if (host is EngineRepairHost && onRepairDraft != null && !busy &&
            snapForInspect != null && snapForInspect.safe && snapForInspect.phase == "running" &&
            !snapForInspect.maintenance) {
            repairPlan = withContext(Dispatchers.IO) {
                runCatching { host.inspect(snapForInspect) }.getOrNull()
            }
        } else {
            repairPlan = null
        }
    }
    LaunchedEffect(host, repair, leaveMaintenance) {
        val request = repair
        val restartMaintenance = leaveMaintenance
        if (request == null && restartMaintenance == null) return@LaunchedEffect
        val expected = report
        repair = null
        leaveMaintenance = null
        if (expected == null) return@LaunchedEffect
        busy = true
        failed = false
        try {
            withContext(Dispatchers.IO) {
                if (restartMaintenance != null && host is RootMaintenanceHost) {
                    val released = host.leaveMaintenance(expected)
                    if (restartMaintenance && EngineAction.START in released.actions()) {
                        host.perform(EngineAction.START, released)
                    }
                } else if (request != null && host is EngineRecoveryHost) {
                    host.recover(expected, request)
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
            dirty = true
        }
    }

    val snap = report ?: return
    val safeActive = snap.safe && snap.phase !in setOf("notInstalled", "installing")
    val probationActive = !snap.safe && snap.probation && snap.phase in setOf("starting", "running")
    val maintenanceHost = host as? RootMaintenanceHost
    val maintenanceActive = maintenanceHost != null && snap.maintenance
    if (!safeActive && !probationActive && !maintenanceActive) return

    val colors = DshThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(DshSpace.sm)) {
        if (safeActive) {
            val foreground = colors.onWarningContainer
            val subtitle = when (snap.phase) {
                "starting" -> strings.phoneEngineStartingSafeEllipsis
                "running" -> strings.phoneSafeBannerRunningHint
                "stopping" -> strings.phoneEngineStoppingEllipsis
                "error" -> strings.phoneSafeBannerFailedHint
                else -> strings.phoneSafeBannerStoppedHint
            }
            val leaveRequest = SafeRepair.Profile(false)
            val canLeave = host is EngineRecoveryHost && !snap.maintenance &&
                snap.phase != "starting" && snap.phase != "stopping" && snap.allows(leaveRequest)
            val identity = model.loginIdentity
            val available = repairPlan
            val canRepair = snap.phase == "running" && onRepairDraft != null &&
                available != null && identity != null && model.managedLocal && model.safeMode
            Surface(
                Modifier.fillMaxWidth().testTag("safe-mode-banner")
                    .then(if (onEngineDetails != null) Modifier.clickable(onClick = onEngineDetails) else Modifier)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.warningContainer,
                contentColor = foreground,
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 6.dp, bottom = 6.dp)) {
                    Text(strings.phoneSafeBannerTitle, style = MaterialTheme.typography.titleSmall, color = foreground)
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = foreground)
                    if (failed) {
                        Spacer(Modifier.height(2.dp))
                        Text(strings.commonFailedTryAgain, style = MaterialTheme.typography.bodySmall, color = foreground)
                    }
                    if (canRepair || canLeave) {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        ) {
                            if (canRepair && available != null && identity != null && onRepairDraft != null) {
                                TextButton(
                                    onClick = {
                                        if (identity == model.loginIdentity && model.managedLocal && model.safeMode) {
                                            onRepairDraft(ShellEntry.Repair(identity, available.draft(strings)))
                                        }
                                    },
                                    enabled = !busy,
                                    colors = ButtonDefaults.textButtonColors(contentColor = foreground),
                                    modifier = Modifier.testTag("safe-mode-repair"),
                                ) { Text(strings.phoneSafeRepair) }
                            }
                            if (canLeave) {
                                TextButton(
                                    onClick = { askLeaveSafe = true },
                                    enabled = !busy,
                                    colors = ButtonDefaults.textButtonColors(contentColor = foreground),
                                    modifier = Modifier.testTag("safe-mode-leave"),
                                ) { Text(strings.phoneFailureStartNormal) }
                            }
                        }
                    }
                }
            }
        } else if (probationActive) {
            val foreground = colors.onInfoContainer
            Surface(
                Modifier.fillMaxWidth().testTag("safe-mode-probation-banner")
                    .then(if (onEngineDetails != null) Modifier.clickable(onClick = onEngineDetails) else Modifier)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.infoContainer,
                contentColor = foreground,
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 10.dp)) {
                    Text(strings.phoneSafeBannerProbation, style = MaterialTheme.typography.titleSmall, color = foreground)
                    Spacer(Modifier.height(2.dp))
                    Text(strings.phoneSafeBannerProbationHint, style = MaterialTheme.typography.bodySmall, color = foreground)
                }
            }
        }
        if (maintenanceHost != null && maintenanceActive) {
            RootMaintenanceBanner(maintenanceHost, strings, busy, failed) { restart ->
                if (!busy) leaveMaintenance = restart
            }
        }
    }
    if (askLeaveSafe && safeActive) {
        SafeRepairDialog(
            strings,
            SafeRepair.Profile(false),
            dismiss = { askLeaveSafe = false },
            confirm = { request ->
                askLeaveSafe = false
                if (!busy) repair = request
            },
        )
    }
}

internal data class HiveGlance(val room: String?, val title: String?, val waiting: Boolean, val busy: Boolean)

internal fun hiveGlance(view: HiveHostView, id: String?): HiveGlance? =
    hiveGlanceForKey(view, id?.let { "dsh/$it" })

internal fun hiveGlanceForKey(view: HiveHostView, key: String?): HiveGlance? {
    if (view.agents.size < 2 && view.rooms.isEmpty()) return null
    val roomId = key?.let { session -> view.sessions.singleOrNull { it.key == session }?.room }
    val rooms = view.roomSummaries()
    val room = rooms.firstOrNull { it.id == roomId }
    return HiveGlance(room?.id, room?.title, rooms.any { it.waitingCount > 0 } || view.sessions.any { it.waiting },
        view.sessions.any { it.busy })
}

/** Match hiveGlanceProvider: DSH-only users who never opened Hive start no Hive feed. */
@Composable
internal fun HiveHeaderButton(
    model: ChatHostModel, chat: Conversation?, s: L10n, agent: Boolean = false, agentKey: String? = null,
    open: (String?) -> Unit,
) {
    val carrier = model.agentCarrier ?: return
    val context = LocalContext.current.applicationContext
    val seen by produceState(false, carrier) {
        value = withContext(Dispatchers.IO) {
            runCatching { FlutterSharedPrefsStore(context).boolean("hive_seen") == true }.getOrDefault(false)
        }
    }
    if (!agent && !seen) return
    val network = io.github.kouzakiumi.dsh_pocket.hive.LocalHiveNetwork.current ?: return
    val watch = network.watch() ?: return
    val view by watch.view.collectAsStateWithLifecycle()
    val connected by watch.connected.collectAsStateWithLifecycle()
    if (!connected) return
    val key = if (agent) agentKey else chat?.id?.let { "dsh/$it" }
    val glance = remember(view, key) { hiveGlanceForKey(view, key) } ?: return
    fun visit(room: String?) {
        if ((agent || model.selection === chat) && carrier === model.agentCarrier &&
            watch.connected.value && hiveGlanceForKey(watch.view.value, key) == glance) open(room)
    }
    HeaderKey(0xe09c, "open-hive", glance.title?.let { s.hiveKeyRoom(it) } ?: s.hiveKeyTooltip, 0,
        when {
            glance.waiting -> MaterialTheme.colorScheme.primary
            glance.busy -> DshThemeTokens.colors.warning
            else -> null
        }, hold = if (glance.room == null) null else ({ visit(null) })) { visit(glance.room) }
}
