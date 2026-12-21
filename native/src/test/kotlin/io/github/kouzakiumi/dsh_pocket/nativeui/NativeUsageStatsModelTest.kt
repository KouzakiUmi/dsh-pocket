package io.github.kouzakiumi.dsh_pocket.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeUsageStatsModelTest {
    private fun validMap(vararg overrides: Pair<String, Any?>): Map<String, Any?> {
        val base = linkedMapOf<String, Any?>(
            "viewEpoch" to 1,
            "ackSeq" to 0,
            "enabled" to true,
            "interactive" to true,
            "reducedMotion" to false,
            "sectionTitle" to "Improve DSH Pocket",
            "switchTitle" to "Send anonymous usage stats",
            "footer" to "Sends anonymous feature stats.",
            "target" to "usage-stats",
            "fg" to 0xff111111L,
            "muted" to 0xff666666L,
            "card" to 0xffffffffL,
            "accent" to 0x004455ff,
            "selection" to 0xffddeeffL,
            "track" to 0xffccccccL,
        )
        for ((k, v) in overrides) base[k] = v
        return base
    }

    @Test fun parsesValidPayloadIncludingUnsignedLongColors() {
        val model = checkNotNull(NativeUsageStatsModel.parse(validMap()))
        assertEquals(1, model.viewEpoch)
        assertEquals(0, model.ackSeq)
        assertTrue(model.enabled)
        assertTrue(model.interactive)
        assertFalse(model.reducedMotion)
        assertEquals("usage-stats", model.target)
        assertEquals(0xff111111L.toInt(), model.fg)
        assertEquals(0x004455ff, model.accent)
    }

    @Test fun acceptsNullTargetAndDefaultsReducedMotion() {
        val model = checkNotNull(
            NativeUsageStatsModel.parse(validMap() - "target" - "reducedMotion"),
        )
        assertNull(model.target)
        assertFalse(model.reducedMotion)
    }

    @Test fun rejectsMalformedPayloads() {
        val bad = listOf<Any?>(
            null,
            emptyMap<String, Any?>(),
            validMap("viewEpoch" to 0),
            validMap("viewEpoch" to 1L),
            validMap("ackSeq" to -1),
            validMap("enabled" to 1),
            validMap("interactive" to "yes"),
            validMap("sectionTitle" to ""),
            validMap("switchTitle" to "   "),
            validMap("footer" to ""),
            validMap("sectionTitle" to "x".repeat(2049)),
            validMap("target" to 42),
            validMap("fg" to "bad"),
            validMap("card" to 0x1_0000_0000L),
            validMap("track" to -1L),
            validMap() - "muted",
        )
        for (payload in bad) {
            assertNull("Expected rejection for $payload", NativeUsageStatsModel.parse(payload))
        }
    }

    @Test fun syncStatePreventsStaleRendersFromOverwritingRapidTaps() {
        val sync = NativeUsageStatsSyncState()
        val initial = checkNotNull(NativeUsageStatsModel.parse(validMap("enabled" to true, "ackSeq" to 0)))
        assertTrue(sync.onRender(initial))

        // Rapid taps: ON -> OFF -> ON -> OFF before any Dart ack arrives.
        assertEquals(1 to false, sync.onTap(interactive = true))
        assertEquals(2 to true, sync.onTap(interactive = true))
        assertEquals(3 to false, sync.onTap(interactive = true))
        assertEquals(3, sync.actionSeq)
        assertFalse(sync.displayedEnabled)

        // Stale renders from earlier ticks must not flip the switch back.
        val stale0 = checkNotNull(NativeUsageStatsModel.parse(validMap("enabled" to true, "ackSeq" to 0)))
        val stale2 = checkNotNull(NativeUsageStatsModel.parse(validMap("enabled" to true, "ackSeq" to 2)))
        assertFalse(sync.onRender(stale0))
        assertFalse(sync.onRender(stale2))

        // Once Dart confirms seq=3 (even with a different authoritative value),
        // native snaps to provider truth.
        val confirmed = checkNotNull(NativeUsageStatsModel.parse(validMap("enabled" to true, "ackSeq" to 3)))
        assertTrue(sync.onRender(confirmed))
    }

    @Test fun tapIgnoredBeforeRenderOrWhileDisabled() {
        val sync = NativeUsageStatsSyncState()
        assertNull(sync.onTap(interactive = true))
        val loading = checkNotNull(NativeUsageStatsModel.parse(validMap("interactive" to false)))
        sync.onRender(loading)
        assertNull(sync.onTap(interactive = false))
    }

    @Test fun visibleAndHighlightEmitOncePerEpochOnlyWhenRenderedAndVisible() {
        val sync = NativeUsageStatsSyncState()
        assertFalse(sync.shouldEmitVisible(1, isVisible = true))
        assertFalse(sync.shouldHighlightTarget("usage-stats", isVisible = true))

        val model = checkNotNull(NativeUsageStatsModel.parse(validMap("viewEpoch" to 1, "target" to "usage-stats")))
        sync.onRender(model)

        assertFalse(sync.shouldEmitVisible(1, isVisible = false))
        assertFalse(sync.shouldHighlightTarget("usage-stats", isVisible = false))

        assertTrue(sync.shouldEmitVisible(1, isVisible = true))
        assertFalse(sync.shouldEmitVisible(1, isVisible = true))
        assertTrue(sync.shouldEmitVisible(2, isVisible = true))

        assertFalse(sync.shouldHighlightTarget("other", isVisible = true))
        assertTrue(sync.shouldHighlightTarget("usage-stats", isVisible = true))
        assertFalse(sync.shouldHighlightTarget("usage-stats", isVisible = true))
        assertNotNull(model)
    }
}
