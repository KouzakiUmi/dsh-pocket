package io.github.kouzakiumi.dsh_pocket.hive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiveCanvasLayoutTest {

    @Test
    fun pointUpHexagonMatchesFlutterAndNativeHiveCanvas() {
        val corners = HiveCanvasLayout.roundedCorners(10f, 0.2f)
        assertEquals(36, corners.size)
        assertEquals(-1.73205f, corners[0], 0.0001f)
        assertEquals(-9f, corners[1], 0.0001f)
        assertEquals(0f, corners[2], 0.0001f)
        assertEquals(-10f, corners[3], 0.0001f)
        assertEquals(1.73205f, corners[4], 0.0001f)
        assertEquals(-9f, corners[5], 0.0001f)
        for (i in 0 until 18) {
            assertEquals(-corners[i], corners[i + 18], 0.0001f)
        }
        val segments = HiveCanvasLayout.hexagonSegments(HivePoint(50f, 60f), 10f, 0.2f)
        assertEquals(6, segments.size)
        assertEquals(50f, segments[0].control.x, 0.0001f)
        assertEquals(50f, segments[0].control.y, 0.0001f)
    }

    @Test
    fun emptyDevicesAndDegenerateSizesFailSafeWithoutCrash() {
        val empty = HiveCanvasLayout.of(HiveSize(360f, 320f), emptyList(), emptyList())
        assertTrue(empty.cells.isEmpty())
        assertTrue(empty.links.isEmpty())
        assertTrue(empty.names.isEmpty())

        val zero = HiveCanvasLayout.of(HiveSize(0f, 0f), listOf(listOf("a")), emptyList())
        assertTrue(zero.cells.isEmpty())
        assertNull(zero.hit(HivePoint.Zero))
    }

    @Test
    fun multiDeviceLayoutPlacesCapsLinksAndRoutesAlongGaps() {
        val oversized = (1..14).map { "a$it" }
        val layout = HiveCanvasLayout.of(
            size = HiveSize(390f, 340f),
            devices = listOf(oversized, listOf("b1", "b2"), emptyList()),
            joined = listOf(0 to 1, 1 to 2, 0 to 0),
        )
        // Device 0 capped at MAX_DEVICE_CELLS (10), device 1 has 2 cells.
        assertEquals(HiveCanvasLayout.MAX_DEVICE_CELLS + 2, layout.cells.size)
        assertEquals(3, layout.names.size)
        assertEquals(3, layout.nests.size)
        // Only link 0->1 has cells on both endpoints; self-link and empty device skipped safely.
        assertEquals(1, layout.links.size)
        assertTrue(layout.links.single().length > 0f)
        assertTrue(layout.ghosts.isNotEmpty())

        val route = layout.route("a1", "b1")
        assertTrue(route.length > 0f)
        assertTrue(route.points.size >= 2)
        val mid = route.at(route.length * 0.5f)
        assertTrue(mid.x.isFinite() && mid.y.isFinite())
        assertTrue(route.slice(0f, route.length * 0.25f).size >= 2)

        val mates = layout.matesOf("a1")
        assertTrue("a2" in mates)
        assertTrue("b1" in mates)
        assertTrue("a1" !in mates)
    }

    @Test
    fun viewportTransformAndHitTestingRespectPanAndZoom() {
        val size = HiveSize(390f, 320f)
        val layout = HiveCanvasLayout.of(
            size = size,
            devices = listOf(listOf("c1", "c2"), listOf("c3")),
            joined = listOf(0 to 1),
        )
        val c1 = layout.cells.getValue("c1")
        assertEquals("c1", layout.hit(c1))
        assertNull(layout.hit(HivePoint(-500f, -500f)))

        val device0Label = layout.names[0]
        assertEquals(0, layout.hitDevice(device0Label))

        val zoomed = clampHiveViewport(
            HiveCanvasViewport(scale = 4f, offset = HivePoint(9999f, -9999f)),
            size = size,
            minScale = 0.75f,
            maxScale = 2.5f,
        )
        assertEquals(2.5f, zoomed.scale, 0.0001f)
        assertEquals(size.width * 2.5f * 0.5f, zoomed.offset.x, 0.01f)
        assertEquals(-size.height * 2.5f * 0.5f, zoomed.offset.y, 0.01f)

        val activeViewport = HiveCanvasViewport(scale = 1.5f, offset = HivePoint(24f, -12f))
        val screenC1 = hiveWorldToScreen(c1, activeViewport)
        assertEquals("c1", hiveHitTestCell(layout, screenC1, activeViewport))
        val screenDev = hiveWorldToScreen(device0Label, activeViewport)
        assertEquals(0, hiveHitTestDevice(layout, screenDev, activeViewport))
        assertNotNull(hiveScreenToWorld(screenC1, activeViewport))
    }
}
