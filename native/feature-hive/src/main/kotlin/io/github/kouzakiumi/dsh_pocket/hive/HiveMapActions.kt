package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import io.github.kouzakiumi.dsh_pocket.chat.chatToolLabel
import io.github.kouzakiumi.dsh_pocket.chat.chatToolName
import io.github.kouzakiumi.dsh_pocket.chat.commandSummary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal val LocalHiveMapActions = compositionLocalOf<HiveMapActions?> { null }

internal class HiveMapActions(
    val canSend: (HiveOverviewMember) -> Boolean,
    val send: suspend (HiveOverviewMember, String) -> Unit,
    val newChat: ((HiveOverviewMember) -> Unit)?,
    val local: Boolean = false,
    val changeMode: (suspend (HiveOverviewMember, String, Boolean) -> Unit)? = null,
    val newPeerChat: ((HiveOverviewMember) -> Unit)? = null,
)

internal fun HiveOverviewMember.chatAction(
    state: HiveRoomScreenState, actions: HiveRoomCallbacks, map: HiveMapActions?, profiles: Map<String, String>,
): (() -> Unit)? {
    if (device != 0) {
        // Mesh advertisements alone never authorize a private conversation. Even when two
        // computers use an identical session key, bind it to the directly observed node.
        if (node == state.host.id || profiles[node].isNullOrBlank()) return null
        val peer = state.host.place(node) ?: return null
        if (session == null) {
            val create = map?.newPeerChat ?: return null
            if (peer.roomCandidates(emptySet()).none { it.id == agent }) return null
            return { create(this) }
        }
        val open = actions.onPeerChat ?: return null
        val current = if (session.room != null) {
            val target = peer.seatTarget(room ?: return null, seat ?: return null) ?: return null
            if (target.node != node || target.agent != agent) return null
            peer.directSession(target)
        } else {
            peer.sessions.singleOrNull { it.key == session.key }
        } ?: return null
        if (current.key != session.key || current.agent != agent || current.seat != session.seat ||
            current.room != session.room || !current.key.startsWith("$agent/") || current.key.substringAfter('/').isBlank()) return null
        return { open(node, current) }
    }
    if (node != state.host.id) return null
    if (session != null) {
        val open = actions.onOpenMemberChat ?: return null
        return { open(session) }
    }
    val create = map?.newChat ?: return null
    if (state.host.roomCandidates(state.disabledLocally).none { it.id == agent }) return null
    return { create(this) }
}

internal suspend fun HiveWatchClient.setMapMode(
    owner: HiveConnection, cell: HiveOverviewMember, mode: String, risk: Boolean, local: Boolean,
) {
    val host = current(owner)
    val localDsh = local && cell.node == host.id && cell.agent == "dsh"
    require(mode in hiveModes(cell.agent, localDsh))
    require(!skipsHiveApproval(mode) || risk)
    if (cell.room != null) {
        val target = checkNotNull(host.seatTarget(cell.room, checkNotNull(cell.seat)))
        check(target.agent == cell.agent && target.node == cell.node)
        if (cell.node == host.id) check(target.key == cell.session?.key)
        member(owner, target, local).setMode(mode, risk)
    } else {
        val session = checkNotNull(cell.session)
        check(cell.device == 0 && cell.node == host.id && session.agent == cell.agent && session.room == null)
        setSessionMode(owner, session, mode)
    }
}

internal fun HiveOverviewMember.statusText(s: L10n): String = when {
    status == HiveCellStatus.Waiting -> s.hiveWaitsForYou
    task != null || status == HiveCellStatus.Asked || status == HiveCellStatus.Busy -> s.hiveBusy
    else -> s.hiveIdle
}

internal fun HiveOverviewMember.doing(s: L10n, now: Long): String? = s.hiveNowText(session, now)

