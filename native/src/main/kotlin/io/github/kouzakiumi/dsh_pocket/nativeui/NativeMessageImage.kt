package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.os.Build
import android.view.MotionEvent
import android.widget.ImageView
import io.github.kouzakiumi.dsh_pocket.media.ExifTransform
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A decoded preview only. Dart owns the original file, its access and gallery. */
class NativeMessageImage(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    private val reportHeight: (Double) -> Unit,
) : ImageView(context) {
    private val density = resources.displayMetrics.density
    private val clip = Path()
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var shape = "squircle"
    private var radius = 0f
    private var maxHeightDp = 0.0
    private var maxWidthDp = 0.0
    private var lastHeight = -1.0
    private var revision = 0
    private var pressedRevision: Int? = null
    @Volatile private var disposed = false

    private data class Source(val id: Int, val width: Int, val height: Int)
    private data class Decoded(val source: Source, val image: Drawable, val aspect: Double)
    @Volatile private var cached: Decoded? = null
    private var aspect = 1.0

    init {
        scaleType = ScaleType.FIT_CENTER
        setOnClickListener { send("open") }
        setOnLongClickListener { send("actions"); true }
    }

    private val clearPress = Runnable { pressedRevision = null }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(clearPress)
                pressedRevision = revision
            }
            MotionEvent.ACTION_UP -> postDelayed(clearPress, 300)
            MotionEvent.ACTION_CANCEL -> pressedRevision = null
        }
        return super.onTouchEvent(event)
    }

    private fun send(method: String) {
        if (disposed || drawable == null || (pressedRevision ?: revision) != revision) return
        action(method, mapOf("revision" to revision))
    }

    /** Called on the platform channel's serial worker, never the UI thread. */
    fun prepare(data: Map<*, *>): () -> Unit {
        if (disposed) return {}
        fun dimension(key: String) = requireNotNull((data[key] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 })
        val next = requireNotNull((data["revision"] as? Int)?.takeIf { it > 0 })
        val name = requireNotNull(data["name"] as? String)
        val w = dimension("maxWidth")
        val h = dimension("maxHeight")
        val id = requireNotNull((data["source"] as? Int)?.takeIf { it > 0 })
        val source = Source(id, (w * density).roundToInt().coerceAtLeast(1), (h * density).roundToInt().coerceAtLeast(1))
        val card = NativeCardStyle.from(data)
        val corner = requireNotNull((data["radius"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it >= 0 })
        val stroke = when (val raw = data["edge"]) {
            is Int -> raw
            is Long -> raw.also { require(it in 0L..0xFFFFFFFFL) }.toInt()
            else -> throw IllegalArgumentException("Missing edge")
        }
        val bytes = requireNotNull(data["bytes"] as? ByteArray)
        require(bytes.size in 1..20 * 1024 * 1024)
        val decoded = cached?.takeIf { it.source == source } ?: try {
            decode(source, bytes).also { if (!disposed) cached = it }
        } catch (_: Exception) {
            null
        }
        return apply@{
            if (disposed || next < revision) return@apply
            revision = next
            if (decoded == null) {
                stopImage()
                action("error", mapOf("revision" to next))
                return@apply
            }
            contentDescription = name
            maxWidthDp = w
            maxHeightDp = h
            aspect = decoded.aspect
            shape = card?.shape ?: "squircle"
            radius = (card?.radius ?: corner) * density
            edge.color = card?.stroke ?: stroke
            edge.strokeWidth = max(1f, (card?.width ?: 0.5f) * density) * 2
            if (drawable !== decoded.image) {
                stopImage()
                setImageDrawable(decoded.image)
                if (isAttachedToWindow) (drawable as? Animatable)?.start()
            }
            invalidate()
            updateHeight(width)
        }
    }

    private fun decode(source: Source, bytes: ByteArray): Decoded {
        if (Build.VERSION.SDK_INT >= 28) {
            var ratio = 1.0
            val image = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val factor = previewScale(w, h, source.width, source.height)
                ratio = w.toDouble() / h
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(max(1, (w * factor).toInt()), max(1, (h * factor).toInt()))
            }
            return Decoded(source, image, ratio)
        }
        val (bitmap, ratio) = decodeLegacyPreview(bytes, source.width, source.height)
        return Decoded(source, BitmapDrawable(resources, bitmap), ratio)
    }

    private fun updateHeight(w: Int) {
        if (disposed || drawable == null || w <= 0) return
        val next = min(maxHeightDp, min(maxWidthDp, w.toDouble() / density) / aspect).coerceAtLeast(1.0)
        if (abs(lastHeight - next) >= 0.5) {
            lastHeight = next
            reportHeight(next)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw != w) updateHeight(w)
    }

    override fun onDraw(canvas: Canvas) {
        if (drawable == null || disposed) return
        val w = min(width.toDouble(), height * aspect).toFloat()
        val h = min(height.toDouble(), width / aspect).toFloat()
        val left = (width - w) / 2f
        val top = (height - h) / 2f
        NativeCardStyle.buildPath(clip, left, top, left + w, top + h, shape, radius)
        val saved = canvas.save()
        canvas.clipPath(clip)
        super.onDraw(canvas)
        canvas.drawPath(clip, edge)
        canvas.restoreToCount(saved)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (drawable as? Animatable)?.start()
    }

    override fun onDetachedFromWindow() {
        (drawable as? Animatable)?.stop()
        super.onDetachedFromWindow()
    }

    private fun stopImage() {
        (drawable as? Animatable)?.stop()
        setImageDrawable(null)
    }

    fun dispose() {
        disposed = true
        cached = null
        removeCallbacks(clearPress)
        stopImage()
        setOnClickListener(null)
        setOnLongClickListener(null)
    }
}

private fun previewScale(w: Int, h: Int, maxWidth: Int, maxHeight: Int): Double {
    require(w > 0 && h > 0)
    return minOf(
        1.0, min(4096, maxWidth).toDouble() / w,
        min(4096, maxHeight).toDouble() / h, sqrt(4_000_000.0 / w / h),
    )
}

/** Android 8 uses the static frame. Sample against the displayed axes before allocating pixels. */
internal fun decodeLegacyPreview(bytes: ByteArray, maxWidth: Int, maxHeight: Int): Pair<Bitmap, Double> {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val orientation = try {
        ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) {
        // An unreadable metadata block need not prevent decoding the image.
        ExifInterface.ORIENTATION_NORMAL
    }
    val transform = ExifTransform.from(orientation)
    val w = if (transform.swapsAxes) options.outHeight else options.outWidth
    val h = if (transform.swapsAxes) options.outWidth else options.outHeight
    val factor = previewScale(w, h, maxWidth, maxHeight)
    var sample = 1
    while (1.0 / sample > factor && sample < (1 shl 30)) sample *= 2
    options.inSampleSize = sample
    options.inJustDecodeBounds = false
    val raw = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    val matrix = transform.applyTo(Matrix())
    val image = if (matrix.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    if (image !== raw) raw.recycle()
    return image to (w.toDouble() / h)
}
