package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore

/** Supplied by the session shell, which owns the actual list of workspaces and its management route. */
val LocalHiveWorkspacePicker = compositionLocalOf<(@Composable (
    cwd: String?, select: (String?) -> Unit, dismiss: () -> Unit,
) -> Unit)?> { null }

/** HostRef kind.id, never the untrusted node identifier in a mesh feed. */
val LocalHiveHostPreferenceKey = compositionLocalOf<String?> { null }

/** Only authenticated direct connections have a host-specific preference key. */
internal val LocalHiveProfiles = compositionLocalOf<Map<String, String>> { emptyMap() }

internal fun savedHiveMode(agent: String, json: String?): String? {
    if (json == null) return null
    val entry = try { Json.parseToJsonElement(json) as? JsonObject } catch (_: IllegalArgumentException) { null }
    val mode = (entry?.get("mode") as? JsonPrimitive)?.takeIf { it.isString }?.content
    // A local DSH full-access grant is per room. Other saved bypasses still require confirmation.
    return mode?.takeIf { it in hiveModes(agent, localDsh = false) }
}

internal data class HiveRoomPreferences(
    val modes: Map<HiveCandidate, String> = emptyMap(),
    val disabled: Set<HiveCandidate> = emptySet(),
)

/** Never borrow the current device's saved choices for another device with the same backend. */
internal fun readHiveRoomPreferences(
    store: PrefsStore, profiles: Map<String, String>, agents: Set<HiveCandidate>,
): HiveRoomPreferences {
    val modes = mutableMapOf<HiveCandidate, String>()
    val disabled = mutableSetOf<HiveCandidate>()
    for ((node, candidates) in agents.groupBy { it.node }) {
        val key = profiles[node]?.takeIf { it.isNotBlank() } ?: continue
        val hidden = runCatching { store.stringList("agent_disabled.$key") }.getOrNull().orEmpty()
        for (candidate in candidates) {
            val raw = runCatching { store.string("agent_defaults.$key.${candidate.agent}") }.getOrNull()
            savedHiveMode(candidate.agent, raw)?.let { modes[candidate] = it }
            if (candidate.agent in hidden && candidate.agent !in setOf("acp:dsh", "dsh")) disabled.add(candidate)
        }
    }
    return HiveRoomPreferences(modes, disabled)
}

