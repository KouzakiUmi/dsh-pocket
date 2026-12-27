package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveBusy
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveEmptyTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveIdle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveTitle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveWaitsForYou
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteOffline
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The person, as a member of every room (matches `roomYou` in Dart `room.dart`). */
const val HIVE_ROOM_YOU = "you"

/** Task lifecycle states mirrored from Dart `RoomTaskState`. */
enum class HiveRoomTaskState {
    Open,
    Doing,
    Need,
    Done,
}

/** Attachment metadata stored inside a [HiveRoomRecord]. */
data class HiveRoomFile(
    val id: String,
    val name: String,
    val mediaType: String,
    val size: Long,
    val width: Int? = null,
    val height: Int? = null,
    val here: Boolean = false,
)

/** File artifact listed when a task finishes. */
data class HiveRoomMade(
    val path: String,
    val size: Long,
    val here: Boolean = false,
)

internal fun hiveAgentName(agent: String, label: String) = when (agent) {
    "dsh", "acp:dsh" -> "DSH"
    "codex" -> "Codex"
    "claude" -> "Claude"
    else -> label.ifBlank { agent }
}

/** One room member seat resolved from `seat` / `seatMode` records. */
data class HiveRoomSeat(
    val id: String,
    val agent: String,
    val node: String,
    val label: String,
    val name: String,
    val mode: String? = null,
) {
    val displayName: String
        get() = name.ifBlank { hiveAgentName(agent, label).ifBlank { id } }
}

/** Alternate result from a member that finished a task on a competing branch. */
data class HiveRoomOtherResult(
    val who: String,
    val result: String,
)

