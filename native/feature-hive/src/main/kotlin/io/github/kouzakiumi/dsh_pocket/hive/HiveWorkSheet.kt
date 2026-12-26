package io.github.kouzakiumi.dsh_pocket.hive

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

internal data class HiveWorkTarget(val hostId: String, val room: String? = null, val task: String? = null)

internal fun HiveHostView.roomCandidates(disabledLocally: Set<String>): List<HiveHostAgent> =
    agents.distinctBy { it.id }.filter {
        it.id.isNotBlank() && '@' !in it.id && (it.id in setOf("dsh", "acp:dsh") ||
            (it.id !in disabled && (hasAvailability || it.id !in disabledLocally)))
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
    submit: suspend (text: String, agents: List<String>, each: Boolean, seat: String?) -> Unit,
) {
    val creating = target.room == null
    val assigning = target.task != null
    val view = target.room?.let { host.rooms[it]?.view() }
    val roster = host.roomCandidates(disabled)
    val choices = roster.map { it.id }
    val seats = view?.seats.orEmpty()
    val scope = rememberCoroutineScope()
    var text by remember(target) { mutableStateOf("") }
    var selected by remember(target) { mutableStateOf(emptyList<String>()) }
    var each by remember(target) { mutableStateOf(false) }
    var seat by remember(target) { mutableStateOf<String?>(null) }
    var busy by remember(target) { mutableStateOf(false) }
    var failed by remember(target) { mutableStateOf(false) }
    val canSend = connected && target.hostId == host.id && !busy && (assigning || text.isNotBlank()) && when {
        creating -> selected.isNotEmpty() && choices.containsAll(selected)
        assigning -> seat?.let { it in seats } == true && target.task?.let { view?.tasks?.get(it)?.state } == HiveRoomTaskState.Open
        else -> view != null && (seat == null || seat?.let { it in seats } == true)
    }
    val title = when {
        creating -> strings.hiveNewRoom
        assigning -> strings.roomGiveTo
        else -> strings.roomAddTask
    }
    DshBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, title = title) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!assigning) OutlinedTextField(
                value = text, onValueChange = { text = it }, enabled = !busy, maxLines = 6,
                label = { Text(if (creating) strings.hiveNewRoomHint else strings.roomNewTask) },
                modifier = Modifier.fillMaxWidth().testTag("hive-work-text"),
            )
            if (creating) {
                Text(if (roster.isEmpty()) strings.hiveNoAgents else strings.hiveNewRoomWho)
                for (agent in roster) {
                    val picked = agent.id in selected
                    val mode = if (agent.id == "codex") strings.hiveModeAuto else strings.commonDefault
                    FilterChip(
                        selected = picked, enabled = !busy,
                        onClick = { selected = if (picked) selected - agent.id else selected + agent.id },
                        label = {
                            val order = if (picked) (selected.indexOf(agent.id) + 1).toString() + ". " else ""
                            Text(order + agent.label + " · " + mode)
                        },
                        modifier = Modifier.testTag("hive-pick-" + agent.id),
                    )
                }
                if (selected.size > 1) FilterChip(
                    selected = each, enabled = !busy, onClick = { each = !each },
                    label = { Text(if (each) strings.hiveHowEach else strings.hiveHowSplit) },
                )
            } else {
                if (!assigning) FilterChip(selected = seat == null, enabled = !busy,
                    onClick = { seat = null }, label = { Text(strings.hiveNobodyYet) })
                for (member in seats.values) FilterChip(
                    selected = seat == member.id, enabled = !busy, onClick = { seat = member.id },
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
                        scope.launch {
                            try {
                                submit(text.trim(), selected, each && selected.size > 1, seat)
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
