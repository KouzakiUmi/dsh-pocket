package io.github.kouzakiumi.dsh_pocket.hive

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Merge copies only for display. Every write is checked against the direct watch, never a mesh replica. */
internal fun HiveHostView.withNeighbourRooms(): HiveHostView {
    if (neighbours.none { it.rooms.isNotEmpty() }) return this
    val copies = (listOf(this) + neighbours).flatMap { it.rooms.entries }.groupBy({ it.key }, { it.value })
    return copy(rooms = copies.mapValues { (_, logs) -> HiveRoomLog.merged(logs) })
}

private fun agentName(agent: String, label: String) = when (agent) {
    "dsh", "acp:dsh" -> "DSH"
    "claude" -> "Claude"
    "codex" -> "Codex"
    else -> label.ifBlank { agent }
}

internal data class HiveOverviewMember(
    val id: String,
    val device: Int,
    val agent: String,
    val name: String,
    val session: HiveHostSession?,
    val room: String?,
    val task: HiveRoomTask?,
    val status: HiveCellStatus,
    val node: String,
    val seat: String?,
) {
    val busy get() = session?.busy == true || status == HiveCellStatus.Busy || status == HiveCellStatus.Asked
    val waiting get() = status == HiveCellStatus.Waiting
    val detail get() = task?.title ?: session?.doing?.title ?: session?.doing?.name ?: session?.title
}

internal enum class HiveEventKind { Say, Claim, Step, Done, Need, Back, Trouble, Afresh }

internal data class HiveOverviewEvent(
    val id: String,
    val time: Long,
    val room: String?,
    val name: String,
    val text: String,
    val cell: String?,
    val kind: HiveEventKind = HiveEventKind.Say,
    val to: List<String> = emptyList(),
    val ask: Boolean = false,
    val all: Boolean = false,
    val task: String? = null,
    val fromSeat: String? = null,
    val toSeats: List<String> = emptyList(),
    val recipient: String? = null,
)

internal data class HiveOverview(
    val canvas: HiveCanvasState,
    val members: List<HiveOverviewMember>,
    val rooms: Map<String, HiveRoomView>,
    val activity: List<HiveOverviewEvent>,
    val seats: Map<String, Map<String, String>>,
) {
    // The slider ticks every 100 ms. Materialize room logs only when a record has actually
    // changed, including seat joins and task updates which do not show in the activity list.
    private val changes: List<Long> by lazy {
        buildSet {
            for (view in rooms.values) for (record in view.records) add(record.time)
            for (event in activity) if (event.room == null) add(event.time)
        }.sorted()
    }

    fun frameAt(head: Long): Long {
        val at = changes.binarySearch(head)
        return if (at >= 0) head else changes.getOrNull(-at - 2) ?: Long.MIN_VALUE
    }

    val listed: List<HiveOverviewEvent> by lazy {
        val finished = activity.asSequence().filter { it.kind == HiveEventKind.Done }
            .map { Triple(it.cell, it.room, it.task) }.toSet()
        activity.asSequence().filter {
            it.kind != HiveEventKind.Step &&
                (it.kind != HiveEventKind.Claim || Triple(it.cell, it.room, it.task) !in finished)
        }.take(24).toList()
    }

    fun mates(id: String) = seats.values.asSequence().filter { id in it.values }
        .flatMap { it.values.asSequence() }.filter { it != id && !it.startsWith("away:") }.toSet()

    /** A backend can have a seat in several rooms. The canvas slot alone is never an address. */
    fun recent(id: String): List<HiveOverviewEvent> {
        val member = members.firstOrNull { it.id == id }
        return activity.asSequence().filter { event ->
            if (event.kind != HiveEventKind.Say) return@filter false
            if (event.room == null || id == HIVE_ROOM_YOU) {
                event.cell == id || !event.all && id in event.to
            } else {
                val seat = member?.seat ?: return@filter false
                member.room == event.room && (event.fromSeat == seat || !event.all && seat in event.toSeats)
            }
        }.take(3).toList()
    }
}

