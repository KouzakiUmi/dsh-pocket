package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.math.max

internal class MediaLimit(val picture: Boolean) : IOException()

internal fun wallpaperFormat(bytes: ByteArray): String? {
    val head = bytes.toString(Charsets.ISO_8859_1)
    return when {
        head.startsWith("\u0089PNG\r\n\u001a\n") -> "png"
        head.startsWith("\u00ff\u00d8\u00ff") -> "jpg"
        head.startsWith("GIF87a") || head.startsWith("GIF89a") -> "gif"
        head.startsWith("RIFF") && head.startsWith("WEBP", 8) -> "webp"
        head.startsWith("ftyp", 4) -> "mp4"
        head.startsWith("\u001aE\u00df\u00a3") -> "webm"
        else -> null
    }
}

/** Private files only. A picked document is streamed into a new copy, never retained as a URI. */
internal class WallpaperFiles(context: Context, val slot: MediaSlot) {
    private val app = context.applicationContext ?: context
    val prefs = FlutterSharedPrefsStore(app)
    private val directory get() = File(app.filesDir.canonicalFile, slot.folder)
    private var pending: WallpaperMedia? = null

    fun load() = prefs.string(slot.key)?.let { decodeWallpaper(directory, slot, it) }

    @Synchronized
    fun stage(uri: Uri, previous: WallpaperMedia?, job: Job): WallpaperMedia {
        require(uri.scheme == "content")
        val folder = directory
        check(folder.canonicalFile == folder && (folder.isDirectory || folder.mkdirs()))
        val temp = File.createTempFile("custom-", ".incoming", folder)
        val created = mutableListOf(temp)
        try {
            job.ensureActive()
            val header = ByteArray(32)
            var total = 0
            requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        job.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (total + n > CLIP_LIMIT) throw MediaLimit(false)
                        if (total < header.size) buffer.copyInto(header, total, 0, minOf(n, header.size - total))
                        out.write(buffer, 0, n)
                        total += n
                    }
                }
            }
            val type = wallpaperFormat(header) ?: throw UnsupportedOperationException()
            val video = type == "mp4" || type == "webm"
            if (!video && total > slot.pictureLimit) throw MediaLimit(true)
            val copy = File(folder, temp.nameWithoutExtension + "." + type)
            check(!copy.exists() && temp.renameTo(copy))
            created += copy
            val media = if (video) {
                val poster = File(folder, copy.nameWithoutExtension + "-poster.png")
                check(poster.createNewFile())
                created += poster
                inspectVideo(slot, copy, poster)
            } else inspectPicture(slot, copy, type, header)
            job.ensureActive()
            val next = when {
                previous == null -> media
                !media.launch -> media.copy(blur = previous.blur, lighten = previous.lighten,
                    dim = previous.dim, guard = previous.guard, play = previous.play)
                video -> media.copy(center = previous.center, backdrop = previous.backdrop, sound = previous.sound)
                else -> media.copy(backdrop = previous.backdrop)
            }
            discard()
            pending = next
            created.clear()
            return next
        } finally {
            created.forEach { it.delete() }
        }
    }

    @Synchronized
    fun discard() {
        pending?.files?.forEach { it.delete() }
        pending = null
    }

    @Synchronized
    fun save(previous: WallpaperMedia?, next: WallpaperMedia?) {
        check(next == null || next.slot == slot)
        val raw = next?.encode()
        // SharedPreferences can update its memory even when the disk commit fails. Keep both copies then.
        pending = null
        check(if (raw == null) prefs.remove(slot.key) else prefs.putString(slot.key, raw))
        previous?.files?.filterNot { it in next?.files.orEmpty() }?.forEach { it.delete() }
    }
}

private fun inspectPicture(slot: MediaSlot, file: File, type: String, header: ByteArray): WallpaperMedia {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    BitmapFactory.decodeFile(file.path, options)
    val w = options.outWidth
    val h = options.outHeight
    require(w in 1..16384 && h in 1..16384)
    options.inJustDecodeBounds = false
    while (max(w, h) / options.inSampleSize > 96) options.inSampleSize *= 2
    val sample = requireNotNull(BitmapFactory.decodeFile(file.path, options))
    val edge = try { sampledEdgeColor(sample) } finally { sample.recycle() }
    val rotated = type == "jpg" &&
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) in 5..8
    val animated = type == "gif" || (type == "webp" && header[20].toInt() and 2 != 0 &&
        header.toString(Charsets.ISO_8859_1).startsWith("VP8X", 12))
    return WallpaperMedia(slot, file, if (rotated) h else w, if (rotated) w else h,
        edge, animated, center = slot == MediaSlot.Launch && edge == null,
        backdrop = if (edge == null) "auto" else "edge")
}

private fun inspectVideo(slot: MediaSlot, file: File, poster: File): WallpaperMedia {
    val reader = MediaMetadataRetriever()
    try {
        file.inputStream().use { reader.setDataSource(it.fd) }
        fun field(key: Int) = reader.extractMetadata(key)
        require(field(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
        val duration = requireNotNull(field(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull())
        val w = requireNotNull(field(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull())
        val h = requireNotNull(field(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull())
        require(duration > 0 && w in 1..16384 && h in 1..16384)
        val angle = field(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val rotated = angle % 180 != 0 && angle % 90 == 0
        val width = if (rotated) h else w
        val height = if (rotated) w else h
        val scale = minOf(1f, 1440f / max(width, height))
        val frame = if (Build.VERSION.SDK_INT >= 27) {
            reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                max(1, (width * scale).toInt()), max(1, (height * scale).toInt()))
        } else {
            require(w.toLong() * h <= 8_400_000)
            reader.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
        requireNotNull(frame)
        try {
            poster.outputStream().use { check(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            return WallpaperMedia(slot, file, width, height, sampledEdgeColor(frame), poster = poster,
                durationMs = duration, audio = field(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
        } finally { frame.recycle() }
    } finally { reader.release() }
}

/** Average the opaque perimeter of a downsampled wallpaper or shortcut image. */
fun sampledEdgeColor(image: Bitmap): Int? {
    var red = 0
    var green = 0
    var blue = 0
    var seen = 0
    var count = 0
    fun sample(x: Int, y: Int) {
        seen++
        val c = image.getPixel(x, y)
        if (Color.alpha(c) < 230) return
        red += Color.red(c)
        green += Color.green(c)
        blue += Color.blue(c)
        count++
    }
    for (x in 0 until image.width) {
        sample(x, 0)
        if (image.height > 1) sample(x, image.height - 1)
    }
    for (y in 1 until image.height - 1) {
        sample(0, y)
        if (image.width > 1) sample(image.width - 1, y)
    }
    if (count < seen * .6f) return null
    return Color.rgb(red / count, green / count, blue / count)
}
