package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatViewPrefsTest {
    private val store = StringPrefs()
    private val local = ChatViewPrefs(store, "local", "local")
    private val engine = ChatViewPrefs(store, "local", "engine-a")
    private val remote = ChatViewPrefs(store, "relay", "mac")

    @Test fun staleDisconnectCannotReplaceAnotherWindowOrHostsSelection() {
        assertTrue(engine.saveSelection("first"))
        assertTrue(engine.saveSelection("second"))
        assertTrue(engine.clearSelectionIfCurrent("first"))
        assertEquals("second", engine.loadSelection())
        assertTrue(remote.saveSelection("second"))
        assertTrue(engine.clearSelectionIfCurrent("second"))
        assertEquals("second", remote.loadSelection())
        assertTrue(remote.clearSelectionIfCurrent("second"))
        assertNull(remote.loadSelection())
    }

    @Test fun pinnedGroupsAndRecentFoldersFollowThePhoneViewAcrossRestarts() {
        val original = WorkspacePrefs(selected = "ws-1")
        var view = original.setPinned("ws-2", true).setGroup("ws-1", " 工作 ")
        for (folder in listOf("/a", "/b", "/c", "/d", "/a", " ", "/e")) view = view.remember(folder)
        assertEquals(WorkspacePrefs(selected = "ws-1"), original)
        assertEquals(listOf("/e", "/a", "/d", "/c"), view.recent)
        assertEquals(mapOf("ws-1" to "工作"), view.groups)
        assertTrue(local.saveWorkspace(view))
        assertEquals(setOf("workspaces.local.local"), store.values.keys)
        assertEquals(view, ChatViewPrefs(store, "local", "local").loadWorkspace())
        assertEquals(WorkspacePrefs(), engine.loadWorkspace())
        assertEquals(WorkspacePrefs(), remote.loadWorkspace())

        val pinned = view.setPinned("ws-1", true).setPinned("ws-2", true)
        assertEquals(listOf("ws-2", "ws-1"), pinned.pinned)
        assertEquals(view, pinned.setPinned("ws-1", false))
        assertTrue(pinned.setGroup("ws-1", "  ").groups.isEmpty())
        assertEquals(view.copy(selected = null, groups = emptyMap()), pinned.forget("ws-1"))
        assertEquals("ws-1", pinned.forget("ws-2").selected)
    }

    @Test fun malformedFieldsCannotFabricateIdsOrDisplaceValidRecentFolders() {
        val key = "workspaces.local.engine-a"
        store.values[key] = """
            {"selected":17,"pinned":["b",1,"b"," ","a"],"groups":{"a":" Team ","b":true,"c":" "},
             "recent":[null,"/b","/b",37,"","/a","/d","/c","/e"]}
        """.trimIndent()
        assertEquals(
            WorkspacePrefs(null, listOf("b", "a"), mapOf("a" to "Team"), listOf("/b", "/a", "/d", "/c")),
            engine.loadWorkspace(),
        )
        for (bad in listOf("[]", "{", """{"selected":"wrong"} garbage""")) {
            store.values[key] = bad
            assertEquals(WorkspacePrefs(), engine.loadWorkspace())
            assertEquals(bad, store.values[key])
        }
    }

    @Test fun legacyIdDefaultsOnlyToTheOriginalLocalRuntimeAndNeverMatchesAManualLogin() {
        store.values["last_session_id"] = "old"
        assertEquals("old", local.loadSelection())
        assertNull(engine.loadSelection())
        assertNull(remote.loadSelection())
        store.values["active_host"] = "not JSON"
        assertNull(local.loadSelection())
        store.values["active_host"] = """{"kind":"local","id":"local"}"""
        assertEquals("old", local.loadSelection())
        assertNull(remote.loadSelection())
        assertNull(engine.loadSelection())
        store.values["active_host"] = """{"kind":"local","id":"engine-a"}"""
        assertNull(engine.loadSelection())
        store.values["active_host"] = """{"kind":"relay","id":"mac","name":"Renamed"}"""
        assertEquals("old", remote.loadSelection())
        assertNull(local.loadSelection())
        assertNull(ChatViewPrefs(store, "ssh", "mac").loadSelection())
        assertNull(ChatViewPrefs(store, "relay", "other").loadSelection())
    }

    @Test fun switchingHostsCannotClaimOrReviveAnUnscopedDraft() {
        val legacy = """{"s":{"t":"unfinished","at":1},"other":{"t":"private","at":2}}"""
        store.values["chat_drafts_v1"] = legacy
        store.values["last_session_id"] = "s"
        assertTrue(remote.loadDrafts().isEmpty())
        store.values["active_host"] = """{"kind":"relay","id":"mac"}"""
        assertNull(remote.loadSelection())
        assertTrue(remote.saveDraft("s", "remote"))
        assertEquals(mapOf("s" to "unfinished"), local.loadDrafts())
        assertTrue(local.saveDraft("s", ""))
        assertTrue(local.loadDrafts().isEmpty())
        assertEquals(mapOf("s" to "remote"), remote.loadDrafts())
        assertFalse(remote.saveDraft("s", "x".repeat(65_537)))
        assertTrue(remote.loadDrafts().isEmpty())
        assertEquals(legacy, store.values["chat_drafts_v1"])
    }

    @Test fun boundFlutterDraftFollowsTheOriginalHostOnlyOnce() {
        val legacy = """{"s":{"t":"remote text","at":1},"other":{"t":"unowned","at":2}}"""
        store.values["chat_drafts_v1"] = legacy
        store.values["active_host"] = """{"kind":"relay","id":"mac"}"""
        store.values["last_session_selection"] = """{"host":"relay:mac","sessionId":"s"}"""
        store.refuseWrite = true
        assertTrue(local.loadDrafts().isEmpty())
        assertFalse(ChatViewPrefs.canReplaceActiveHost(store))
        store.refuseWrite = false
        assertTrue(local.loadDrafts().isEmpty())
        assertTrue(ChatViewPrefs.canReplaceActiveHost(store))
        store.values["active_host"] = """{"kind":"local","id":"local"}"""
        assertTrue(local.saveSelection("s"))
        assertTrue(local.loadDrafts().isEmpty())
        assertEquals(mapOf("s" to "remote text"), remote.loadDrafts())
        assertEquals(legacy, store.values["chat_drafts_v1"])
    }

    @Test fun disabledRemoteStartupRespectsTheExplicitLocalSelectionOnly() {
        for (auto in listOf("false", "true", null)) {
            for (selection in listOf("local:local", "local:engine-a", "ssh:another", null)) {
                store.values.clear()
                if (auto != null) store.values["remote_auto_connect_on_startup"] = auto
                store.values["active_host"] = """{"kind":"relay","id":"mac"}"""
                store.values["chat_drafts_v1"] = """{"s":{"t":"unsent","at":2}}"""
                if (selection != null) store.values["last_session_selection"] = """{"host":"$selection","sessionId":"s"}"""
                assertTrue(remote.loadDrafts().isEmpty())
                val eligible = selection == "local:local" && auto == "false"
                assertEquals(if (eligible) "unsent" else null, local.loadDrafts()["s"])
                assertTrue(engine.loadDrafts().isEmpty())
            }
        }
        store.values.clear()
        store.values["remote_auto_connect_on_startup"] = "false"
        store.values["active_host"] = """{"kind":"ssh","id":"mac"}"""
        store.values["last_session_selection"] = """{"host":"local:local","sessionId":"s"}"""
        store.values["chat_drafts_v1"] = """{"s":{"t":"old","at":1}}"""
        store.values["chat_drafts_v2.local:local"] = """[["s","newer"]]"""
        assertEquals("newer", local.loadDrafts()["s"])
    }

    @Test fun aHostMismatchOrExistingDraftsRetireTheLegacySource() {
        for (existing in listOf(null, "[]", """[["s","edited"]]""")) {
            store.values.clear()
            store.values["chat_drafts_v1"] = """{"s":{"t":"old","at":1}}"""
            store.values["last_session_selection"] = """{"host":"relay:mac","sessionId":"s"}"""
            val host = """{"kind":"relay","id":"mac"}"""
            if (existing != null) {
                store.values["active_host"] = host
                store.values["chat_drafts_v2.relay:mac"] = existing
            }
            remote.loadDrafts()
            store.values["active_host"] = host
            assertTrue(remote.saveSelection("s"))
            remote.loadDrafts()
            assertEquals(existing, store.values["chat_drafts_v2.relay:mac"])
        }
    }

    @Test fun aBoundSelectionAlwaysWinsEvenIfUnreadableForeignOrExplicitlyCleared() {
        store.values["active_host"] = """{"kind":"local","id":"local"}"""
        store.values["last_session_id"] = "stale"
        for (bad in listOf(
            "{", "[]", "{}", """{"host":"local:local","sessionId":123}""",
            """{"host":"local:local","sessionId":null}""", """{"host":"relay:mac","sessionId":"s"}""",
        )) {
            store.values["last_session_selection"] = bad
            assertNull(local.loadSelection())
        }
        store.refuseRemove = true
        assertTrue(engine.saveSelection("s"))
        assertEquals("s", engine.loadSelection())
        assertNull(ChatViewPrefs(store, "local", "engine-b").loadSelection())
        assertNull(local.loadSelection())
        assertTrue(engine.saveSelection(null))
        val record = JSONObject(store.values.getValue("last_session_selection"))
        assertEquals("local:engine-a", record.getString("host"))
        assertTrue(record.has("sessionId") && record.isNull("sessionId"))
        assertEquals(2, record.length())
        assertEquals("stale", store.values["last_session_id"])
        assertNull(engine.loadSelection())
        assertNull(local.loadSelection())
    }

    @Test fun failedSelectionWritePreservesLegacyAndReportsFailure() {
        store.values["active_host"] = """{"kind":"relay","id":"mac"}"""
        store.values["last_session_id"] = "old"
        store.refuseWrite = true
        assertFalse(remote.saveSelection("replacement"))
        assertFalse(remote.saveWorkspace(WorkspacePrefs(selected = "ws")))
        assertEquals("old", remote.loadSelection())
        assertEquals(WorkspacePrefs(), remote.loadWorkspace())
        store.refuseWrite = false
        assertTrue(remote.saveSelection("replacement"))
        assertFalse(store.contains("last_session_id"))
        assertEquals("replacement", remote.loadSelection())
    }

    @Test fun deletingOnlyTheSavedSshHostFallsBackToLocalWithoutClaimingItsDraft() {
        val raw = """{"kind":"ssh","id":"desk"}"""
        val ssh = ChatViewPrefs(store, "ssh", "desk")
        store.values["active_host"] = raw
        store.values["last_session_id"] = "work"
        store.values["chat_drafts_v1"] = """{"work":{"t":"private draft","at":1}}"""
        assertTrue(ChatViewPrefs.forgetRemote(store, "ssh", "other"))
        assertTrue(ChatViewPrefs.forgetRemote(store, "relay"))
        assertEquals(raw, store.values["active_host"])
        assertFalse(store.contains("last_session_selection"))
        assertTrue(ChatViewPrefs.forgetRemote(store, "ssh", "desk"))
        assertEquals("""{"kind":"local","id":"local"}""", store.values["active_host"])
        assertNull(local.loadSelection())
        assertTrue(local.loadDrafts().isEmpty())
        assertEquals("work", ssh.loadSelection())
        assertEquals(mapOf("work" to "private draft"), ssh.loadDrafts())
    }

    @Test fun relayLogoutPreservesOtherKindsAndRequiresSuccessfulLegacyBinding() {
        for (host in listOf("""{"kind":"computer","id":"mac"}""", "broken")) {
            store.values["active_host"] = host
            assertTrue(ChatViewPrefs.forgetRemote(store, "relay"))
            assertEquals(host, store.values["active_host"])
        }
        val raw = """{"kind":"relay","id":"mac","name":"Mac"}"""
        store.values["active_host"] = raw
        store.values["last_session_id"] = "work"
        store.refuseWrite = true
        assertTrue(ChatViewPrefs.forgetRemote(store, "ssh", "mac"))
        assertFalse(ChatViewPrefs.forgetRemote(store, "relay"))
        assertEquals(raw, store.values["active_host"])
        store.refuseWrite = false
        assertTrue(ChatViewPrefs.forgetRemote(store, "relay"))
        assertEquals("""{"kind":"local","id":"local"}""", store.values["active_host"])
        assertNull(local.loadSelection())
        assertEquals("work", remote.loadSelection())
    }

    private class StringPrefs : PrefsStore {
        val values = mutableMapOf<String, String>()
        var refuseWrite = false
        var refuseRemove = false
        override fun contains(key: String) = key in values
        override fun string(key: String) = values[key]
        override fun putString(key: String, value: String): Boolean {
            if (refuseWrite) return false
            values[key] = value
            return true
        }
        override fun remove(key: String): Boolean = !refuseRemove && values.remove(key) != null
        override fun clear(): Boolean = error("unexpected clear")
        override fun keys(): Set<String> = error("unexpected enumeration")
        override fun value(key: String): PrefsValue? = error("unexpected read")
        override fun snapshot(): Map<String, PrefsValue> = error("unexpected snapshot")
        override fun boolean(key: String): Boolean? = values[key]?.toBooleanStrictOrNull()
        override fun long(key: String): Long? = error("unexpected read")
        override fun double(key: String): Double? = error("unexpected read")
        override fun stringList(key: String): List<String>? = error("unexpected read")
        override fun putBoolean(key: String, value: Boolean): Boolean = error("unexpected write")
        override fun putLong(key: String, value: Long): Boolean = error("unexpected write")
        override fun putDouble(key: String, value: Double): Boolean = error("unexpected write")
        override fun putStringList(key: String, value: List<String>): Boolean = error("unexpected write")
        override fun changes(keys: Set<String>?): Flow<PrefsChange> = error("unexpected listener")
    }
}
