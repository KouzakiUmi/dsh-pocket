package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.SystemClock
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val LegacyEntry = "io.github.kouzakiumi.dsh_pocket.shortcuts.EntryActivity"
private const val LegacyAction = "io.github.kouzakiumi.dsh_pocket.action."
private val updates = ShellShortcutUpdates()

/** Launch exactly like the app icon. A private trampoline creates a second task on HyperOS. */
fun pictureShortcutEntry(launcher: ComponentName): Intent =
    Intent.makeMainActivity(launcher).addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
    )

/** Patch only the changed fields. The launcher owns the pinned picture, name and position. */
internal fun launcherShortcutUpdate(app: Context, item: ShortcutInfo, target: ComponentName): ShortcutInfo? {
    if (!item.isEnabled || item.isImmutable) return null
    val picture = item.id.startsWith("picture:")
    if (!picture && !item.id.startsWith("shell:") && !item.id.startsWith("chat:")) return null
    val open = if (picture) pictureShortcutEntry(target) else null
    val matches = open == null || item.intents?.singleOrNull()?.let {
        it.filterEquals(open) && it.flags == open.flags && it.extras?.isEmpty != false
    } == true
    if (item.activity == target && matches) return null
    return ShortcutInfo.Builder(app, item.id).setActivity(target).apply {
        if (open != null) setIntent(open)
    }.build()
}

/** Also upgrade existing picture pins when the launcher alias hasn't changed. */
suspend fun <T> withLauncherChange(context: Context, change: ((ComponentName) -> Boolean) -> T): T =
    withContext(Dispatchers.IO) {
        val app = context.applicationContext
        check(app is StandaloneChatHost && app.launcherIcons != null)
        updates.changeLauncher {
            change { target ->
                require(target.packageName == app.packageName)
                val manager = checkNotNull(app.getSystemService(ShortcutManager::class.java))
                val moved = (manager.dynamicShortcuts + manager.pinnedShortcuts).distinctBy { it.id }
                    .mapNotNull { launcherShortcutUpdate(app, it, target) }
                moved.isEmpty() || manager.updateShortcuts(moved)
            }
        }
    }

internal object ShellShortcuts {
    private const val Prefix = "io.github.kouzakiumi.dsh_pocket.shell.shortcut."
    private const val NewChat = Prefix + "NEW_CHAT"
    private const val Voice = Prefix + "VOICE"
    private const val Recent = Prefix + "RECENT"
    private const val Host = Prefix + "HOST"
    private const val Session = Prefix + "SESSION"
    private const val Handoff = Prefix + "HANDOFF"
    private const val Ticket = Prefix + "TICKET"

    private val tickets = ShellShortcutTickets(SystemClock::elapsedRealtime)

    /** On cold start or before login, refresh the actions without replacing any recent conversations. */
    suspend fun prepare(context: Context, strings: L10n): Boolean = update(context, strings, null)

    /** The authoritative list for the current host. An explicit empty list removes all dynamic recents. */
    suspend fun publish(context: Context, strings: L10n, recent: List<ShellRecent>): Boolean =
        update(context, strings, recent)

