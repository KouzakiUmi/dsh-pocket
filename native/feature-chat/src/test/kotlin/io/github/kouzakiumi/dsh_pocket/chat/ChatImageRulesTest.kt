package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatImageRulesTest {
    @Test fun pictureExportUsesTheDecodedKindAndRemovesDirectoriesAndBidiText() {
        assertEquals("img.jpg", pictureFileName("""D:\docs\img.apk""", "image/jpeg"))
        assertEquals("img.webp", pictureFileName("tmp/\u202eimg.png", "image/webp"))
        assertEquals("image.png", pictureFileName("../..", "image/png"))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test fun imageDoubleTapKeepsItsFocalPointAndResizeClampsTheOldPan() {
        val size = IntSize(100, 200)
        val focus = Offset(20f, 100f)
        val enlarged = MediaZoom().toggle(size, focus)
        assertEquals(2.5f, enlarged.scale, 0f)
        assertEquals(focus, focus * enlarged.scale + enlarged.offset)
        assertEquals(MediaZoom(), enlarged.toggle(size, Offset.Zero))
        val panned = enlarged.move(size, focus, Offset(500f, -2500f), 10f)
        assertEquals(8f, panned.scale, 0f)
        assertEquals(Offset(0f, -1400f), panned.offset)
        assertEquals(Offset(0f, -700f), panned.bounded(IntSize(200, 100)).offset)
        assertEquals(MediaZoom(), panned.move(size, focus, Offset.Zero, .01f))
    }

    @Test fun typeComesFromTheBytes() {
        assertEquals("image/png", sniffImageType(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertEquals("image/jpeg", sniffImageType(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("image/gif", sniffImageType("GIF89a".toByteArray()))
        assertEquals("image/webp", sniffImageType("RIFF0000WEBP".toByteArray()))
        assertNull(sniffImageType("<svg/>".toByteArray()))
        assertNull(sniffImageType(bytes(0x89, 0x50)))
    }

    @Test fun readStopsAtTheLimit() {
        val source = bytes(1, 2, 3, 4)
        assertArrayEquals(source, readAtMost(ByteArrayInputStream(source), 4))
        assertNull(readAtMost(ByteArrayInputStream(source), 3))
    }

    @Test fun longSideIsBounded() {
        assertEquals(2560 to 640, fitImageSide(4000, 1000, MaxChatImageSide))
        assertEquals(100 to 50, fitImageSide(100, 50, MaxChatImageSide))
        assertEquals(2560 to 1, fitImageSide(100_000, 1, MaxChatImageSide))
    }

    @Test fun namesFollowTheSentFormat() {
        assertEquals("photo.jpg", imageFileName("photo.heic", "image/jpeg"))
        assertEquals("shot.png", imageFileName("../dir/shot", "image/png"))
        assertEquals("image.webp", imageFileName(null, "image/webp"))
        assertEquals("image.gif", imageFileName("  ", "image/gif"))
    }
}
