package io.github.kouzakiumi.dsh_pocket.shell

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSwitchRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.ChatNotificationPolicy
import kotlinx.coroutines.*

internal enum class BlockedAlerts(val channel: String?) {
    App(null), Attention(ChatNotificationPolicy.CHANNEL_ATTENTION),
    Failure(ChatNotificationPolicy.CHANNEL_FAILED), Done(ChatNotificationPolicy.CHANNEL_DONE);

    fun notice(s: L10n) = when (this) {
        App -> s.pluginsSystemNotificationsOff to s.pluginsBackgroundNoAlerts
        Attention -> s.pluginsApprovalNotificationsOff to s.pluginsBackgroundNoApprovalAlerts
        Failure -> s.pluginsFailedNotificationsOff to s.pluginsBackgroundNoFailedAlerts
        Done -> s.pluginsDoneNotificationsOff to s.pluginsBackgroundNoDoneAlerts
    }
}

/** App block first, then user action required, failures, and completion. Missing channels
 *  have not been created yet. Never create them as a side effect of rendering the settings hub. */
internal fun blockedAlerts(context: Context): BlockedAlerts? = runCatching {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return@runCatching null
    BlockedAlerts.entries.firstOrNull { gate ->
        if (gate.channel == null) !manager.appAlertsEnabled(context)
        else manager.getNotificationChannel(gate.channel)?.let { !manager.alertChannelEnabled(it) } == true
    }
}.getOrNull()

internal fun alertSettingsIntent(pkg: String, channel: String?): Intent =
    (if (channel != null) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_CHANNEL_ID, channel) else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS))
        .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)

internal class LiveAlertSettings(private val raw: Map<String, Any?>?) {
    private val focus = raw?.get("focusNeedsEnable") == true
    private val muted = raw?.get("channelBlocked") == true
    val supported = raw?.get("supported") != false || focus

    fun notice(s: L10n): Pair<String, String>? = when {
        !supported || raw == null -> null
        muted -> s.liveChannelBlockedTitle to s.liveChannelBlockedText
        focus -> s.liveFocusBlockedTitle to s.liveFocusBlockedText
        raw["allowed"] == false -> s.liveBlockedTitle to when (raw["vendor"]) {
            "xiaomi" -> s.liveBlockedTextXiaomi
            "oppo" -> s.liveBlockedTextOppo
            "honor" -> s.liveBlockedTextHonor
            "samsung" -> s.liveBlockedTextSamsung
            else -> s.liveBlockedText
        }
        else -> null
    }

    fun diagnostic(s: L10n): String? {
        val info = raw ?: return null
        val sdk = info["sdk"] as? Number
        if (info["readFailed"] == true || info["native"] == false ||
            ((info["backend"] == null || info["backend"] == "none") &&
                info["supported"] != true && !muted && !focus && sdk == null)
        ) return null
        val backend = when (info["backend"]) {
            "android16+xiaomi_focus" -> s.liveDiagBackendBoth
            "android16" -> s.liveDiagBackendAndroid16
            "xiaomi_focus" -> s.liveDiagBackendFocus
            else -> when {
                focus -> s.liveDiagBackendFocus
                info["canPromote"] == true -> s.liveDiagBackendAndroid16
                else -> s.liveDiagBackendNone
            }
        }
        val state = when {
            muted -> s.liveDiagChannelMuted
            focus -> s.liveDiagFocusOff
            info["allowed"] == true -> s.liveDiagAllowed
            supported -> s.liveDiagPermissionOff
            else -> null
        }
        return listOfNotNull(backend, state, sdk?.let { "API $it" }).joinToString(" · ")
    }
}

