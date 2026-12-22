package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View

@Suppress("DEPRECATION")
class NativeMessageMathTest : InstrumentationTestCase() {

    private fun pathOp(): Map<String, Any> = mapOf(
        "color" to 0xFF2563EBL,
        "kind" to "path",
        "points" to floatArrayOf(0f, 0f, 0f, 1f, 10f, 10f, 2f, 5f, 5f, 20f, 20f, 3f, 1f, 1f, 2f, 2f, 10f, 10f, 4f),
        "fill" to true,
        "stroke" to 1.0,
    )

    private fun textOp(): Map<String, Any> = mapOf(
        "color" to 0xFF111827L,
        "kind" to "text",
        "text" to "公式",
        "x" to 2.0,
        "y" to 20.0,
        "size" to 12.0,
        "width" to 40.0,
        "bold" to true,
        "italic" to false,
        "mono" to false,
        "rtl" to true,
        "reflected" to true,
    )

    private fun payload(
        revision: Int = 1,
        width: Double = 120.0,
        height: Double = 80.0,
        label: String = "公式",
        tap: Boolean = true,
        ops: List<Map<String, Any>> = listOf(pathOp(), textOp()),
    ): Map<String, Any> = mapOf(
        "revision" to revision,
        "width" to width,
        "height" to height,
        "label" to label,
        "tap" to tap,
        "ops" to ops,
    )

    private fun View.layoutAt(widthDp: Int = 360, heightDp: Int = 100) {
        val density = resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun lightContext(): ContextThemeWrapper {
        val base = instrumentation.targetContext
        return ContextThemeWrapper(
            base.createConfigurationContext(Configuration(base.resources.configuration)),
            android.R.style.Theme_Light_NoTitleBar,
        )
    }

    private fun dp(view: View, value: Int): Int = (value * view.resources.displayMetrics.density).toInt()

    fun testPathTextFontCenterScrollAndTap() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeMessageMath(lightContext()) { method, args -> calls.add(method to args) }
        view.render(payload(revision = 2), Typeface.SERIF)
        view.layoutAt()
        val canvas = view.findViewWithTag<NativeMessageMath.MathCanvas>("math-canvas")
        assertEquals(dp(view, 120), canvas.measuredWidth)
        assertTrue(canvas.left > 0)
        assertEquals("公式", view.contentDescription)

        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        canvas.draw(Canvas(bitmap))
        val paint = canvas.textPaints.single()
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), paint.typeface)
        assertEquals(12f, paint.textSize, 0.001f)
        bitmap.recycle()
        view.performClick()
        assertEquals(listOf("tap" to mapOf("revision" to 2)), calls)
        view.dispose()
    }

    fun testWideFormulaScrollDoesNotTurnDragIntoTap() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeMessageMath(lightContext()) { method, args -> calls.add(method to args) }
        view.render(payload(revision = 1, width = 500.0, height = 60.0), Typeface.DEFAULT)
        view.layoutAt(widthDp = 100, heightDp = 60)
        val canvas = view.findViewWithTag<View>("math-canvas")
        assertEquals(0, canvas.left)
        view.scrollTo(80, 0)
        assertTrue(view.scrollX > 0)

        val down = SystemClock.uptimeMillis()
        view.onTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 10f, 10f, 0))
        view.onTouchEvent(MotionEvent.obtain(down, down + 20, MotionEvent.ACTION_MOVE, 70f, 10f, 0))
        view.onTouchEvent(MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, 70f, 10f, 0))
        assertTrue(calls.isEmpty())
        view.dispose()
    }

    fun testMathStaleRevisionAndDispose() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val view = NativeMessageMath(lightContext()) { method, args -> calls.add(method to args) }
        view.render(payload(revision = 2), Typeface.DEFAULT)
        view.performClick()
        assertEquals(listOf("tap" to mapOf("revision" to 2)), calls)
        view.render(payload(revision = 1), Typeface.DEFAULT)
        view.performClick()
        assertEquals(2, calls.size)
        assertEquals(mapOf("revision" to 2), calls.last().second)
        view.render(payload(revision = 3), Typeface.DEFAULT)
        view.performClick()
        assertEquals(mapOf("revision" to 3), calls.last().second)
        view.dispose()
        view.render(payload(revision = 4), Typeface.DEFAULT)
        view.performClick()
        assertEquals(3, calls.size)
    }

    fun testMathInvalidModelsAreRejected() = runTestOnUiThread {
        val view = NativeMessageMath(lightContext()) { _, _ -> }
        val badPath = pathOp().toMutableMap().apply { this["points"] = floatArrayOf(9f, 0f) }
        val badText = textOp().toMutableMap().apply { this["size"] = 0.0 }
        val invalid = listOf(
            payload(revision = 0),
            payload(width = 0.0),
            payload(height = 0.0),
            payload(label = " "),
            payload(ops = listOf(mapOf("kind" to "unknown", "color" to 0xFF111827L))),
            payload(ops = listOf(badPath)),
            payload(ops = listOf(badText)),
            payload(ops = listOf(textOp().toMutableMap().apply { this["x"] = Double.NaN })),
        )
        for (bad in invalid) {
            try {
                view.render(bad)
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        view.dispose()
    }
}
