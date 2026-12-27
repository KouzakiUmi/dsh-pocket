package io.github.kouzakiumi.dsh_pocket.hive

/** Merge copies only for display. Every write is checked against the direct watch, never a mesh replica. */
internal fun HiveHostView.withNeighbourRooms(): HiveHostView {
    if (neighbours.none { it.rooms.isNotEmpty() }) return this
    val copies = (listOf(this) + neighbours).flatMap { it.rooms.entries }.groupBy({ it.key }, { it.value })
    return copy(rooms = copies.mapValues { (_, logs) -> HiveRoomLog.merged(logs) })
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
    val detail get() = task?.title ?: session?.doing?.title ?: session?.doing?.name ?: session?.title
}

internal data class HiveOverviewEvent(val time: Long, val room: String?, val name: String, val text: String, val cell: String?)

internal data class HiveOverview(
    val canvas: HiveCanvasState,
    val members: List<HiveOverviewMember>,
    val rooms: Map<String, HiveRoomView>,
    val activity: List<HiveOverviewEvent>,
)

/** A roster entry survives when its last session goes idle. Concurrent room sessions each get a cell. */
internal fun HiveHostView.overview(disabledLocally: Set<String>, until: Long? = null): HiveOverview {
    val hosts = listOf(this) + neighbours
    val views = rooms.mapValues { (_, log) -> log.view(until) }
        .filterValues { it.records.isNotEmpty() }.entries.sortedByDescending { it.value.records.last().time }
        .associate { it.key to it.value }
    val members = mutableListOf<HiveOverviewMember>()
    val activity = mutableListOf<HiveOverviewEvent>()
    val devices = hosts.mapIndexed { index, host ->
        val disabled = if (index == 0) disabledLocally else emptySet()
        val roster = host.roomCandidates(disabled).associateTo(linkedMapOf()) { it.id to it.label }
        host.sessions.filter { it.busy || it.waiting || it.asks.isNotEmpty() }.forEach {
            roster.putIfAbsent(it.agent, it.label)
        }
        val ids = mutableListOf<String>()
        for ((agent, label) in roster) {
            val working = host.sessions.filter { it.agent == agent && (it.busy || it.waiting ||
                it.asks.isNotEmpty() || (it.room != null && host.allowsAgent(agent, disabled))) }
            for (slot in 0 until maxOf(working.size, 1)) {
                val session = working.getOrNull(slot)
                val id = "$index/" + if (slot == 0) agent else checkNotNull(session).key
                ids.add(id)
                val bound = if (session == null) views.entries.firstNotNullOfOrNull { (room, view) ->
                    view.seats.values.singleOrNull { it.agent == agent && it.node == host.id }?.let { room to it }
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
                val name = bound?.second?.displayName ?: label.ifBlank { agent }
                members.add(HiveOverviewMember(id, index, agent, name, live, bound?.first, held, status, host.id, bound?.second?.id))
            }
        }
        for (talk in host.talk) {
            if (talk.text.isBlank() || until != null && talk.time > until) continue
            val from = members.firstOrNull { it.device == index && it.session?.key == talk.from }
                ?: members.firstOrNull { it.device == index && it.agent == talk.from.substringBefore('/') }
            if (from != null) activity.add(HiveOverviewEvent(talk.time, null, from.name, talk.text, from.id))
        }
        HiveCanvasDevice(host.id, host.name.ifBlank { host.id }, cellIds = ids)
    }
    for ((room, view) in views) {
        for (record in view.records) {
            val text = record.say ?: record.trouble ?: record.ask ?: record.files.firstOrNull()?.name ?: continue
            val name = view.seats[record.by]?.displayName ?: record.by
            activity.add(HiveOverviewEvent(record.time, room, name, text, null))
        }
    }
    val canvas = HiveCanvasState(
        devices = devices,
        cells = members.map {
            HiveCanvasCell(it.id, it.device, it.name.take(3), it.status, it.task?.progress ?: 0f, description = it.detail)
        },
        links = hosts.indices.drop(1).map { i ->
            HiveCanvasLink(0, i, active = members.any { it.device == i && it.status == HiveCellStatus.Busy })
        },
    )
    return HiveOverview(canvas, members, views, activity.sortedByDescending { it.time })
}
