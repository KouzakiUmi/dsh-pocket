package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.serialization.json.*

internal data class ReplyVersion(val sessionId: String, val promptSeq: Int)
internal data class ReplySelection(val versions: List<ReplyVersion>, val index: Int, val hasEdits: Boolean)
private data class ReplyFork(val parent: ReplyVersion, val child: String, val seq: Int?, val edited: Boolean)

/** Matches reply_versions_state.dart. Only edited and regenerated turns share a drawer row. */
internal class ReplyIndex private constructor(
    private val forks: Map<String, ReplyFork>,
    private val recent: List<String>,
) {
    constructor() : this(emptyMap(), emptyList())

    private val roots = mutableMapOf<String, String>()
    private val turns = mutableMapOf<ReplyVersion, MutableList<ReplyVersion>>()
    private val edited = mutableSetOf<ReplyVersion>()

    init {
        for (fork in forks.values) {
            val parent = fork.parent.sessionId
            roots[fork.child] = roots.getOrPut(parent) { parent }
            val root = turnRoot(author(fork.parent))
            if (fork.edited) edited += root
            fork.seq?.let { seq ->
                turns.getOrPut(root) { mutableListOf(root) } += ReplyVersion(fork.child, seq)
            }
        }
    }

    // The host copies the prefix verbatim. A replacement can have a different seq on either side.
    private fun author(prompt: ReplyVersion): ReplyVersion {
        var candidate = prompt
        while (true) {
            val fork = forks[candidate.sessionId] ?: return candidate
            if (candidate.promptSeq >= fork.parent.promptSeq || fork.seq != null && candidate.promptSeq >= fork.seq) {
                return candidate
            }
            candidate = ReplyVersion(fork.parent.sessionId, candidate.promptSeq)
        }
    }

    private fun turnRoot(version: ReplyVersion): ReplyVersion {
        var root = version
        while (true) {
            val fork = forks[root.sessionId] ?: return root
            if (fork.seq != root.promptSeq) return root
            root = author(fork.parent)
        }
    }

    fun contains(id: String) = id in roots
    fun needsPrompt(id: String) = id in forks && forks[id]?.seq == null
    fun group(id: String) = roots[id] ?: id

    fun selectionFor(sessionId: String, promptSeq: Int, available: Set<String>? = null): ReplySelection? {
        val source = ReplyVersion(sessionId, promptSeq)
        val current = author(source)
        val root = turnRoot(current)
        val versions = turns[root] ?: return null
        fun present(id: String) = id == sessionId || available == null || id in available
        fun target(version: ReplyVersion): ReplyVersion? {
            fun inherited(ids: Iterable<String>): ReplyVersion? {
                for (id in ids) {
                    if (group(id) != group(version.sessionId) || !present(id) || needsPrompt(id)) continue
                    val candidate = ReplyVersion(id, version.promptSeq)
                    if (author(candidate) == version) return candidate
                }
                return null
            }
            return inherited(recent.asReversed()) ?: version.takeIf { present(it.sessionId) } ?: inherited(roots.keys)
        }
        val choices = mutableListOf<ReplyVersion>()
        var index = -1
        for (version in versions) {
            if (version == current) {
                index = choices.size
                choices += target(version) ?: source
            } else target(version)?.let { choices += it }
        }
        return if (index < 0 || choices.size < 2) null else ReplySelection(choices, index, root in edited)
    }

    /** Receive only eligible rows, newest first. Do not hide a group if its preferred version was archived. */
    fun collapse(rows: List<SessionSummary>): List<SessionSummary> {
        if (forks.isEmpty()) return rows
        val available = rows.mapTo(hashSetOf()) { it.sessionId }
        val selected = mutableMapOf<String, String>()
        for (id in recent.asReversed()) {
            if (id in available && !needsPrompt(id)) selected.putIfAbsent(group(id), id)
        }
        for (row in rows) {
            val id = row.sessionId
            if (!needsPrompt(id)) selected.putIfAbsent(group(id), id)
        }
        return rows.filter { row -> selected.getOrPut(group(row.sessionId)) { row.sessionId } == row.sessionId }
    }

    fun record(parent: ReplyVersion, child: String, edit: Boolean): ReplyIndex {
        if (parent.sessionId.isBlank() || child.isBlank() || parent.sessionId == child || child in roots) return this
        return ReplyIndex(forks + (child to ReplyFork(parent, child, null, edit)), recent)
    }

    fun bind(child: String, seq: Int): ReplyIndex {
        val previous = forks[child] ?: return this
        if (previous.seq != null) return this
        return ReplyIndex(forks + (child to previous.copy(seq = seq)), recent)
    }

    fun select(id: String): ReplyIndex =
        if (id !in roots || recent.lastOrNull() == id) this else ReplyIndex(forks, recent - id + id)

    fun encode() = buildJsonObject {
        putJsonArray("forks") {
            for (fork in forks.values) addJsonObject {
                put("parentSessionId", fork.parent.sessionId)
                put("parentPromptSeq", fork.parent.promptSeq)
                put("childSessionId", fork.child)
                fork.seq?.let { put("childPromptSeq", it) }
                if (fork.edited) put("edited", true)
            }
        }
        putJsonArray("recent") { recent.forEach { add(it) } }
    }.toString()

    companion object {
        fun decode(raw: String?): ReplyIndex {
            if (raw == null) return ReplyIndex()
            val json = try { Json.parseToJsonElement(raw) as? JsonObject } catch (_: IllegalArgumentException) { null }
                ?: return ReplyIndex()
            fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
            fun JsonElement?.number() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            val ids = mutableSetOf<String>()
            val forks = linkedMapOf<String, ReplyFork>()
            for (row in (json["forks"] as? JsonArray).orEmpty()) {
                if (row !is JsonObject) continue
                val parent = row["parentSessionId"].text() ?: continue
                val seq = row["parentPromptSeq"].number() ?: continue
                val child = row["childSessionId"].text() ?: continue
                // The index is append-only. Reject cycles and attempts to change an earlier parent.
                if (child == parent || child in ids) continue
                ids += parent
                ids += child
                forks[child] = ReplyFork(ReplyVersion(parent, seq), child, row["childPromptSeq"].number(),
                    row["edited"] == JsonPrimitive(true))
            }
            val recent = (json["recent"] as? JsonArray).orEmpty().mapNotNull { it.text() }.filter { it in ids }
            return ReplyIndex(forks, recent)
        }
    }
}

