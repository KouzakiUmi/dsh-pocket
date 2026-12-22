package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlusGridModelTest {
    private val tile = mapOf("label" to "相册", "icon" to 0xe000, "fill" to 0xffffffffL, "fg" to -1)
    private val data = mapOf(
        "revision" to 1, "builtinCount" to 1, "labelColor" to 0xff000000L,
        "labelSize" to 14.0, "tiles" to listOf(tile),
    )

    @Test fun preservesOrderAndColorBitsAtToolLimit() {
        val tiles = List(13) { tile + ("label" to "tool-$it") }
        val grid = requireNotNull(PlusGridModel.parse(data + mapOf("builtinCount" to 5, "tiles" to tiles)))
        assertEquals(5, grid.builtinCount)
        assertEquals(13, grid.tiles.size)
        assertEquals(PlusTile("tool-12", 0xe000, -1, -1), grid.tiles.last())
        assertEquals(0xff000000.toInt(), grid.labelColor)
    }

    @Test fun rejectsInvalidSnapshotsWithoutShiftingIndices() {
        for (bad in listOf(
            "revision" to 0, "builtinCount" to 0, "builtinCount" to 2,
            "tiles" to List(10) { tile }, "labelSize" to Double.NaN, "labelColor" to 0x100000000L,
        )) assertNull(PlusGridModel.parse(data + bad))
        for (bad in listOf("label" to " ", "icon" to 0xd800, "icon" to 0x110000, "fill" to 2.5)) {
            assertNull(PlusGridModel.parse(data + ("tiles" to listOf(tile, tile + bad, tile))))
        }
    }
}