@Composable
private fun rememberHivePreferences(
    profiles: Map<String, String>, agents: Set<HiveCandidate>,
): HiveRoomPreferences? {
    if (profiles.isEmpty()) return HiveRoomPreferences()
    val context = LocalContext.current.applicationContext
    var saved by remember(profiles, agents) { mutableStateOf<HiveRoomPreferences?>(null) }
    LaunchedEffect(profiles, agents) {
        saved = withContext(Dispatchers.IO) { readHiveRoomPreferences(FlutterSharedPrefsStore(context), profiles, agents) }
    }
    return saved
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiveWorkSheet(
    target: HiveWorkTarget,
    host: HiveHostView,
    disabled: Set<String>,
    strings: L10n,
    connected: Boolean,
    onDismiss: () -> Unit,
    isLocalHost: Boolean = false,
    defaultCwd: String? = null,
    submit: suspend (HiveWorkRequest) -> Unit,
) {
    val creating = target.room == null
    val assigning = target.task != null
    val view = target.room?.let { host.rooms[it]?.view() }
    val scope = rememberCoroutineScope()
    var text by remember(target) { mutableStateOf("") }
    val active = if (isLocalHost) "local.local" else LocalHiveHostPreferenceKey.current
    val profiles = LocalHiveProfiles.current.let { if (active == null) it else it + (host.id to active) }
    val localNode = if (isLocalHost) host.id else profiles.entries.singleOrNull { it.value == "local.local" }?.key
    val candidates = host.candidates(disabled)
    val prefs = if (creating) rememberHivePreferences(profiles, candidates.keys) else HiveRoomPreferences()
    val saved = prefs?.modes.orEmpty()
    val roster = candidates.filterKeys {
        host.place(it.node)?.hasAvailability == true || it !in prefs?.disabled.orEmpty()
    }
    var draft by remember(target, active) { mutableStateOf<HiveRoomSetup?>(null) }
    val initial = host.initialSetup(disabled, defaultCwd, roster.keys)
    val setup = (draft ?: initial.copy(seats = initial.seats.map { pick ->
        saved[pick.candidate]?.let { pick.copy(mode = it) } ?: pick
    })).available(roster.keys, localNode.orEmpty(), localNode != null)
    // Forget removed members (including any associated permission confirmation) even if they reappear.
    if (prefs != null && draft != null && draft != setup) SideEffect { draft = setup }
    val pending = setup.seats.firstOrNull { skipsHiveApproval(it.mode) && !it.riskAccepted }
    var confirming by remember(target, pending) { mutableStateOf(false) }
    if (confirming && pending != null) {
        HiveRiskDialog(roster[pending.candidate] ?: pending.candidate.agent, strings, { confirming = false }) {
            confirming = false
            draft = setup.copy(seats = setup.seats.map { if (it == pending) it.copy(riskAccepted = true) else it })
        }
    }
    val focus = remember(target) { FocusRequester() }
    var seat by remember(target) { mutableStateOf(target.seat) }
    var busy by remember(target) { mutableStateOf(false) }
    var failed by remember(target) { mutableStateOf(false) }
    val canSend = connected && target.hostId == host.id && !busy && (assigning || text.isNotBlank()) &&
        if (creating) prefs != null && (pending != null || setup.validFor(host, disabled, isLocalHost, localNode))
        else target.accepts(host, disabled, seat)
    val title = when {
        creating -> strings.hiveNewRoom
        assigning -> strings.roomGiveTo
        else -> strings.roomAddTask
    }
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true, confirmValueChange = { !busy || it != SheetValue.Hidden },
    )
    DshBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, title = title, sheetState = state) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!assigning) {
                LaunchedEffect(focus) { focus.requestFocus() }
                OutlinedTextField(
                    value = text, onValueChange = { if (it.length <= (if (creating) 100_000 else 1_000)) text = it },
                    enabled = !busy, minLines = if (creating) 3 else 1, maxLines = if (creating) 8 else 6,
                    placeholder = { Text(if (creating) strings.hiveNewRoomHint else strings.roomNewTask) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("hive-work-text"),
                )
            }
            if (creating) {
                HiveRoomSetupFields(host, roster, localNode, strings, setup, saved, !busy && prefs != null) { draft = it }
            } else {
                if (view != null && target.task != null) view.tasks[target.task]?.let {
                    Text(view.taskLabel(it, strings))
                }
                if (!assigning) FilterChip(selected = seat == null, enabled = !busy,
                    onClick = { seat = null }, label = { Text(strings.hiveNobodyYet) })
                for (member in view?.seats.orEmpty().values) FilterChip(
                    selected = seat == member.id,
                    enabled = !busy && target.accepts(host, disabled, member.id),
                    onClick = { seat = member.id },
                    label = { Text(member.displayName) }, modifier = Modifier.testTag("hive-seat-" + member.id),
                )
            }
            if (failed || !connected) Text(strings.hiveAskFailed, color = MaterialTheme.colorScheme.error)
            Button(
                enabled = canSend,
                modifier = Modifier.fillMaxWidth().testTag("hive-work-submit"),
                onClick = {
                    if (creating && pending != null) {
                        confirming = true
                    } else if (canSend && !busy) {
                        busy = true
                        failed = false
                        val input = HiveWorkRequest(text.trim(), setup.takeIf { creating }, seat)
                        scope.launch {
                            try {
                                submit(input)
                                onDismiss()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            ) {
                Text(when {
                    busy -> strings.stateLoading
                    creating -> strings.hiveNewRoomStart
                    assigning -> strings.roomGiveTo
                    else -> strings.commonAdd
                })
            }
            if (creating && setup.seats.isNotEmpty()) {
                val starters = setup.starters.map { roster[it] ?: it.agent }
                val separator = if (strings.locale.tag.startsWith("zh")) "、" else ", "
                val first = setup.seats.first().candidate
                val hint = when {
                    setup.each -> strings.hiveNewRoomEach(roster[first] ?: first.agent)
                    starters.size == 1 -> strings.hiveNewRoomSplit(starters.first())
                    else -> strings.hiveNewRoomSplitWith(starters.first(), starters.drop(1).joinToString(separator))
                }
                Text(hint, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HiveRoomSetupFields(
    host: HiveHostView,
    roster: Map<HiveCandidate, String>,
    localNode: String?,
    strings: L10n,
    setup: HiveRoomSetup,
    saved: Map<HiveCandidate, String>,
    enabled: Boolean,
    change: (HiveRoomSetup) -> Unit,
) {
    val seats = setup.seats
    val devices = roster.keys.groupBy { it.node }
    val spread = seats.map { it.candidate.node }.distinct().size > 1
    val across = LocalHiveAcross.current?.enabled != false
    fun device(id: String) = host.place(id)?.name?.takeIf { it.isNotBlank() } ?: id
    fun name(candidate: HiveCandidate) = roster[candidate] ?: candidate.agent
    Text(strings.hiveHow)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (each in listOf(false, true)) {
            HiveHow(each, setup.each == each, enabled, strings) { change(setup.copy(each = each)) }
        }
    }
    Text(if (roster.isEmpty()) strings.hiveNoAgents else strings.hiveNewRoomWho)
    for ((node, candidates) in devices) {
        if (devices.size > 1) Text(device(node), style = MaterialTheme.typography.bodySmall)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (candidate in candidates) {
                val picked = seats.any { it.candidate == candidate }
                FilterChip(
                    selected = picked, enabled = enabled && (picked || seats.size < MAX_ROOM_AGENTS),
                    onClick = {
                        val current = if (across) setup else setup.available(candidates.toSet(), localNode.orEmpty(), localNode != null)
                        val next = current.toggle(candidate)
                        val mode = saved[candidate]
                        change(if (mode == null || picked) next else next.copy(seats = next.seats.map {
                            if (it.candidate == candidate) it.copy(mode = mode) else it
                        }))
                    },
                    leadingIcon = { ChatAgentMark(candidate.agent, name(candidate), 20) },
                    label = { Text(name(candidate)) },
                    modifier = Modifier.testTag("hive-pick-" + candidate.address(host.id)),
                )
            }
        }
    }
    if (seats.isNotEmpty()) {
        Text(strings.hiveNewRoomPermissions)
        val localRoom = localNode != null && seats.first().candidate.node == localNode
        for (pick in seats) key(pick.candidate) {
            val candidate = pick.candidate
            val label = if (spread) "${name(candidate)} · ${device(candidate.node)}" else name(candidate)
            HiveModeButton(
                label, candidate.agent, pick.mode, localRoom && candidate.node == localNode,
                strings, enabled && candidate in roster, "hive-pick-mode-" + candidate.address(host.id),
            ) { mode, confirmed ->
                change(setup.copy(seats = seats.map {
                    if (it == pick) it.copy(mode = mode, riskAccepted = confirmed) else it
                }))
            }
        }
    }
    if (seats.size > 1 && !setup.each) {
        Text(strings.hiveNewRoomFirst)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (candidate in seats.map { it.candidate }) FilterChip(
                selected = candidate in setup.starters, enabled = enabled,
                onClick = { change(setup.startWith(candidate)) },
                leadingIcon = { ChatAgentMark(candidate.agent, name(candidate), 20) },
                label = { Text(name(candidate)) },
                modifier = Modifier.testTag("hive-first-" + candidate.address(host.id)),
            )
        }
    }
    Text(strings.hiveNewRoomWhere)
    val picker = LocalHiveWorkspacePicker.current
    var picking by remember { mutableStateOf(false) }
    val path = setup.cwd.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { picking = true }, enabled = enabled && picker != null,
            modifier = Modifier.testTag("hive-work-cwd")) {
            Text(path.ifEmpty { setup.cwd.ifBlank { strings.hiveNewRoomHome } })
        }
        if (spread) Text(strings.hiveNewRoomElsewhere, style = MaterialTheme.typography.bodySmall)
    }
    if (picking && picker != null) picker(setup.cwd.ifBlank { null }, { selected ->
        change(setup.copy(cwd = selected.orEmpty()))
        picking = false
    }, { picking = false })
}
