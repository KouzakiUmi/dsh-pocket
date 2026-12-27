package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.phoneui.PhoneDevice
import org.junit.Assert.*
import org.junit.Test

class SystemAccessTest {
    @Test fun eachFeatureKeepsItsOwnNotificationRowAndOmitsUnreadableAndForeignControls() {
        val grants = AccessItem.entries.associateWith { false } - AccessItem.storage
        val stock = AccessReadings(null, "Pocket", PhoneDevice(), grants)
        assertTrue(stock.items(AccessFeature.files).isEmpty())
        assertEquals(listOf(AccessItem.mic), stock.items(AccessFeature.voice))
        assertEquals(listOf(AccessItem.notifications, AccessItem.accessibility), stock.items(AccessFeature.phone))
        assertEquals(listOf(AccessItem.notifications, AccessItem.battery), stock.items(AccessFeature.background))
        val xiaomi = stock.copy(vendor = "xiaomi")
        assertEquals(AccessItem.popup, xiaomi.items(AccessFeature.phone).last())
        assertEquals(listOf(AccessItem.vendorBackground, AccessItem.autostart),
            xiaomi.items(AccessFeature.background).takeLast(2))
        assertEquals(AccessItem.vendorBackground, stock.copy(vendor = "oppo").items(AccessFeature.background).last())
    }

    @Test fun onlySuggestAppInfoAfterARealBlockOrAnUnsuccessfulVisitOnASideloadedDevice() {
        val unknown = PhoneDevice(sdkInt = 33)
        assertNull(unknown.restrictedStep(false, false, false))
        assertNull(unknown.copy(sideloaded = false).restrictedStep(true, false, false))
        assertNull(unknown.copy(sdkInt = 32).restrictedStep(true, false, false))
        assertEquals(2, unknown.restrictedStep(true, false, false))
        assertEquals(3, unknown.restrictedStep(true, false, true))
        assertEquals(1, unknown.copy(restricted = "guarded").restrictedStep(false, false, false))
        assertEquals(2, unknown.copy(restricted = "acknowledged").restrictedStep(false, false, false))
        assertEquals(3, unknown.copy(restricted = "clear").restrictedStep(false, true, false))
        assertNull(unknown.copy(restricted = "clear").restrictedStep(true, false, false))
    }
}
