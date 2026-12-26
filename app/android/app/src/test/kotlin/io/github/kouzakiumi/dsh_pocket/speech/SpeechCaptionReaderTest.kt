package io.github.kouzakiumi.dsh_pocket.speech

import io.github.kouzakiumi.dsh_pocket.voice.StreamingPcm
import org.junit.Assert.*
import org.junit.Test

class SpeechCaptionReaderTest {
    @Test fun monoPcmIsSignedLittleEndianAndUsesTheFullScale() {
        val samples = speechSamples(byteArrayOf(0, -128, -1, -1, 0, 0, -1, 127))
        assertArrayEquals(floatArrayOf(-1f, -1f / 32768, 0f, 32767f / 32768), samples, 0f)
        assertTrue(runCatching { speechSamples(byteArrayOf(0)) }.isFailure)
    }

    @Test fun staleTapCannotFeedOrStopATransitionFromCallToDictation() {
        var heard = false
        try {
            StreamingPcm.enable("call", 1) { _, _, _ -> fail("retired call") }
            val retired = checkNotNull(StreamingPcm.current("call"))
            StreamingPcm.enable("dictation", 2) { _, bytes, valid ->
                heard = valid() && speechSamples(bytes).single() == .5f
            }
            StreamingPcm.disable(1)
            StreamingPcm.offer(retired, shortArrayOf(1)) { true }
            StreamingPcm.offer(checkNotNull(StreamingPcm.current("dictation")), shortArrayOf(16384)) { true }
            assertTrue(heard)
        } finally { StreamingPcm.disable() }
    }
}
