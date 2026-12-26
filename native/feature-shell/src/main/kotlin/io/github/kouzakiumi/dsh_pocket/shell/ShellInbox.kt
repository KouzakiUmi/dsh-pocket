package io.github.kouzakiumi.dsh_pocket.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.computer.isComputerPairOffer
import io.github.kouzakiumi.dsh_pocket.phoneui.PhonePage
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShare
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.NativeShareIntake
import io.github.kouzakiumi.dsh_pocket.settings.isForumLink
import io.github.kouzakiumi.dsh_pocket.settings.share.isShareLink
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Public page links only identify a page. They never carry credentials, chat IDs or actions. */
@kotlinx.serialization.Serializable
internal enum class ShellPage(val engineNamespace: String? = null, val phone: PhonePage? = null) {
    Settings, Appearance, Theme, Engine, Workspaces, Schedules, Plugins, Channels, Providers, Remote, EngineSettings,
    WebSearch("web"), Subagent("subagent"), AgentLoop("agent-loop"), Shell("shell"),
    Permissions, Presets, Account, Phone(phone = PhonePage.Home), SystemActions(phone = PhonePage.System),
    Rules(phone = PhonePage.Rules), PhoneConfirm(phone = PhonePage.Confirmation),
    PhoneAccess(phone = PhonePage.AlwaysAllow), PhoneDnd(phone = PhonePage.Dnd),
    AndroidShell(phone = PhonePage.Shell), PhoneSkills(phone = PhonePage.Skills),
    PhoneUnlocks(phone = PhonePage.Restrictions), PhoneAdvanced(phone = PhonePage.Advanced),
    PhoneRecords(phone = PhonePage.History), PhoneChecks(phone = PhonePage.SelfCheck),
    PhoneRestore(phone = PhonePage.Restore), PhoneBackground(phone = PhonePage.Guide),
    PhoneAccessibility(phone = PhonePage.AccessibilityGuide),
    Search, Interface, Notifications, Performance, Background, SystemAccess, Privacy, About, Licenses, Voice, VoiceReading,
    Diagnostics, Forum, SharedLinks, Wallpaper, LaunchScreen, Launcher, Personalization, ReplyPrefs;

    val voiceLink: String? get() = when (this) {
        Voice -> "voice"
        VoiceReading -> "voice-reading"
        else -> null
    }
    val availableBeforeLogin get() = phone != null || voiceLink != null

    companion object {
        fun parse(link: String): ShellPage? {
            if (link.length > 1024) return null
            val uri = runCatching { URI(link) }.getOrNull() ?: return null
            if (!uri.scheme.equals("dshgo", true) || !uri.rawAuthority.equals("open", true) ||
                uri.rawQuery != null || uri.rawFragment != null
            ) return null
            val page = uri.rawPath?.removePrefix("/")?.removeSuffix("/") ?: return null
            return when (page) {
                "settings" -> Settings
                "appearance", "ui-font", "mono-font" -> Appearance
                "dark-mode" -> Theme
                "engine" -> Engine
                "workspaces" -> Workspaces
                "schedules" -> Schedules
                "plugins", "plugin-inventory" -> Plugins
                "agent-channels" -> Channels
                "models" -> Providers
                "remote" -> Remote
                "engine-settings" -> EngineSettings
                "permission" -> Permissions
                "agent-presets" -> Presets
                "account" -> Account
                "personalization" -> Personalization
                "reply-prefs" -> ReplyPrefs
                "voice" -> Voice
                "voice-reading" -> VoiceReading
                "phone-auto-collapse", "phone-edge-glow", "phone-system-island", "phone-return" -> PhoneAdvanced
                "web-search" -> WebSearch
                "subagent-settings" -> Subagent
                "agent-loop" -> AgentLoop
                "shell-settings" -> Shell
                "interface" -> Interface
                "notifications" -> Notifications
                "performance" -> Performance
                "background" -> Background
                "system-permissions" -> SystemAccess
                "privacy" -> Privacy
                "diagnostics" -> Diagnostics
                "forum" -> Forum
                "shared-links" -> SharedLinks
                "wallpaper" -> Wallpaper
                "launch-screen" -> LaunchScreen
                "app-icon" -> Launcher
                "about" -> About
                "licenses" -> Licenses
                else -> entries.firstOrNull { it.phone?.link == page }
            }
        }
    }
}

