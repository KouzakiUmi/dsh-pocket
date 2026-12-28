package io.github.kouzakiumi.dsh_pocket

import android.content.Context
import android.content.IntentSender
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import io.github.kouzakiumi.dsh_pocket.icons.PictureShortcuts
import io.github.kouzakiumi.dsh_pocket.shell.LauncherIconHost
import io.github.kouzakiumi.dsh_pocket.shell.PicturePinResult
import io.github.kouzakiumi.dsh_pocket.shell.pictureShortcutEntry
import io.github.kouzakiumi.dsh_pocket.shell.withLauncherChange

/** Bind the picture under the same alias lock as icon switches. A request is not proof of pinning. */
internal suspend fun pinPictureShortcut(
    app: Context, launcher: LauncherIconHost, label: String, bitmap: Bitmap, onPinned: IntentSender,
): PicturePinResult = withLauncherChange(app) {
    val manager = app.getSystemService(ShortcutManager::class.java)
    if (manager == null || !manager.isRequestPinShortcutSupported) return@withLauncherChange PicturePinResult.Unsupported
    require(bitmap.width == 432 && bitmap.height == 432)
    val name = PictureShortcuts.label(label)
    val target = launcher.entry()
    val info = ShortcutInfo.Builder(app, PictureShortcuts.id(System.currentTimeMillis()))
        .setActivity(target)
        .setIntent(pictureShortcutEntry(target))
        .setShortLabel(name).setLongLabel(name)
        .setIcon(Icon.createWithAdaptiveBitmap(bitmap))
        .build()
    if (manager.requestPinShortcut(info, onPinned)) PicturePinResult.Asked else PicturePinResult.Failed
}
