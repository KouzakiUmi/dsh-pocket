package io.github.kouzakiumi.dsh_pocket.shell

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.Closeable

/** Main-thread observer scoped to the connected shell, including while its Activity is stopped. */
internal class ShellNotificationAccessObserver(
    private val app: Context,
    private val hasAlerts: () -> Boolean,
    private val onChange: () -> Unit,
) : BroadcastReceiver(), Runnable, Closeable {
    private var closed = false
    private var scheduled = false
    private val filter = IntentFilter().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
            addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
            addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_GROUP_BLOCK_STATE_CHANGED)
        }
    }
    private val poll = if (register()) null else Handler(Looper.getMainLooper())

    private fun register(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(this, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                app.registerReceiver(this, filter)
            }
            true
        } catch (failure: RuntimeException) {
            Log.w("DshNativeShellNotify", "Could not observe notification settings", failure)
            false
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        // A delayed broadcast can describe an earlier setting. Always re-read the system state.
        if (!closed && hasAlerts() && intent.action?.let(filter::hasAction) == true) onChange()
    }

    // Android 8 has no block-state broadcasts. A main-loop delay does not wake a sleeping device
    // or keep the service running. Remove it as soon as the last request or result retires.
    fun update() {
        val handler = poll ?: return
        val needed = !closed && hasAlerts()
        if (needed == scheduled) return
        scheduled = needed
        if (needed) handler.postDelayed(this, 30_000L) else handler.removeCallbacks(this)
    }

    override fun run() {
        scheduled = false
        if (!closed && hasAlerts()) onChange()
        update()
    }

    override fun close() {
        if (closed) return
        closed = true
        if (poll == null) app.unregisterReceiver(this) else poll.removeCallbacks(this)
    }
}
