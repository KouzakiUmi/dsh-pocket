package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem

internal val LocalHivePrivateLog = compositionLocalOf<HivePrivateLog?> { null }

/**
 * One in-memory log per login. This is a projection of the already-open conversation.
 * It never opens a subscription, writes a room record or serializes a draft.
 */
class HivePrivateLog {
    private data class Destination(
        val host: String, val room: String, val seat: String, val key: String, val opening: HiveRoomRecord?,
        val fresh: Boolean = false,
    )
    private data class Fresh(
        val host: String, val room: String, val seat: String, val agent: String, val existing: Set<String>,
        val opening: HiveRoomRecord?,
    )
    private fun HiveHostView.opening(room: String) = rooms[room]?.all?.firstOrNull { "open" in it.json }
    private data class Entry(val target: Destination, val line: HiveLine)
    private val rooms = mutableStateMapOf<Pair<String, String>, List<Entry>>()
    private val pending = linkedMapOf<String, String>()
    private var target: Destination? = null
    private var fresh: Fresh? = null
    val pendingAgent: String? get() = fresh?.agent
    private var waiting: String? = null
    private var accepting = false
    var visitId: Long = 0L
        private set
    val activeKey: String? get() = target?.key?.takeIf { accepting }

    fun waitingFor(key: String): Boolean =
        target?.key == key && (pending.isNotEmpty() || waiting != null)

    /** Stop accepting sends. Only the already observed member may finish this exchange. */
    fun dismiss(key: String): Tail? {
        if (target?.key != key || !accepting) return null
        accepting = false
        if (!waitingFor(key)) {
            leave()
            return null
        }
        return Tail(visitId, key)
    }

    inner class Tail internal constructor(private val visit: Long, val key: String) {
        val active get() = visitId == visit && waitingFor(key)
        fun take(items: List<ChatItem>, running: Boolean, queued: Boolean): Boolean {
            if (active) update(key, items, running, queued)
            return active
        }
        fun close() {
            if (visitId == visit) leave()
        }
    }

    internal fun enter(host: HiveHostView, member: HiveHostSession) {
        leave()
        val room = member.room ?: return
        val seat = member.seat ?: return
        val binding = host.seatTarget(room, seat) ?: return
        if (binding.agent != member.agent || binding.key != member.key || binding.node != host.id) return
        target = Destination(host.id, room, seat, member.key, host.opening(room))
        accepting = true
    }

    /** No session exists yet. Only the login's explicit new-session path may bind the first key. */
    internal fun enterFresh(host: HiveHostView, move: HiveTransfer) {
        leave()
        val room = move.room ?: return
        val seat = move.seat ?: return
        if (!move.canStart(host)) return
        fresh = Fresh(host.id, room, seat, move.agent, host.sessions.mapTo(mutableSetOf()) { it.key }, host.opening(room))
    }

    fun bindFresh(key: String): Boolean {
        val visit = fresh ?: return false
        fresh = null
        if (!key.startsWith(visit.agent + "/") || key.substringAfter('/').isBlank() || key in visit.existing) return false
        target = Destination(visit.host, visit.room, visit.seat, key, visit.opening, fresh = true)
        accepting = true
        return true
    }

    /** Called by the local submit path. A receipt alone does not authorize displaying the text. */
    fun sent(key: String, requestId: String, text: String) {
        if (!accepting || key != target?.key || requestId.isBlank() || text.isBlank()) return
        pending.putIfAbsent(requestId, text)
        if (pending.size > 200) pending.remove(pending.keys.first())
    }

    fun update(key: String, items: List<ChatItem>, running: Boolean, queued: Boolean) {
        val visit = target ?: return
        if (visit.key != key || pending.isEmpty() && waiting == null) return
        var lastUser = -1
        for ((index, row) in items.withIndex()) {
            if (row !is UserChatItem) continue
            lastUser = index
            val request = row.requestId ?: continue
            val localText = pending.remove(request) ?: continue
            if (row.sourceKind != "user" || row.text.isBlank()) continue
            val id = "private:" + visit.key + ":" + request
            // Agent backends may omit event.time. AgentTimeline represents that as zero,
            // which would make an accepted local message predate its own room.
            val time = row.time.takeIf { it > 0L } ?: System.currentTimeMillis()
            add(visit, HiveLine(id, time, HIVE_ROOM_YOU, localText, listOf(visit.seat), privateChat = true))
            waiting = request
        }
        val request = waiting ?: return
        if (lastUser < 0) return
        val prompt = items[lastUser] as UserChatItem
        if (prompt.sourceKind != "user" || prompt.requestId != request) {
            waiting = null
            return
        }
        if (running || queued) return
        val reply = items.subList(lastUser + 1, items.size).filterIsInstance<AssistantChatItem>().lastOrNull()
            ?: return
        if (reply.streaming || reply.interrupted || reply.text.isBlank()) return
        val id = "private:" + visit.key + ":" + request + ":reply"
        add(visit, HiveLine(id, reply.time?.takeIf { it > 0L } ?: System.currentTimeMillis(), visit.seat, reply.text,
            listOf(HIVE_ROOM_YOU), privateChat = true))
        waiting = null
    }

    private fun add(visit: Destination, line: HiveLine) {
        val room = visit.host to visit.room
        val earlier = rooms[room].orEmpty().filterNot { it.line.id == line.id }
        rooms[room] = (earlier + Entry(visit, line)).takeLast(200)
    }

    internal fun lines(
        host: HiveHostView, room: String, view: HiveRoomView, direct: Set<String> = emptySet(),
    ): List<HiveLine> {
        val created = view.records.firstOrNull()?.time ?: return emptyList()
        val opening = view.records.firstOrNull { "open" in it.json }
        // A different direct reader can now own the room. A mesh advertisement cannot attest to
        // the original seat, even when its host, agent and session key all look the same.
        return (direct + host.id).flatMap { node ->
            val owner = host.place(node) ?: return@flatMap emptyList()
            val entries = rooms[node to room] ?: return@flatMap emptyList()
            if (node != host.id && (opening == null || owner.opening(room) != opening)) return@flatMap emptyList()
            entries.mapNotNull { (source, line) ->
                val seat = view.seats[source.seat] ?: return@mapNotNull null
                if (source.opening != opening || seat.node != node || !source.key.startsWith(seat.agent + "/") ||
                    line.time < created) return@mapNotNull null
                val target = owner.seatTarget(room, source.seat) ?: return@mapNotNull null
                if (target.node != node || target.agent != seat.agent) return@mapNotNull null
                // A new private chat is separate from the work session the Host starts on wake.
                if (!source.fresh && target.key != null && target.key != source.key) return@mapNotNull null
                line
            }
        }
    }

    fun leave() {
        visitId++
        accepting = false
        target = null
        fresh = null
        pending.clear()
        waiting = null
    }

    fun clear() {
        leave()
        rooms.clear()
    }
}