private fun MutableList<HiveOverviewEvent>.roomEvents(room: String, view: HiveRoomView, cells: Map<String, String>) {
    val all = cells.values.distinct()
    for (record in view.records) {
        val by = record.by
        val from = cells[by]
        val task = view.tasks[record.task]
        fun emit(
            kind: HiveEventKind, text: String, speaker: String = by, to: List<String> = emptyList(),
            broadcast: Boolean = false,
        ) {
            add(HiveOverviewEvent(
                "$room/${record.id}/$kind", record.time, room,
                view.seats[speaker]?.displayName ?: speaker, text, cells[speaker], kind, to,
                ask = record.kind == "ask", all = broadcast, task = task?.id,
                fromSeat = speaker, toSeats = record.to,
                recipient = record.to.firstOrNull()?.let { view.seats[it]?.displayName ?: it },
            ))
        }
        val message = record.say?.takeIf { it.isNotBlank() } ?: record.files.firstOrNull()?.name
        if (message != null) {
            val direct = record.to.mapNotNull(cells::get)
            emit(HiveEventKind.Say, message, to = if (record.to.isEmpty()) all.filter { it != from } else direct,
                broadcast = record.to.isEmpty())
            continue
        }
        record.trouble?.let { emit(HiveEventKind.Trouble, it) }
        if (record.afresh) emit(HiveEventKind.Afresh, "")
        val change = record.change ?: continue
        if (task == null) continue
        val who = (change["who"] as? JsonPrimitive)?.contentOrNull
        when ((change["state"] as? JsonPrimitive)?.contentOrNull) {
            "doing" -> if (!view.each && who != null) emit(HiveEventKind.Claim, task.title, who)
            "done" -> if (view.each) {
                emit(HiveEventKind.Say, task.result.orEmpty(), to = listOf(HIVE_ROOM_YOU))
            } else emit(HiveEventKind.Done, task.title)
            "need" -> emit(HiveEventKind.Need, (change["question"] as? JsonPrimitive)?.contentOrNull ?: task.title)
            "open" -> emit(HiveEventKind.Back, task.title)
            null -> (change["step"] as? JsonPrimitive)?.intOrNull?.let {
                emit(HiveEventKind.Step, task.steps.getOrNull(it) ?: task.title)
            }
        }
    }
}

