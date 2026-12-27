package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalHiveMapActions = compositionLocalOf<HiveMapActions?> { null }

internal class HiveMapActions(
    val canSend: (HiveOverviewMember) -> Boolean,
    val send: suspend (HiveOverviewMember, String) -> Unit,
    val newChat: ((HiveOverviewMember) -> Unit)?,
)

internal fun HiveOverviewMember.canSpeak(host: HiveHostView, disabled: Set<String>): Boolean {
    if (room == null) return HiveCandidate(node, agent) in host.candidates(disabled)
    val current = host.seatTarget(room, seat ?: return false) ?: return false
    if (current.node != node || current.agent != agent || current.key != session?.key && node == host.id) return false
    val member = host.rooms[room]?.view()?.seats?.get(seat) ?: return false
    return host.canAddress(member, disabled)
}

/** Say to this member if there is a direct room. A disappearing seat never turns into a new room. */
internal suspend fun HiveWatchClient.speakTo(
    owner: HiveConnection, member: HiveOverviewMember, text: String, defaultCwd: String?,
    disabled: Set<String>, local: Boolean,
) {
    val latest = current(owner)
    require(text.isNotBlank() && text.length <= 100_000)
    val current = latest.withNeighbourRooms().overview(disabled).members.singleOrNull { it.id == member.id }
    check(current != null && current.node == member.node && current.agent == member.agent &&
        current.room == member.room && current.seat == member.seat && current.session?.key == member.session?.key)
    check(member.canSpeak(latest, disabled))
    if (member.room != null) {
        say(member.room, text.trim(), checkNotNull(member.seat))
    } else {
        val seat = HiveSeatPick(HiveCandidate(member.node, member.agent))
        createRoom(owner, text.trim(), HiveRoomSetup(seats = listOf(seat), cwd = defaultCwd.orEmpty()), disabled, local)
    }
    this.current(owner)
}

@Composable
internal fun HiveMapMemberPanel(
    member: HiveOverviewMember,
    snapshot: HiveOverview,
    state: HiveRoomScreenState,
    actions: HiveRoomCallbacks,
    s: L10n,
    close: () -> Unit,
) {
    val map = LocalHiveMapActions.current
    val room = member.room
    val seat = member.seat
    val view = snapshot.rooms[room]
    val session = member.session
    val scope = rememberCoroutineScope()
    var draft by remember(member.id, member.node, room, seat, session?.key) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    if (member.device == 0) {
        if (session != null) {
            if (actions.onOpenMemberChat != null) {
                TextButton({ close(); actions.onOpenMemberChat.invoke(session) }, Modifier.testTag("hive-map-chat")) {
                    Text(s.hiveOpenChat)
                }
            }
            HivePendingAsks(session.asks.map { session to it }, state, s, actions)
        } else if (map?.newChat != null && state.host.roomCandidates(state.disabledLocally).any { it.id == member.agent }) {
            TextButton({ close(); map.newChat.invoke(member) }, Modifier.testTag("hive-map-new-chat")) { Text(s.hiveNewChatWith) }
        }
    }
    if (view != null && room != null && seat != null) {
        if (map?.canSend?.invoke(member) == true && actions.onManageMember != null) {
            val mode = session?.mode ?: view.seats[seat]?.mode
            TextButton({ close(); actions.onManageMember.invoke(room, seat) }, Modifier.testTag("hive-map-model")) {
                Text(listOfNotNull(s.shellPanelModel, mode?.let { s.hiveModeName(it) }).joinToString(" · "))
            }
        }
        member.task?.let { task ->
            LinearProgressIndicator(progress = { task.progress }, modifier = Modifier.fillMaxWidth())
            task.steps.getOrNull(task.step)?.let { Text(it) }
        }
        view.records.asReversed().asSequence().filter { !it.say.isNullOrBlank() && (it.by == seat || seat in it.to) }
            .take(3).forEach { row ->
                val sender = if (row.by == HIVE_ROOM_YOU) s.hiveYou else view.seats[row.by]?.displayName ?: row.by
                Text(sender + " · " + hiveHeadline(row.say.orEmpty()), style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
    }
    if (map != null && map.canSend(member)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { if (it.length <= 100_000) draft = it },
                Modifier.weight(1f).testTag("hive-map-input"), maxLines = 4, enabled = !sending,
                placeholder = { Text(s.hiveSayTo(member.name)) })
            Button({
                val message = draft
                if (!sending && message.isNotBlank()) {
                    sending = true
                    error = false
                    scope.launch {
                        try {
                            map.send(member, message)
                            if (draft == message) draft = ""
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = true
                        } finally {
                            sending = false
                        }
                    }
                }
            }, Modifier.testTag("hive-map-send"), enabled = !sending && draft.isNotBlank()) { Text(s.hiveSend) }
        }
        if (error) Text(s.hiveAskFailed, color = MaterialTheme.colorScheme.error)
    }
}