internal fun L10n.hiveNowText(session: HiveHostSession?, now: Long = System.currentTimeMillis()): String? {
    val s = this
    session?.still?.let { return s.hiveStill(maxOf(1L, (now - it) / 60_000)) }
    val call = session?.doing ?: return null
    fun arg(key: String) = (call.args[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    if (call.name == "peer.retry") {
        val n = arg("attempt")
        val limit = arg("limit")
        if (n != null && limit != null) return s.commonRetry + " $n/$limit"
    }
    val path = arg("path") ?: arg("file_path")
    val command = if (chatToolName(call.name) in setOf("bash", "pwsh")) {
        commandSummary(call.args)
    } else null
    val detail = path?.substringAfterLast('/')?.substringAfterLast('\\') ?: arg("command") ?: arg("cmd")
        ?: arg("pattern") ?: arg("query") ?: arg("url") ?: arg("description")
    val verb = when (call.name.lowercase()) {
        "peers_work" -> when {
            "title" in call.args -> peersWorkOpen
            "done" in call.args -> peersWorkDone
            "ask" in call.args -> peersWorkAsk
            "drop" in call.args -> peersWorkDrop
            "take" in call.args -> peersWorkTake
            "add" in call.args -> peersWorkAdd
            "step" in call.args -> peersWorkStep
            else -> peersWorkLook
        }
        "peers_send" -> when {
            arg("cancel") != null -> peersWithdraw
            arg("reply_to") != null -> peersReply
            arg("expect_reply") == "false" -> arg("to")?.let { peersTell(it) } ?: peersToolSend
            else -> arg("to")?.let { peersAsk(it) } ?: peersToolSend
        }
        "exec_command", "shell" -> activityVerbRun
        "" -> call.title ?: activityToolCall
        else -> chatToolLabel(call.name.lowercase(), s, call.args.toString()).let { label ->
            if (label.equals(call.name, ignoreCase = true)) call.title ?: call.name else label
        }
    }
    val summary = command ?: detail?.let(::hiveHeadline)
    return listOfNotNull(verb, summary?.takeUnless { it in verb }).joinToString(" ")
}

@Composable
internal fun HiveMemberTalk(id: String, snapshot: HiveOverview, s: L10n, now: Long) {
    for (event in snapshot.recent(id)) {
        val name = if (event.name == HIVE_ROOM_YOU) s.hiveYou else event.name
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name + " · " + hiveHeadline(event.text), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.ago(event.time, now), style = MaterialTheme.typography.labelSmall)
        }
    }
}

internal fun HiveOverviewMember.canSpeak(host: HiveHostView, disabled: Set<String>): Boolean {
    if (room == null) return session?.room == null && session?.seat == null &&
        HiveCandidate(node, agent) in host.candidates(disabled)
    val current = host.seatTarget(room, seat ?: return false) ?: return false
    if (current.node != node || current.agent != agent || current.key != session?.key && node == host.id) return false
    val member = host.rooms[room]?.view()?.seats?.get(seat) ?: return false
    return host.canAddress(member, disabled)
}

/** Choose a real room holder. A replica in the merged display never authorizes a write. */
internal fun HiveHostView.roomHolder(room: String, owners: Map<String, HiveConnection>): String? {
    if (id in owners && (rooms[room]?.size ?: 0) > 0) return id
    return neighbours.firstOrNull { it.id in owners && (it.rooms[room]?.size ?: 0) > 0 }?.id
}

internal data class HiveManagedSeat(val owner: HiveConnection, val target: HiveSeatTarget, val panel: HiveSeatPanel)

/** Modes are room operations. A model belongs to the actual session on the seat's device. */
internal fun HiveWatchClient.mapSeat(
    host: HiveHostView, owners: Map<String, HiveConnection>, room: String, seat: String, panel: HiveSeatPanel,
): HiveManagedSeat? {
    val root = owners[host.id] ?: return null
    if (connection.value !== root) return null
    val visible = host.withNeighbourRooms().seatTarget(room, seat) ?: return null
    val selected = if (panel == HiveSeatPanel.Model && visible.node in owners) visible.node
        else host.roomHolder(room, owners) ?: return null
    val source = directSource(selected) ?: return null
    val owner = owners[selected] ?: return null
    if (source.connection.value !== owner || panel == HiveSeatPanel.Member && owner !== root) return null
    val target = source.view.value.seatTarget(room, seat) ?: return null
    if (target.host != selected || target.node != visible.node || target.agent != visible.agent) return null
    if (target.host == target.node && host.place(selected)?.seatTarget(room, seat) != target) return null
    return HiveManagedSeat(owner, target, panel)
}

internal data class HiveMapDestination(
    val client: HiveWatchClient, val owner: HiveConnection, val member: HiveOverviewMember,
)

/** A direct member with no room receives the first message on its own host. Only a
 * mesh-only member needs the original watch and an agent@node address. */