/** A roster entry survives when its last session goes idle. Concurrent room sessions each get a cell. */
internal fun HiveHostView.overview(disabledLocally: Set<String>, until: Long? = null): HiveOverview {
    val hosts = listOf(this) + neighbours
    val views = rooms.mapValues { (_, log) -> log.view(until) }
        .filterValues { it.records.isNotEmpty() }.entries.sortedByDescending { it.value.records.last().time }
        .associate { it.key to it.value }
    val members = mutableListOf<HiveOverviewMember>()
    val activity = mutableListOf<HiveOverviewEvent>()
    val sessions = mutableMapOf<Pair<Int, String>, String>()
    val devices = hosts.mapIndexed { index, host ->
        val disabled = if (index == 0) disabledLocally else emptySet()
        val roster = host.roomCandidates(disabled).associateTo(linkedMapOf()) { it.id to it.label }
        host.sessions.filter { it.busy || it.waiting || it.asks.isNotEmpty() }.forEach {
            roster.putIfAbsent(it.agent, it.label)
        }
        val ids = mutableListOf<String>()
        if (index == 0) ids.add(HIVE_ROOM_YOU)
        for ((agent, label) in roster) {
            val working = host.sessions.filter { it.agent == agent && (it.busy || it.waiting ||
                it.asks.isNotEmpty() || (it.room != null && host.allowsAgent(agent, disabled))) }
            for (slot in 0 until maxOf(working.size, 1)) {
                val session = working.getOrNull(slot)
                val id = "$index/" + if (slot == 0) agent else checkNotNull(session).key
                ids.add(id)
                if (session != null) sessions[index to session.key] = id
                val bound = if (session == null) {
                    // A dormant member may occur in many rooms. Prefer the task it actually
                    // holds, then the most recent room, never another live session.
                    val seats = views.entries.mapNotNull { (room, view) ->
                        view.seats.values.singleOrNull { it.agent == agent && it.node == host.id }?.let { room to it }
                    }
                    seats.firstOrNull { (room, seat) -> views[room]?.held(seat.id) != null } ?: seats.firstOrNull()
                } else session.room?.let { room ->
                    val view = views[room] ?: return@let null
                    val seat = view.seats[session.seat] ?: return@let null
                    if (seat.node == host.id && seat.agent == agent) room to seat else null
                }
                val held = if (bound != null) views[bound.first]?.held(bound.second.id) else null
                val live = session.takeIf { until == null }
                val status = when {
                    live?.waiting == true || !live?.asks.isNullOrEmpty() || held?.state == HiveRoomTaskState.Need ->
                        HiveCellStatus.Waiting
                    live?.busy == true || (until != null && held?.state == HiveRoomTaskState.Doing) -> HiveCellStatus.Busy
                    else -> HiveCellStatus.Idle
                }
                val name = bound?.second?.name?.takeIf { it.isNotBlank() } ?: agentName(agent, label)
                members.add(HiveOverviewMember(id, index, agent, name, live, bound?.first, held, status, host.id, bound?.second?.id))
            }
        }
        HiveCanvasDevice(host.id, host.name.ifBlank { host.id }, cellIds = ids, phone = host.isPhone)
    }
    val byId = members.associateBy { it.id }
    val deviceIndex = devices.mapIndexed { i, device -> device.id to i }.toMap()
    fun cell(index: Int, key: String): String? {
        val host = if ('@' in key) deviceIndex[key.substringAfterLast('@')] ?: return null else index
        val local = key.substringBeforeLast('@')
        return sessions[host to local] ?: "$host/${local.substringBefore('/')}".takeIf { it in byId }
    }
    val asked = mutableSetOf<String>()
    fun question(index: Int, talk: HiveHostTalk) = talk.ask?.let { if ('@' in it) it else "$index:$it" }
    val answered = buildSet {
        hosts.forEachIndexed { index, host ->
            host.talk.filter { it.kind == "answer" || it.kind == "noAnswer" }.forEach { add(question(index, it)) }
        }
    }
    hosts.forEachIndexed { index, host ->
        for ((n, talk) in host.talk.withIndex()) {
            if (until != null && talk.time > until) continue
            val from = cell(index, talk.from) ?: continue
            val to = cell(index, talk.to) ?: continue
            val ask = talk.kind == "ask"
            if (ask && until == null && question(index, talk) !in answered) asked.add(to)
            if (talk.text.isBlank()) continue
            activity.add(HiveOverviewEvent("$index#${talk.time}#$n", talk.time, null,
                byId.getValue(from).name, talk.text, from, to = listOf(to), ask = ask))
        }
    }
    // Do not let an unbound seat inherit whichever other room currently owns
    // the same backend's first slot. Its messages keep their original seat names.
    val bindings = members.filter { it.room != null && it.seat != null }
        .associateBy { Triple(it.room, it.seat, it.node) }
    val seats = views.mapValues { (id, view) ->
        val cells = view.seats.mapValues { (_, seat) ->
            bindings[Triple(id, seat.id, seat.node)]?.takeIf { it.agent == seat.agent }?.id
                ?: "away:$id/${seat.id}"
        } + (HIVE_ROOM_YOU to HIVE_ROOM_YOU)
        activity.roomEvents(id, view, cells)
        cells
    }
    val shown = members.map {
        if (it.id in asked && it.status == HiveCellStatus.Busy) it.copy(status = HiveCellStatus.Asked) else it
    }
    val count = shown.size + 1
    val canvas = HiveCanvasState(
        devices = devices,
        cells = listOf(HiveCanvasCell(HIVE_ROOM_YOU, 0, HIVE_ROOM_YOU, agent = HIVE_ROOM_YOU)) + shown.map {
            HiveCanvasCell(it.id, it.device, it.name, it.status, it.task?.progress ?: 0f, description = it.detail, agent = it.agent, busy = it.busy)
        },
        links = hosts.indices.drop(1).map { i -> HiveCanvasLink(0, i) },
        largestCellRadius = when { count <= 8 -> 40f; count <= 14 -> 35f; else -> 31f },
        across = if (count > 14) 15.2f else 11.6f,
    )
    return HiveOverview(canvas, shown, views, activity.asReversed().sortedByDescending { it.time }, seats)
}
