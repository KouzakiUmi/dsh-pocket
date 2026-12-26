package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.ExifInterface
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import java.io.ByteArrayOutputStream
import java.io.File

@Suppress("DEPRECATION")
class NativeMessageImageTest : InstrumentationTestCase() {
    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.GREEN)
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        bitmap.recycle()
        return bytes.toByteArray()
    }

    private fun payload(revision: Int, bytes: ByteArray, source: Int = 1) = mapOf(
        "revision" to revision,
        "source" to source,
        "bytes" to bytes,
        "name" to "图片",
        "maxWidth" to 150.0,
        "maxHeight" to 120.0,
        "radius" to 12.0,
        "edge" to 0xFF0000FFL,
        "cardStyle" to mapOf(
            "shape" to "bevel", "radius" to 12.0, "stroke" to 0xFF0000FFL, "width" to 1.0, "rim" to 0,
        ),
    )

    private fun NativeMessageImage.layoutAt(dp: Int) {
        val w = (resources.displayMetrics.density * dp).toInt()
        measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(w / 2, View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, w, w / 2)
    }

    // Call the Oreo path directly so the regular Android 11 CI device exercises it too.
    fun testLegacyPreviewSamplesUprightAxesAndMirrorsPixels() {
        val jpeg = File.createTempFile("preview", ".jpg", instrumentation.targetContext.cacheDir)
        try {
            val source = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
            source.eraseColor(Color.BLUE)
            Canvas(source).drawRect(0f, 0f, 80f, 80f, android.graphics.Paint().apply { color = Color.RED })
            jpeg.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
            source.recycle()
            fun check(orientation: Int?, rotated: Boolean, reversed: Boolean) {
                if (orientation != null) {
                    ExifInterface(jpeg.path).apply {
                        setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                        saveAttributes()
                    }
                }
                val (bitmap, ratio) = decodeLegacyPreview(jpeg.readBytes(), 80, 40)
                try {
                    assertEquals(if (rotated) 0.5 else 2.0, ratio, 0.001)
                    assertEquals(if (rotated) 20 else 80, bitmap.width)
                    assertEquals(40, bitmap.height)
                    val first = bitmap.getPixel(bitmap.width / 4, bitmap.height / 4)
                    val last = bitmap.getPixel(bitmap.width * 3 / 4, bitmap.height * 3 / 4)
                    assertEquals(!reversed, Color.red(first) > Color.blue(first))
                    assertEquals(reversed, Color.red(last) > Color.blue(last))
                } finally {
                    bitmap.recycle()
                }
            }
            check(null, rotated = false, reversed = false)
            check(ExifInterface.ORIENTATION_ROTATE_90, rotated = true, reversed = false)
            check(ExifInterface.ORIENTATION_FLIP_HORIZONTAL, rotated = false, reversed = true)
            check(ExifInterface.ORIENTATION_TRANSVERSE, rotated = true, reversed = true)
        } finally {
            jpeg.delete()
        }
    }

    fun testImageTouchCancellationAndRefresh() {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var view: NativeMessageImage
        runTestOnUiThread {
            view = NativeMessageImage(
                ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Light_NoTitleBar),
                { name, data -> calls.add(name to data) }, {},
            )
        }
        val bytes = png()
        val initial = view.prepare(payload(1, bytes))
        val refresh = (2..4).associateWith { view.prepare(payload(it, bytes, source = it)) }
        try {
            runTestOnUiThread { initial() }
            checkMessageTouch(view, view, calls, "open") { refresh.getValue(it)() }
        } finally {
            runTestOnUiThread { view.dispose() }
        }
    }

    fun testMessageImageAspectClippingActionsAndRevision() {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val heights = mutableListOf<Double>()
        lateinit var view: NativeMessageImage
        runTestOnUiThread {
            view = NativeMessageImage(
                ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Light_NoTitleBar),
                { name, data -> calls.add(name to data) }, { heights.add(it) },
            )
        }
        val bytes = png()
        val old = view.prepare(payload(1, bytes))
        val apply = view.prepare(payload(2, bytes))
        runTestOnUiThread {
            apply()
            old()
            view.layoutAt(140)
            assertEquals(70.0, heights.last(), 0.6)
            assertEquals("图片", view.contentDescription)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            assertEquals(Color.TRANSPARENT, bitmap.getPixel(0, 0))
            assertEquals(Color.GREEN, bitmap.getPixel(view.width / 2, view.height / 2))
            bitmap.recycle()
            view.layoutAt(80)
            assertEquals(40.0, heights.last(), 0.6)
            view.performClick()
            view.performLongClick()
            assertEquals(listOf("open" to mapOf("revision" to 2), "actions" to mapOf("revision" to 2)), calls)
            view.dispose()
            apply()
            view.performClick()
            assertNull(view.drawable)
            assertEquals(2, calls.size)
        }
    }

    fun testMessageImageRejectsInvalidPayloadAndReportsDecodeFailure() {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var view: NativeMessageImage
        runTestOnUiThread {
            view = NativeMessageImage(
                ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Light_NoTitleBar),
                { name, data -> calls.add(name to data) }, {},
            )
        }
        val bad = payload(1, byteArrayOf(1, 2, 3))
        for (invalid in listOf(bad + ("revision" to 0), bad + ("maxHeight" to Double.NaN), bad + ("bytes" to byteArrayOf()))) {
            try {
                view.prepare(invalid)
                fail("Expected a validation failure")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        val failed = view.prepare(bad)
        val ready = view.prepare(payload(2, png(), 2))
        runTestOnUiThread {
            failed()
            view.performClick()
            assertEquals(listOf("error" to mapOf("revision" to 1)), calls)
            ready()
            failed()
            assertNotNull(view.drawable)
            assertEquals(1, calls.size)
            view.dispose()
        }
    }
}