/** Per authenticated view. Transient request ids and prompt contents never enter the persisted index. */
internal class ReplyVersions(initial: ReplyIndex = ReplyIndex(), private val save: (ReplyIndex) -> Unit = {}) {
    var index by mutableStateOf(initial)
        private set
    private val dispatched = mutableMapOf<String, MutableSet<String>>()

    private fun update(next: ReplyIndex) {
        if (next === index) return
        index = next
        save(next)
    }

    fun record(parent: String, promptSeq: Int, child: String, edit: Boolean) =
        update(index.record(ReplyVersion(parent, promptSeq), child, edit))

    fun select(id: String) = update(index.select(id))

    fun dispatch(id: String, requestId: String) {
        if (index.needsPrompt(id)) dispatched.getOrPut(id) { mutableSetOf() } += requestId
    }

    fun reject(id: String, requestId: String) {
        dispatched[id]?.let { requests ->
            requests.remove(requestId)
            if (requests.isEmpty()) dispatched.remove(id)
        }
    }

    fun observe(id: String, items: List<ChatItem>) {
        val pending = dispatched[id] ?: return
        val prompt = items.firstOrNull { it is UserChatItem && it.requestId in pending } as? UserChatItem ?: return
        dispatched.remove(id)
        update(index.bind(id, prompt.seq))
    }
}
