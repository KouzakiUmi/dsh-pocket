package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    var setup by remember(target, isLocalHost) { mutableStateOf(host.initialSetup(disabled, defaultCwd)) }
    var seat by remember(target) { mutableStateOf(target.seat) }
    var busy by remember(target) { mutableStateOf(false) }
    var failed by remember(target) { mutableStateOf(false) }
    val canSend = connected && target.hostId == host.id && !busy && (assigning || text.isNotBlank()) &&
        if (creating) setup.validFor(host, disabled, isLocalHost) else target.accepts(host, disabled, seat)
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
            if (!assigning) OutlinedTextField(
                value = text, onValueChange = { if (it.length <= (if (creating) 100_000 else 1_000)) text = it },
                enabled = !busy, maxLines = 6,
                label = { Text(if (creating) strings.hiveNewRoomHint else strings.roomNewTask) },
                modifier = Modifier.fillMaxWidth().testTag("hive-work-text"),
            )
            if (creating) {
                HiveRoomSetupFields(host, disabled, isLocalHost, strings, setup, !busy) { setup = it }
            } else {
                target.task?.let { id -> view?.tasks?.get(id)?.let { Text(it.title) } }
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
                    if (canSend && !busy) {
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
        }
    }
}

@Composable
private fun HiveRoomSetupFields(
    host: HiveHostView,
    disabled: Set<String>,
    isLocalHost: Boolean,
    strings: L10n,
    setup: HiveRoomSetup,
    enabled: Boolean,
    change: (HiveRoomSetup) -> Unit,
) {
    val roster = host.candidates(disabled)
    val seats = setup.seats
    fun name(candidate: HiveCandidate): String {
        val label = roster[candidate] ?: candidate.agent
        if (host.neighbours.isEmpty() && candidate.node == host.id) return label
        val device = host.place(candidate.node)?.name?.takeIf { it.isNotBlank() } ?: candidate.node
        return "$label · $device"
    }
    OutlinedTextField(
        value = setup.title, onValueChange = { if (it.length <= 120) change(setup.copy(title = it)) },
        label = { Text(strings.commonName) }, enabled = enabled, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("hive-work-title"),
    )
    Text(if (roster.isEmpty()) strings.hiveNoAgents else strings.hiveNewRoomWho)
    for (candidate in roster.keys + seats.map { it.candidate }) {
        val order = seats.indexOfFirst { it.candidate == candidate }
        val picked = order >= 0
        FilterChip(
            selected = picked, enabled = enabled && (picked || seats.size < MAX_ROOM_AGENTS),
            onClick = { change(setup.toggle(candidate)) },
            label = {
                val prefix = if (picked) "${order + 1}. " else ""
                val suffix = if (candidate !in roster) " · ${strings.remoteUnavailable}" else ""
                Text(prefix + name(candidate) + suffix)
            },
            modifier = Modifier.testTag("hive-pick-" + candidate.address(host.id)),
        )
    }
    if (seats.size > 1) {
        Text(strings.hiveHow)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (each in listOf(false, true)) {
                FilterChip(
                    selected = setup.separate == each, enabled = enabled,
                    onClick = { change(setup.copy(each = each)) },
                    label = { Text(if (each) strings.hiveHowEach else strings.hiveHowSplit) },
                    modifier = Modifier.testTag(if (each) "hive-work-each" else "hive-work-split"),
                )
            }
        }
        val starters = setup.starters
        if (!setup.separate) {
            Text(strings.hiveNewRoomFirst)
            for (candidate in seats.map { it.candidate }) FilterChip(
                selected = candidate in starters, enabled = enabled,
                onClick = { change(setup.startWith(candidate)) },
                label = { Text(name(candidate)) },
                modifier = Modifier.testTag("hive-first-" + candidate.address(host.id)),
            )
        }
        Text(when {
            setup.separate -> strings.hiveNewRoomEach(name(seats.first().candidate))
            starters.size == 1 -> strings.hiveNewRoomSplit(name(starters.first()))
            else -> strings.hiveNewRoomSplitWith(name(starters.first()), starters.drop(1).joinToString { name(it) })
        }, style = MaterialTheme.typography.bodySmall)
    }
    if (seats.isNotEmpty()) {
        Text(strings.hiveNewRoomPermissions)
        for (pick in seats) key(pick.candidate) {
            val candidate = pick.candidate
            HiveModeButton(
                name(candidate), candidate.agent, pick.mode, isLocalHost && candidate.node == host.id,
                strings, enabled && candidate in roster, "hive-pick-mode-" + candidate.address(host.id),
            ) { mode, confirmed ->
                change(setup.copy(seats = seats.map {
                    if (it == pick) it.copy(mode = mode, riskAccepted = confirmed) else it
                }))
            }
        }
        Text(strings.sessionModelDormant, style = MaterialTheme.typography.bodySmall)
    }
    OutlinedTextField(
        value = setup.cwd, onValueChange = { if (it.length <= 4096) change(setup.copy(cwd = it)) },
        enabled = enabled, singleLine = true, label = { Text(strings.hiveNewRoomWhere) },
        placeholder = { Text(strings.hiveNewRoomHome) },
        modifier = Modifier.fillMaxWidth().testTag("hive-work-cwd"),
    )
    for (node in seats.map { it.candidate.node }.distinct().filterNot { it == host.id }) {
        val device = host.place(node)?.name?.takeIf { it.isNotBlank() } ?: node
        OutlinedTextField(
            value = setup.folders[node].orEmpty(),
            onValueChange = { if (it.length <= 4096) change(setup.copy(folders = setup.folders + (node to it))) },
            enabled = enabled, singleLine = true, label = { Text("${strings.hiveNewRoomWhere} · $device") },
            placeholder = { Text(strings.hiveNewRoomElsewhere) },
            modifier = Modifier.fillMaxWidth().testTag("hive-work-cwd-$node"),
        )
    }
}
