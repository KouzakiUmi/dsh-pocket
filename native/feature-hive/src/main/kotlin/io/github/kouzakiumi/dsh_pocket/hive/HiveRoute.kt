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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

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
    private data class Shown(val id: String, val host: String, val view: HiveRoomView)
    private var shown: Shown? = null

    internal fun showing(room: String?, host: String, view: HiveRoomView?) {
        if (room == null || shown?.id != room) shown = null
        if (room != null && host.isNotBlank() && view != null && view.records.isNotEmpty()) {
            shown = Shown(room, host, view)
        }
    }

    /** A second copy must identify the same room and recipient before it can inherit the editor. */
    internal fun canFollow(room: String, next: HiveHostView): Boolean {
        val view = next.rooms[room]?.view() ?: return false
        if (view.records.isEmpty()) return false
        val old = shown?.takeIf { it.id == room } ?: return true
        val opened = old.view.records.firstOrNull { "open" in it.json } ?: return false
        if (view.records.none { it.json == opened.json }) return false
        if (old.host != next.id && editors[next.id]?.drafts?.get(room)?.isNotEmpty() == true &&
            editors[old.host]?.drafts?.get(room)?.isNotEmpty() == true) return false
        val to = editors[old.host]?.recipients?.get(room) ?: return true
        val before = old.view.seats[to] ?: return false
        val after = view.seats[to] ?: return false
        return before.node == after.node && before.agent == after.agent
    }

    internal fun follow(room: String, next: HiveHostView): Boolean {
        if (!canFollow(room, next)) return false
        val old = shown?.takeIf { it.id == room && it.host != next.id } ?: return true
        val from = editor(old.host)
        val to = editor(next.id)
        from.trays.remove(room)
        to.trays.remove(room)
        if (room in from.drafts || room in from.recipients) {
            from.drafts.remove(room)?.let { to.drafts[room] = it } ?: to.drafts.remove(room)
            from.recipients.remove(room)?.let { to.recipients[room] = it } ?: to.recipients.remove(room)
        }
        return true
    }

    override fun onCleared() {
        editors.clear()
        shown = null
    }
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
    val room = location.room.value ?: initialRoom
    if (room != null && transfer == null && network != null) {
        FollowRoomHolder(network, client, visit, location, room, initialRoom)
    }
    if (client == null) {
        fun leave() {
            if (target == null || initialRoom != null) onBack() else location.leavePeer()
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

/** Resolve deep links and recover a lost direct room watch without ever writing through a replica. */
@Composable
private fun FollowRoomHolder(
    network: HiveNetwork, client: HiveWatchClient?, visit: HiveVisit, location: HiveLocation,
    room: String, initial: String?,
) {
    var choice: HiveNetwork.Direct? = null
    for (direct in network.directReaders()) {
        val watch = direct.client
        val copy = key(watch, room) {
            remember(watch, room) { watch.source.map { it.rooms[room] }.distinctUntilChanged() }
                .collectAsState(watch.source.value.rooms[room]).value
        }
        if (copy == null || copy.size == 0) continue
        if (watch === client) return
        if (visit.canFollow(room, watch.source.value) && (choice == null || watch === network.primary)) choice = direct
    }
    val next = choice ?: return
    val prior = location.peer.value
    LaunchedEffect(room, prior, next) {
        val source = next.client.source.value
        if (location.peer.value == prior && (location.room.value ?: initial) == room && next.current() &&
            network.direct(source.id) === next && visit.follow(room, source)) {
            location.host.value = source.id
            location.room.value = room
            location.peer.value = if (next.client === network.primary) null else source.id
        }
    }
}

internal class HiveLocation(
    val host: MutableState<String?>, val room: MutableState<String?>,
    val peer: MutableState<String?>,
    val cell: MutableState<String?>, val device: MutableState<Int?>, val tab: MutableState<HiveRoomTab>,
) {
    fun leavePeer() {
        room.value = null
        host.value = null
        peer.value = null
    }
}

@Composable
private fun rememberHiveLocation(initial: String?) = HiveLocation(
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<String?>(null) },
    rememberSaveable(initial) { mutableStateOf<Int?>(null) },
    rememberSaveable(initial) { mutableStateOf(HiveRoomTab.Timeline) },
)

private data class StopTarget(
    val room: String, val name: String, val member: HiveMemberStop? = null, val work: HiveRoomStopScope? = null,
) {
    fun current(host: HiveHostView, selected: String?): Boolean {
        if (selected != room) return false
        if (member != null) return host.seatTarget(room, member.target.seat) == member.target &&
            host.directSession(member.target)?.busy == true
        return work != null && host.rooms[room]?.view()?.stopScope(host, room, System.currentTimeMillis()) == work
    }
}

/** Match the exact prompt and seat again on the issuing watch immediately before the RPC. */
internal suspend fun HiveWatchClient.answerDisplayedAsk(
    owner: HiveConnection,
    shown: HiveHostSession,
    ask: HiveHostAsk,
    response: HiveRoomAskAnswer?,
    local: Boolean,
    disabled: Set<String>,
) {
    val live = current(owner)
    val session = live.sessions.single { it.key == shown.key }
    check(session.room == shown.room && session.seat == shown.seat && session.agent == shown.agent)
    check(session.asks.singleOrNull { it.id == ask.id } == ask)
    val target = session.room?.let { room ->
        checkNotNull(live.seatTarget(room, checkNotNull(session.seat))).also {
            check(it.node == owner.hostId && it.key == session.key && it.agent == session.agent)
        }
    }
    if (response == null) {
        allowHiveAsk(owner, session, ask, target, local, disabled)
    } else {
        check(response.nodeId == owner.hostId && response.sessionKey == session.key && response.askId == ask.id)
        check(response.optionId == null || ask.options.singleOrNull { it.id == response.optionId } != null)
        answerAsk(session.key, ask.id, response.optionId, response.text)
    }
}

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
    val answered = remember(client, owner) { mutableStateMapOf<HiveAskKey, HiveConnection>() }
    val answeredTasks = remember(client, owner) { mutableStateMapOf<Pair<String, String>, String>() }

    // Retire dialogs, busy flags and delayed callbacks even on a same-id reconnect.
    var actionError by remember(client, owner) { mutableStateOf<String?>(null) }
    var work by remember(client, owner) { mutableStateOf<HiveWorkTarget?>(null) }
    var managing by remember(client, owner) { mutableStateOf<HiveManagedSeat?>(null) }
    var stopping by remember(client, owner) { mutableStateOf<StopTarget?>(null) }
    val pending = remember(client, owner) { mutableStateMapOf<List<String>, HiveConnection>() }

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
            if (initialRoom != null) onBack() else location.leavePeer()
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
    SideEffect { visit.showing(roomId, host.id, if (writable) room else roomId?.let { display.rooms[it]?.view() }) }
    // A direct peer can disappear or reconnect with the same ID while this page remains open.
    // Keep both the displayed node and its live connection, never just the agent's local key.
    val askOwners = buildMap<String, HiveConnection> {
        if (owner != null) {
            put(host.id, owner)
            for (peer in host.neighbours) {
                val direct = network?.direct(peer.id) ?: continue
                if (client.directSource(peer.id) === direct.client) put(peer.id, direct.owner)
            }
        }
    }
    val asks = remember(host, askOwners) {
        buildSet {
            for (node in askOwners.keys) {
                val source = host.place(node) ?: continue
                for (session in source.sessions) for (ask in session.asks) add(HiveAskKey(node, session.key, ask))
            }
        }
    }
    LaunchedEffect(asks, askOwners) {
        answered.keys.filterNot { it in asks && answered[it] === askOwners[it.nodeId] }.forEach { answered.remove(it) }
    }

    fun mapDestination(member: HiveOverviewMember): HiveMapDestination? {
        val dest = client.mapDestination(host, askOwners, member, latestDisabled) ?: return null
        if (dest.client !== client && network?.direct(dest.owner.hostId)?.owner !== dest.owner) return null
        return dest
    }

    fun localWatch(destination: HiveConnection): Boolean = if (destination === owner) latestLocal
        else network?.direct(destination.hostId)?.profile == "local.local"

    fun manageSeat(id: String, seat: String, panel: HiveSeatPanel) {
        managing = client.mapSeat(host, askOwners, id, seat, panel)
        if (managing == null) actionError = strings.sessionModelUnavailable
    }

    fun visitPeer(node: String, shown: HiveHostSession) {
        val bound = network?.direct(node)
        val key = bound?.profile
        if (bound == null || key == null || !bound.current() || switchHost == null) {
            actionError = strings.sessionModelUnavailable
            return
        }
        val move = HiveTransfer(key, node, shown.agent, shown.key, shown.room, shown.seat, roomId)
        if (move.resolve(bound.client.source.value) == null || !bound.current() || !switchHost(move)) {
            actionError = strings.sessionModelUnavailable
        }
    }

    fun startMember(node: String, agent: String, room: String?, seat: String?) {
        val direct = network?.direct(node)
        val watch = if (node == host.id) client else direct?.client
        val token = askOwners[node]
        val move = HiveTransfer(direct?.profile.orEmpty(), node, agent, null, room, seat, roomId)
        val disabled = if (node == host.id) latestDisabled else emptySet()
        if (owner == null || owner !== client.connection.value || selectedRoomId != roomId ||
            watch == null || token == null || watch.connection.value !== token ||
            !move.canStart(watch.source.value, disabled)) {
            actionError = strings.sessionModelUnavailable
            return
        }
        if (network != null && watch !== network.primary) {
            if (move.profile.isBlank() || direct?.current?.invoke() != true || switchHost?.invoke(move) != true) {
                actionError = strings.sessionModelUnavailable
            }
            return
        }
        privateLog?.enterFresh(watch.source.value, move)
        onNewMemberChat?.invoke(agent)
    }

    fun openMember(shown: HiveHostSession) {
        if (owner == null || onOpenMemberChat == null || client.connection.value !== owner) return
        val latest = client.view.value
        val session = latest.sessions.singleOrNull { it.key == shown.key && it.agent == shown.agent &&
            it.room == shown.room && it.seat == shown.seat } ?: return
        if (session.room != null && session.seat?.let { latest.seatTarget(session.room, it)?.key } != session.key) return
        if (network != null && client !== network.primary) {
            visitPeer(latest.id, session)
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
            if (pendingVisit.canStart(host, latestDisabled)) {
                if (id == null) selectedCellId = host.overview(latestDisabled).members.singleOrNull { cell ->
                    cell.node == host.id && cell.agent == pendingVisit.agent && cell.session == null &&
                        cell.room == pendingVisit.room && cell.seat == pendingVisit.seat
                }?.id
                consumed()
                privateLog?.enterFresh(host, pendingVisit)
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

    fun runAction(
        id: List<String>, error: String = strings.hiveAskFailed, destination: HiveConnection? = owner,
        action: suspend (HiveConnection) -> Unit,
    ) {
        val origin = owner ?: return
        if (destination == null || client.connection.value !== origin || pending[id] === destination) return
        pending[id] = destination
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
                if (pending[id] === destination) pending.remove(id)
            }
        }
    }

    fun answer(node: String, sessionKey: String, askId: String, response: HiveRoomAskAnswer?) {
        if (roomOwner == null || selectedRoomId != roomId) return
        val destination = askOwners[node] ?: return
        val source = host.place(node) ?: return
        val shown = source.sessions.singleOrNull { it.key == sessionKey } ?: return
        if (roomId != null && shown.room != roomId) return
        val ask = shown.asks.singleOrNull { it.id == askId } ?: return
        val token = HiveAskKey(node, sessionKey, ask)
        if (answered[token] === destination) return
        runAction(token.action, destination = destination) {
            val direct = network?.let { checkNotNull(it.direct(node)) }
            val watch = direct?.client ?: client
            check(client.directSource(node) === watch && watch.connection.value === destination)
            check(direct == null || direct.owner === destination && direct.current())
            watch.answerDisplayedAsk(destination, shown, ask, response,
                if (node == host.id) latestLocal else direct?.profile == "local.local",
                if (node == host.id) latestDisabled else emptySet())
            // A feed update can withdraw the prompt before its RPC acknowledgement arrives.
            if (response != null && watch.connection.value === destination && direct?.current?.invoke() != false &&
                watch.source.value.sessions.singleOrNull { it.key == sessionKey }?.asks?.singleOrNull { it.id == askId } == ask
            ) answered[token] = destination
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

        managing?.let { controls ->
            val target = controls.target
            val source = client.directSource(target.host)
            val direct = source?.view?.value
            val local = localWatch(controls.owner)
            if (source == null || direct == null || askOwners[target.host] !== controls.owner ||
                source.connection.value !== controls.owner || direct.seatTarget(target.room, target.seat) != target ||
                roomId != null && target.room != roomId) {
                LaunchedEffect(controls) {
                    if (managing == controls) {
                        managing = null
                        actionError = strings.sessionModelUnavailable
                    }
                }
            } else key(controls, local) {
                val member = remember { source.member(controls.owner, target, local) }
                fun withSeat(action: (HiveHostView) -> Unit) {
                    // Only the full member sheet exposes the room's editor and task actions.
                    if (source !== client || client.connection.value !== owner || managing != controls) return
                    val latest = client.view.value
                    if (latest.seatTarget(target.room, target.seat) != target) return
                    managing = null
                    action(latest)
                }
                HiveSeatSheet(
                    member, direct, if (source === client) disabledLocally else emptySet(), strings,
                    onDismiss = { managing = null }, panel = controls.panel,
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
            if (!stop.current(host, roomId)) {
                SideEffect { if (stopping == stop) stopping = null }
                return@let
            }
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
                                if (stop.current(client.current(it), selectedRoomId)) client.stopRoom(stop.room)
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
            if (member.session == null && selectedRoomId == null)
                startMember(member.node, member.agent, member.room, member.seat)
        }) else null,
        changeMode = { member, mode, risk ->
            check(selectedRoomId == null && selectedCellId == member.id)
            val destination = checkNotNull(mapDestination(member))
            check(destination.member.session?.mode == member.session?.mode &&
                destination.member.session?.syntheticBypass == member.session?.syntheticBypass)
            destination.client.setMapMode(destination.owner, destination.member, mode, risk, localWatch(destination.owner))
        },
        canSend = { member -> mapDestination(member) != null },
        send = { member, text ->
            check(selectedRoomId == null && selectedCellId == member.id)
            val destination = checkNotNull(mapDestination(member))
            val here = destination.client === client
            destination.client.speakTo(destination.owner, destination.member, text, defaultCwd.takeIf { here },
                if (here) latestDisabled else emptySet(), localWatch(destination.owner))
        },
        newChat = if (onNewMemberChat == null) null else ({ member ->
            if (selectedRoomId == null && member.node == host.id && member.device == 0 && member.session == null) {
                startMember(member.node, member.agent, member.room, member.seat)
            } else actionError = strings.sessionModelUnavailable
        }),
    ) else null
    key(owner, host.id) {
        CompositionLocalProvider(LocalHiveFiles provides files, LocalHiveMapActions provides memberActions,
            LocalHiveAskOwners provides askOwners) {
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
                    sending = roomId != null && listOf("say", roomId) in pending,
                    canSend = owner != null && roomId != null && room != null && room.records.isNotEmpty() &&
                        (recipient == null || room.seats[recipient]?.let { host.canReceiveInRoom(it, disabledLocally) } == true),
                    recipient = recipient,
                    inactiveAsks = asks.filterTo(mutableSetOf()) {
                        val destination = askOwners.getValue(it.nodeId)
                        answered[it] === destination || pending[it.action] === destination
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
                    onSelectRoom = { id -> openAt(host.roomHolder(id, askOwners) ?: host.id, id) },
                    onOpenMemberChat = if (owner != null && onOpenMemberChat != null) ::openMember else null,
                    onNewSeatChat = if (owner != null && onNewMemberChat != null) ({ id, seat ->
                        if (id == roomId && display.rooms[id]?.view()?.seats?.get(seat.id) == seat) {
                            startMember(seat.node, seat.agent, id, seat.id)
                        }
                    }) else null,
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
                        } else visitPeer(node, session)
                    }) else null,
                    onSelectTab = { activeTab = it },
                    onSelectCell = { selectedCellId = it },
                    onSelectDevice = { selectedDeviceIndex = it },
                    onManageSeat = if (roomOwner != null) ({ id, seat, panel -> manageSeat(id, seat, panel) }) else null,
                    onManageMember = if (roomOwner != null) ({ id, seat ->
                        manageSeat(id, seat, HiveSeatPanel.Member)
                    }) else null,
                    onAnswerAsk = { response ->
                        answer(response.nodeId, response.sessionKey, response.askId, response)
                    },
                    onAllowInRoom = if (roomOwner != null) ({ node, key, ask -> answer(node, key, ask.id, null) }) else null,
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
                    onStopRoom = if (roomOwner != null && roomId != null && room != null && listOf("stop", roomId) !in pending) ({ id ->
                        if (id == roomId && id == selectedRoomId && client.connection.value === roomOwner && stopping == null) {
                            room.stopScope(host, id, System.currentTimeMillis())?.let { work ->
                                val stop = StopTarget(id, room.title.ifBlank { id }, work = work)
                                if (stop.current(client.view.value, selectedRoomId)) stopping = stop
                            }
                        }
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
                                latest.canReceiveInRoom(member, latestDisabled)) {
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
                                if (recipient != null) check(latest.canReceiveInRoom(view.seats.getValue(recipient), latestDisabled))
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
                        network?.refresh() ?: client.refresh()
                    },
                    onDismissError = if (actionError != null) ({ actionError = null }) else null,
                    onBack = ::goBack,
                ),
            )
        }
    }
}
