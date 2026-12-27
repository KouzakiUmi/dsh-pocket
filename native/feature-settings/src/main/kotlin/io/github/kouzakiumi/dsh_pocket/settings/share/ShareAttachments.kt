package io.github.kouzakiumi.dsh_pocket.settings.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Use the existing main registration. A chat may grow while the sheet is visible, but
 * this one pass precedes the picker, so a later delta cannot move a selection. */
internal suspend fun NativeChatSession.shareHistory(current: () -> Boolean): NativeChatFrame {
    val initial = state.value
    val owner = initial.actions ?: return initial
    var frame = initial
    repeat(60) {
        val before = frame.oldestSeq ?: return frame
        if (!frame.hasMore || before <= 0 || !current() || frame.actions !== owner) return frame
        val loaded = try {
            loadEarlier(owner, before)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return frame
        }
        if (!loaded || !current()) return frame
        val next = state.value
        if (next.actions !== owner || next.session != initial.session || (next.oldestSeq ?: before) >= before) return frame
        frame = next
    }
    return frame
}

internal fun pictureId(bytes: ByteArray) = b64(sha256(bytes).copyOf(9))
internal fun pictureMime(bytes: ByteArray) = when {
    bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "image/png"
    bytes.size >= 12 && bytes.copyOfRange(8, 12).decodeToString() == "WEBP" -> "image/webp"
    bytes.size >= 6 && bytes.copyOfRange(0, 3).decodeToString() == "GIF" -> "image/gif"
    else -> "image/jpeg"
}

/** A cache belongs only to this panel and to its original session registration. */
internal class ShareAttachments {
    private val assets = mutableMapOf<String, ByteArray>()
    private var used = 0

    suspend fun prepare(
        replay: Replay, current: () -> Boolean, load: suspend (ImageAttachment) -> ByteArray,
        encode: (ByteArray) -> ByteArray? = ::shrinkSharedImage,
    ): Replay = withContext(Dispatchers.Default) {
        if (!replay.include.images || replay.entries.none { it.references.isNotEmpty() }) return@withContext replay
        var selectedSize = 0
        val selectedIds = hashSetOf<String>()
        val entries = replay.entries.map { row ->
            if (row.references.isEmpty()) return@map row
            val pictures = row.references.mapNotNull { ref ->
                ensureActive()
                check(current())
                val id = ref.attachmentId.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                assets[id]?.let {
                    if (selectedIds.add(id)) selectedSize += it.size
                    if (selectedSize > FILE_LIMIT * 3 / 4) throw TooLarge()
                    return@mapNotNull it
                }
                val bytes = try {
                    encode(load(ref))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                ensureActive()
                check(current())
                if (bytes != null) {
                    if (selectedIds.add(id)) selectedSize += bytes.size
                    if (selectedSize > FILE_LIMIT * 3 / 4) throw TooLarge()
                    if (used + bytes.size > FILE_LIMIT * 3 / 4) {
                        // Do not penalize a newly reduced selection for a previous preview.
                        assets.clear()
                        used = 0
                    }
                    assets[id] = bytes
                    used += bytes.size
                }
                bytes
            }
            row.copy(pictures = pictures, references = emptyList())
        }
        Replay(replay.title, replay.start, entries, model = replay.model, range = replay.range, include = replay.include)
    }
}

private const val MAX_SIDE = 1600
private const val SMALL = 360 * 1024

/** Flutter image_shrink.dart limits, with a bounds pass before allocating Android pixels. */
internal fun shrinkSharedImage(data: ByteArray): ByteArray? {
    if (data.isEmpty() || data.size > 20 * 1024 * 1024) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val side = maxOf(bounds.outWidth, bounds.outHeight)
    val keep = bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp") && side <= MAX_SIDE
    if (keep && data.size <= SMALL) return data
    val options = BitmapFactory.Options().apply { inSampleSize = 1 }
    while (side / options.inSampleSize >= MAX_SIDE * 2) options.inSampleSize *= 2
    val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
    try {
        val scale = minOf(1.0, MAX_SIDE.toDouble() / maxOf(decoded.width, decoded.height))
        val scaled = Bitmap.createScaledBitmap(decoded, (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1), true)
        try {
            val out = ByteArrayOutputStream()
            if (scaled.hasAlpha()) {
                if (scaled.compress(Bitmap.CompressFormat.PNG, 100, out) && out.size() <= SMALL * 3) return out.toByteArray()
                out.reset()
            }
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)) return null
            return if (keep && data.size <= out.size()) data else out.toByteArray()
        } finally {
            if (scaled !== decoded) scaled.recycle()
        }
    } finally {
        decoded.recycle()
    }
}
