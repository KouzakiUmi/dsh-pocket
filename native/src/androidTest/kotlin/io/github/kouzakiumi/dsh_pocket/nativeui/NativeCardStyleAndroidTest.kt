package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewOutlineProvider

@Suppress("DEPRECATION")
class NativeCardStyleAndroidTest : InstrumentationTestCase() {
    private fun renderToBitmap(drawable: Drawable, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    fun testTransparentFillPreservesCenterAndTopRimFadesDownward() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val density = context.resources.displayMetrics.density
        val view = View(context)
        val style = NativeCardStyle(
            shape = "round",
            radius = 12f,
            stroke = Color.TRANSPARENT,
            rim = Color.WHITE,
            width = 1f,
        )
        val drawable = style.drawable(view, Color.TRANSPARENT)
        assertTrue(view.clipToOutline)
        assertSame(ViewOutlineProvider.BACKGROUND, view.outlineProvider)
        assertEquals(PixelFormat.TRANSLUCENT, drawable.opacity)

        val size = (80 * density).toInt().coerceAtLeast(80)
        val bitmap = renderToBitmap(drawable, size, size)
        // Interior stays fully transparent.
        assertEquals(0, Color.alpha(bitmap.getPixel(size / 2, size / 2)))
        // Top rim edge is bright while bottom edge has faded to transparent.
        val topAlpha = maxOf(
            Color.alpha(bitmap.getPixel(size / 2, 0)),
            Color.alpha(bitmap.getPixel(size / 2, 1)),
        )
        assertTrue(topAlpha > 0)
        assertEquals(0, Color.alpha(bitmap.getPixel(size / 2, size - 1)))

        val outline = Outline()
        drawable.getOutline(outline)
        assertEquals(0f, outline.alpha, 0.001f)
        bitmap.recycle()
    }

    fun testBevelUsesFullRadiusWithoutHalvingAndSetsValidOutline() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val density = context.resources.displayMetrics.density
        val view = View(context)
        val radiusDp = 16f
        val rPx = radiusDp * density
        val style = NativeCardStyle(
            shape = "bevel",
            radius = radiusDp,
            stroke = Color.TRANSPARENT,
            rim = Color.TRANSPARENT,
            width = 0f,
        )
        val drawable = style.drawable(view, Color.BLUE)
        val size = (100 * density).toInt().coerceAtLeast(100)
        val bitmap = renderToBitmap(drawable, size, size)

        // For a 45-degree chamfer of full radius rPx, the point (rPx * 0.4, rPx * 0.4) has x + y = 0.8 * rPx < rPx
        // and must stay outside (transparent). If it had been halved to 0.5 * rPx, x + y > 0.5 * rPx would be filled.
        val probe = (rPx * 0.4f).toInt().coerceAtLeast(1)
        assertEquals(0, Color.alpha(bitmap.getPixel(probe, probe)))
        assertEquals(Color.BLUE, bitmap.getPixel(size / 2, size / 2))

        val outline = Outline()
        drawable.getOutline(outline)
        assertEquals(1f, outline.alpha, 0.001f)
        assertFalse(outline.isEmpty)
        bitmap.recycle()
    }

    fun testSquircleHugCornerCloserThanRoundAndEmptyBoundsOutlineSafe() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val density = context.resources.displayMetrics.density
        val view = View(context)
        val radiusDp = 40f
        val rPx = radiusDp * density
        val size = (140 * density).toInt().coerceAtLeast(140)

        val round = NativeCardStyle("round", radiusDp, Color.TRANSPARENT, Color.TRANSPARENT, 0f)
            .drawable(view, Color.RED)
        val squircle = NativeCardStyle("squircle", radiusDp, Color.TRANSPARENT, Color.TRANSPARENT, 0f)
            .drawable(view, Color.RED)

        val roundBmp = renderToBitmap(round, size, size)
        val squircleBmp = renderToBitmap(squircle, size, size)

        // Along the corner diagonal at 0.26 * r: circular inset is 0.293 * r (outside),
        // while squircle inset is ~0.227 * r (inside).
        val probe = (rPx * 0.26f).toInt().coerceAtLeast(1)
        assertTrue(Color.alpha(roundBmp.getPixel(probe, probe)) < Color.alpha(squircleBmp.getPixel(probe, probe)))
        assertEquals(255, Color.alpha(squircleBmp.getPixel(probe, probe)))

        // Empty bounds outline must not crash.
        squircle.setBounds(0, 0, 0, 0)
        val emptyOutline = Outline()
        squircle.getOutline(emptyOutline)
        assertTrue(emptyOutline.isEmpty)

        roundBmp.recycle()
        squircleBmp.recycle()
    }
}