internal fun HiveWatchClient.mapDestination(
    host: HiveHostView, owners: Map<String, HiveConnection>, member: HiveOverviewMember, disabled: Set<String>,
): HiveMapDestination? {
    val root = owners[host.id] ?: return null
    if (connection.value !== root) return null
    if (member.node in owners && directSource(member.node)?.connection?.value !== owners[member.node]) return null
    val node = when {
        member.room != null -> host.roomHolder(member.room, owners) ?: return null
        member.node in owners -> member.node
        directSource(member.node) != null -> return null // A direct host is still changing owners.
        else -> host.id
    }
    val source = directSource(node) ?: return null
    val owner = owners[node] ?: return null
    if (source.connection.value !== owner) return null
    val latest = source.view.value
    if (latest.id != node) return null
    val exclusions = if (source === this) disabled else emptySet()
    // Cell ids are relative to each watch's device order. Resolve the same seat again
    // without passing a positional id from one computer to another.
    val here = if (source === this) member else {
        latest.withNeighbourRooms().overview(exclusions).members.singleOrNull {
            it.node == member.node && it.agent == member.agent && it.room == member.room &&
                it.seat == member.seat && it.session?.key == member.session?.key
        } ?: return null
    }
    if (!here.canSpeak(latest, exclusions)) return null
    return HiveMapDestination(source, owner, here)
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
    now: Long,
    live: Boolean,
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
    val writable = live && map?.canSend?.invoke(member) == true
    val mode = session?.mode ?: view?.seats?.get(seat)?.mode
    val manage = actions.onManageSeat?.takeIf { writable && view != null }
    val peerProfile = LocalHiveProfiles.current[member.node]
    val direct = member.device == 0 || !peerProfile.isNullOrBlank()
    val local = if (member.device == 0) map?.local == true else peerProfile == "local.local"
    val change = map?.changeMode?.takeIf {
        live && if (room != null) writable else direct && session != null && session.room == null
    }
    if (manage != null && room != null && seat != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton({ manage(room, seat, HiveSeatPanel.Mode) }, Modifier.testTag("hive-map-mode")
                .semantics { contentDescription = s.hiveModeSemantics(member.name, s.hiveModeBadge(mode)) },
                contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(s.hiveModeBadge(mode), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (skipsHiveApproval(mode)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            TextButton({ manage(room, seat, HiveSeatPanel.Model) }, Modifier.testTag("hive-map-model")
                .semantics { contentDescription = member.name + " · " + s.shellPanelModel },
                contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(s.shellPanelModel + " ⌄", maxLines = 1)
            }
            TextButton({ actions.onSelectRoom(room) }, Modifier.weight(1f).testTag("hive-map-room"),
                contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(view?.title?.ifBlank { room } ?: room, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    } else if (change != null) {
        var changing by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        HiveModeButton(member.name, member.agent, mode, local && member.agent == "dsh",
            s, !changing, "hive-map-mode") { next, risk ->
            if (!changing) {
                changing = true
                failed = false
                scope.launch {
                    try {
                        change(member, next, risk)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        changing = false
                    }
                }
            }
        }
        if (failed) Text(s.botsTeamModeFailed, color = MaterialTheme.colorScheme.error)
    } else if (mode != null) {
        Text(s.hiveModeSemantics(member.name, s.hiveModeName(mode)), style = MaterialTheme.typography.bodySmall)
    }
    if (live && session?.syntheticBypass == true) Text(s.agentControlModeSyntheticNote, style = MaterialTheme.typography.bodySmall)
    if (live && session != null) {
        HivePendingAsks(state.host.pendingAsks(member.node, session, LocalHiveAskOwners.current), state, s,
            actions.copy(onOpenMemberChat = null, onPeerChat = null), titled = false)
    }
    if (room != null && seat != null && view != null) {
        if (manage == null) TextButton({ actions.onSelectRoom(room) }, Modifier.testTag("hive-map-room")) {
            Text(view.title.ifBlank { room }, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        member.task?.let { task ->
            val title = view.taskLabel(task, s)
            val step = if (task.steps.isEmpty()) "" else "  ${task.step}/${task.steps.size}"
            Text(title + step, style = MaterialTheme.typography.titleSmall)
            if (task.state == HiveRoomTaskState.Need && task.question != null) {
                Text(task.question, color = MaterialTheme.colorScheme.primary)
            } else if (task.steps.isNotEmpty()) {
                LinearProgressIndicator(progress = { task.progress }, modifier = Modifier.fillMaxWidth())
                task.steps.getOrNull(task.step)?.let { Text(it) }
            }
        }
    }
    member.doing(s, now)?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    HiveMemberTalk(member.id, snapshot, s, now)
    if (map != null && writable) {
        fun send() {
            val message = draft.trim()
            if (sending || message.isEmpty()) return
            sending = true
            error = false
            scope.launch {
                try {
                    map.send(member, message)
                    if (draft.trim() == message) draft = ""
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = true
                } finally {
                    sending = false
                }
            }
        }
        val name = if (s.locale == L10nLocale.Zh && member.name.all { it in ' '..'~' }) " ${member.name} " else member.name
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(draft, { if (it.length <= 100_000) draft = it },
                Modifier.weight(1f).testTag("hive-map-input"), maxLines = 5, enabled = !sending,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                shape = MaterialTheme.shapes.extraLarge, textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = { Text(s.hiveSayTo(name), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            FilledIconButton({ send() }, enabled = !sending && draft.isNotBlank(),
                modifier = Modifier.size(42.dp).testTag("hive-map-send").semantics { contentDescription = s.hiveSend }) {
                if (sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("↑", style = MaterialTheme.typography.titleLarge)
            }
        }
        if (error) Text(s.hiveAskFailed, color = MaterialTheme.colorScheme.error)
    }
}