/** One append-only room event ported from Dart `RoomRecord`. */
data class HiveRoomRecord(
    val json: JsonObject,
    val id: String,
    val clock: Long,
    val time: Long,
    val by: String,
    val files: List<HiveRoomFile> = emptyList(),
) {
    val say: String? get() = json.str("say")
    val to: List<String> get() = json.strList("to")
    val kind: String? get() = json.str("kind")
    val trouble: String? get() = json.str("trouble")
    val afresh: Boolean get() = json.bool("afresh") == true
    val ask: String? get() = json.str("ask")
    val change: JsonObject? get() = json.obj("change")
    val add: JsonObject? get() = json.obj("add")
    val task: String? get() = json.str("task") ?: add?.str("id")
    val finished: Int? get() = json.int("finished")
    val on: String? get() = json.str("on")

    companion object {
        fun fromJson(json: JsonElement?, hostId: () -> String? = { null }): HiveRoomRecord? {
            val map = json as? JsonObject ?: return null
            val id = map.str("id") ?: return null
            val at = map.arr("at") ?: return null
            if (at.isEmpty()) return null
            val clock = (at.first() as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: 0L
            val time = map.long("time") ?: 0L
            val by = map.str("by") ?: ""
            val currentHost = hostId()
            val files = map.arr("files")?.mapNotNull { entry ->
                val f = entry as? JsonObject ?: return@mapNotNull null
                val fid = f.str("id") ?: return@mapNotNull null
                val fileHost = f.str("host")
                HiveRoomFile(
                    id = fid,
                    name = f.str("name") ?: fid,
                    mediaType = f.str("mediaType") ?: "application/octet-stream",
                    size = f.long("size") ?: 0L,
                    width = f.int("width"),
                    height = f.int("height"),
                    here = fileHost != null && currentHost != null && fileHost == currentHost,
                )
            } ?: emptyList()
            return HiveRoomRecord(
                json = map,
                id = id,
                clock = clock,
                time = time,
                by = by,
                files = files,
            )
        }
    }
}

/** Materialized room task mirroring Dart `RoomTask`. */
data class HiveRoomTask(
    val id: String,
    val title: String,
    val details: String?,
    val steps: List<String>,
    val needs: List<String>,
    val forSeat: String?,
    val by: String,
    val state: HiveRoomTaskState,
    val who: String?,
    val step: Int,
    val result: String?,
    val question: String?,
    val options: List<String>,
    val answer: String?,
    val why: String?,
    val since: Long?,
    val rev: String,
    val time: Long,
    val made: List<HiveRoomMade>,
    val others: List<HiveRoomOtherResult>,
) {
    val progress: Float
        get() = when {
            state == HiveRoomTaskState.Done -> 1f
            steps.isEmpty() -> 0f
            else -> (step.toFloat() / steps.size.toFloat()).coerceIn(0f, 1f)
        }
}

private fun compareRecords(a: HiveRoomRecord, b: HiveRoomRecord): Int {
    val byClock = a.clock.compareTo(b.clock)
    return if (byClock != 0) byClock else a.id.compareTo(b.id)
}

/** Deduplicated append-only log of room records matching Dart `RoomLog`. */
class HiveRoomLog {
    private val records = LinkedHashMap<String, HiveRoomRecord>()
    private var sortedCache: List<HiveRoomRecord>? = null
    private var cachedUntil: Long? = Long.MIN_VALUE
    private var cachedView: HiveRoomView? = null

    /** Returns `true` when [record] was not already known. */
    fun know(record: HiveRoomRecord): Boolean {
        if (records.containsKey(record.id)) return false
        records[record.id] = record
        sortedCache = null
        cachedView = null
        return true
    }

    /** Records ordered oldest-first by `(clock, id)`. */
    val all: List<HiveRoomRecord>
        get() = sortedCache ?: records.values.sortedWith(::compareRecords).also { sortedCache = it }

    val size: Int get() = records.size

    fun containsId(id: String): Boolean = records.containsKey(id)

    /** Materializes the room view now, or as of [until] milliseconds. */
    fun view(until: Long? = null, hostId: (() -> String?)? = null): HiveRoomView {
        if (hostId != null) {
            val slice = if (until == null) all else all.filter { it.time <= until }
            return HiveRoomView.fromRecords(slice, hostId)
        }
        if (cachedView == null || cachedUntil != until) {
            cachedUntil = until
            val slice = if (until == null) all else all.filter { it.time <= until }
            cachedView = HiveRoomView.fromRecords(slice)
        }
        return cachedView!!
    }

    companion object {
        fun merged(logs: List<HiveRoomLog>): HiveRoomLog {
            if (logs.isEmpty()) return HiveRoomLog()
            val sorted = logs.sortedByDescending { it.size }
            val most = sorted.first()
            if (sorted.drop(1).all { other -> other.all.all { most.containsId(it.id) } }) {
                return most
            }
            return HiveRoomLog().apply {
                for (log in logs) {
                    for (record in log.all) know(record)
                }
            }
        }
    }
}

/** Materialized projection of a room mirroring Dart `RoomView`. */
data class HiveRoomView(
    val records: List<HiveRoomRecord>,
    val title: String,
    val cwd: String?,
    val each: Boolean,
    val paused: Boolean,
    val finished: Int,
    val seats: Map<String, HiveRoomSeat>,
    val tasks: Map<String, HiveRoomTask>,
) {
    internal val over: Boolean
        get() = tasks.isNotEmpty() && tasks.values.all { it.state == HiveRoomTaskState.Done }

    val allFinished: Boolean
        get() = over && finished >= tasks.size

    internal fun away(host: HiveHostView): List<HiveRoomSeat> {
        val first = seats.values.firstOrNull()?.node ?: return emptyList()
        if (seats.values.all { it.node == first }) return emptyList()
        return seats.values.filter { host.place(it.node) == null }
    }

    val settled: Boolean by lazy { computeSettled() }

    /** The task currently held by [seatId], if any. */
    fun held(seatId: String): HiveRoomTask? =
        tasks.values.firstOrNull { task ->
            task.who == seatId &&
                (task.state == HiveRoomTaskState.Doing || task.state == HiveRoomTaskState.Need)
        }

    private fun computeSettled(): Boolean {
        val asked = records.indexOfLast { it.by == HIVE_ROOM_YOU && it.say != null }
        val since: Int
        if (tasks.isNotEmpty()) {
            if (!allFinished) return false
            val fin = records.indexOfLast { it.finished != null && it.finished!! >= tasks.size }
            if (fin < 0) return false
            since = if (asked > fin) {
                asked
            } else {
                val lastTask = (fin downTo 0).firstOrNull { idx ->
                    records[idx].add != null || records[idx].task != null
                } ?: fin
                maxOf(asked, lastTask)
            }
        } else {
            if (asked < 0) return false
            since = asked
        }
        return records.drop(since + 1).any { record ->
            record.by != HIVE_ROOM_YOU &&
                ((record.say != null && HIVE_ROOM_YOU in record.to) || record.trouble != null)
        }
    }

    companion object {
        internal fun fromRecords(
            records: List<HiveRoomRecord>,
            hostId: () -> String? = { null },
        ): HiveRoomView {
            val open = records.firstNotNullOfOrNull { it.json.obj("open") }
            val paused = records.asReversed().firstNotNullOfOrNull { it.json.bool("paused") } ?: false
            val finished = records.asReversed().firstNotNullOfOrNull { it.finished } ?: 0

            val seats = LinkedHashMap<String, HiveRoomSeat>()
            for (record in records) {
                val s = record.json.obj("seat") ?: continue
                val id = s.str("id") ?: continue
                val agent = s.str("agent") ?: id
                seats.putIfAbsent(
                    id,
                    HiveRoomSeat(
                        id = id,
                        agent = agent,
                        node = s.str("node") ?: "",
                        label = s.str("label") ?: agent,
                        name = s.str("name") ?: "",
                        mode = s.str("mode"),
                    ),
                )
            }
            for (record in records) {
                val change = record.json.obj("seatMode") ?: continue
                val id = change.str("seat") ?: continue
                val mode = change.str("mode")?.takeIf { it.isNotEmpty() } ?: continue
                val existing = seats[id] ?: continue
                seats[id] = existing.copy(mode = mode)
            }

            val tasks = resolveTasks(records, hostId)
            return HiveRoomView(
                records = records,
                title = open?.str("title") ?: "",
                cwd = open?.str("cwd"),
                each = open?.bool("each") == true,
                paused = paused,
                finished = finished,
                seats = seats,
                tasks = tasks,
            )
        }

        private class BranchResult(
            val path: List<HiveRoomRecord>,
            val done: Boolean,
            val finishes: List<HiveRoomRecord>,
        )

        private fun resolveTasks(
            records: List<HiveRoomRecord>,
            hostId: () -> String?,
        ): Map<String, HiveRoomTask> {
            val onMap = HashMap<String, MutableList<HiveRoomRecord>>()
            val adds = LinkedHashMap<String, HiveRoomRecord>()
            for (record in records) {
                record.add?.str("id")?.let { id -> adds.putIfAbsent(id, record) }
                record.on?.let { rev -> onMap.getOrPut(rev) { ArrayList() }.add(record) }
            }

            fun follow(record: HiveRoomRecord, seen: MutableSet<String>): BranchResult {
                seen.add(record.id)
                val nexts = onMap[record.id].orEmpty().filter { it.id !in seen }
                val ways = nexts.map { next -> next to follow(next, seen) }
                    .sortedWith { (r1, w1), (r2, w2) ->
                        when {
                            w1.done != w2.done -> if (w1.done) -1 else 1
                            w1.path.size != w2.path.size -> w2.path.size - w1.path.size
                            else -> compareRecords(r1, r2)
                        }
                    }
                seen.remove(record.id)
                val doneHere = record.change?.str("state") == "done"
                val best = ways.firstOrNull()?.second
                val allFinishes = buildList {
                    for ((_, w) in ways) addAll(w.finishes)
                    if (doneHere) add(record)
                }
                return BranchResult(
                    path = listOf(record) + best?.path.orEmpty(),
                    done = doneHere || (best?.done == true),
                    finishes = allFinishes,
                )
            }

            val currentHost = hostId()
            val out = LinkedHashMap<String, HiveRoomTask>()
            for ((id, addRecord) in adds) {
                val add = addRecord.add ?: continue
                val branch = follow(addRecord, HashSet())
                var state = HiveRoomTaskState.Open
                var who: String? = null
                var steps = add.strList("steps")
                var step = 0
                var result: String? = null
                var question: String? = null
                var options: List<String> = emptyList()
                var answer: String? = null
                var why: String? = null
                var since: Long? = null
                var rawMade: List<JsonObject> = emptyList()

                for (record in branch.path) {
                    val change = record.change ?: continue
                    if (change.str("state") == "doing" && change.containsKey("who")) {
                        since = record.time
                    }
                    for ((key, value) in change) {
                        when (key) {
                            "state" -> state = parseTaskState(value.strOrNull()) ?: state
                            "who" -> who = value.strOrNull()
                            "steps" -> steps = value.strListOrEmpty()
                            "step" -> step = value.intOrNull() ?: step
                            "result" -> result = value.strOrNull()
                            "question" -> question = value.strOrNull()
                            "options" -> options = value.strListOrEmpty()
                            "made" -> rawMade = (value as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
                            "answer" -> answer = value.strOrNull()
                            "why" -> why = value.strOrNull()
                        }
                    }
                }

                val pathIds = branch.path.mapTo(HashSet()) { it.id }
                val made = rawMade.mapNotNull { file ->
                    val path = file.str("path") ?: return@mapNotNull null
                    val fHost = file.str("host")
                    HiveRoomMade(
                        path = path,
                        size = file.long("size") ?: 0L,
                        here = fHost != null && currentHost != null && fHost == currentHost,
                    )
                }
                val others = branch.finishes
                    .filter { it.id !in pathIds }
                    .map { finish ->
                        HiveRoomOtherResult(
                            who = finish.by,
                            result = finish.change?.str("result") ?: "",
                        )
                    }
                val last = branch.path.last()
                out[id] = HiveRoomTask(
                    id = id,
                    title = add.str("title") ?: "",
                    details = add.str("details"),
                    steps = steps,
                    needs = add.strList("needs"),
                    forSeat = add.str("for"),
                    by = addRecord.by,
                    state = state,
                    who = who,
                    step = step,
                    result = result,
                    question = question,
                    options = options,
                    answer = answer,
                    why = why,
                    since = since,
                    rev = last.id,
                    time = last.time,
                    made = made,
                    others = others,
                )
            }
            return out
        }

        private fun parseTaskState(raw: String?): HiveRoomTaskState? = when (raw) {
            "open" -> HiveRoomTaskState.Open
            "doing" -> HiveRoomTaskState.Doing
            "need" -> HiveRoomTaskState.Need
            "done" -> HiveRoomTaskState.Done
            else -> null
        }
    }
}

// -----------------------------------------------------------------------------
// Host view models mirroring Dart `hive_watch.dart`
// -----------------------------------------------------------------------------

data class HiveAskOption(val id: String, val label: String, val kind: String)

data class HiveHostAsk(
    val id: String,
    val kind: String,
    val title: String,
    val text: String?,
    val options: List<HiveAskOption>,
    val free: Boolean,
)

// Batch permission answers must never promote a generic "allow" to a persistent grant.
internal val HiveHostAsk.allowOnce: HiveAskOption?
    get() = options.firstOrNull {
        kind == "permission" && it.id.isNotBlank() && it.kind in setOf("allow-once", "allow_once")
    }

data class HiveHostDoing(
    val name: String,
    val args: JsonObject,
    val title: String?,
)

data class HiveHostSession(
    val key: String,
    val agent: String,
    val label: String,
    val title: String?,
    val cwd: String,
    val busy: Boolean,
    val waiting: Boolean,
    val asks: List<HiveHostAsk>,
    val room: String?,
    val seat: String?,
    val doing: HiveHostDoing?,
    val still: Long?,
    val mode: String?,
    val syntheticBypass: Boolean,
)

data class HiveHostAgent(val id: String, val label: String)

data class HiveAttachmentLimits(
    val maxFiles: Int,
    val maxFileBytes: Long,
    val maxMessageBytes: Long,
)

data class HiveHostTalk(
    val time: Long,
    val from: String,
    val to: String,
    val kind: String,
    val text: String,
    val ask: String?,
)

/** One Host's snapshot mirroring Dart `HiveHostView`. */
data class HiveHostView(
    val id: String,
    val name: String,
    val agents: List<HiveHostAgent>,
    val sessions: List<HiveHostSession>,
    val rooms: Map<String, HiveRoomLog>,
    val talk: List<HiveHostTalk> = emptyList(),
    val attachments: HiveAttachmentLimits? = null,
    val disabled: Set<String> = emptySet(),
    val hasAvailability: Boolean = false,
    val isPhone: Boolean = false,
    val neighbours: List<HiveHostView> = emptyList(),
) {
    companion object {
        val empty = HiveHostView(
            id = "",
            name = "",
            agents = emptyList(),
            sessions = emptyList(),
            rooms = emptyMap(),
        )

        fun fromJson(
            here: JsonObject,
            rooms: Map<String, HiveRoomLog> = emptyMap(),
            talk: List<HiveHostTalk> = emptyList(),
            neighbours: List<HiveHostView> = emptyList(),
        ): HiveHostView {
            val disabledList = here.arr("disabled")
            val disabled = disabledList?.mapNotNull { it.strOrNull() }?.toSet() ?: emptySet()
            val agents = here.arr("agents")?.mapNotNull { entry ->
                val map = entry as? JsonObject ?: return@mapNotNull null
                val id = map.str("id") ?: return@mapNotNull null
                if (id == "acp:gemini") return@mapNotNull null
                HiveHostAgent(id = id, label = hiveAgentName(id, map.str("label") ?: id))
            } ?: emptyList()

            val sessions = here.arr("sessions")?.mapNotNull { entry ->
                val map = entry as? JsonObject ?: return@mapNotNull null
                val key = map.str("key") ?: return@mapNotNull null
                val doing = map.obj("doing")?.let { d ->
                    HiveHostDoing(
                        name = d.str("name") ?: "",
                        args = d.obj("args") ?: JsonObject(emptyMap()),
                        title = d.str("title"),
                    )
                }
                val asks = map.arr("asks")?.mapNotNull(::parseAsk) ?: emptyList()
                HiveHostSession(
                    key = key,
                    agent = map.str("agent") ?: key.substringBefore('/'),
                    label = map.str("label") ?: key,
                    title = map.str("title"),
                    cwd = map.str("cwd") ?: "",
                    busy = map.bool("busy") == true,
                    waiting = map.bool("waiting") == true,
                    asks = asks,
                    room = map.str("room"),
                    seat = map.str("seat"),
                    doing = doing,
                    still = map.long("still"),
                    mode = map.str("mode"),
                    syntheticBypass = map.bool("syntheticBypass") == true,
                )
            } ?: emptyList()

            val sortedRooms = LinkedHashMap<String, HiveRoomLog>()
            rooms.entries
                .sortedByDescending { it.value.all.lastOrNull()?.time ?: 0L }
                .forEach { (id, log) -> sortedRooms[id] = log }

            val attachments = here.obj("files")?.let { files ->
                HiveAttachmentLimits(
                    maxFiles = files.int("maxFiles") ?: 0,
                    maxFileBytes = files.long("maxFileBytes") ?: 0L,
                    maxMessageBytes = files.long("maxMessageBytes") ?: 0L,
                )
            }

            return HiveHostView(
                id = here.str("id") ?: "",
                name = here.str("name") ?: "",
                agents = agents,
                sessions = sessions,
                rooms = sortedRooms,
                talk = talk,
                attachments = attachments,
                disabled = disabled,
                hasAvailability = disabledList != null,
                isPhone = here.bool("phone") == true,
                neighbours = neighbours,
            )
        }

        fun parseTalk(json: JsonElement?): HiveHostTalk? {
            val map = json as? JsonObject ?: return null
            val from = map.str("from") ?: return null
            val to = map.str("to") ?: return null
            return HiveHostTalk(
                time = map.long("time") ?: 0L,
                from = from,
                to = to,
                kind = map.str("kind") ?: "note",
                text = map.str("text") ?: "",
                ask = map.str("ask"),
            )
        }

        private fun parseAsk(json: JsonElement?): HiveHostAsk? {
            val map = json as? JsonObject ?: return null
            val id = map.str("id") ?: return null
            val options = map.arr("options")?.mapNotNull { entry ->
                val o = entry as? JsonObject ?: return@mapNotNull null
                val oid = o.str("id") ?: return@mapNotNull null
                HiveAskOption(
                    id = oid,
                    label = o.str("label") ?: oid,
                    kind = o.str("kind") ?: "",
                )
            } ?: emptyList()
            return HiveHostAsk(
                id = id,
                kind = map.str("kind") ?: "permission",
                title = map.str("title") ?: "",
                text = map.str("text"),
                options = options,
                free = map.bool("free") == true,
            )
        }
    }
}

/** Compact summary row for the room list tab. */
data class HiveRoomSummary(
    val id: String,
    val title: String,
    val memberCount: Int,
    val activeTaskCount: Int,
    val totalTaskCount: Int,
    val waitingCount: Int,
    val paused: Boolean,
    val allFinished: Boolean,
    val settled: Boolean,
    val lastTime: Long,
    val lastPreview: String?,
)

fun HiveHostView.roomSummaries(): List<HiveRoomSummary> =
    rooms.entries.map { (id, log) ->
        val view = log.view()
        val waitingTasks = view.tasks.values.count { it.state == HiveRoomTaskState.Need }
        val activeTasks = view.tasks.values.count {
            it.state == HiveRoomTaskState.Doing || it.state == HiveRoomTaskState.Need
        }
        val lastRecord = view.records.lastOrNull()
        HiveRoomSummary(
            id = id,
            title = view.title.ifBlank { id },
            memberCount = view.seats.size,
            activeTaskCount = activeTasks,
            totalTaskCount = view.tasks.size,
            waitingCount = waitingTasks,
            paused = view.paused,
            allFinished = view.allFinished,
            settled = view.settled,
            lastTime = lastRecord?.time ?: 0L,
            lastPreview = lastRecord?.say?.takeIf { it.isNotBlank() } ?: lastRecord?.trouble,
        )
    }

/** Maps a [HiveHostView] (plus neighbours) directly into [HiveCanvasState]. */
fun HiveHostView.toCanvasState(
    selectedRoomId: String? = null,
    selectedCellId: String? = null,
    selectedDeviceIndex: Int? = null,
    roomy: Boolean = false,
): HiveCanvasState {
    val hosts = listOf(this) + neighbours
    val roomView = selectedRoomId?.let { rooms[it]?.view() }
    val devices = ArrayList<HiveCanvasDevice>()
    val cells = ArrayList<HiveCanvasCell>()
    val links = ArrayList<HiveCanvasLink>()

    for ((index, host) in hosts.withIndex()) {
        val visibleSessions = if (selectedRoomId == null) {
            host.sessions
        } else {
            host.sessions.filter { it.room == selectedRoomId }
        }
        fun cellId(key: String) = if (index == 0) key else "$key@${host.id}"
        val cellIds = visibleSessions.map { cellId(it.key) }
        devices.add(
            HiveCanvasDevice(
                id = host.id.ifBlank { "host-$index" },
                name = host.name.ifBlank { host.id.ifBlank { "Host ${index + 1}" } },
                online = true,
                cellIds = cellIds,
            ),
        )
        for (session in visibleSessions) {
            val heldTask = session.seat?.let { seatId -> roomView?.held(seatId) }
            val status = when {
                session.waiting || session.asks.isNotEmpty() || heldTask?.state == HiveRoomTaskState.Need ->
                    HiveCellStatus.Waiting
                session.busy || heldTask?.state == HiveRoomTaskState.Doing ->
                    HiveCellStatus.Busy
                else -> HiveCellStatus.Idle
            }
            val label = session.label.take(3)
            cells.add(
                HiveCanvasCell(
                    id = cellId(session.key),
                    deviceIndex = index,
                    label = label,
                    status = status,
                    progress = heldTask?.progress ?: 0f,
                    description = heldTask?.title ?: session.title,
                ),
            )
        }
        if (index > 0) {
            links.add(
                HiveCanvasLink(
                    fromDevice = 0,
                    toDevice = index,
                    active = host.sessions.any { it.busy } || this.sessions.any { it.busy },
                ),
            )
        }
    }

    return HiveCanvasState(
        devices = devices,
        cells = cells,
        links = links,
        selectedCellId = selectedCellId,
        selectedDeviceIndex = selectedDeviceIndex,
        roomy = roomy,
    )
}

/** Builds localized [HiveCanvasLabels] using existing `.arb` keys (zero hardcoded copy). */
fun hiveCanvasLabels(strings: L10n): HiveCanvasLabels = HiveCanvasLabels(
    emptyTitle = strings.hiveEmptyTitle,
    canvasDescription = strings.hiveTitle,
    statusLabel = { status ->
        when (status) {
            HiveCellStatus.Idle -> strings.hiveIdle
            HiveCellStatus.Busy -> strings.hiveBusy
            HiveCellStatus.Waiting -> strings.hiveWaitsForYou
            HiveCellStatus.Asked -> strings.hiveWaitsForYou
            HiveCellStatus.Offline -> strings.remoteOffline
        }
    },
    deviceDescription = { device, count ->
        "${device.name} ($count)"
    },
    cellDescription = { cell, statusText ->
        "${cell.label}, $statusText"
    },
    selectedSuffix = "",
)

// -----------------------------------------------------------------------------
// Narrow JSON helpers
// -----------------------------------------------------------------------------

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
private fun JsonObject.str(key: String): String? = this[key].strOrNull()
private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
private fun JsonObject.long(key: String): Long? = this[key].longOrNull()
private fun JsonObject.int(key: String): Int? =
    long(key)?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()
private fun JsonObject.strList(key: String): List<String> = this[key].strListOrEmpty()

private fun JsonElement?.strOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonElement?.longOrNull(): Long? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

private fun JsonElement?.intOrNull(): Int? =
    longOrNull()?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()

private fun JsonElement?.strListOrEmpty(): List<String> =
    (this as? JsonArray)?.mapNotNull { it.strOrNull() } ?: emptyList()
