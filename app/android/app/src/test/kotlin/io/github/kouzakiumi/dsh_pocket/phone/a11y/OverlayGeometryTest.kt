package io.github.kouzakiumi.dsh_pocket.phone.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayGeometryTest {
    private val area = SafeArea(1080, 2400, left = 24, top = 96, right = 36, bottom = 63)

    @Test fun safeBoundsKeepBothInsetsAndNeverInvert() {
        assertEquals(24, EdgeSnap.minX(area, 12))
        assertEquals(1080 - 36 - 12 - 100, EdgeSnap.maxX(area, 100, 12))
        assertEquals(96, EdgeSnap.minY(area, 0))
        assertEquals(2400 - 63 - 100, EdgeSnap.maxY(area, 100, 0))
        val tiny = SafeArea(10, 10, 4, 4, 4, 4)
        assertEquals(4, EdgeSnap.minX(tiny, 0))
        assertEquals(4, EdgeSnap.maxX(tiny, 100, 0))
        assertEquals(4, EdgeSnap.minY(tiny, 0))
        assertEquals(4, EdgeSnap.maxY(tiny, 100, 0))
    }

    @Test fun sideUsesFlingFirstThenTheScreenCentre() {
        assertEquals(Side.LEFT, EdgeSnap.sideFor(900, 100, area, -1200f))
        assertEquals(Side.RIGHT, EdgeSnap.sideFor(0, 100, area, 1200f))
        assertEquals(Side.LEFT, EdgeSnap.sideFor(100, 100, area, 0f))
        assertEquals(Side.RIGHT, EdgeSnap.sideFor(600, 100, area, 0f))
    }

    @Test fun dockRoundTripsThroughTheSameSafeHeight() {
        val dock = Dock(Side.RIGHT, 0.62f)
        val at = EdgeSnap.position(dock, 120, 120, area, 12)
        assertEquals(1080 - 36 - 12 - 120, at.x)
        assertEquals(96, EdgeSnap.minY(area, 12))
        assertTrue(at.y in EdgeSnap.minY(area, 12)..EdgeSnap.maxY(area, 120, 12))
        val restored = EdgeSnap.dockFor(at.x, at.y, 120, 120, area, 12)
        assertEquals(dock.side, restored.side)
        assertEquals(dock.yFraction, restored.yFraction, 0.001f)
    }

    @Test fun dragClampsToTheSafeAreaWithoutLettingInsetsInvert() {
        assertEquals(WindowPos(0, area.top), EdgeSnap.clampDrag(-50, 0, 100, 100, area))
        assertEquals(WindowPos(1080 - 100, 2400 - area.bottom - 100),
            EdgeSnap.clampDrag(5000, 5000, 100, 100, area))
        assertEquals(WindowPos(0, area.top), EdgeSnap.clampDrag(-1, -1, 2000, 2000, area))
    }
}
