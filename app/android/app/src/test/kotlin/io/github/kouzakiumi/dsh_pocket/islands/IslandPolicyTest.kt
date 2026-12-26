package io.github.kouzakiumi.dsh_pocket.islands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandPolicyTest {
    @Test
    fun textZoomStaysInAndroidsRange() {
        assertEquals(50, IslandPolicy.textZoom(10))
        assertEquals(115, IslandPolicy.textZoom(115))
        assertEquals(300, IslandPolicy.textZoom(900))
    }

    @Test
    fun onlyLowMemoryLevelsRequestTrimming() {
        assertFalse(IslandPolicy.forwardsTrim(5)) // RUNNING_MODERATE
        assertTrue(IslandPolicy.forwardsTrim(10)) // RUNNING_LOW
        assertTrue(IslandPolicy.forwardsTrim(15)) // RUNNING_CRITICAL
        assertFalse(IslandPolicy.forwardsTrim(20)) // UI_HIDDEN: the app lifecycle handles it
        assertTrue(IslandPolicy.forwardsTrim(40)) // BACKGROUND
        assertTrue(IslandPolicy.forwardsTrim(80)) // COMPLETE
    }
}
