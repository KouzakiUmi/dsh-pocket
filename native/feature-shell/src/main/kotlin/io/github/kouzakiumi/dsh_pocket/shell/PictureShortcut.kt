package io.github.kouzakiumi.dsh_pocket.shell

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.ContextCompat
import io.github.kouzakiumi.dsh_pocket.chat.readBoundedPicture
import io.github.kouzakiumi.dsh_pocket.settings.sampledEdgeColor
import java.util.UUID
import kotlin.math.roundToInt

enum class PicturePinResult { Asked, Unsupported, Failed }

interface PictureShortcutHost : LauncherIconHost {
    suspend fun pinPicture(label: String, bitmap: Bitmap, onPinned: IntentSender): PicturePinResult
}

/** A launcher can ignore, decline or confirm. Only its one-shot receipt can confirm the current request. */
internal class PicturePinReceipt(private val app: Context) {
    private var receiver: BroadcastReceiver? = null
    private var pending: PendingIntent? = null

    fun begin(confirmed: () -> Unit): PendingIntent {
        clear()
        val action = app.packageName + ".action.PICTURE_PINNED." + UUID.randomUUID()
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != action || receiver !== this) return
                clear()
                confirmed()
            }
        }
        ContextCompat.registerReceiver(app, listener, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = listener
        val next = checkNotNull(PendingIntent.getBroadcast(app, 0x5049, Intent(action).setPackage(app.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT))
        pending = next
        return next
    }

    fun clear() {
        receiver?.let { app.unregisterReceiver(it) }
        receiver = null
        pending?.cancel()
        pending = null
    }
}

internal class ShortcutPicture(val image: Bitmap, val fill: Int)

internal fun readShortcutPicture(context: Context, uri: Uri): ShortcutPicture? {
    if (uri.scheme != "content") return null
    val image = context.contentResolver.openInputStream(uri)?.use {
        readBoundedPicture(it, 8 * 1024 * 1024, 1600)
    } ?: return null
    val ratio = minOf(1f, 64f / maxOf(image.width, image.height))
    val sample = Bitmap.createScaledBitmap(image, maxOf(1, (image.width * ratio).roundToInt()),
        maxOf(1, (image.height * ratio).roundToInt()), true)
    val fill = try { sampledEdgeColor(sample) ?: Color.WHITE } finally {
        if (image !== sample) sample.recycle()
    }
    return ShortcutPicture(image, fill)
}

/** The visible square in source pixels. Pan and focal point are in fractions of the preview side. */
internal data class PictureCrop(val x: Float, val y: Float, val side: Float) {
    companion object {
        fun centered(width: Int, height: Int) = PictureCrop(width / 2f, height / 2f, minOf(width, height).toFloat())
    }

    fun move(width: Int, height: Int, zoom: Float, dx: Float, dy: Float, fx: Float, fy: Float): PictureCrop {
        val full = minOf(width, height).toFloat()
        val next = (side / zoom).coerceIn(full / 6f, full)
        fun shift(center: Float, extent: Int, delta: Float, focus: Float): Float =
            (center + (focus - .5f) * (side - next) - delta * next).coerceIn(next / 2, extent - next / 2)
        return PictureCrop(shift(x, width, dx, fx), shift(y, height, dy, fy), next)
    }

    fun destination(width: Int, height: Int, size: Float, adaptive: Boolean): RectF {
        // An adaptive foreground extends a quarter of the visible crop beyond each edge (108 vs 72 dp).
        // Keep fractional pixel precision until the final canvas coordinates.
        val scale = size.toDouble() / (if (adaptive) 1.5 * side else side.toDouble())
        fun edge(relative: Float) = (size / 2.0 + relative * scale).toFloat()
        return RectF(edge(-x), edge(-y), edge(width - x), edge(height - y))
    }

    fun draw(canvas: Canvas, picture: ShortcutPicture, size: Float, adaptive: Boolean) {
        val image = picture.image
        canvas.drawColor(picture.fill)
        canvas.drawBitmap(image, null, destination(image.width, image.height, size, adaptive),
            Paint(Paint.FILTER_BITMAP_FLAG))
    }

    fun adaptiveBitmap(picture: ShortcutPicture): Bitmap =
        Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), picture, 432f, true) }
}
