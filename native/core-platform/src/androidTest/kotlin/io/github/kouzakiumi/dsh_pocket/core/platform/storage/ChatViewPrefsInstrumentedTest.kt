package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatViewPrefsInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "ChatViewPrefsInstrumentedTest"
    private val backing = context.getSharedPreferences(file, Context.MODE_PRIVATE)

    @After fun clean() {
        context.deleteSharedPreferences(file)
    }

    @Test fun readsDartWorkspaceJsonAndUpdatesOnlyTheCurrentFlutterPrefixedKey() {
        val key = "flutter.workspaces.local.local"
        val untouched = "flutter.workspaces.relay.mac"
        val raw = """{"selected":"a","pinned":["a","b"],"groups":{"a":"组"},"recent":["/My Folder"]}"""
        assertTrue(backing.edit().putString(key, raw).putString(untouched, raw).commit())
        val prefs = ChatViewPrefs(FlutterSharedPrefsStore(context, file), "local", "local")
        val view = prefs.loadWorkspace()
        assertEquals(WorkspacePrefs("a", listOf("a", "b"), mapOf("a" to "组"), listOf("/My Folder")), view)
        assertTrue(prefs.saveWorkspace(view.forget("a")))
        val written = JSONObject(checkNotNull(backing.getString(key, null)))
        assertEquals(4, written.length())
        assertTrue(written.has("selected") && written.isNull("selected"))
        assertEquals("b", written.getJSONArray("pinned").getString(0))
        assertEquals(0, written.getJSONObject("groups").length())
        assertEquals("/My Folder", written.getJSONArray("recent").getString(0))
        assertEquals(raw, backing.getString(untouched, null))
        assertEquals(setOf(key, untouched), backing.all.keys)
    }

    @Test fun wrongWireTypesAreIgnoredWithoutFallingBackToAnUnboundId() {
        val key = "flutter.last_session_selection"
        assertTrue(backing.edit().putBoolean(key, true)
            .putString("flutter.active_host", """{"kind":"local","id":"local"}""")
            .putString("flutter.last_session_id", "old")
            .putLong("flutter.workspaces.local.local", 77L).commit())
        val prefs = ChatViewPrefs(FlutterSharedPrefsStore(context, file), "local", "local")
        assertNull(prefs.loadSelection())
        assertEquals(WorkspacePrefs(), prefs.loadWorkspace())
        assertTrue(backing.getBoolean(key, false))
        assertTrue(prefs.saveSelection("s"))
        val saved = JSONObject(checkNotNull(backing.getString(key, null)))
        assertEquals("local:local", saved.getString("host"))
        assertEquals("s", saved.getString("sessionId"))
        assertFalse(backing.contains("flutter.last_session_id"))
        assertEquals("s", ChatViewPrefs(FlutterSharedPrefsStore(context, file), "local", "local").loadSelection())
    }
}
