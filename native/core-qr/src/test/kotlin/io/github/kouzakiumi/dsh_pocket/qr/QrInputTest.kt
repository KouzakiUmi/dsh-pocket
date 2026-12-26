package io.github.kouzakiumi.dsh_pocket.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class QrInputTest {
    @Test fun acceptOneUnambiguousCodeOnly() {
        val code = "dshgo://pair?v=1"
        assertEquals(code, singleQr(listOf(" $code ", code, null)))
        assertNull(singleQr(listOf(null, " ", "")))
        assertNull(singleQr(listOf(code, "another")))
        assertNull(singleQr(listOf("a".repeat(8193))))
    }

    @Test fun boundDecodedPhotoSizeBeforeAllocating() {
        assertEquals(1, qrSampleSize(1080, 1920))
        assertEquals(2, qrSampleSize(2560, 2560))
        assertEquals(4, qrSampleSize(1440, 6000))
        assertEquals(32, qrSampleSize(65536, 65536))
        assertThrows(IllegalArgumentException::class.java) { qrSampleSize(0, 100) }
        assertThrows(IllegalArgumentException::class.java) { qrSampleSize(Int.MAX_VALUE, 100) }
    }
}
