package io.github.kouzakiumi.dsh_pocket.hive

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A carrier may compare equal to another connection to the same address. */
private class HiveCarrierKey(val carrier: DshCarrier) {
    override fun equals(other: Any?) = other is HiveCarrierKey && other.carrier === carrier
    override fun hashCode() = System.identityHashCode(carrier)
}

/**
 * One Room route in the login's back stack. Never put chat drafts or file bytes in saved state.
 * A retired feed loses its pending uploads. Re-entering the same member overlay keeps the
 * recipient instead of silently turning a directed draft into a room broadcast.
 */
class HiveVisit : androidx.lifecycle.ViewModel() {
    internal class Editor {
        val drafts = mutableStateMapOf<String, String>()
        val recipients = mutableStateMapOf<String, String>()
        val trays = mutableStateMapOf<String, List<HiveUpload>>()
        var owner: HiveConnection? = null
        fun bind(next: HiveConnection?) {
            if (next !== owner) {
                trays.clear()
                owner = next
            }
        }
    }
    private val editors = mutableMapOf<String, Editor>()
    internal fun editor(host: String): Editor = editors.getOrPut(host) { Editor() }
    override fun onCleared() { editors.clear() }
}

/** The shell must explicitly identify a managed local runtime before DSH full access is offered. */
@Composable
fun HiveRoute(
    carrier: DshCarrier,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenMemberChat: ((HiveHostSession) -> Unit)? = null,
    disabledLocally: Set<String> = emptySet(),
    isLocalHost: Boolean = false,
    initialRoom: String? = null,
    defaultCwd: String? = null,
    across: Boolean = true,
    mesh: HiveAcrossState = rememberHiveAcross(),
    privateLog: HivePrivateLog? = null,
    onNewMemberChat: ((String) -> Unit)? = null,
    visit: HiveVisit = remember { HiveVisit() },
    switchHost: ((HiveTransfer) -> Boolean)? = null,
    transfer: HiveTransfer? = null,
    consumed: () -> Unit = {},
) {
    // A new feed client is created when this back stack entry comes back. Save only
    // the location outside key(client), never editor contents or a previous login.
    val location = rememberHiveLocation(initialRoom)
    if (!mesh.loaded) {
        HiveRoomScreen(HiveRoomScreenState(loading = true), strings, HiveRoomCallbacks(onBack = onBack), modifier)
        return
    }
    val joined = across && mesh.enabled
    val network = LocalHiveNetwork.current
    val primary = if (network == null) remember(HiveCarrierKey(carrier), joined) {
        HiveWatchClient(carrier, joined)
    } else network.watch(full = true)
    val target = location.peer.value
    val peer = target?.let { network?.direct(it) }
    val client = if (target == null) primary else peer?.client
    if (client == null) {
        fun leave() {
            if (target == null) onBack() else location.peer.value = null
        }
        BackHandler { leave() }
        HiveRoomScreen(HiveRoomScreenState(loading = target == null,
            error = if (target != null) strings.chatDisconnected else null), strings,
            HiveRoomCallbacks(onBack = ::leave, onRetry = { network?.refresh() ?: primary?.refresh() }), modifier)
        return
    }
    val profiles = network?.profiles.orEmpty()
    CompositionLocalProvider(LocalHiveAcross provides mesh, LocalHivePrivateLog provides privateLog,
        LocalHiveProfiles provides profiles,
        LocalHiveHostPreferenceKey provides (peer?.profile ?: LocalHiveHostPreferenceKey.current)) {
        key(client) {
            HiveConnected(client, strings, onBack, modifier,
                onOpenMemberChat,
                if (peer == null) disabledLocally else emptySet(),
                if (peer == null) isLocalHost else peer.profile == "local.local",
                initialRoom, defaultCwd, onNewMemberChat, location, switchHost, transfer, consumed, visit)
        }
    }
}