internal sealed interface ShellEntry {
    data object Loading : ShellEntry
    data object Invalid : ShellEntry
    data object Resume : ShellEntry
    data object RelaySwitch : ShellEntry
    class Page(val page: ShellPage) : ShellEntry
    // Not a data class. Avoid logging the one-time pairing secret.
    class Pairing(val link: String) : ShellEntry
    class Forum(val link: String) : ShellEntry
    class Share(val link: String? = null, val file: Uri? = null, val conversation: Conversation? = null) : ShellEntry
    class Compose(val share: IncomingShare? = null, val voice: Boolean = false) : ShellEntry
    class Recent(val host: String, val sessionId: String) : ShellEntry
}

/** Identity, not payload equality, fences a callback from an earlier, identical share. */
internal class ShellDelivery(initial: ShellEntry) {
    var entry by mutableStateOf(initial)
    var routed by mutableStateOf(false)
    var reader: Job? = null
    var owner: String? = null
    var creating by mutableStateOf(false)
    var createdId by mutableStateOf<String?>(null)
    var failure by mutableStateOf(false)
}

/** Activity ViewModel lifetime only. No Intents, text, URI grants or commands in saved state. */
internal class ShellInbox {
    private val queue = mutableStateListOf<ShellDelivery>()
    val current: ShellDelivery? get() = queue.firstOrNull()
    val awaitingSelection get() = when (current?.entry) {
        ShellEntry.Loading, is ShellEntry.Compose, is ShellEntry.Recent -> true
        else -> false
    }

    fun offer(entry: ShellEntry): ShellDelivery? {
        if (queue.size >= 8) return null
        return ShellDelivery(entry).also { queue.add(it) }
    }

    fun openPage(link: String) {
        val page = ShellPage.parse(link)
        offer(when {
            page != null -> ShellEntry.Page(page)
            isComputerPairOffer(link) -> ShellEntry.Pairing(link)
            isForumLink(link) -> ShellEntry.Forum(link)
            isShareLink(link) -> ShellEntry.Share(link)
            else -> ShellEntry.Invalid
        })
    }

    fun receive(app: Context, intent: Intent, scope: CoroutineScope) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                if (uri?.scheme == "content") {
                    if (shareFile(uri, intent)) offer(ShellEntry.Share(file = Uri.parse(uri.toString())))
                    else offer(ShellEntry.Invalid)
                } else openPage(intent.dataString.orEmpty())
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                if (intent.action == Intent.ACTION_SEND && intent.type == "application/vnd.dshgo+json") {
                    @Suppress("DEPRECATION")
                    val file = runCatching { intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull()
                    if (file != null && shareFile(file, intent)) offer(ShellEntry.Share(file = Uri.parse(file.toString())))
                    else offer(ShellEntry.Invalid)
                    return
                }
                val delivery = offer(ShellEntry.Loading) ?: return
                delivery.reader = scope.launch {
                    val result = try {
                        NativeShareIntake.read(app, intent)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (delivery in queue) {
                        if (result == null) queue.remove(delivery)
                        else delivery.entry = if (result.files.isEmpty() && result.images.isEmpty() && result.skipped == 0 &&
                            isShareLink(result.text)) ShellEntry.Share(result.text) else ShellEntry.Compose(result)
                    }
                }
            }
            ShellNotificationPublisherPolicy.RESUME_ACTION -> offer(ShellEntry.Resume)
            else -> when (val shortcut = ShellShortcuts.take(intent, app.nativeLauncher())) {
                ShellShortcut.NewChat -> offer(ShellEntry.Compose())
                ShellShortcut.Voice -> offer(ShellEntry.Compose(voice = true))
                is ShellShortcut.Recent -> offer(ShellEntry.Recent(shortcut.host, shortcut.sessionId))
                null -> Unit
            }
        }
    }

    // No provider lookup here. The dedicated reader rechecks the provider and grant on explicit open.
    private fun shareFile(uri: Uri, intent: Intent) = uri.scheme == "content" &&
        intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 && uri.toString().length <= 8192 &&
        (intent.type == "application/vnd.dshgo+json" || uri.lastPathSegment?.endsWith(".dshgo", true) == true)

    fun finish(delivery: ShellDelivery): Boolean {
        if (current !== delivery) return false
        queue.removeAt(0)
        delivery.reader?.cancel()
        return true
    }

    fun clear() {
        queue.forEach { it.reader?.cancel() }
        queue.clear()
    }
}
