package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeCardStyleTest {
    @Test fun explicitThemeForegroundAndValidationColorsSurviveDecoding() {
        val theme = NativeSettingsRowTheme.parse(mapOf("onAccent" to 0xff112233L, "danger" to 0xffcc3333L))
        assertEquals(0xff112233.toInt(), theme.onAccent)
        assertEquals(0xffcc3333.toInt(), theme.danger)
    }

    private fun cardMap(
        shape: Any? = "squircle",
        radius: Any? = 16.0,
        stroke: Any? = 0x33FFFFFFL,
        rim: Any? = 0x66FFFFFFL,
        width: Any? = 1.0,
    ): Map<String, Any?> = mapOf(
        "cardStyle" to mapOf(
            "shape" to shape,
            "radius" to radius,
            "stroke" to stroke,
            "rim" to rim,
            "width" to width,
        ),
    )

    @Test fun parsesAllSupportedShapesAndUnsignedArgbColors() {
        for (shape in listOf("bevel", "round", "squircle")) {
            val parsed = checkNotNull(
                NativeCardStyle.from(
                    cardMap(
                        shape = shape,
                        radius = 12,
                        stroke = 0xFFFFFFFFL,
                        rim = 0x00000000,
                        width = 0,
                    ),
                ),
            )
            assertEquals(shape, parsed.shape)
            assertEquals(12f, parsed.radius, 0.0001f)
            assertEquals(-1, parsed.stroke)
            assertEquals(0, parsed.rim)
            assertEquals(0f, parsed.width, 0.0001f)
        }
    }

    @Test fun returnsNullWhenCardStyleIsMissingOrMalformed() {
        assertNull(NativeCardStyle.from(emptyMap<String, Any>()))
        assertNull(NativeCardStyle.from(mapOf("cardStyle" to "squircle")))
        assertNull(NativeCardStyle.from(cardMap(shape = "diamond")))
        assertNull(NativeCardStyle.from(cardMap(shape = 1)))
        assertNull(NativeCardStyle.from(cardMap(radius = -1.0)))
        assertNull(NativeCardStyle.from(cardMap(radius = Double.NaN)))
        assertNull(NativeCardStyle.from(cardMap(radius = Double.POSITIVE_INFINITY)))
        assertNull(NativeCardStyle.from(cardMap(radius = "12")))
        assertNull(NativeCardStyle.from(cardMap(stroke = -1L)))
        assertNull(NativeCardStyle.from(cardMap(stroke = 0x1_0000_0000L)))
        assertNull(NativeCardStyle.from(cardMap(rim = "white")))
        assertNull(NativeCardStyle.from(cardMap(width = -0.5)))
        assertNull(NativeCardStyle.from(cardMap(width = null)))
    }

    @Test fun geometryClampsRadiusAndDoesNotHalveBevel() {
        assertEquals(0f, NativeCardStyle.effectiveRadius(0f, 100f, 100f), 0.0001f)
        assertEquals(0f, NativeCardStyle.effectiveRadius(12f, 0f, 100f), 0.0001f)
        assertEquals(20f, NativeCardStyle.effectiveRadius(30f, 80f, 40f), 0.0001f)
        // Bevel inset shrinks by (2 - sqrt(2)) * inset; outer radius itself is never halved.
        assertEquals(10f - 0.58578644f, NativeCardStyle.innerRadiusPx("bevel", 10f, 1f), 0.0001f)
        assertEquals(9f, NativeCardStyle.innerRadiusPx("round", 10f, 1f), 0.0001f)
        assertEquals(9f, NativeCardStyle.innerRadiusPx("squircle", 10f, 1f), 0.0001f)
        assertEquals(0f, NativeCardStyle.innerRadiusPx("round", 1f, 2f), 0.0001f)
        assertEquals(12.8f, NativeCardStyle.squircleReach(10f, 100f, 100f), 0.0001f)
        assertEquals(20f, NativeCardStyle.squircleReach(30f, 80f, 40f), 0.0001f)
    }

    @Test fun strokeAndRimFloorsMatchGlassSpec() {
        val density = 2f
        assertEquals(1f, NativeCardStyle.strokeWidthPx(0f, density), 0.0001f)
        assertEquals(3f, NativeCardStyle.strokeWidthPx(1.5f, density), 0.0001f)
        assertEquals(1.6f, NativeCardStyle.rimWidthPx(1f, density), 0.0001f)
        assertEquals(3f, NativeCardStyle.rimWidthPx(3f, density), 0.0001f)
    }
}
