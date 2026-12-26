package io.github.kouzakiumi.dsh_pocket.theme

import android.content.Context

/**
 * Notification colour shared with the appearance editor. Read it from
 * SharedPreferences (`appearance.notify_color`) whenever the palette changes.
 */
object ThemeAccent {
    private const val PREFS = "FlutterSharedPreferences"
    private const val KEY = "flutter.appearance.notify_color"

    /** 雾蓝, until the app has written one. */
    private const val DEFAULT = 0xFF4B67B4.toInt()

    fun notificationColor(context: Context): Int = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY)) prefs.getLong(KEY, 0L).toInt() else DEFAULT
    }.getOrDefault(DEFAULT)
}
