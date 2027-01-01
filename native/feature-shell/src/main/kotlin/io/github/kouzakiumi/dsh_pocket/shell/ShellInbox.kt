package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.*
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
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.NativeShareIntake
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.settings.isForumLink
import io.github.kouzakiumi.dsh_pocket.settings.marketPluginLinkName
import io.github.kouzakiumi.dsh_pocket.settings.share.isShareLink
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Public page links only identify a page. They never carry credentials, chat IDs or actions. */
@kotlinx.serialization.Serializable
internal enum class ShellPage(val engineNamespace: String? = null, val phone: PhonePage? = null) {
    Settings, Appearance, Theme, Engine, Workspaces, Schedules, Plugins, Media, Channels, Providers, Remote, EngineSettings,
    Agents, Language, ChatTextSize,
    PluginInventory("plugin-inventory"), WebSearch("web"), Subagent("subagent"), AgentLoop("agent-loop"), Shell("shell"),
    Permissions, Presets, Account, Phone(phone = PhonePage.Home), SystemActions(phone = PhonePage.System),
    Rules(phone = PhonePage.Rules), PhoneConfirm(phone = PhonePage.Confirmation),
    PhoneAccess(phone = PhonePage.AlwaysAllow), PhoneDnd(phone = PhonePage.Dnd),
    AndroidShell(phone = PhonePage.Shell), PhoneSkills(phone = PhonePage.Skills),
    PhoneUnlocks(phone = PhonePage.Restrictions), PhoneAdvanced(phone = PhonePage.Advanced),
    PhoneRecords(phone = PhonePage.History), PhoneChecks(phone = PhonePage.SelfCheck),
    PhoneRestore(phone = PhonePage.Restore), PhoneBackground(phone = PhonePage.Guide),
    PhoneAccessibility(phone = PhonePage.AccessibilityGuide),
    Search, Interface, Notifications, Performance, Background, SystemAccess, Privacy, About, Licenses, Voice, VoiceReading,
    Diagnostics, Community, Forum, SharedLinks, Wallpaper, LaunchScreen, Launcher, Personalization, ReplyPrefs;

    val voiceLink: String? get() = when (this) {
        Voice -> "voice"
        VoiceReading -> "voice-reading"
        else -> null
    }
    val availableBeforeLogin get() = phone != null || voiceLink != null
    val communityDestination get() = this == Community || this == Forum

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
                "plugins" -> Plugins
                "plugin-inventory" -> PluginInventory
                "media" -> Media
                "agent-channels" -> Channels
                "agents" -> Agents
                "models" -> Providers
                "remote" -> Remote
                "engine-settings" -> EngineSettings
                "permission", "permission-default", "phone-files" -> Permissions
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
                "interface", "general", "chat-text-size", "slim-mode" -> Interface
                "all-features" -> Search
                "notifications" -> Notifications
                "performance" -> Performance
                "background" -> Background
                "system-permissions" -> SystemAccess
                "privacy" -> Privacy
                "diagnostics" -> Diagnostics
                "forum" -> Forum
                "community" -> Community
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
    class Page(
        val page: ShellPage, val plugin: String? = null, val checkUpdates: Boolean = false,
        // Supplied only by a live settings visit, never parsed from external links or extras.
        val fromSettings: Boolean = false, val focus: String? = null,
    ) : ShellEntry
    // Not a data class. Avoid logging the one-time pairing secret.
    class Pairing(val link: String) : ShellEntry
    class Forum(val link: String) : ShellEntry
    class Share(
        val link: String? = null, val file: Uri? = null, val conversation: Conversation? = null,
        val hostedOnly: Boolean = false, val profileOnly: Boolean = false,
        val replyKey: String? = null,
        val source: DshCarrier? = null,
        val sessionId: String? = null,
    ) : ShellEntry
    class Compose(
        val share: IncomingShare? = null, val voice: Boolean = false,
        val replay: IncomingShareFile? = null,
    ) : ShellEntry
    class Guide(val topic: GuideTopic, val question: String) : ShellEntry
    /** Only the existing safe-mode login can consume this in-memory editor request. */
    class Repair(private val owner: String, val text: String) : ShellEntry {
        fun accepts(identity: String?, managed: Boolean, safe: Boolean) =
            owner == identity && managed && safe
    }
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

internal fun resolveIncomingShare(
    view: Boolean,
    shareMime: Boolean,
    result: IncomingShare?,
    readFailed: Boolean,
): ShellEntry? {
    val effective = result ?: if (readFailed && !view && !shareMime) IncomingShare("", emptyList(), skipped = 1) else null
    val file = effective?.shareCode
    return when {
        file != null -> ShellEntry.Share(file = file)
        view || shareMime -> ShellEntry.Invalid
        effective == null -> null
        effective.files.isEmpty() && effective.images.isEmpty() && effective.skipped == 0 &&
            isShareLink(effective.text) -> ShellEntry.Share(effective.text)
        else -> ShellEntry.Compose(effective)
    }
}

/** Activity ViewModel lifetime only. No Intents, text, URI grants or commands in saved state. */
internal class ShellInbox {
    private val queue = mutableStateListOf<ShellDelivery>()
    val current: ShellDelivery? get() = queue.firstOrNull()
    val awaitingSelection get() = when (current?.entry) {
        ShellEntry.Loading, is ShellEntry.Compose, is ShellEntry.Guide, is ShellEntry.Repair, is ShellEntry.Recent -> true
        else -> false
    }

    fun offer(entry: ShellEntry): ShellDelivery? {
        if (queue.size >= 8) return null
        return ShellDelivery(entry).also { queue.add(it) }
    }

    fun openPage(link: String) {
        val page = ShellPage.parse(link)
        val plugin = marketPluginLinkName(link)
        offer(when {
            page != null -> ShellEntry.Page(page)
            plugin != null -> ShellEntry.Page(ShellPage.Plugins, plugin)
            isComputerPairOffer(link) -> ShellEntry.Pairing(link)
            isForumLink(link) -> ShellEntry.Forum(link)
            isShareLink(link) -> ShellEntry.Share(link)
            else -> ShellEntry.Invalid
        })
    }

    fun receive(app: Context, intent: Intent, scope: CoroutineScope) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val view = intent.action == Intent.ACTION_VIEW
                if (view && intent.data?.scheme != "content") {
                    openPage(intent.dataString.orEmpty())
                    return
                }
                val delivery = offer(ShellEntry.Loading) ?: return
                delivery.reader = scope.launch {
                    var readFailed = false
                    val result = try {
                        NativeShareIntake.read(app, intent)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        readFailed = true
                        null
                    }
                    if (delivery in queue) {
                        val resolved = resolveIncomingShare(
                            view = view,
                            shareMime = intent.type == "application/vnd.dshgo+json",
                            result = result,
                            readFailed = readFailed,
                        )
                        if (resolved == null) queue.remove(delivery) else delivery.entry = resolved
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

    /** A manual engine choice supersedes only the shortcut already waiting for the DSH directory. */
    fun choseAgent() {
        current?.takeIf { it.routed && it.entry is ShellEntry.Recent }?.let(::finish)
    }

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
