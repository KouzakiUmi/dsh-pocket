package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeHiveCanvasTest {
    private val scene = mapOf(
        "width" to 390.0, "height" to 319.5, "density" to 2.625, "radius" to 31.0,
        "dark" to true, "honey" to 0xfff0b548L, "ghost" to 0xffbecdffL,
        "plate" to 0x0effffff, "shadow" to 0x59000000,
        "cells" to floatArrayOf(100f, 120f), "nests" to floatArrayOf(100f, 120f, 65f),
        "ghosts" to floatArrayOf(155f, 120f, .6f),
        "links" to listOf(floatArrayOf(5f, 10f, 15f, 20f)),
    )

    @Test fun scalesLogicalCoordinatesWithFractionalDensity() {
        val canvas = NativeHiveCanvas(scene)
        assertEquals(1024, canvas.pixelWidth)
        assertEquals(839, canvas.pixelHeight)
    }

    @Test fun rejectsOversizedTexturesAndTruncatedGeometry() {
        assertThrows(IllegalArgumentException::class.java) { NativeHiveCanvas(scene + ("height" to 5000.0)) }
        assertThrows(IllegalArgumentException::class.java) { NativeHiveCanvas(scene + ("cells" to floatArrayOf(1f))) }
        assertThrows(IllegalArgumentException::class.java) {
            NativeHiveCanvas(scene + ("links" to listOf(floatArrayOf(1f, 2f, 3f))))
        }
    }

    @Test fun pointUpHexagonUsesTheSameQuadraticsAsFlutter() {
        val corners = NativeHiveCanvas.roundedCorners(10f, .2f)
        assertEquals(36, corners.size)
        assertEquals(-1.73205f, corners[0], .0001f)
        assertEquals(-9f, corners[1], .0001f)
        assertEquals(0f, corners[2], .0001f)
        assertEquals(-10f, corners[3], .0001f)
        assertEquals(1.73205f, corners[4], .0001f)
        assertEquals(-9f, corners[5], .0001f)
        for (i in 0 until 18) assertEquals(-corners[i], corners[i + 18], .0001f)
    }
}
