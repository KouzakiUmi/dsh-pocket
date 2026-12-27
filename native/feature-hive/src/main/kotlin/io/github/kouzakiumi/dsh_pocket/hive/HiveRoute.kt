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
) {
    // A new feed client is created when this back stack entry comes back. Save only
    // the location outside key(client), never editor contents or a previous login.
    val location = rememberHiveLocation(initialRoom)
    if (!mesh.loaded) {
        HiveRoomScreen(HiveRoomScreenState(loading = true), strings, HiveRoomCallbacks(onBack = onBack), modifier)
        return
    }
    val joined = across && mesh.enabled
    val client = remember(HiveCarrierKey(carrier), joined) { HiveWatchClient(carrier, joined) }
    CompositionLocalProvider(LocalHiveAcross provides mesh, LocalHivePrivateLog provides privateLog) {
        key(client) {
            HiveConnected(client, strings, onBack, modifier, onOpenMemberChat, disabledLocally, isLocalHost,
                initialRoom, defaultCwd, onNewMemberChat, location)
        }
    }
}

internal class HiveLocation(
    val host: MutableState<String?>, val room: MutableState<String?>,
)

@Composable
private fun rememberHiveLocation(initial: String?) = HiveLocation(
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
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
    fun openMember(shown: HiveHostSession) {
        if (owner == null || onOpenMemberChat == null || client.connection.value !== owner) return
        val latest = client.view.value
        val session = latest.sessions.singleOrNull { it.key == shown.key && it.agent == shown.agent &&
            it.room == shown.room && it.seat == shown.seat } ?: return
        if (session.room != null && session.seat?.let { latest.seatTarget(session.room, it)?.key } != session.key) return
        privateLog?.enter(latest, session)
        onOpenMemberChat(session)
    }

    // The hive feed and room feeds arrive independently. Never substitute the
    // first announced room for either the overview or a pending deep link.
    var savedHost by location.host
    var savedRoom by location.room
    var selectedRoomId by remember(client, host.id, initialRoom) {
        mutableStateOf(if (host.id.isNotBlank() && savedHost == host.id) savedRoom else initialRoom)
    }
    LaunchedEffect(host.id, selectedRoomId) {
        if (host.id.isNotBlank()) {
            savedHost = host.id
            savedRoom = selectedRoomId
        }
    }
    var activeTab by remember(client, host.id) { mutableStateOf(HiveRoomTab.Timeline) }
    var selectedCellId by remember(client, host.id) { mutableStateOf<String?>(null) }
    var selectedDeviceIndex by remember(client, host.id) { mutableStateOf<Int?>(null) }
    val drafts = remember(client, host.id) { mutableStateMapOf<String, String>() }
    val recipients = remember(client, host.id) { mutableStateMapOf<String, String>() }
    val trays = remember(client, owner) { mutableStateMapOf<String, List<HiveUpload>>() }
    val answered = remember(client, owner) { mutableStateMapOf<Pair<String, HiveHostAsk>, Boolean>() }
    val answeredTasks = remember(client, owner) { mutableStateMapOf<Pair<String, String>, String>() }

    // Retire dialogs, busy flags and delayed callbacks even on a same-id reconnect.
    var actionError by remember(client, owner) { mutableStateOf<String?>(null) }
    var work by remember(client, owner) { mutableStateOf<HiveWorkTarget?>(null) }
    var managing by remember(client, owner) { mutableStateOf<HiveSeatTarget?>(null) }
    var stopping by remember(client, owner) { mutableStateOf<StopTarget?>(null) }
    val pending = remember(client, owner) { mutableStateMapOf<List<String>, Boolean>() }

    LaunchedEffect(client) { client.start() }
    DisposableEffect(client) { onDispose { client.closeAsync() } }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, client) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) client.refresh()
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
    fun goBack() {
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
                check(ask.kind == "permission" && ask.options.any { it.kind == "allow-once" })
                val mode = if (source.agent == "codex") "full-access" else "bypassPermissions"
                client.member(origin, checkNotNull(target), latestLocal).setMode(mode, riskAccepted = true)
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
                    val created = client.createRoom(owner, input.text, checkNotNull(input.setup), latestDisabled, latestLocal)
                    client.current(owner)
                    selectedRoomId = created
                    selectedCellId = null
                    activeTab = HiveRoomTab.Timeline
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
                    member, host, disabledLocally, strings, onDismiss = { managing = null },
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

    val held = roomId?.let { trays[it] }.orEmpty()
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
                    showCanvas = false,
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
                    onAddTask = if (roomOwner != null) ({ id -> work = HiveWorkTarget(host.id, id) }) else null,
                    onAssign = if (roomOwner != null) ({ id, task ->
                        work = HiveWorkTarget(host.id, id, task, revision = host.rooms[id]?.view()?.tasks?.get(task)?.rev)
                    }) else null,
                    onSelectRoom = { id ->
                        selectedRoomId = id
                        selectedCellId = null
                        activeTab = HiveRoomTab.Timeline
                        actionError = null
                    },
                    onOpenMemberChat = if (owner != null && onOpenMemberChat != null) ::openMember else null,
                    onSelectTab = { activeTab = it },
                    onSelectCell = { selectedCellId = it },
                    onSelectDevice = { selectedDeviceIndex = it },
                    onManageMember = if (roomOwner != null) ({ id, seat ->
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
                                if (held.isEmpty()) client.say(id, text, recipient)
                                else client.sendAttachments(origin, id, text.ifBlank { strings.hiveFilesOnly }, recipient, held)
                                client.current(origin)
                                if (trays[id] == held) trays.remove(id)
                                if (drafts[id] == text && recipients[id] == recipient) {
                                    drafts.remove(id)
                                    recipients.remove(id)
                                }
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
