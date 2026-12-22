package io.github.kouzakiumi.dsh_pocket.media

import org.junit.Assert.assertEquals
import org.junit.Test

class ExifTransformTest {
    @Test fun everyExifOrientationStandsUpright() {
        // EXIF values 1–8; anything else is treated as normal.
        val expected = mapOf(
            1 to ExifTransform(0, false), 2 to ExifTransform(0, true),
            3 to ExifTransform(180, false), 4 to ExifTransform(180, true),
            5 to ExifTransform(90, true), 6 to ExifTransform(90, false),
            7 to ExifTransform(270, true), 8 to ExifTransform(270, false),
            0 to ExifTransform(0, false),
        )
        expected.forEach { (orientation, turn) ->
            val actual = ExifTransform.from(orientation)
            assertEquals("EXIF $orientation", turn, actual)
            assertEquals(orientation in 5..8, actual.swapsAxes)
        }
    }
}
