package io.github.kouzakiumi.dsh_pocket.shell

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.AppearancePrefs
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Quick Settings action. Unlock first, then use the same private route as the launcher. */
open class ShellShortcutTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        if (application !is StandaloneChatHost) return
        listening?.cancel()
        listening = scope.launch {
            val preference = withContext(Dispatchers.IO) {
                try {
                    AppearancePrefs(FlutterSharedPrefsStore(application)).language().wireValue
                } catch (_: RuntimeException) {
                    null
                }
            }
            val locales = resources.configuration.locales
            val strings = L10n.of(L10nLocale.resolve(preference, List(locales.size()) { locales[it].language }))
            val tile = qsTile ?: return@launch
            tile.state = Tile.STATE_INACTIVE
            tile.label = strings.commonNewChat
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = applicationInfo.loadLabel(packageManager)
            }
            tile.updateTile()
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (application !is StandaloneChatHost) return
        if (isLocked) unlockAndRun { launchNewChat() } else launchNewChat()
    }

    private fun launchNewChat() {
        val intent = ShellShortcuts.entry(this, ShellShortcut.NewChat).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT),
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: RuntimeException) {
            // System UI can disconnect while the unlock prompt is open.
        }
    }
}