internal class HiveLocation(
    val host: MutableState<String?>, val room: MutableState<String?>,
    val peer: MutableState<String?>,
    val cell: MutableState<String?>, val device: MutableState<Int?>, val tab: MutableState<HiveRoomTab>,
)

@Composable
private fun rememberHiveLocation(initial: String?) = HiveLocation(
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<Int?>(null) },
    rememberSaveable(initial) { mutableStateOf(HiveRoomTab.Timeline) },
)

private data class StopTarget(val room: String, val name: String, val member: HiveMemberStop? = null)

/** One live watch. A refresh only reopens feeds with their cursors. It never repeats a write. */
@Composable
internal fun HiveConnected(
    client: HiveWatchClient,
    strings: L10n,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenMemberChat: ((HiveHostSession) -> Unit)? = null,
    disabledLocally: Set<String> = emptySet(),
    isLocalHost: Boolean = false,
    initialRoom: String? = null,
    defaultCwd: String? = null,
    onNewMemberChat: ((String) -> Unit)? = null,
    location: HiveLocation = rememberHiveLocation(initialRoom),
    switchHost: ((HiveTransfer) -> Boolean)? = null,
    transfer: HiveTransfer? = null,
    consumed: () -> Unit = {},
    visit: HiveVisit = remember { HiveVisit() },
) {
    // Capture the displayed snapshot in callbacks, including ask identity and room revision.
    val host = client.view.collectAsState().value
    val watchError by client.error.collectAsState()
    val supported by client.supported.collectAsState()
    val connected by client.connected.collectAsState()
    val connection by client.connection.collectAsState()
    val owner = connection?.takeIf { connected && supported == true && it.hostId == host.id }
    val scope = rememberCoroutineScope()
    val latestDisabled by rememberUpdatedState(disabledLocally)
    val latestLocal by rememberUpdatedState(isLocalHost)
    val privateLog = LocalHivePrivateLog.current
    val network = LocalHiveNetwork.current
    // The hive feed and room feeds arrive independently. Never substitute the
    // first announced room for either the overview or a pending deep link.
    var savedHost by location.host
    var savedRoom by location.room
    var selectedRoomId by remember(client, host.id, initialRoom) {
        mutableStateOf(if (host.id.isNotBlank() && savedHost == host.id) savedRoom else initialRoom)
    }
    val restoring = host.id.isNotBlank() && savedHost == host.id
    var activeTab by remember(client, host.id) {
        mutableStateOf(if (restoring) location.tab.value else HiveRoomTab.Timeline)
    }
    var selectedCellId by remember(client, host.id) { mutableStateOf(location.cell.value.takeIf { restoring }) }
    var selectedDeviceIndex by remember(client, host.id) { mutableStateOf(location.device.value.takeIf { restoring }) }
    LaunchedEffect(host.id, selectedRoomId, selectedCellId, selectedDeviceIndex, activeTab) {
        if (host.id.isNotBlank()) {
            savedHost = host.id
            savedRoom = selectedRoomId
            location.cell.value = selectedCellId
            location.device.value = selectedDeviceIndex
            location.tab.value = activeTab
        }
    }
    val editor = remember(visit, host.id) { visit.editor(host.id) }
    val drafts = editor.drafts
    val recipients = editor.recipients
    val trays = editor.trays
    SideEffect { editor.bind(owner) }
    val answered = remember(client, owner) { mutableStateMapOf<Pair<String, HiveHostAsk>, Boolean>() }
    val answeredTasks = remember(client, owner) { mutableStateMapOf<Pair<String, String>, String>() }

    // Retire dialogs, busy flags and delayed callbacks even on a same-id reconnect.
    var actionError by remember(client, owner) { mutableStateOf<String?>(null) }
    var work by remember(client, owner) { mutableStateOf<HiveWorkTarget?>(null) }
    var managing by remember(client, owner) { mutableStateOf<HiveSeatTarget?>(null) }
    var memberPanel by remember(client, owner) { mutableStateOf(HiveSeatPanel.Member) }
    var stopping by remember(client, owner) { mutableStateOf<StopTarget?>(null) }
    val pending = remember(client, owner) { mutableStateMapOf<List<String>, Boolean>() }

    if (LocalHiveNetwork.current == null) {
        LaunchedEffect(client) { client.start() }
        DisposableEffect(client) { onDispose { client.closeAsync() } }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    if (network == null) DisposableEffect(lifecycleOwner, client) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) paused = true
            if (event == Lifecycle.Event.ON_RESUME && paused) {
                paused = false
                client.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val roomId = selectedRoomId
    val display = remember(host) { host.withNeighbourRooms() }
    val writable = roomId == null || (host.rooms[roomId]?.size ?: 0) > 0
    val roomOwner = owner?.takeIf { writable }
    val waiting = supported != false && watchError == null &&
        (host.id.isBlank() || roomId != null && (display.rooms[roomId]?.size ?: 0) == 0)
    var retry by remember(client) { mutableIntStateOf(0) }
    var timedOut by remember(client, roomId, waiting, retry) { mutableStateOf(false) }
    LaunchedEffect(client, roomId, waiting, retry) {
        if (waiting) {
            delay(12_000)
            timedOut = true
        }
    }
    fun openAt(destination: String, id: String) {
        if (destination != host.id) {
            location.host.value = destination
            location.room.value = id
            location.tab.value = HiveRoomTab.Timeline
            location.cell.value = null
            location.device.value = null
            location.peer.value = destination
        } else {
            selectedRoomId = id
            selectedCellId = null
            activeTab = HiveRoomTab.Timeline
        }
        actionError = null
    }
    fun goBack() {
        if (location.peer.value != null) {
            location.peer.value = null
            return
        }
        if (selectedRoomId == null || initialRoom != null) onBack() else {
            selectedRoomId = null
            selectedCellId = null
            actionError = null
        }
    }
    BackHandler(enabled = roomId != null) { goBack() }
    val recipient = roomId?.let { recipients[it] }
    val room = roomId?.let { host.rooms[it]?.view() }
    val asks = remember(host.sessions) { host.sessions.flatMap { s -> s.asks.map { s.key to it } }.toSet() }
    LaunchedEffect(host) {
        answered.keys.filterNot { it in asks }.forEach { answered.remove(it) }
    }

    fun visitPeer(node: String, agent: String, shown: HiveHostSession?) {
        val bound = network?.direct(node)
        val key = bound?.profile
        if (bound == null || key == null || !bound.current() || switchHost == null) {
            actionError = strings.sessionModelUnavailable
            return
        }
        val move = HiveTransfer(key, node, agent, shown?.key, shown?.room, shown?.seat, roomId)
        val snapshot = bound.client.source.value
        val available = if (shown != null) move.resolve(snapshot) != null
            else snapshot.roomCandidates(emptySet()).any { it.id == agent }
        if (!available || !bound.current() || !switchHost(move)) actionError = strings.sessionModelUnavailable
    }

    fun openMember(shown: HiveHostSession) {
        if (owner == null || onOpenMemberChat == null || client.connection.value !== owner) return
        val latest = client.view.value
        val session = latest.sessions.singleOrNull { it.key == shown.key && it.agent == shown.agent &&
            it.room == shown.room && it.seat == shown.seat } ?: return
        if (session.room != null && session.seat?.let { latest.seatTarget(session.room, it)?.key } != session.key) return
        if (network != null && client !== network.primary) {
            visitPeer(latest.id, session.agent, session)
            return
        }
        privateLog?.enter(latest, session)
        onOpenMemberChat(session)
    }

    // Switching host replaces the login-scoped back stack. Reopen only after the
    // destination publishes the exact host, seat and session, never by a bare key.
    LaunchedEffect(transfer, owner, host, retry) {
        val pendingVisit = transfer ?: return@LaunchedEffect
        if (owner == null) return@LaunchedEffect
        if (host.id != pendingVisit.node) {
            consumed()
            actionError = strings.sessionModelUnavailable
            return@LaunchedEffect
        }
        val id = pendingVisit.fromRoom
        if (id != null) selectedRoomId = id
        if (pendingVisit.sessionKey == null) {
            if (host.roomCandidates(latestDisabled).any { it.id == pendingVisit.agent }) {
                consumed()
                onNewMemberChat?.invoke(pendingVisit.agent)
            }
        } else {
            pendingVisit.resolve(host)?.let {
                if (id == null) selectedCellId = host.overview(latestDisabled).members.singleOrNull { cell ->
                    cell.node == host.id && cell.session?.key == it.key
                }?.id
                consumed()
                openMember(it)
            }
        }
    }
    LaunchedEffect(transfer, owner) {
        if (transfer != null && owner != null) {
            delay(12_000)
            consumed()
            actionError = strings.sessionModelUnavailable
        }
    }

    fun runAction(id: List<String>, error: String = strings.hiveAskFailed, action: suspend (HiveConnection) -> Unit) {
        val origin = owner ?: return
        if (client.connection.value !== origin || pending.put(id, true) != null) return
        scope.launch {
            actionError = null
            try {
                client.current(origin)
                action(origin)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (client.connection.value === origin) actionError = error
            } finally {
                pending.remove(id)
            }
        }
    }

    fun answer(sessionKey: String, ask: HiveHostAsk, response: HiveRoomAskAnswer?) {
        val source = host.sessions.singleOrNull { it.key == sessionKey && ask in it.asks } ?: return
        val token = sessionKey to ask
        if (token in answered) return
        val target = source.room?.let { host.seatTarget(it, source.seat ?: return) }
        if (source.room != null && (target?.key != sessionKey || (roomId != null && source.room != roomId))) return
        runAction(listOf("ask", sessionKey, ask.id)) { origin ->
            val latest = client.current(origin)
            val session = latest.sessions.single { it.key == sessionKey }
            check(session.room == source.room && session.seat == source.seat && session.agent == source.agent)
            check(ask in session.asks && (target == null || latest.seatTarget(target.room, target.seat) == target))
            if (response == null) {
                client.allowHiveAsk(origin, session, ask, target, latestLocal, latestDisabled)
            } else {
                check(response.optionId == null || ask.options.any { it.id == response.optionId })
                client.answerAsk(sessionKey, ask.id, response.optionId, response.text)
                if (client.connection.value === origin) answered[token] = true
            }
        }
    }

    if (owner != null) {
        work?.let { target ->
            HiveWorkSheet(
                target, host, disabledLocally, strings, true, onDismiss = { work = null }, isLocalHost = isLocalHost,
                defaultCwd = defaultCwd,
            ) { input ->
                val latest = client.current(owner)
                check(latest.id == target.hostId)
                val id = target.room
                if (id == null) {
                    val setup = checkNotNull(input.setup)
                    val selected = setup.seats.first().candidate.node
                    val destination = network?.direct(selected)?.takeIf { selected != latest.id }
                    if (destination == null) {
                        val created = client.createRoom(owner, input.text, setup, latestDisabled, latestLocal)
                        client.current(owner)
                        openAt(latest.id, created)
                    } else {
                        check(destination.current())
                        val created = destination.client.createRoom(destination.owner, input.text,
                            setup.forHost(latest.id, selected), emptySet(), destination.profile == "local.local")
                        client.current(owner)
                        check(destination.current())
                        openAt(selected, created)
                    }
                } else {
                    check(target.accepts(latest, latestDisabled, input.seat))
                    if (target.task == null) client.addTask(id, input.text, input.seat)
                    else client.assign(id, target.task, checkNotNull(input.seat))
                    client.current(owner)
                }
            }
        }

        managing?.let { target ->
            if (host.seatTarget(target.room, target.seat) != target || roomId != null && target.room != roomId) {
                LaunchedEffect(target) {
                    if (managing == target) {
                        managing = null
                        actionError = strings.sessionModelUnavailable
                    }
                }
            } else key(owner, target, isLocalHost) {
                val member = remember { client.member(owner, target, isLocalHost) }
                fun withSeat(action: (HiveHostView) -> Unit) {
                    if (client.connection.value !== owner || managing != target) return
                    val latest = client.view.value
                    if (latest.seatTarget(target.room, target.seat) != target) return
                    managing = null
                    action(latest)
                }
                HiveSeatSheet(
                    member, host, disabledLocally, strings, onDismiss = { managing = null }, panel = memberPanel,
                    onSayTo = { withSeat {
                        selectedRoomId = target.room
                        selectedCellId = null
                        recipients[target.room] = target.seat
                        activeTab = HiveRoomTab.Timeline
                    } },
                    onAddTask = { withSeat { work = HiveWorkTarget(target.host, target.room, seat = target.seat) } },
                    onOpenChat = if (onOpenMemberChat != null && target.key != null) {
                        { withSeat { latest -> latest.directSession(target)?.let(::openMember) } }
                    } else null,
                )
            }
        }

        stopping?.let { stop ->
            val title = if (stop.member == null) strings.roomStopAll else strings.botsStopMember
            AlertDialog(
                onDismissRequest = { stopping = null },
                title = { Text(title) },
                text = { Text(stop.name) },
                confirmButton = {
                    TextButton({
                        if (stopping == stop) {
                            stopping = null
                            val cancellation = stop.member
                            if (cancellation != null) {
                                runAction(listOf("member", checkNotNull(cancellation.target.key)), strings.stateChatStopFailed) {
                                    cancellation.send()
                                }
                            } else runAction(listOf("stop", stop.room), strings.stateChatStopFailed) {
                                check(client.current(it).rooms[stop.room]?.view()?.paused == false)
                                client.stopRoom(stop.room)
                            }
                        }
                    }, Modifier.testTag("hive-stop-confirm")) { Text(title) }
                },
                dismissButton = { TextButton({ stopping = null }) { Text(strings.commonCancel) } },
            )
        }
    }

    val held = roomId?.takeIf { owner != null && editor.owner === owner }?.let { trays[it] }.orEmpty()
    val files = if (roomOwner != null && roomId != null && room != null) {
        val uploads = roomId
        val limits = host.attachments.bounded()
        val valid = {
            client.connection.value === roomOwner && selectedRoomId == uploads &&
                client.view.value.rooms.containsKey(uploads)
        }
        HiveFiles(limits, held, valid, change = { next ->
            if (valid() && trays[uploads].orEmpty() == held && listOf("say", uploads) !in pending &&
                (next.isEmpty() || client.view.value.attachments.bounded()?.accepts(next) == true)
            ) {
                if (next.isEmpty()) trays.remove(uploads) else trays[uploads] = next
            }
        }, read = { document ->
            check(valid())
            client.download(roomOwner, uploads, document)
        })
    } else null
    val memberActions = if (owner != null && roomId == null) HiveMapActions(
        local = isLocalHost,
        newPeerChat = if (switchHost != null) ({ member ->
            if (member.session == null && selectedRoomId == null) visitPeer(member.node, member.agent, null)
        }) else null,
        changeMode = { member, mode, risk ->
            check(selectedRoomId == null && selectedCellId == member.id)
            client.setMapMode(owner, member, mode, risk, latestLocal)
        },
        canSend = { member -> member.canSpeak(host, disabledLocally) },
        send = { member, text ->
            check(selectedRoomId == null && selectedCellId == member.id)
            client.speakTo(owner, member, text, defaultCwd, latestDisabled, latestLocal)
        },
        newChat = if (onNewMemberChat == null) null else ({ member ->
            val latest = client.view.value
            if (selectedRoomId == null && owner === client.connection.value && member.node == latest.id &&
                member.device == 0 && member.session == null && latest.roomCandidates(latestDisabled).any { it.id == member.agent }
            ) {
                privateLog?.leave()
                onNewMemberChat(member.agent)
            } else actionError = strings.sessionModelUnavailable
        }),
    ) else null
    key(owner, host.id) {
        CompositionLocalProvider(LocalHiveFiles provides files, LocalHiveMapActions provides memberActions) {
            HiveRoomScreen(
                state = HiveRoomScreenState(
                    host = display,
                    disabledLocally = disabledLocally,
                    selectedRoomId = roomId,
                    activeTab = activeTab,
                    selectedCellId = selectedCellId,
                    selectedDeviceIndex = selectedDeviceIndex,
                    loading = waiting && !timedOut,
                    error = actionError ?: when {
                        supported == false -> strings.remoteWorkspaceErrUnsupported
                        watchError != null || !connected && host.id.isNotBlank() -> strings.chatDisconnected
                        timedOut -> strings.agentOpenTimeout
                        else -> null
                    },
                    messageDraft = roomId?.let { drafts[it] }.orEmpty(),
                    sending = owner == null || roomId == null || room == null || room.records.isEmpty() ||
                        listOf("say", roomId) in pending ||
                        recipient != null && room?.seats?.get(recipient)?.let { host.canAddress(it, disabledLocally) } != true,
                    recipient = recipient,
                    inactiveAsks = asks.filterTo(mutableSetOf()) {
                        it in answered || listOf("ask", it.first, it.second.id) in pending
                    },
                    inactiveTasks = if (roomId == null || room == null) emptySet() else room.tasks.keys.filterTo(mutableSetOf()) {
                        answeredTasks[roomId to it] == room.tasks.getValue(it).rev || listOf("task", roomId, it) in pending
                    },
                    answersEnabled = roomOwner != null,
                ),
                strings = strings,
                modifier = modifier,
                callbacks = HiveRoomCallbacks(
                    onCreateRoom = if (owner != null && host.candidates(disabledLocally).isNotEmpty()) {
                        { work = HiveWorkTarget(host.id) }
                    } else null,
                    onTaskAction = if (roomOwner != null) ({ action ->
                        check(selectedRoomId == action.target.room)
                        client.applyTaskAction(roomOwner, latestDisabled, action)
                    }) else null,
                    onAddTask = if (roomOwner != null) ({ id -> work = HiveWorkTarget(host.id, id) }) else null,
                    onAssign = if (roomOwner != null) ({ id, task ->
                        work = HiveWorkTarget(host.id, id, task, revision = host.rooms[id]?.view()?.tasks?.get(task)?.rev)
                    }) else null,
                    onSelectRoom = { id ->
                        val direct = if (host.rooms[id]?.size ?: 0 > 0) null else host.neighbours.firstOrNull {
                            (it.rooms[id]?.size ?: 0) > 0 && network?.direct(it.id) != null
                        }
                        openAt(direct?.id ?: host.id, id)
                    },
                    onOpenMemberChat = if (owner != null && onOpenMemberChat != null) ::openMember else null,
                    onPeerChat = if (switchHost != null) ({ node, session ->
                        if (network?.direct(node)?.client === network?.primary) {
                            val root = network?.primary
                            val live = root?.source?.value
                            if (live != null && live.id == node &&
                                HiveTransfer("", node, session.agent, session.key, session.room, session.seat, roomId)
                                    .resolve(live) != null) {
                                privateLog?.enter(live, session)
                                onOpenMemberChat?.invoke(session)
                            } else actionError = strings.sessionModelUnavailable
                        } else visitPeer(node, session.agent, session)
                    }) else null,
                    onSelectTab = { activeTab = it },
                    onSelectCell = { selectedCellId = it },
                    onSelectDevice = { selectedDeviceIndex = it },
                    onManageSeat = if (roomOwner != null) ({ id, seat, panel ->
                        memberPanel = panel
                        managing = host.seatTarget(id, seat)
                        if (managing == null) actionError = strings.sessionModelUnavailable
                    }) else null,
                    onManageMember = if (roomOwner != null) ({ id, seat ->
                        memberPanel = HiveSeatPanel.Member
                        managing = host.seatTarget(id, seat)
                        if (managing == null) actionError = strings.sessionModelUnavailable
                    }) else null,
                    onAnswerAsk = { response ->
                        val ask = host.sessions.singleOrNull { it.key == response.sessionKey }
                            ?.asks?.singleOrNull { it.id == response.askId }
                        if (ask != null) answer(response.sessionKey, ask, response)
                    },
                    onAllowInRoom = if (owner != null) ({ key, ask -> answer(key, ask, null) }) else null,
                    onStopMember = if (owner != null && room != null && roomId != null) ({ sessionKey ->
                        val seat = host.sessions.singleOrNull { it.key == sessionKey && it.room == roomId && it.busy }?.seat
                        val target = seat?.let { host.seatTarget(roomId, it) }
                        if (target != null && target.key == sessionKey) {
                            runAction(listOf("member", sessionKey), strings.stateChatStopFailed) { origin ->
                                val stop = client.member(origin, target).prepareStop()
                                if (client.connection.value === origin && selectedRoomId == roomId && stopping == null) {
                                    stopping = StopTarget(roomId, room.seats.getValue(target.seat).displayName, stop)
                                }
                            }
                        }
                    }) else null,
                    onStopRoom = if (roomOwner != null && room != null) ({ id ->
                        stopping = StopTarget(id, room.title.ifBlank { id })
                    }) else null,
                    onAnswerTask = if (roomOwner != null) ({ id, task, response ->
                        val revision = room?.tasks?.get(task)?.rev
                        if (revision != null && answeredTasks[id to task] != revision) runAction(listOf("task", id, task)) { origin ->
                            val latest = client.current(origin).rooms[id]?.view()?.tasks?.get(task)
                            check(latest != null && latest.state == HiveRoomTaskState.Need && latest.rev == revision)
                            client.answerTask(id, task, response)
                            if (client.connection.value === origin) answeredTasks[id to task] = revision
                        }
                    }) else null,
                    onMessageDraftChange = { id, text -> if (text.length <= 100_000) drafts[id] = text },
                    onClearRecipient = { recipients.remove(it) },
                    onSelectRecipient = if (roomOwner != null) ({ id, seat ->
                        if (id == selectedRoomId && id == roomId && client.connection.value === roomOwner) {
                            val latest = client.view.value
                            val member = latest.rooms[id]?.view()?.seats?.get(seat)
                            if (member != null && member == room?.seats?.get(seat) &&
                                latest.canAddress(member, latestDisabled)) {
                                recipients[id] = seat
                                activeTab = HiveRoomTab.Timeline
                            } else actionError = strings.sessionModelUnavailable
                        }
                    }) else null,
                    onSendMessage = if (writable) ({ id, text ->
                        if (id == selectedRoomId && id == roomId && (text.isNotBlank() || held.isNotEmpty())) {
                            val error = if (held.isNotEmpty()) strings.hiveFilesFailed else strings.hiveAskFailed
                            runAction(listOf("say", id), error) { origin ->
                                val latest = client.current(origin)
                                val view = checkNotNull(latest.rooms[id]).view()
                                if (recipient != null) check(latest.canAddress(view.seats.getValue(recipient), latestDisabled))
                                check(recipients[id] == recipient && trays[id].orEmpty() == held && selectedRoomId == id)
                                if (held.isEmpty()) client.say(id, text.trim(), recipient)
                                else client.sendAttachments(origin, id, text.trim().ifBlank { strings.hiveFilesOnly }, recipient, held)
                                client.current(origin)
                                if (trays[id] == held) trays.remove(id)
                                if (drafts[id].orEmpty() == text && recipients[id] == recipient) drafts.remove(id)
                            }
                        }
                        Unit
                    }) else null,
                    onRetry = {
                        actionError = null
                        retry++
                        client.refresh()
                    },
                    onBack = ::goBack,
                ),
            )
        }
    }
}
