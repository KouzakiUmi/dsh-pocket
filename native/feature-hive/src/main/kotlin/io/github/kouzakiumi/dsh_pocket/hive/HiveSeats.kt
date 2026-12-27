package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption

internal const val MAX_ROOM_AGENTS = 16

internal fun hiveDefaultMode(agent: String) = if (agent == "codex") "auto" else "default"

internal fun skipsHiveApproval(mode: String?): Boolean = when (mode) {
    "bypassPermissions", "full-access", "danger-full-access", "bypass", "take_the_wheel", "full_access" -> true
    else -> false
}

/** Pre-session choices mirror agentKnownModes and the Hive picker. DSH's preset is local only. */
internal fun hiveModes(
    agent: String,
    localDsh: Boolean,
    advertised: List<AgentOption> = emptyList(),
): List<String> {
    val live = advertised.map { it.id }.filter { it.isNotBlank() && it.length <= 128 }
    return when {
        agent == "dsh" && localDsh -> listOf("default", "bypassPermissions", "danger-full-access")
        agent == "dsh" || agent == "acp:dsh" -> listOf("default", "bypassPermissions")
        live.isNotEmpty() -> live.distinct()
        agent == "codex" -> listOf("read-only", "auto", "full-access")
        agent == "claude" -> listOf("default", "acceptEdits", "plan", "bypassPermissions")
        agent == "acp:agy" -> listOf("default", "accept-edits", "auto", "plan", "bypassPermissions")
        // The Host deliberately omits its synthetic bypass for Perch.
        agent == "acp:perch" -> listOf("default")
        else -> listOf("default", "bypassPermissions")
    }
}

internal fun HiveHostView.allowsAgent(agent: String, disabledLocally: Set<String>): Boolean =
    agent == "dsh" || agent == "acp:dsh" ||
        (agent !in disabled && (hasAvailability || agent !in disabledLocally))

internal fun HiveHostView.roomCandidates(disabledLocally: Set<String>): List<HiveHostAgent> =
    agents.distinctBy { it.id }.filter {
        it.id.isNotBlank() && it.id.length <= 128 && '@' !in it.id && allowsAgent(it.id, disabledLocally)
    }

/** Room-open addresses an agent on a device. The Host assigns the real seat id later. */
internal data class HiveCandidate(val node: String, val agent: String) {
    fun address(owner: String): String = if (node == owner) agent else "$agent@$node"
}

internal fun HiveHostView.candidates(disabledLocally: Set<String>): Map<HiveCandidate, String> = buildMap {
    val owner = this@candidates
    // Never let a neighbour shadow a direct agent or address an ambiguous device.
    val nodes = owner.neighbours.groupingBy { it.id }.eachCount()
    for (device in listOf(owner) + owner.neighbours.filter { it.id != owner.id && nodes[it.id] == 1 }) {
        if (device.id.isBlank() || '@' in device.id || device.id.length > 64) continue
        val disabled = if (device === owner) disabledLocally else emptySet()
        for (entry in device.roomCandidates(disabled)) {
            val candidate = HiveCandidate(device.id, entry.id)
            if (candidate.address(owner.id).length <= 128) put(candidate, hiveAgentName(entry.id, entry.label))
        }
    }
}

internal data class HiveSeatPick(
    val candidate: HiveCandidate,
    val mode: String = hiveDefaultMode(candidate.agent),
    val riskAccepted: Boolean = false,
)

/** The 2.3.25 picker prefers the most populated device and takes its first three available agents. */
internal fun HiveHostView.initialSetup(
    disabled: Set<String>, cwd: String?, available: Set<HiveCandidate> = candidates(disabled).keys,
): HiveRoomSetup {
    val byHost = available.groupBy { it.node }.values
    val seats = byHost.reversed().maxByOrNull { it.size }.orEmpty().take(3).map { HiveSeatPick(it) }
    return HiveRoomSetup(seats = seats, cwd = cwd?.takeIf {
        it.length <= 4096 && it.none(Char::isISOControl)
    }.orEmpty())
}

