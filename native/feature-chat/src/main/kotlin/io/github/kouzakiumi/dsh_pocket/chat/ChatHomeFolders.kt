package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionAutoResume
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Host-local organization, deliberately separate from the host workspace registry. */
data class ChatFolder(
    val id: String, val name: String, val tint: Int? = null, val emoji: String? = null,
    val collapsed: Boolean = false, val sessions: List<String> = emptyList(),
)

data class ChatFolderLayout(val folders: List<ChatFolder> = emptyList(), val created: Boolean = false) {
    fun encode(): String {
        val rows = JSONArray()
        for (folder in folders) rows.put(JSONObject().apply {
            put("id", folder.id)
            put("name", folder.name)
            folder.tint?.let { put("tint", it) }
            folder.emoji?.let { put("emoji", it) }
            if (folder.collapsed) put("collapsed", true)
            put("sessions", JSONArray(folder.sessions))
        })
        return JSONObject().put("folders", rows).put("sort", if (created) "created" else "activity").toString()
    }

    fun move(ids: Set<String>, folderId: String?): ChatFolderLayout {
        if (ids.isEmpty() || (folderId != null && folders.none { it.id == folderId })) return this
        return copy(folders = folders.map {
            val rest = it.sessions.filterNot(ids::contains)
            if (it.id == folderId) it.copy(sessions = ids.toList() + rest)
            else it.copy(sessions = rest)
        })
    }

    fun assignments(ids: Set<String>): Map<String, String?> {
        val members = folders.flatMap { folder -> folder.sessions.map { it to folder.id } }.toMap()
        return ids.associateWith { members[it] }
    }

    fun restore(before: Map<String, String?>): ChatFolderLayout {
        val valid = folders.map { it.id }.toSet()
        return before.keys.groupBy { before[it]?.takeIf(valid::contains) }.entries.fold(this) { result, group ->
            result.move(group.value.toSet(), group.key)
        }
    }

    fun reorder(from: Int, to: Int): ChatFolderLayout {
        if (from !in folders.indices || to !in folders.indices || from == to) return this
        return copy(folders = folders.toMutableList().apply { add(to, removeAt(from)) })
    }

    companion object {
        /** Compatible with Flutter drawer.view.<kind>.<id>. Ignore damaged entries independently. */
        fun decode(raw: String?): ChatFolderLayout {
            val json = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return ChatFolderLayout()
            val list = json.optJSONArray("folders")
            val seen = hashSetOf<String>()
            val folders = buildList {
                for (i in 0 until (list?.length() ?: 0)) {
                    val item = list?.optJSONObject(i) ?: continue
                    val id = (item.opt("id") as? String)?.takeIf { it.isNotBlank() } ?: continue
                    val name = (item.opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    if (!seen.add(id)) continue
                    val ids = item.optJSONArray("sessions")
                    add(ChatFolder(id, name, (item.opt("tint") as? Int)?.takeIf { it in 0..7 },
                        (item.opt("emoji") as? String)?.takeIf(String::isNotEmpty), item.opt("collapsed") == true,
                        (0 until (ids?.length() ?: 0)).mapNotNull { ids?.opt(it) as? String }))
                }
            }
            return ChatFolderLayout(folders, json.opt("sort") == "created")
        }
    }
}

/** Resolve the actual stored ids before changing a displayed reply-version representative. */
internal class ChatFolderIndex(layout: ChatFolderLayout, pins: List<String>, val group: (String) -> String) {
    val pinned = pins.groupBy(group)
    private val memberships = layout.folders.flatMap { f -> f.sessions.map { it to f.id } }.toMap()
    private val filed = memberships.keys.groupBy(group)
    fun folder(id: String): String? {
        val root = group(id)
        return memberships[root] ?: filed[root]?.firstOrNull()?.let(memberships::get)
    }

    fun folderTargets(ids: Set<String>) = ids.flatMapTo(linkedSetOf()) { filed[group(it)] ?: listOf(it) }
    fun pinTargets(ids: Set<String>) = ids.flatMapTo(linkedSetOf()) { pinned[group(it)] ?: listOf(it) }
}

class ChatFolderStore(
    initial: ChatFolderLayout = ChatFolderLayout(),
    created: Map<String, Instant> = emptyMap(),
    private val writeLayout: (ChatFolderLayout) -> Unit = {},
    private val writeCreated: (Map<String, Instant>) -> Unit = {},
) {
    var layout by mutableStateOf(initial)
        private set
    var timestamps by mutableStateOf(created)
        private set

    fun update(next: ChatFolderLayout) {
        if (next == layout) return
        layout = next
        writeLayout(next)
    }

    fun record(times: Map<String, Instant>) {
        if (times.isEmpty()) return
        timestamps = timestamps + times
        writeCreated(timestamps)
    }
}

/** The shell binds all writes to one authenticated workspace baseline. */
interface ChatDrawerActions {
    val strings: L10n
    val autoResume: SessionAutoResume? get() = null
    val folders: ChatFolderStore
    val seen: ChatHomeSeen? get() = null
    val attention: Map<String, String> get() = emptyMap()
    val onArchived: (() -> Unit)? get() = null
    fun current(): Boolean
    fun group(id: String): String
    fun closeSelected(ids: Set<String>)
    fun newChat(folderId: String)
    fun refresh()
    suspend fun firstEvent(id: String): Instant?
    suspend fun pin(id: String, pinned: Boolean): String?
    suspend fun archive(id: String): String?
    suspend fun deletionSupported(): Boolean
    suspend fun delete(id: String): String?
}
