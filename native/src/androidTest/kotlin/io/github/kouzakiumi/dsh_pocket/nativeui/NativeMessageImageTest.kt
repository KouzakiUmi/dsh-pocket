package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import java.io.ByteArrayOutputStream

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

    fun testMessageImageCancelAndRetiredPress() {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var view: NativeMessageImage
        runTestOnUiThread {
            view = NativeMessageImage(
                ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Light_NoTitleBar),
                { method, args -> calls.add(method to args) }, {},
            )
        }
        val bytes = png()
        val first = view.prepare(payload(1, bytes))
        val second = view.prepare(payload(2, bytes, source = 2))
        runTestOnUiThread {
            first()
            view.layoutAt(140)
            checkCancelledMessagePress(view, second) {
                view.performLongClick()
                view.performClick()
                assertTrue(calls.isEmpty())
            }
            assertTrue(calls.isEmpty())
            // Independent accessibility actions must work after the gesture ends.
            view.performClick()
            view.performLongClick()
            assertEquals(listOf("open" to mapOf("revision" to 2), "actions" to mapOf("revision" to 2)), calls)
            view.dispose()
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
