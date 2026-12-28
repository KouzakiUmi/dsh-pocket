package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.service.quicksettings.TileService
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowTileService

class ShellShortcutTestApplication : Application(), StandaloneChatHost

// Robolectric 4.15.1's ShadowTileService does not extend ShadowService. Intercept
// only the platform teardown call that would cast one to the other on API 27.
@Implements(TileService::class)
class TileLifecycleShadow : ShadowTileService() {
    var destroyed = false
        private set

    @Implementation
    protected fun onDestroy() { destroyed = true }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = ShellShortcutTestApplication::class)
class ShellShortcutsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val strings = L10n.forTag("en")
    private val launcher = ComponentName(app, NativeMainActivity::class.java)
    private val privateEntry = ComponentName(app, ShellShortcutActivity::class.java)

    private val night = ComponentName(app.packageName, "io.github.kouzakiumi.dsh_pocket.LauncherNight")
    private val oldPicture = Intent("io.github.kouzakiumi.dsh_pocket.action.OPEN_APP")
        .setComponent(ComponentName(app.packageName, "io.github.kouzakiumi.dsh_pocket.shortcuts.EntryActivity"))

    @Test fun picturePinUsesTheSameSingleLaunchAsTheAppIconWithoutAnActionOrAttachment() {
        val intent = pictureShortcutEntry(night)
        assertEquals(night, intent.component)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(setOf(Intent.CATEGORY_LAUNCHER), intent.categories)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED, intent.flags)
        assertNull(intent.extras)
        assertNull(intent.data)
        assertNull(ShellShortcuts.handoff(app, intent))
        assertNull(ShellShortcuts.take(intent))
        val forward = checkNotNull(ShellShortcuts.handoff(app, oldPicture))
        assertEquals(launcher, forward.component)
        assertNull(forward.extras)
        assertNull(ShellShortcuts.take(forward))
        assertNull(readShortcutPicture(app, android.net.Uri.parse("file:///private")))
    }

    @Test fun upgradeRewritesAnExistingPinOnceEvenOnTheSameAliasAndFollowsLaterIconChanges() {
        val pin = ShortcutInfo.Builder(app, "picture:123").setActivity(night)
            .setShortLabel("Custom").setIntent(oldPicture).build()
        val update = checkNotNull(launcherShortcutUpdate(app, pin, night))
        assertEquals(pin.id, update.id)
        assertEquals(night, update.activity)
        assertNull(update.shortLabel)
        assertTrue(pictureShortcutEntry(night).filterEquals(update.intent))
        assertNull(launcherShortcutUpdate(app, update, night))
        val ink = ComponentName(app.packageName, "io.github.kouzakiumi.dsh_pocket.LauncherInk")
        val next = checkNotNull(launcherShortcutUpdate(app, update, ink))
        assertEquals(ink, next.activity)
        assertEquals(ink, next.intent?.component)
        assertNull(launcherShortcutUpdate(app, next, ink))
    }

    @Test fun changingIconsLeavesPrivateConversationIntentsAndUnrelatedPinsAlone() {
        for (id in listOf("chat:known", "shell:recent:abc")) {
            val chat = ShortcutInfo.Builder(app, id).setActivity(launcher)
                .setIntent(ShellShortcuts.entry(app, ShellShortcut.Recent("remote.office", "known"))).build()
            val patch = checkNotNull(launcherShortcutUpdate(app, chat, night))
            assertEquals(night, patch.activity)
            assertNull(patch.intent)
            assertNull(launcherShortcutUpdate(app, chat, launcher))
        }
        val other = ShortcutInfo.Builder(app, "foreign").setActivity(launcher).setIntent(oldPicture).build()
        assertNull(launcherShortcutUpdate(app, other, night))
    }

    @Test fun theAdaptiveLayerExtendsTheSameCropAroundTheMaskedPreview() {
        val crop = PictureCrop.centered(600, 300)
        assertEquals(android.graphics.RectF(-108f, 0f, 324f, 216f), crop.destination(600, 300, 216f, false))
        assertEquals(android.graphics.RectF(-72f, 72f, 504f, 360f), crop.destination(600, 300, 432f, true))
        val focused = crop.move(600, 300, 2f, 0f, 0f, .75f, .5f)
        assertEquals(PictureCrop(337.5f, 150f, 150f), focused)
        val edge = focused.move(600, 300, 10f, -100f, 100f, .5f, .5f)
        assertEquals(PictureCrop(575f, 25f, 50f), edge)
        assertEquals(PictureCrop(450f, 150f, 300f), edge.move(600, 300, .01f, 0f, 0f, .5f, .5f))
    }

    @Test fun replacingOrClosingAPictureRequestInvalidatesEarlierLauncherReceipts() {
        val pin = PicturePinReceipt(app)
        val received = mutableListOf<Int>()
        val old = pin.begin { received += 1 }
        val current = pin.begin { received += 2 }
        runCatching { old.send() }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(received.isEmpty())
        current.send()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(2), received)
        val closed = pin.begin { received += 3 }
        pin.clear()
        runCatching { closed.send() }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(2), received)
    }

    @Test fun theLauncherOnlyPublishesPrivateIntentsAndColdStartKeepsRecentsUntilExplicitLogout() = runBlocking {
        val manager = checkNotNull(app.getSystemService(ShortcutManager::class.java))
        val first = ShellRecent("local.local", "chat", "One")
        assertTrue(ShellShortcuts.publish(app, strings, listOf(first, first.copy(host = "remote.office"))))
        val initial = manager.dynamicShortcuts.sortedBy { it.rank }
        assertEquals(4, initial.size)
        assertNotEquals(initial[2].id, initial[3].id)
        assertEquals(
            listOf(
                ShellShortcut.NewChat, ShellShortcut.Voice, ShellShortcut.Recent(first.host, first.sessionId),
                ShellShortcut.Recent("remote.office", first.sessionId),
            ),
            initial.map { info ->
                assertEquals(launcher, info.activity)
                val launch = checkNotNull(info.intent)
                assertEquals(privateEntry, launch.component)
                assertNull(ShellShortcuts.take(launch))
                ShellShortcuts.take(checkNotNull(ShellShortcuts.handoff(app, launch)))
            },
        )
        val updated = L10n.forTag("ja")
        assertTrue(ShellShortcuts.prepare(app, updated))
        assertEquals(initial.map { it.id }.toSet(), manager.dynamicShortcuts.map { it.id }.toSet())
        assertEquals(updated.commonNewChat, manager.dynamicShortcuts.single { it.rank == 0 }.shortLabel)
        assertTrue(ShellShortcuts.publish(app, updated, emptyList()))
        assertEquals(initial.take(2).map { it.id }.toSet(), manager.dynamicShortcuts.map { it.id }.toSet())
    }

    @Test
    @Config(application = Application::class)
    fun aPreviewCannotReplaceTheProductionApplicationsShortcuts() = runBlocking {
        assertFalse(ShellShortcuts.prepare(app, strings))
        assertFalse(ShellShortcuts.publish(app, strings, emptyList()))
    }

    @Test fun externalActionsMissingKeysAndHistoryCannotCreateOrReplayARequest() {
        val route = ShellShortcuts.entry(app, ShellShortcut.Voice)
        assertNull(ShellShortcuts.handoff(app, Intent(route).setComponent(launcher)))
        assertNull(ShellShortcuts.handoff(app, Intent(route).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertNull(ShellShortcuts.handoff(app, ShellShortcuts.entry(app, ShellShortcut.Recent("", "chat"))))
        val forward = checkNotNull(ShellShortcuts.handoff(app, route))
        val key = checkNotNull(forward.extras).keySet().single()
        assertNull(ShellShortcuts.take(Intent(forward).putExtra(key, "made-up-ticket")))
        assertNull(ShellShortcuts.take(Intent(forward).putExtra(key, 123)))
        val copy = Intent(forward)
        assertNull(ShellShortcuts.take(forward.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertNull(ShellShortcuts.take(copy))
    }

    @Test fun legacyAliasRequiresARegisteredConversationAndNeverForwardsDrafts() {
        val alias = ComponentName(app.packageName, "io.github.kouzakiumi.dsh_pocket.shortcuts.EntryActivity")
        val old = Intent("io.github.kouzakiumi.dsh_pocket.action.OPEN_CHAT").setComponent(alias)
            .putExtra("host", """{"kind":"local","id":"local"}""").putExtra("session_id", "known")
        fun forward(launch: Intent) = checkNotNull(ShellShortcuts.handoff(app, launch))
        val voice = Intent("io.github.kouzakiumi.dsh_pocket.action.VOICE_INPUT").setComponent(alias)
        assertEquals(ShellShortcut.Voice, ShellShortcuts.take(forward(voice)))
        assertNull(forward(Intent(voice).putExtra("command", "unexpected")).extras)
        assertNull(forward(old).extras)
        assertNull(ShellShortcuts.handoff(app, Intent(old).setComponent(launcher)))
        val manager = checkNotNull(app.getSystemService(ShortcutManager::class.java))
        val pin = ShortcutInfo.Builder(app, "chat:known").setActivity(launcher)
            .setShortLabel("Known").setIntent(old).build()
        assertTrue(manager.setDynamicShortcuts(listOf(pin)))
        val issued = forward(old)
        val copy = Intent(issued)
        assertEquals(ShellShortcut.Recent("local:local", "known"), ShellShortcuts.take(issued))
        assertNull(ShellShortcuts.take(copy))
        assertNull(forward(Intent(old).putExtra("host", """{"kind":"ssh","id":"other"}""")).extras)
        assertNull(forward(Intent(old).putExtra("io.github.kouzakiumi.dsh_pocket.entry.DRAFT", "draft")).extras)
        assertNull(forward(Intent(old).setAction("io.github.kouzakiumi.dsh_pocket.action.OPEN_APP")).extras)
    }

    @Test fun aForwardContainsOnlyTheTokenAndCallerFieldsCannotChangeItsDestination() {
        val target = ShellShortcut.Recent("remote.office", "session-1")
        val launch = ShellShortcuts.entry(app, target)
        val forward = checkNotNull(ShellShortcuts.handoff(app, launch))
        assertEquals(launcher, forward.component)
        assertEquals(1, checkNotNull(forward.extras).size())
        val replay = Intent(forward)
        forward.putExtras(checkNotNull(ShellShortcuts.entry(app, ShellShortcut.Recent("fake", "session-2")).extras))
        assertEquals(target, ShellShortcuts.take(forward))
        assertNull(ShellShortcuts.take(replay))
        assertNull(ShellShortcuts.take(launch.setComponent(launcher)))
    }

    @Test
    @Config(sdk = [27], shadows = [TileLifecycleShadow::class])
    fun quickSettingsUnlocksAndForwardsOnlyNewChatThroughThePrivateActivityOnAndroidO() {
        val controller = Robolectric.buildService(ShellShortcutTileService::class.java).create()
        val service = controller.get()
        shadowOf(service).setLocked(true)
        service.onClick()
        assertFalse(service.isLocked)
        val launch = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(privateEntry, launch.component)
        val entry = Robolectric.buildActivity(ShellShortcutActivity::class.java, launch).create()
        assertTrue(entry.get().isFinishing)
        val forward = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(launcher, forward.component)
        assertEquals(ShellShortcut.NewChat, ShellShortcuts.take(forward))
        entry.destroy()
        controller.destroy()
        assertTrue(Shadow.extract<TileLifecycleShadow>(service).destroyed)
    }
}
