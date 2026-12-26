package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** The phone's per-host drawer view. Chat pins and membership belong to workspace/follow. */
data class WorkspacePrefs(
    val selected: String? = null,
    val pinned: List<String> = emptyList(),
    val groups: Map<String, String> = emptyMap(),
    val recent: List<String> = emptyList(),
) {
    fun setPinned(id: String, pinned: Boolean): WorkspacePrefs {
        if (!id.validEntry()) return this
        val others = this.pinned.filterNot { it == id }
        return copy(pinned = if (pinned) listOf(id) + others else others)
    }

    fun setGroup(id: String, group: String?): WorkspacePrefs {
        if (!id.validEntry()) return this
        val name = group?.trim().orEmpty()
        return copy(groups = if (name.isEmpty()) groups - id else groups + (id to name))
    }

    fun remember(folder: String): WorkspacePrefs {
        if (!folder.validEntry()) return this
        return copy(recent = (listOf(folder) + recent).distinct().take(MAX_RECENT))
    }

    fun forget(id: String): WorkspacePrefs = copy(
        selected = selected?.takeUnless { it == id },
        pinned = pinned.filterNot { it == id },
        groups = groups - id,
    )

    internal fun normalized(): WorkspacePrefs = copy(
        selected = selected?.takeIf { it.validEntry() },
        pinned = pinned.filter { it.validEntry() }.distinct(),
        groups = groups.mapValues { it.value.trim() }.filter { it.key.validEntry() && it.value.isNotEmpty() },
        recent = recent.filter { it.validEntry() }.distinct().take(MAX_RECENT),
    )

    companion object {
        const val MAX_RECENT = 4
    }
}

/**
 * Synchronous adapter for WorkspacePrefsController and CurrentSessionController. Perform
 * I/O off the main thread, in selection order, with an already resolved host identity.
 * The workspace view is per host, while the last conversation is a single host-bound record.
 */
class ChatViewPrefs(private val store: PrefsStore, private val kind: String, private val id: String) {
    init {
        require(kind.validEntry() && '.' !in kind && ':' !in kind && id.validEntry())
    }

    private val workspaceKey = "workspaces.$kind.$id"
    private val owner = "$kind:$id"

    fun loadWorkspace(): WorkspacePrefs = safely(WorkspacePrefs()) {
        val value = readObject(workspaceKey) ?: return@safely WorkspacePrefs()
        val groups = value.optJSONObject("groups")
        WorkspacePrefs(
            selected = value.opt("selected") as? String,
            pinned = value.strings("pinned"),
            groups = buildMap {
                if (groups != null) for (key in groups.keys()) {
                    val name = groups.opt(key) as? String ?: continue
                    put(key, name)
                }
            },
            recent = value.strings("recent"),
        ).normalized()
    }

    fun saveWorkspace(value: WorkspacePrefs): Boolean = safely(false) {
        val view = value.normalized()
        val encoded = JSONObject()
            .put("selected", view.selected ?: JSONObject.NULL)
            .put("pinned", JSONArray(view.pinned))
            .put("groups", JSONObject(view.groups))
            .put("recent", JSONArray(view.recent))
        store.putString(workspaceKey, encoded.toString())
    }

    fun loadSelection(): String? = safely(null) {
        // A missing, malformed or explicitly null ID in a bound record never revives a legacy ID.
        val session = if (store.contains(SELECTION)) {
            val value = readObject(SELECTION) ?: return@safely null
            if (value.opt("host") != owner) return@safely null
            value.opt("sessionId") as? String
        } else {
            if (!ownsLegacySelection()) return@safely null
            store.string(LEGACY_ID)
        }
        session?.takeIf { it.validEntry() }
    }

    /** Call under the same write lock as saveSelection. Another window can own a newer choice. */
    fun clearSelectionIfCurrent(expected: String?): Boolean =
        expected == null || loadSelection() != expected || saveSelection(null)

    fun saveSelection(sessionId: String?): Boolean = safely(false) {
        val record = JSONObject().put("host", owner)
            .put("sessionId", sessionId?.takeIf { it.validEntry() } ?: JSONObject.NULL)
        if (!store.putString(SELECTION, record.toString())) return@safely false
        // The committed record already wins if cleanup fails.
        safely(false) { store.remove(LEGACY_ID) }
        true
    }

    private fun ownsLegacySelection(): Boolean {
        // An authenticated loopback engine is never the old app-owned local host.
        if (kind == "local" && id != "local") return false
        if (kind !in setOf("local", "ssh", "relay", "computer")) return false
        // Before the host switcher existed, a local installation stored just last_session_id.
        if (!store.contains("active_host")) return kind == "local" && id == "local"
        val saved = readObject("active_host") ?: return false
        return saved.opt("kind") == kind && saved.opt("id") == id
    }

    private fun readObject(key: String): JSONObject? {
        val input = JSONTokener(store.string(key) ?: return null)
        val value = input.nextValue() as? JSONObject ?: return null
        return value.takeIf { input.nextClean() == '\u0000' }
    }

    private fun JSONObject.strings(key: String): List<String> {
        val array = optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.opt(it) as? String }
    }

    private inline fun <T> safely(fallback: T, readOrWrite: () -> T): T = try {
        readOrWrite()
    } catch (_: Exception) {
        fallback
    }

    private companion object {
        const val SELECTION = "last_session_selection"
        const val LEGACY_ID = "last_session_id"
    }
}

private fun String.validEntry(): Boolean = isNotBlank() && none(Char::isISOControl)
