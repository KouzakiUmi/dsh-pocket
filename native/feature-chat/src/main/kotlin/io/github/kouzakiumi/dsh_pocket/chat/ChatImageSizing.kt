package io.github.kouzakiumi.dsh_pocket.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentImageLimits
import io.github.kouzakiumi.dsh_pocket.core.protocol.PromptImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val SMALL = 360 * 1024

/** Flutter image_shrink.dart limits, with a bounds pass before allocating Android pixels. */
fun shrinkPromptPicture(data: ByteArray, maxSide: Int, allowed: Set<String> = PromptImage.ALLOWED_MEDIA_TYPES): ByteArray? {
    require(maxSide in 1..MaxChatImageSide)
    if (data.isEmpty() || data.size > MaxChatImageBytes) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val side = maxOf(bounds.outWidth, bounds.outHeight)
    val keep = bounds.outMimeType in allowed && bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp") && side <= maxSide
    if (keep && data.size <= SMALL) return data
    val options = BitmapFactory.Options().apply { inSampleSize = 1 }
    while (side / options.inSampleSize >= maxSide * 2) options.inSampleSize *= 2
    val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
    try {
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(decoded.width, decoded.height))
        val scaled = Bitmap.createScaledBitmap(decoded, (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1), true)
        try {
            val out = ByteArrayOutputStream()
            if ("image/png" in allowed && (scaled.hasAlpha() || "image/jpeg" !in allowed)) {
                if (scaled.compress(Bitmap.CompressFormat.PNG, 100, out) && (out.size() <= SMALL * 3 || "image/jpeg" !in allowed)) return out.toByteArray()
                out.reset()
            }
            if ("image/jpeg" !in allowed) return if (keep) data else null
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)) return null
            return if (keep && data.size <= out.size()) data else out.toByteArray()
        } finally {
            if (scaled !== decoded) scaled.recycle()
        }
    } finally {
        decoded.recycle()
    }
}

/** 2.3.25 shares the message's byte budget evenly. Reduce every picture together down to 512px. */
suspend fun fitAgentImages(images: List<PromptImage>, limits: AgentImageLimits): List<PromptImage>? =
    withContext(Dispatchers.Default) {
        if (images.isEmpty()) return@withContext images
        if (images.size > limits.maxImagesPerMessage || images.size > MaxChatImages) return@withContext null
        val share = minOf(limits.maxImageBytes, limits.maxMessageImageBytes / images.size)
        var side = minOf(2048, limits.maxImageDimension, sqrt(limits.maxImagePixels.toDouble()).toInt())
        if (side <= 0 || share <= 0) return@withContext null
        val allowed = limits.mediaTypes.toSet()
        val prepared = mutableListOf<PromptImage>()
        while (true) {
            prepared.clear()
            for (image in images) {
                ensureActive()
                val raw = Base64.getDecoder().decode(image.base64Data)
                val bytes = shrinkPromptPicture(raw, side, allowed) ?: return@withContext null
                if (bytes.size > share) break
                val mime = sniffImageType(bytes)?.takeIf { it in allowed } ?: return@withContext null
                val name = image.name?.takeIf { it.length <= 256 }
                prepared += if (bytes === raw && mime == image.mediaType && name == image.name) image
                    else PromptImage.fromBytes(bytes, mime, name)
            }
            if (prepared.size == images.size || side <= 512) break
            side = maxOf(512, (side * .75).roundToInt())
        }
        prepared.takeIf { it.size == images.size }
    }
