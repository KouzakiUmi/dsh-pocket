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
    private val updates = ShellShortcutUpdates()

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
                val launcher = ComponentName(app, app.nativeLauncher())
                val room = manager.maxShortcutCountPerActivity - manager.manifestShortcuts.count { it.activity == launcher }
                if (room <= 0) return@withContext false
                currentCoroutineContext().ensureActive()
                updates.applyIfCurrent(request) { labels ->
                    val shortcuts = ShellShortcutPolicy.specs(labels, items, room).mapIndexed { rank, spec ->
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
                    val published = manager.setDynamicShortcuts(shortcuts)
                    if (!published) {
                        // Publishing is rate-limited. Still retire shortcuts from the previous host or sign-in.
                        val stale = manager.dynamicShortcuts.map { it.id }.filter { id ->
                            id.startsWith(ShellShortcutPolicy.RecentPrefix) && shortcuts.none { it.id == id }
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

    internal fun handoff(context: Context, launch: Intent): Intent? {
        if (launch.component != ComponentName(context, ShellShortcutActivity::class.java) ||
            launch.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        val shortcut = try {
            when (launch.action) {
                NewChat -> ShellShortcut.NewChat
                Voice -> ShellShortcut.Voice
                Recent -> ShellShortcutPolicy.validatedRecent(launch.getStringExtra(Host), launch.getStringExtra(Session))
                else -> null
            }
        } catch (_: RuntimeException) {
            null
        } ?: return null
        return Intent(context, context.nativeLauncher()).apply {
            action = Handoff
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(Ticket, tickets.issue(shortcut))
        }
    }
}

/** Phone services can only request a host-bound recent chat through the private activity. */
fun nativeChatIntent(context: Context, host: String, sessionId: String): Intent? =
    ShellShortcutPolicy.validatedRecent(host, sessionId)?.let { ShellShortcuts.entry(context, it) }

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