internal data class HiveRoomSetup(
    val seats: List<HiveSeatPick> = emptyList(),
    val first: Set<HiveCandidate> = emptySet(),
    val each: Boolean = false,
    val title: String = "",
    val cwd: String = "",
    val folders: Map<String, String> = emptyMap(),
) {
    val separate: Boolean get() = each

    val starters: List<HiveCandidate> get() {
        if (separate) return emptyList()
        val ordered = seats.map { it.candidate }
        return ordered.filter { it in first }.ifEmpty { ordered.take(1) }
    }

    /** Reconcile the draft with the latest feed without silently selecting a different agent. */
    fun available(roster: Set<HiveCandidate>, owner: String, isLocalHost: Boolean): HiveRoomSetup {
        val kept = seats.filter { it.candidate in roster }
        val localRoom = isLocalHost && kept.firstOrNull()?.candidate?.node == owner
        return copy(
            seats = kept.map {
                if (it.mode == "danger-full-access" && (!localRoom || it.candidate.node != owner)) {
                    HiveSeatPick(it.candidate)
                } else it
            },
            first = first.intersect(roster),
            folders = folders.filterKeys { node -> kept.any { it.candidate.node == node } },
        )
    }

    fun toggle(candidate: HiveCandidate): HiveRoomSetup {
        if (seats.none { it.candidate == candidate }) {
            return if (seats.size == MAX_ROOM_AGENTS) this else copy(seats = seats + HiveSeatPick(candidate))
        }
        val rest = seats.filterNot { it.candidate == candidate }
        return copy(
            seats = rest,
            first = first - candidate,
            folders = folders.filterKeys { node -> rest.any { it.candidate.node == node } },
        )
    }

    fun startWith(candidate: HiveCandidate): HiveRoomSetup {
        if (separate || seats.none { it.candidate == candidate }) return this
        val on = starters.toSet()
        return when {
            candidate !in on -> copy(first = on + candidate)
            on.size > 1 -> copy(first = on - candidate)
            else -> this
        }
    }

    fun validFor(
        host: HiveHostView, disabled: Set<String>, isLocalHost: Boolean,
        localOwner: String? = if (isLocalHost) host.id else null,
    ): Boolean {
        val offered = host.candidates(disabled)
        val selected = seats.map { it.candidate }.toSet()
        return seats.size in 1..MAX_ROOM_AGENTS && selected.size == seats.size &&
            title.trim().length <= 120 && cwd.trim().length <= 4096 &&
            folders.all { (node, path) ->
                node != host.id && selected.any { it.node == node } && path.trim().length <= 4096
            } && seats.all { pick ->
                val member = pick.candidate
                val localRoom = localOwner != null && seats.first().candidate.node == localOwner
                member in offered && pick.mode in hiveModes(member.agent, localRoom && member.node == localOwner) &&
                    (!skipsHiveApproval(pick.mode) || pick.riskAccepted)
            }
    }
}

/**
 * The first selected direct device owns the room. createRoom qualifies every address (including
 * modes and starters) against that owner's id. Only a participating active host needs a folder
 * override. A mesh-only first pick can still use the original watch without losing its suffix.
 */
internal fun HiveRoomSetup.forHost(origin: String, selected: String): HiveRoomSetup {
    require(origin.isNotBlank() && selected.isNotBlank())
    require(selected == origin || selected == seats.firstOrNull()?.candidate?.node)
    val overrides = folders - selected
    val useOrigin = cwd.isNotBlank() && selected != origin && seats.any { it.candidate.node == origin }
    return copy(folders = if (useOrigin) overrides + (origin to cwd) else overrides)
}

internal data class HiveWorkTarget(
    val hostId: String,
    val room: String? = null,
    val task: String? = null,
    val seat: String? = null,
    val revision: String? = null,
)