    private suspend fun update(context: Context, strings: L10n, recent: List<ShellRecent>?): Boolean {
        val app = context.applicationContext
        if (app !is StandaloneChatHost) return false
        val request = updates.reserve(strings, defaultsOnly = recent == null)
        val items = recent.orEmpty().toList()
        return withContext(Dispatchers.IO) {
            try {
                val manager = app.getSystemService(ShortcutManager::class.java) ?: return@withContext false
                currentCoroutineContext().ensureActive()
                updates.applyIfCurrent(request) { labels ->
                    // Resolve the current alias under the same lock as package component changes.
                    val icons = app.launcherIcons
                    val launcher = icons?.entry() ?: ComponentName(app, app.nativeLauncher())
                    val fixed = if (icons == null) 0 else 2 // new_chat and voice_input in pocket_shortcuts.xml
                    if (fixed != 0 && request.defaultsOnly) {
                        manager.removeDynamicShortcuts(listOf("shell:new", "shell:voice"))
                        return@applyIfCurrent true
                    }
                    val count = manager.manifestShortcuts.count { it.activity == launcher }
                    val room = (manager.maxShortcutCountPerActivity - maxOf(count, fixed)).coerceAtLeast(0)
                    val specs = ShellShortcutPolicy.specs(labels, items, room + fixed).drop(fixed)
                    val shortcuts = specs.mapIndexed { rank, spec ->
                        val icon = when (spec.shortcut) {
                            ShellShortcut.NewChat -> R.drawable.ic_shell_shortcut_new_chat
                            ShellShortcut.Voice -> R.drawable.ic_shell_shortcut_voice
                            is ShellShortcut.Recent -> R.drawable.ic_shell_shortcut_recent
                        }
                        ShortcutInfo.Builder(app, spec.id)
                            .setActivity(launcher)
                            .setIntent(entry(app, spec.shortcut))
                            .setIcon(Icon.createWithResource(app, icon))
                            .setShortLabel(spec.shortLabel)
                            .setLongLabel(spec.longLabel)
                            .setRank(rank)
                            .build()
                    }
                    if (request.defaultsOnly) return@applyIfCurrent manager.addDynamicShortcuts(shortcuts)
                    if (shortcuts.isEmpty()) {
                        manager.removeAllDynamicShortcuts()
                        return@applyIfCurrent true
                    }
                    val published = manager.setDynamicShortcuts(shortcuts)
                    if (!published) {
                        // Publishing is rate-limited. Still retire shortcuts from the previous host or sign-in.
                        val stale = manager.dynamicShortcuts.map { it.id }.filter { id ->
                            id.startsWith("chat:") ||
                                (id.startsWith(ShellShortcutPolicy.RecentPrefix) && shortcuts.none { it.id == id })
                        }
                        if (stale.isNotEmpty()) manager.removeDynamicShortcuts(stale)
                    }
                    published
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                // The user can be locked, or the launcher may no longer be available.
                false
            }
        }
    }

    /** This opaque handoff is the only shortcut input the exported launcher may consume. */
    fun take(intent: Intent, launcher: Class<out NativeMainActivity> = NativeMainActivity::class.java): ShellShortcut? {
        if (intent.action != Handoff || intent.component?.className != launcher.name) return null
        val nonce = try {
            intent.getStringExtra(Ticket)?.also { intent.removeExtra(Ticket) }
        } catch (_: RuntimeException) {
            null
        } ?: return null
        val shortcut = tickets.take(nonce) ?: return null
        return shortcut.takeUnless { intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 }
    }

    /** Only the system shortcut manager and the tile receive an intent for this private activity. */
    internal fun entry(context: Context, shortcut: ShellShortcut): Intent =
        Intent(context, ShellShortcutActivity::class.java).apply {
            when (shortcut) {
                ShellShortcut.NewChat -> action = NewChat
                ShellShortcut.Voice -> action = Voice
                is ShellShortcut.Recent -> {
                    action = Recent
                    putExtra(Host, shortcut.host)
                    putExtra(Session, shortcut.sessionId)
                }
            }
        }

    /** Only an exact copy still registered by this app may identify a legacy conversation.
     * Ignore draft IDs and all other requests. ChatHostModel checks live host and membership again. */
    private fun legacy(context: Context, launch: Intent): ShellShortcut? {
        if (launch.data != null || launch.clipData != null || launch.selector != null) return null
        return when (launch.action) {
            LegacyAction + "NEW_CHAT" -> ShellShortcut.NewChat.takeUnless { launch.extras?.isEmpty == false }
            LegacyAction + "VOICE_INPUT" -> ShellShortcut.Voice.takeUnless { launch.extras?.isEmpty == false }
            LegacyAction + "OPEN_CHAT" -> {
                if (launch.extras?.keySet() != setOf("host", "session_id")) return null
                val session = launch.getStringExtra("session_id") ?: return null
                val encoded = launch.getStringExtra("host") ?: return null
                val route = ShellShortcutPolicy.legacyRecent(encoded, session) ?: return null
                val manager = context.getSystemService(ShortcutManager::class.java) ?: return null
                val known = (manager.pinnedShortcuts + manager.dynamicShortcuts).any { shortcut ->
                    val saved = shortcut.intent ?: return@any false
                    shortcut.isEnabled && shortcut.id == "chat:$session" &&
                        saved.component == ComponentName(context.packageName, LegacyEntry) &&
                        saved.action == launch.action && saved.getStringExtra("session_id") == session &&
                        saved.getStringExtra("host") == encoded
                }
                route.takeIf { known }
            }
            else -> null
        }
    }

    internal fun handoff(context: Context, launch: Intent): Intent? {
        if (launch.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        val alias = launch.component == ComponentName(context.packageName, LegacyEntry)
        if (!alias && launch.component != ComponentName(context, ShellShortcutActivity::class.java)) return null
        // Some launches report the resolved private activity instead of its alias.
        val old = alias || launch.action?.startsWith(LegacyAction) == true
        val shortcut = try {
            if (old) legacy(context, launch) else when (launch.action) {
                NewChat -> ShellShortcut.NewChat
                Voice -> ShellShortcut.Voice
                Recent -> ShellShortcutPolicy.validatedRecent(launch.getStringExtra(Host), launch.getStringExtra(Session))
                else -> null
            }
        } catch (_: RuntimeException) {
            null
        }
        if (shortcut == null && !old) return null
        return Intent(context, context.nativeLauncher()).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            // Old picture shortcuts and unrecognized private requests only open the app.
            if (shortcut != null) {
                action = Handoff
                putExtra(Ticket, tickets.issue(shortcut))
            }
        }
    }
}

/** Phone services can only request a host-bound recent chat through the private activity. */
fun nativeChatIntent(context: Context, host: String, sessionId: String): Intent? =
    ShellShortcutPolicy.validatedRecent(host, sessionId)?.let { ShellShortcuts.entry(context, it) }

/** Alarms survive a process switch and may have been scheduled before upgrading. */
fun nativeTimerIntent(context: Context, host: String?, sessionId: String?): Intent? =
    ShellShortcutPolicy.timerRecent(host, sessionId)?.let { ShellShortcuts.entry(context, it) }

/** Non-exported and no-history. Only an app-issued activation can issue a handoff. */
class ShellShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (savedInstanceState != null || application !is StandaloneChatHost) return
            val forward = ShellShortcuts.handoff(this, intent) ?: return
            try {
                startActivity(forward)
            } catch (_: RuntimeException) {
                ShellShortcuts.take(forward, nativeLauncher()) // Revoke a handoff that could not be delivered.
            }
        } finally {
            finish()
        }
    }
}
