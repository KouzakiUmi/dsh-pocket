package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.test.InstrumentationTestCase

/** Uses the real bundled VF, not a synthetic Typeface or a system fallback. */
@Suppress("DEPRECATION")
class NativeBundledFontTest : InstrumentationTestCase() {

    private fun noto(weight: Int): Typeface {
        val assets = instrumentation.context.assets
        return checkNotNull(Typeface.Builder(assets, NativeBundledFont.NOTO_SANS_SC_FILE.substringAfterLast('/'))
            .setFontVariationSettings("'wght' $weight")
            .setWeight(weight)
            .build())
    }

    private fun ink(typeface: Typeface): Long {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = 96f
            color = Color.BLACK
        }
        val bitmap = Bitmap.createBitmap(640, 160, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.TRANSPARENT)
        Canvas(bitmap).drawText("中文测试", 8f, 112f, paint)
        var total = 0L
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                total += Color.alpha(bitmap.getPixel(x, y)).toLong()
            }
        }
        bitmap.recycle()
        return total
    }

    fun testNotoSansScDefaultIsRegular400AndInkExceedsWeight100() = runTestOnUiThread {
        val assets = instrumentation.context.assets
        val thin = noto(100)
        val regular = NativeBundledFont.load(assets, NativeBundledFont.NOTO_SANS_SC) { it.substringAfterLast('/') }
        val explicitRegular = noto(400)

        if (android.os.Build.VERSION.SDK_INT >= 28) assertEquals(400, regular.weight)

        val thinInk = ink(thin)
        val regularInk = ink(regular)
        val explicitInk = ink(explicitRegular)
        assertTrue("Expected real VF weight 100 to have less ink than 400", thinInk < regularInk)
        assertEquals("The shared loader must match explicit wght 400", explicitInk, regularInk)
    }
}
