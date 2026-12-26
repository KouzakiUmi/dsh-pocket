package io.github.kouzakiumi.dsh_pocket.media

import java.io.File
import kotlin.math.roundToInt

internal object MediaVideos {
    fun localFile(path: String?): Boolean = path != null && File(path).isAbsolute && File(path).isFile
    fun seek(position: Long, duration: Long): Long = position.coerceIn(0L, maxOf(0L, duration))
    fun speed(value: Double?): Float = (value ?: 1.0).let { if (it.isFinite()) it else 1.0 }.coerceIn(0.25, 4.0).toFloat()
    fun rotation(degrees: Int): Int = when (val d = ((degrees % 360) + 360) % 360) { 90, 180, 270 -> d; else -> 0 }
    fun displaySize(width: Int, height: Int, rotationDegrees: Int, pixelRatio: Float): Pair<Int, Int> {
        val w = if (pixelRatio > 0f && pixelRatio.isFinite()) maxOf(1, (width * pixelRatio).roundToInt()) else width
        return if (rotation(rotationDegrees) % 180 == 0) w to height else height to w
    }
    fun posterSize(width: Int, height: Int): Pair<Int, Int> {
        val scale = minOf(1.0, 512.0 / maxOf(1, width, height))
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }
}
