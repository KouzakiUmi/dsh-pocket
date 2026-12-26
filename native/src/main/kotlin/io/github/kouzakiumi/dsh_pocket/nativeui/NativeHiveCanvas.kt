package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Logical coordinates shared with the moving Flutter overlay. No session or agent data. */
class NativeHiveCanvas(data: Map<*, *>) {
    private val width = data.number("width")
    private val height = data.number("height")
    private val density = data.number("density")
    private val radius = data.number("radius")
    private val dark = data["dark"] as Boolean
    private val honey = (data["honey"] as Number).toInt()
    private val ghost = (data["ghost"] as Number).toInt()
    private val plate = (data["plate"] as Number).toInt()
    private val shadow = (data["shadow"] as Number).toInt()
    private val nests = data["nests"] as FloatArray
    private val ghosts = data["ghosts"] as FloatArray
    private val cells = data["cells"] as FloatArray
    private val links = (data["links"] as List<*>).map { it as FloatArray }

    val pixelWidth = (width * density).roundToInt()
    val pixelHeight = (height * density).roundToInt()

    init {
        // Bound the texture allocation. Larger displays can use the vector painter.
        require(pixelWidth in 1..4096 && pixelHeight in 1..4096 && pixelWidth.toLong() * pixelHeight <= 4_194_304)
        require(radius in 0.01f..64f && density in 0.1f..8f)
        require(nests.size % 3 == 0 && ghosts.size % 3 == 0 && cells.size % 2 == 0)
        require(links.all { it.size >= 2 && it.size % 2 == 0 })
    }

    fun draw(canvas: Canvas) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvas.scale(canvas.width / width, canvas.height / height)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val colors = intArrayOf(
            honey.opacity(if (dark) .13f else .17f),
            honey.opacity(if (dark) .05f else .07f),
            honey.opacity(0f),
        )
        for (i in nests.indices step 3) {
            val x = nests[i]
            val y = nests[i + 1]
            val reach = nests[i + 2]
            fill.shader = RadialGradient(x, y, reach, colors, floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, reach, fill)
        }
        fill.shader = null
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val inner = hexagon(radius - 3f, .26f)
        for (i in ghosts.indices step 3) {
            val alpha = ghosts[i + 2] * if (dark) .085f else .11f
            if (alpha <= .01f) continue
            line.color = ghost.opacity(alpha)
            canvas.save()
            canvas.translate(ghosts[i], ghosts[i + 1])
            canvas.drawPath(inner, line)
            canvas.restore()
        }
        line.strokeWidth = 2f
        line.strokeCap = Paint.Cap.ROUND
        line.strokeJoin = Paint.Join.ROUND
        line.color = ghost.opacity(if (dark) .22f else .24f)
        for (points in links) {
            val path = Path()
            path.moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) path.lineTo(points[i], points[i + 1])
            canvas.drawPath(path, line)
        }
        if (cells.isEmpty()) return
        val outer = hexagon(radius + 2.5f, .2f)
        // Hardware canvases don't support BlurMaskFilter. Rasterize one small
        // software shadow at device density and stamp it under each cell.
        val half = ceil((radius + 15f) * density).toInt()
        val shade = Bitmap.createBitmap(2 * half, 2 * half, Bitmap.Config.ARGB_8888)
        Canvas(shade).apply {
            translate(half.toFloat(), half.toFloat())
            scale(this@NativeHiveCanvas.density, this@NativeHiveCanvas.density)
            drawPath(inner, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = shadow
                // Android blur radius to Skia sigma: sigma = radius / sqrt(3) + .5.
                maskFilter = BlurMaskFilter(4f * 1.73205f, BlurMaskFilter.Blur.NORMAL)
            })
        }
        val h = half / density
        val dst = RectF(-h, 3f - h, h, 3f + h)
        fill.color = plate
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        for (i in cells.indices step 2) {
            canvas.save()
            canvas.translate(cells[i], cells[i + 1])
            canvas.drawPath(outer, fill)
            canvas.drawBitmap(shade, null, dst, bitmapPaint)
            canvas.restore()
        }
    }

    private fun Map<*, *>.number(key: String) = (this[key] as Number).toFloat()
    private fun Int.opacity(alpha: Float) = (this and 0xffffff) or ((alpha * 255f).roundToInt() shl 24)

    private fun hexagon(r: Float, soft: Float): Path {
        val curve = roundedCorners(r, soft)
        return Path().apply {
            for (i in curve.indices step 6) {
                if (i == 0) moveTo(curve[i], curve[i + 1]) else lineTo(curve[i], curve[i + 1])
                quadTo(curve[i + 2], curve[i + 3], curve[i + 4], curve[i + 5])
            }
            close()
        }
    }

    companion object {
        // Each corner starts and ends a fraction of the way to its neighbours.
        internal fun roundedCorners(radius: Float, soft: Float): FloatArray {
            val vertices = FloatArray(12) { i ->
                val angle = Math.toRadians(60.0 * (i / 2) - 90.0)
                radius * (if (i % 2 == 0) cos(angle) else sin(angle)).toFloat()
            }
            return FloatArray(36) { i ->
                val current = i / 6 * 2 + i % 2
                val neighbour = (current + (i % 6 / 2 - 1) * 2 + 12) % 12
                vertices[current] + soft * (vertices[neighbour] - vertices[current])
            }
        }
    }
}
