package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.junit.Assert.*
import org.junit.Test

class CodecPayloadBudgetTest {
    @Test
    fun countsStringsContainersAndTypedBytesConservatively() {
        assertTrue(CodecPayloadBudget.fits("abc", 14))
        assertFalse(CodecPayloadBudget.fits("abc", 13))
        assertTrue(CodecPayloadBudget.fits(listOf(1, 2), 48))
        assertTrue(CodecPayloadBudget.fits(mapOf("a" to "b"), 52))
        assertTrue(CodecPayloadBudget.fits(ByteArray(10), 18))
        assertFalse(CodecPayloadBudget.fits(ByteArray(10), 17))
        assertEquals(1024 * 1024, CodecPayloadBudget.MAX_SESSION_PAYLOAD_BYTES)
    }

    @Test
    fun rejectsCyclesDeepNestingAndOversizedBatchesEarly() {
        val cycle = mutableListOf<Any?>()
        cycle.add(cycle)
        assertFalse(CodecPayloadBudget.fits(cycle, 1024))

        var deep: Any? = "x"
        repeat(1000) { deep = listOf(deep) }
        assertFalse(CodecPayloadBudget.fits(deep, 1024))
        assertFalse(CodecPayloadBudget.fits(List(100_000) { "x" }, 1024))
    }
}