@Composable
internal fun NotificationSettings(
    s: L10n, model: ShellModel, prefs: ShellNotificationPrefs, saving: Boolean, launch: (Intent) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val device = model.device
    var blocked by remember { mutableStateOf<BlockedAlerts?>(null) }
    var live by remember(device) { mutableStateOf(LiveAlertSettings(null)) }
    LifecycleResumeEffect(context, device) {
        val probe = scope.launch {
            blocked = withContext(Dispatchers.IO) { blockedAlerts(context) }
            live = withContext(Dispatchers.IO) { LiveAlertSettings(runCatching { device?.liveStatus() }.getOrNull()) }
        }
        onPauseOrDispose { probe.cancel() }
    }
    fun current() = model.configuration.value?.getOrNull()?.takeUnless { model.saving.value }
    NotificationSettingsRows(s, prefs, saving, blocked, live.takeIf { device != null }, change = { key, value ->
        val active = current()
        if (active != null && (key == SwitchKey.Alerts || active.options.alerts.enabled)) {
            model.change { set(key, value) }
        }
    }, open = { channel -> launch(alertSettingsIntent(context.packageName, channel)) },
        openLive = { if (device != null) launch(device.liveSettings()) },
        send = {
            val active = current()
            if (active != null && active.options.alerts.enabled) {
                val posted = model.sessionPublisher?.postTest(s, active.options.alerts, active.accent.seed.toArgb()) == true
                blocked = blockedAlerts(context)
                val message = if (posted) s.pluginsTestNotificationSent else s.pluginsTestNotificationBlocked
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        },
    )
}

@Composable
internal fun NotificationSettingsRows(
    s: L10n, prefs: ShellNotificationPrefs, saving: Boolean, blocked: BlockedAlerts?, live: LiveAlertSettings?,
    change: (SwitchKey, Boolean) -> Unit, open: (String?) -> Unit, openLive: () -> Unit, send: () -> Unit,
) {
    @Composable fun toggle(key: SwitchKey, title: String, hint: String, value: Boolean, supported: Boolean = true) {
        val enabled = !saving && supported && (key == SwitchKey.Alerts || prefs.enabled)
        DshSettingsSwitchRow(title, value, { if (enabled) change(key, it) },
            settingFocus(key.name).testTag("switch-${key.name}"), subtitle = hint, enabled = enabled)
    }
    @Composable fun warning(tag: String, notice: Pair<String, String>, action: () -> Unit) {
        DshSettingsSection(title = notice.first) {
            DshSettingsRow(s.pluginsTurnOn, Modifier.testTag(tag), subtitle = notice.second, onClick = action)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(s.pluginsNotificationsDescription, Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (prefs.enabled && blocked != null) warning("notify-blocked", blocked.notice(s)) { open(blocked.channel) }
        DshSettingsSection {
            toggle(SwitchKey.Alerts, s.pluginsAllowNotifications, s.pluginsNotificationsAndBanners, prefs.enabled)
        }
        DshSettingsSection(title = s.pluginsAlerts, footer = s.pluginsRemoteAlertsRequirement) {
            toggle(SwitchKey.Completed, s.pluginsTurnComplete, s.pluginsReplyPreview, prefs.done)
            toggle(SwitchKey.Failed, s.pluginsErrorOrStopped, s.pluginsErrorOrStoppedDescription, prefs.failed)
            toggle(SwitchKey.Approval, s.commonWaitingApproval, s.pluginsApprovalDescription, prefs.approval)
            toggle(SwitchKey.Question, s.pluginsQuestions, s.pluginsQuestionsDescription, prefs.question)
        }
        if (live != null) {
            if (prefs.liveEnabled) live.notice(s)?.let { warning("live-blocked", it, openLive) }
            DshSettingsSection(title = s.liveSettingsTitle,
                footer = listOfNotNull(s.liveSettingsFooter, live.diagnostic(s)).joinToString("\n")) {
                toggle(SwitchKey.Live, s.liveSettingsSwitch,
                    if (live.supported) s.liveSettingsSubtitle else s.liveUnsupported,
                    prefs.live && live.supported, live.supported)
            }
        }
        DshSettingsSection(title = s.pluginsSystemSettings, footer = s.pluginsLockScreenPrivacy) {
            DshSettingsRow(s.pluginsSoundBannerLockScreen, settingFocus("pluginsSystemSettings").testTag("notify-system"),
                subtitle = s.pluginsEnableFloatingNotifications, onClick = { open(null) })
            DshSettingsRow(s.pluginsSendTestNotification, Modifier.testTag("notify-test"),
                subtitle = s.pluginsSendTestNotificationSubtitle, enabled = prefs.enabled && !saving,
                onClick = { if (prefs.enabled && !saving) send() })
        }
    }
}
