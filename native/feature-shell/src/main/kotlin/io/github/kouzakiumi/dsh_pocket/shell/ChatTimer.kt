package io.github.kouzakiumi.dsh_pocket.shell

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.kouzakiumi.dsh_pocket.chat.VisualTimerAlarm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** The timer belongs to the original chat, even when the card scrolls off screen. */
@Composable
internal fun rememberChatTimer(chat: Conversation, host: String?, strings: L10n): ((VisualTimerAlarm) -> Unit)? {
    val context = LocalContext.current
    val app = context.applicationContext as? StandaloneChatHost ?: return null
    var explain by remember(chat) { mutableStateOf(false) }
    if (explain) AlertDialog(onDismissRequest = { explain = false },
        text = { Text(strings.viewTimerAlarmOff) },
        dismissButton = { TextButton(onClick = { explain = false }) { Text(strings.commonCancel) } },
        confirmButton = { TextButton(onClick = {
            explain = false
            runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                .onFailure { Toast.makeText(context, strings.stateLinkOpenFailed, Toast.LENGTH_SHORT).show() }
        }) { Text(strings.viewTimerAlarmSettings) } })
    return remember(chat, host, app) {
        { alarm: VisualTimerAlarm ->
            // Missing OS access does not pause the in-app countdown.
            runCatching {
                app.visualTimer(alarm.id, alarm.at, alarm.channel, alarm.title, alarm.text,
                    alarm.publicText, chat.id, host)
            }
            if (alarm.at != null && context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == false) {
                val prefs = context.getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
                if (prefs.all["flutter.timer_alarm_asked"] != true) {
                    prefs.edit().putBoolean("flutter.timer_alarm_asked", true).apply()
                    explain = true
                }
            }
        }
    }
}
