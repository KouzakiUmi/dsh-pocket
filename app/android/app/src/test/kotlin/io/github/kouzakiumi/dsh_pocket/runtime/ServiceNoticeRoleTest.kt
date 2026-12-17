package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController.Phase
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceNoticeRoleTest {
    private fun role(
        phase: Phase = Phase.RUNNING,
        live: Boolean = false,
        phone: Boolean = false,
        voice: Boolean = false,
        busy: Boolean = false,
    ) = serviceNoticeRole(phase, live, phone, voice, busy)

    @Test fun oneForegroundSlotFromIdleThroughApprovalAndResultBackToIdle() {
        // The engine's turn signal can arrive before the task card and disappear
        // before a waiting prompt or the short-lived result is removed.
        assertEquals(ServiceNoticeRole.ENGINE, role())
        assertEquals(ServiceNoticeRole.WORK, role(busy = true))
        assertEquals(ServiceNoticeRole.LIVE, role(live = true, busy = true))
        assertEquals(ServiceNoticeRole.LIVE, role(live = true))
        assertEquals(ServiceNoticeRole.ENGINE, role())
    }

    @Test fun disabledOrFailedLiveChannelUsesOnlyGenericWorkWhileBusy() {
        assertEquals(ServiceNoticeRole.WORK, role(busy = true))
        assertEquals(ServiceNoticeRole.ENGINE, role(busy = false))
    }

    @Test fun serviceTakesOverAnExistingCardAndGivesItBackOnlyIfStillNeeded() {
        val standalone = StandaloneNotice<String>()
        val events = mutableListOf<String?>()
        fun update(card: String?, shared: Boolean) = standalone.update(card, shared) { events.add(it) }
        update("remote", false)
        update("remote", false)
        update("remote", true)
        update("approval", true)
        update("approval", false)
        update(null, false)
        update(null, false)
        assertEquals(listOf("remote", null, "approval", null), events)
    }

    @Test fun coldStartClearsStaleStandaloneIdAndFailedPostDoesNotBlockRetry() {
        val standalone = StandaloneNotice<String>()
        val events = mutableListOf<String?>()
        standalone.update("running", true) { events.add(it) }
        standalone.update("running", false) { false }
        standalone.update("running", false) { events.add(it) }
        assertEquals(listOf(null, "running"), events)
    }

    @Test fun phoneControlsWinWithOrWithoutAnIsland() {
        assertEquals(ServiceNoticeRole.PHONE, role(phone = true, busy = true))
        assertEquals(ServiceNoticeRole.LIVE, role(phone = true, live = true))
    }

    @Test fun voiceDownloadAndMaintenanceKeepTheirOwnProgress() {
        assertEquals(ServiceNoticeRole.WORK, role(voice = true))
        assertEquals(ServiceNoticeRole.WORK, role(voice = true, live = true, busy = true))
        for (phase in Phase.values().filterNot { it == Phase.RUNNING }) {
            assertEquals(ServiceNoticeRole.ENGINE, role(phase, live = true, busy = true))
        }
    }
}
