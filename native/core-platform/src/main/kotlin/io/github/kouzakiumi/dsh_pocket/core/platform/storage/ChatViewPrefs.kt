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
    private val draftKey = "chat_drafts_v2.$owner"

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

    /** Load before changing the login or selection. Only the last legacy session has a known owner. */
    fun loadDrafts(): Map<String, String> = safely(emptyMap()) {
        bindLegacySelection()
        val rows = readJson(draftKey, MAX_DRAFT_RECORD) as? JSONArray ?: return@safely emptyMap()
        if (rows.length() > MAX_DRAFTS) return@safely emptyMap()
        buildMap {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONArray(i) ?: continue
                val session = row.opt(0) as? String ?: continue
                val text = row.opt(1) as? String ?: continue
                if (session.validDraftId() && text.isNotEmpty() && text.validDraft() && session !in this) {
                    put(session, text)
                }
            }
        }
    }

    /** Serialize with the other view writes. An empty array also records an explicit clear. */
    fun saveDraft(sessionId: String, text: String): Boolean = safely(false) {
        if (!sessionId.validDraftId()) return@safely false
        val accepted = text.validDraft()
        val drafts = loadDrafts().toMutableMap()
        drafts.remove(sessionId)
        if (accepted && text.isNotEmpty()) drafts[sessionId] = text
        // An oversized replacement must not restore the old text on the next launch.
        writeDrafts(drafts) && accepted
    }

    private fun writeDrafts(drafts: Map<String, String>): Boolean {
        // Arrays preserve insertion order across Android and the JVM.
        val rows = ArrayDeque<String>()
        var room = MAX_DRAFT_RECORD - 2
        for ((session, text) in drafts.entries.toList().asReversed()) {
            val row = JSONArray().put(session).put(text).toString()
            room -= row.length + 1
            if (room < 0 || rows.size == MAX_DRAFTS) break
            rows.addFirst(row)
        }
        return store.putString(draftKey, rows.joinToString(",", "[", "]"))
    }

    // Read the original active_host before rememberLogin can replace it, even on another host.
    private fun bindLegacySelection() {
        if (!migrateLegacyDraft() || store.contains(SELECTION) || !store.contains(LEGACY_ID)) return
        val previous = safely(null) { legacyView() }
        val session = previous?.loadSelection()
        if (previous == null || session == null) saveSelection(null) else previous.saveSelection(session)
    }

    // Flutter keyed drafts by session alone. Only the last selection can establish ownership.
    // Retire the source globally, even on a mismatch, so later selections cannot claim it.
    private fun migrateLegacyDraft(): Boolean {
        if (!draftMigrationPending(store)) return true
        val previous = safely(null) {
            val saved = legacyView()
            // Flutter kept the preferred remote when automatic connection was off.
            // Only an explicitly bound local selection proves the local exception.
            if (saved != null && saved.kind != "local" && readObject(SELECTION)?.opt("host") == "local:local" &&
                store.boolean("remote_auto_connect_on_startup") == false
            ) ChatViewPrefs(store, "local", "local") else saved
        }
        val session = previous?.loadSelection()
        if (previous != null && session != null && session != "new" && session.validDraftId() &&
            !store.contains(previous.draftKey)
        ) {
            val text = safely(null) { legacyText(session) }
            if (text != null && !previous.writeDrafts(mapOf(session to text))) return false
        }
        return store.putString(DRAFTS_CHECKED, "1")
    }

    private fun legacyText(session: String): String? {
        val old = readJson(LEGACY_DRAFTS, MAX_DRAFT_RECORD) as? JSONObject ?: return null
        val record = old.optJSONObject(session) ?: return null
        val raw = record.opt("t") as? String ?: return null
        if (record.opt("at") !is Number) return null
        // Older Android clipboards could append picture bytes to typed text.
        val text = if ('\u0000' in raw) {
            raw.substringBefore('\u0000').substringBefore('\ufffd').trimEnd { it.isWhitespace() || it.isISOControl() }
        } else raw
        return text.takeIf { it.isNotEmpty() && it.validDraft() }
    }

    private fun String.validDraftId() = length <= 512 && validEntry()
    private fun String.validDraft() = length <= 64 * 1024 && '\u0000' !in this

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
        if (!migrateLegacyDraft()) return@safely false
        val record = JSONObject().put("host", owner)
            .put("sessionId", sessionId?.takeIf { it.validEntry() } ?: JSONObject.NULL)
        if (!store.putString(SELECTION, record.toString())) return@safely false
        // The committed record already wins if cleanup fails.
        safely(false) { store.remove(LEGACY_ID) }
        true
    }

    private fun ownsLegacySelection() = legacyView()?.owner == owner

    private fun legacyView(): ChatViewPrefs? {
        // Before the host switcher existed, a local installation stored just last_session_id.
        if (!store.contains("active_host")) return ChatViewPrefs(store, "local", "local")
        val saved = readObject("active_host") ?: return null
        val kind = saved.opt("kind") as? String ?: return null
        val id = saved.opt("id") as? String ?: return null
        // An authenticated loopback engine is never the old app-owned local host.
        if (kind == "local" && id != "local") return null
        if (kind !in setOf("local", "ssh", "relay", "computer") || !id.validEntry()) return null
        return ChatViewPrefs(store, kind, id)
    }

    private fun readObject(key: String) = readJson(key) as? JSONObject

    private fun readJson(key: String, limit: Int = Int.MAX_VALUE): Any? {
        val raw = store.string(key) ?: return null
        if (raw.length > limit) return null
        val input = JSONTokener(raw)
        val value = try {
            input.nextValue()
        } catch (_: StackOverflowError) {
            // Android's recursive tokener has no nesting limit.
            return null
        }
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

    companion object {
        private const val SELECTION = "last_session_selection"
        private const val LEGACY_ID = "last_session_id"
        private const val LEGACY_DRAFTS = "chat_drafts_v1"
        private const val MAX_DRAFTS = 30
        private const val MAX_DRAFT_RECORD = 2 * 1024 * 1024
        private const val DRAFTS_CHECKED = "chat_drafts_v1_checked"

        private fun draftMigrationPending(store: PrefsStore) =
            store.contains(LEGACY_DRAFTS) && !store.contains(DRAFTS_CHECKED)

        fun canReplaceActiveHost(store: PrefsStore): Boolean =
            !draftMigrationPending(store) && (!store.contains(LEGACY_ID) || store.contains(SELECTION))

        /** Like Flutter's ActiveHostController.forget, also handles an inactive saved choice. */
        fun forgetRemote(store: PrefsStore, kind: String, id: String? = null): Boolean = synchronized(this) {
            require((kind == "ssh" && !id.isNullOrBlank()) || (kind == "relay" && id == null))
            val local = ChatViewPrefs(store, "local", "local")
            val raw = store.string("active_host") ?: return@synchronized true
            val saved = local.safely(null) { local.legacyView() } ?: return@synchronized true
            if (saved.kind != kind || (id != null && saved.id != id)) return@synchronized true
            // Never reinterpret a Flutter remote session or draft as belonging to this phone.
            saved.bindLegacySelection()
            if (!canReplaceActiveHost(store)) return@synchronized false
            if (store.string("active_host") != raw) return@synchronized true
            val fallback = """{"kind":"local","id":"local"}"""
            if (store.putString("active_host", fallback)) return@synchronized true
            // A failed SharedPreferences commit may have updated its in-memory map.
            if (store.string("active_host") == fallback) store.putString("active_host", raw)
            false
        }
    }
}

private fun String.validEntry(): Boolean = isNotBlank() && none(Char::isISOControl)
