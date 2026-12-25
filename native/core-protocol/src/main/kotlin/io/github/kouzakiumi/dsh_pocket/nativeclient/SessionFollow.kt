package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONObject

/**
 * Session/follow ordering for one session. Like the Dart watch with sync events
 * enabled, only a snapshot can establish a baseline. Calls are serialized on
 * the consumer's queue. The transport owns reconnects and history requests.
 */
class SessionFollow(private val sessionId: String) {
    enum class Result { APPLIED, DUPLICATE, HISTORY, RESYNC, RETIRED }

    data class HistoryRequest(val from: Int, val before: Long, val through: Int)

    val transcript = ChatTranscript()
    internal val sync = SessionSync()
    var revision: Int? = null
        private set
    /** A snapshot has established a baseline, even when it contains no rows. */
    var ready: Boolean = false
        private set
    private var current: Epoch? = null

    fun begin(): Epoch {
        current?.retire()
        return Epoch().also { current = it }
    }

    inner class Epoch internal constructor() {
        private var opened = false
        private var pending: SessionSnapshotEvent? = null
        private var snapshotFrame: JSONObject? = null
        private val pages = ArrayDeque<List<SessionLogEvent>>()
        var history: HistoryRequest? = null
            private set

        fun retire() {
            sync.retire()
            if (current === this) current = null
            pending = null
            snapshotFrame = null
            history = null
            pages.clear()
        }

        private fun resync(): Result {
            retire()
            return Result.RESYNC
        }

        fun accept(frame: JSONObject): Result {
            if (current !== this) return Result.RETIRED
            if (pending != null) return resync()
            if (!opened) {
                // The parser tolerates incomplete offline samples. A live
                // baseline must not silently turn invalid fields into an
                // empty session or apply another stream's snapshot.
                if (jStr(frame, "type") != "snapshot") return resync()
                val header = jObj(frame, "header")
                if (header?.has("id") == true && jStr(header, "id") != sessionId) return resync()
                if ((jInt(frame, "cursor") ?: return resync()) < -1) return resync()
                if (frame.has("records") && jArr(frame, "records") == null) return resync()
            }
            val cursor = transcript.cursor
            val event = parseFollowFrame(sessionId, frame, isResync = !opened && cursor >= 0)
            if (!opened) {
                if (event !is SessionSnapshotEvent) return resync()
                // Paging can fill a missing prefix only. A nonempty tail
                // must itself be consecutive and end at the advertised cut.
                if (!endsAt(event.events, event.cursor + 1L)) return resync()
                if (cursor >= 0 && event.cursor > cursor) {
                    val before = event.events.firstOrNull()?.seq?.toLong() ?: (event.cursor + 1L)
                    if (before > cursor + 1L) {
                        pending = event
                        history = HistoryRequest(cursor + 1, before, event.cursor)
                        snapshotFrame = frame
                        return Result.HISTORY
                    }
                }
                return publish(event, frame)
            }
            when (event) {
                is SessionSnapshotEvent -> return resync()
                is SessionLogEvent -> {
                    if (event.seq <= cursor) return Result.DUPLICATE
                    if (event.seq != cursor + 1) return resync()
                    sync.add(event, frame.opt("event"))
                }
                is AssistantStreamEvent -> {
                    if (event.revision.toLong() != (revision ?: 0) + 1L) return resync()
                    // Revision tracks transport delivery. A redelivered chunk
                    // index can still be ignored by the transcript's draft.
                    revision = event.revision
                }
                else -> Unit
            }
            val accepted = transcript.apply(event)
            if (accepted) {
                when (event) {
                    is AssistantChunkEvent -> sync.addPulse(event)
                    is AssistantStreamEnded -> sync.addPulse(event)
                    else -> Unit
                }
            }
            return Result.APPLIED
        }

        private fun endsAt(events: List<SessionLogEvent>, before: Long): Boolean {
            val first = before - events.size
            return first >= 0 && events.indices.all { events[it].seq.toLong() == first + it }
        }

        /** Feed pages newest first, in ascending seq order within each page.
         * No partial snapshot or revision is visible while any gap remains. */
        fun repair(request: HistoryRequest, page: HistoryPage): Result {
            if (current !== this || request !== history) return Result.RETIRED
            val snapshot = pending ?: return resync()
            val usable = page.events.filter { it.seq >= request.from && it.seq < request.before }
            if (usable.isEmpty() || !endsAt(usable, request.before)) return resync()
            val expected = usable.first().seq.toLong()
            pages.addFirst(usable)
            if (expected > request.from) {
                if (!page.hasMore) return resync()
                history = request.copy(before = expected)
                return Result.HISTORY
            }
            val events = buildList {
                for (older in pages) addAll(older)
                addAll(snapshot.events)
            }
            return publish(snapshot.withEvents(events))
        }

        private fun publish(snapshot: SessionSnapshotEvent, frame: JSONObject? = null): Result {
            transcript.apply(snapshot)
            revision = snapshot.assistantRevision
            ready = true
            opened = true
            sync.snapshot(frame ?: snapshotFrame ?: JSONObject())
            pending = null
            history = null
            snapshotFrame = null
            pages.clear()
            return Result.APPLIED
        }
    }
}