internal fun HiveWorkTarget.accepts(host: HiveHostView, disabled: Set<String>, to: String?): Boolean {
    if (host.id != hostId) return false
    val view = room?.let { host.rooms[it]?.view() } ?: return false
    if (to == null) return task == null
    val member = view.seats[to] ?: return false
    if (!host.canReceiveInRoom(member, disabled)) return false
    if (task == null) return true
    val item = view.tasks[task] ?: return false
    return item.rev == revision && item.state != HiveRoomTaskState.Done && item.who != to && view.held(to) == null
}

/** Board actions bind to the exact host, task revision and recipient represented by a row. */
class HiveTaskAction internal constructor(
    internal val target: HiveWorkTarget,
    internal val text: String = "",
    internal val seat: String? = null,
)

internal suspend fun HiveWatchClient.applyTaskAction(
    owner: HiveConnection,
    disabled: Set<String>,
    action: HiveTaskAction,
) {
    val host = current(owner)
    val target = action.target
    val room = checkNotNull(target.room)
    val view = checkNotNull(host.rooms[room]).view()
    check(host.id == target.hostId)
    val task = target.task
    if (task == null) {
        check(action.seat == null && action.text.isNotBlank() && action.text.length <= 1_000)
        addTask(room, action.text)
    } else {
        val item = checkNotNull(view.tasks[task])
        val to = checkNotNull(action.seat)
        check(item.rev == target.revision)
        if (action.text.isEmpty()) {
            check(item.state == HiveRoomTaskState.Open && target.accepts(host, disabled, to))
            assign(room, task, to)
        } else {
            check(item.state == HiveRoomTaskState.Doing && item.who == to)
            check(action.text.isNotBlank() && action.text.length <= 100_000)
            check(host.canReceiveInRoom(checkNotNull(view.seats[to]), disabled))
            say(room, action.text, to)
        }
    }
    current(owner)
}

internal data class HiveWorkRequest(val text: String, val setup: HiveRoomSetup? = null, val seat: String? = null)

/** A room seat can exist before its first turn. An indirect device never supplies a local RPC key. */
internal data class HiveSeatTarget(
    val host: String,
    val room: String,
    val seat: String,
    val node: String,
    val agent: String,
    val key: String?,
)

internal fun HiveHostView.seatTarget(room: String, seatId: String): HiveSeatTarget? {
    val seat = rooms[room]?.view()?.seats?.get(seatId) ?: return null
    if (id.isBlank() || seat.id.isBlank() || seat.agent.isBlank() || seat.node.isBlank()) return null
    val session = if (seat.node != id) null else sessions.singleOrNull {
        it.room == room && it.seat == seat.id
    }?.takeIf { match ->
        match.agent == seat.agent && match.key.startsWith("${seat.agent}/") &&
            match.key.substringAfter('/').isNotBlank() && sessions.count { it.key == match.key } == 1
    }
    return HiveSeatTarget(id, room, seat.id, seat.node, seat.agent, session?.key)
}

internal fun HiveHostView.directSession(target: HiveSeatTarget): HiveHostSession? =
    target.key?.let { key ->
        sessions.singleOrNull {
            it.key == key && it.agent == target.agent && it.room == target.room && it.seat == target.seat
        }
    }

internal fun HiveHostView.place(node: String): HiveHostView? =
    if (node == id) this else neighbours.singleOrNull { it.id == node }

internal fun HiveHostView.canAddress(seat: HiveRoomSeat, disabled: Set<String>): Boolean =
    place(seat.node)?.allowsAgent(seat.agent, if (seat.node == id) disabled else emptySet()) == true

/**
 * Existing room records are delivered by the owning Host's log, including after reconnection.
 * A missing device is not a disabled agent. Never use this for setup, sessions, or live controls.
 */
internal fun HiveHostView.canReceiveInRoom(seat: HiveRoomSeat, disabled: Set<String>): Boolean {
    if (id.isBlank() || seat.node.isBlank() || seat.agent.isBlank() || seat.id.isBlank() ||
        seat.id == HIVE_ROOM_YOU) return false
    if (seat.node != id && neighbours.none { it.id == seat.node }) return true
    return canAddress(seat, disabled)
}
