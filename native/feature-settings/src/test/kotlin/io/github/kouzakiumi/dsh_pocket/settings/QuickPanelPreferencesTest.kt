package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsChange
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsValue
import io.github.kouzakiumi.dsh_pocket.settings.QuickPanelDestination.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class QuickPanelPreferencesTest {
    @Test fun freshInstallUsesFlutterDefaultsWithoutWriting() {
        val store = PanelStore()
        val panel = read(store)
        assertTrue(panel.swipe)
        assertTrue(panel.canOpen(conversation = false))
        assertEquals(listOf(Plugins, Engine, Settings), panel.items)
        assertEquals(
            listOf("web", "remote", "plugins", "engine", "settings", "settingsSearch", "features"),
            QuickPanelDestination.entries.map { it.id },
        )
        assertNull(store.items)
        assertNull(store.swipe)
    }

    @Test fun restoredItemsKeepFirstOccurrenceAndRemovedIdsAreIgnoredWithoutRewriting() {
        val saved = listOf("features", "gone", "web", "features", "settingsSearch")
        val store = PanelStore(items = saved, swipe = false)
        val panel = read(store)
        assertEquals(listOf(Features, Web, SettingsSearch), panel.items)
        assertFalse(panel.canOpen(conversation = true))
        assertFalse(panel.canOpen(conversation = false))
        assertEquals(saved, store.items)
        assertTrue(read(PanelStore(items = listOf("gone"))).items.isEmpty())
    }

    @Test fun explicitEmptySelectionKeepsTheConversationPaneOnly() {
        val store = PanelStore()
        runBlocking { QuickPanelPreferences(store, this).setItems(emptyList()) }
        assertEquals(emptyList<String>(), store.items)
        val panel = read(store)
        assertFalse(panel.canOpen(conversation = false))
        assertTrue(panel.canOpen(conversation = true))
        assertEquals(QuickPanelDestination.entries, QuickPanelEditor(panel.items).rows)
    }

    @Test fun editingKeepsUncheckedRowsUntilTheNextOpenAndSavesOnlyCheckedIds() {
        var edit = QuickPanelEditor(listOf(Plugins, Engine, Settings))
        assertEquals(listOf(Plugins, Engine, Settings, Web, Remote, SettingsSearch, Features), edit.rows)
        edit = edit.move(Remote, 1).toggle(Engine).toggle(Remote)
        assertEquals(listOf(Plugins, Remote, Engine, Settings, Web, SettingsSearch, Features), edit.rows)
        assertEquals(listOf(Plugins, Remote, Settings), edit.items)
        edit = edit.move(Web, 0).toggle(Web)
        assertEquals(listOf(Web, Plugins, Remote, Settings), edit.items)
        assertEquals(edit, edit.move(Remote, -1))
        assertEquals(edit, edit.move(Plugins, edit.rows.size))
        for (item in edit.items) edit = edit.toggle(item)
        assertTrue(edit.items.isEmpty())
        assertEquals(Web, edit.rows.first())
        assertEquals(QuickPanelDestination.entries, QuickPanelEditor(edit.items).rows)
    }

    @Test fun variableHeightDragUsesNeighbourCentresAndClampsAtEnds() {
        val heights = listOf(80, 64, 120, 64)
        assertEquals(1, quickPanelDragTarget(heights, 1, -39f))
        assertEquals(0, quickPanelDragTarget(heights, 1, -40f))
        assertEquals(1, quickPanelDragTarget(heights, 1, 59f))
        assertEquals(2, quickPanelDragTarget(heights, 1, 60f))
        assertEquals(2, quickPanelDragTarget(heights, 1, 151f))
        assertEquals(3, quickPanelDragTarget(heights, 1, 152f))
        assertEquals(0, quickPanelDragTarget(heights, 3, -1000f))
        assertEquals(3, quickPanelDragTarget(heights, 3, 1000f))
    }

    @Test fun aSlowFirstCommitCannotLoseTheLastTapOrBlockTheOtherKey() {
        val firstWrite = CompletableDeferred<Unit>()
        val swipeWritten = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val store = PanelStore()
        store.beforeItems = {
            if (firstWrite.complete(Unit)) check(release.await(5, TimeUnit.SECONDS))
        }
        store.afterSwipe = { swipeWritten.complete(Unit) }
        runBlocking {
            val prefs = QuickPanelPreferences(store, this)
            try {
                withTimeout(4000) {
                    prefs.setItems(listOf(Engine))
                    firstWrite.await()
                    val last = mutableListOf(SettingsSearch, Plugins, SettingsSearch)
                    prefs.setItems(last)
                    last.clear()
                    prefs.setSwipe(false)
                    swipeWritten.await()
                    val panel = prefs.state.first { !it.swipe && it.items == listOf(SettingsSearch, Plugins) }
                    assertTrue(panel.loaded)
                    assertNull(store.items)
                }
            } finally {
                release.countDown()
            }
        }
        assertEquals(listOf("settingsSearch", "plugins"), store.items)
        assertEquals(false, store.swipe)
        assertEquals(listOf(SettingsSearch, Plugins), read(store).items)
    }

    @Test fun failedStorageKeepsTheChoiceInMemoryAndAllowsLaterWrites() {
        val store = PanelStore(swipe = false)
        store.readFailure = true
        val attempted = CompletableDeferred<Unit>()
        store.beforeItems = { if (attempted.complete(Unit)) error("First commit failed") }
        runBlocking {
            val prefs = QuickPanelPreferences(store, this)
            val initial = prefs.state.first { it.loaded }
            assertFalse(initial.swipe)
            assertEquals(listOf(Plugins, Engine, Settings), initial.items)
            prefs.setItems(listOf(Web))
            withTimeout(4000) { attempted.await() }
            assertEquals(listOf(Web), prefs.state.value.items)
            prefs.setItems(listOf(Features))
        }
        assertEquals(listOf("features"), store.items)
    }

    private fun read(store: PanelStore) = runBlocking {
        QuickPanelPreferences(store, this).state.first { it.loaded }
    }
}

private class PanelStore(
    var items: List<String>? = null,
    var swipe: Boolean? = null,
) : PrefsStore {
    var beforeItems: () -> Unit = {}
    var afterSwipe: () -> Unit = {}
    var readFailure = false

    override fun boolean(key: String): Boolean? {
        check(key == "quick_panel_swipe")
        return swipe
    }

    override fun stringList(key: String): List<String>? {
        check(key == "quick_panel_items" && !readFailure)
        return items
    }

    override fun putBoolean(key: String, value: Boolean): Boolean {
        check(key == "quick_panel_swipe")
        swipe = value
        afterSwipe()
        return true
    }

    override fun putStringList(key: String, value: List<String>): Boolean {
        check(key == "quick_panel_items")
        beforeItems()
        items = value
        return true
    }

    override fun contains(key: String) = false
    override fun keys(): Set<String> = emptySet()
    override fun value(key: String): PrefsValue? = null
    override fun snapshot(): Map<String, PrefsValue> = emptyMap()
    override fun long(key: String): Long? = null
    override fun double(key: String): Double? = null
    override fun string(key: String): String? = null
    override fun putLong(key: String, value: Long) = false
    override fun putDouble(key: String, value: Double) = false
    override fun putString(key: String, value: String) = false
    override fun remove(key: String) = false
    override fun clear() = false
    override fun changes(keys: Set<String>?): Flow<PrefsChange> = emptyFlow()
}
