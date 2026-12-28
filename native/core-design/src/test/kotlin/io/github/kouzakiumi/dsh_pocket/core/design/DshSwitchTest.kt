package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DshSwitchTest {
    @Test fun lightSwitchUsesWhiteKnobPrimaryTrackAndTranslucentNeutralTrack() {
        val scheme = lightColorScheme(primary = Color(0xFF3A6EA5), onPrimary = Color.White, onSurface = Color(0xFF1B1C1E))
        val p = dshSwitchPalette(dark = false, scheme = scheme)
        assertEquals(Color.White, p.uncheckedThumb)
        assertEquals(Color.White, p.checkedThumb)
        assertEquals(scheme.primary, p.checkedTrack)
        assertEquals(scheme.onSurface.copy(alpha = 0.22f), p.uncheckedTrack)
        assertEquals(scheme.primary, p.check)
        assertEquals(scheme.primary.copy(alpha = 0.38f), p.disabledCheckedTrack)
        assertEquals(scheme.onSurface.copy(alpha = 0.09f), p.disabledUncheckedTrack)
    }

    @Test fun palePrimaryThatBlendsWithWhiteKnobSwitchesToInkKnobAndPrimaryCheck() {
        val scheme = lightColorScheme(primary = Color(0xFFF2F2F2), onPrimary = Color(0xFF202124), onSurface = Color(0xFF111111))
        val p = dshSwitchPalette(dark = false, scheme = scheme)
        assertTrue(dshContrastRatio(Color.White, scheme.primary) < 1.6f)
        assertEquals(scheme.onPrimary, p.checkedThumb)
        assertEquals(scheme.primary, p.check)
    }

    @Test fun darkSwitchUsesSurfaceKnobAndInversePrimaryCheck() {
        val scheme = darkColorScheme(
            primary = Color(0xFF4A7BB7),
            onPrimary = Color(0xFF003258),
            onSurface = Color(0xFFE2E2E6),
            inversePrimary = Color(0xFF2E5E8A),
        )
        val p = dshSwitchPalette(dark = true, scheme = scheme)
        assertTrue(dshContrastRatio(scheme.onSurface, scheme.primary) >= 1.6f)
        assertEquals(scheme.onSurface, p.uncheckedThumb)
        assertEquals(scheme.onSurface, p.checkedThumb)
        assertEquals(scheme.inversePrimary, p.check)
        assertEquals(0.5f, p.disabledCheckedThumb.alpha, 0.005f)
    }

    @Test fun darkSwitchWithBrightPrimarySwitchesToInkKnobAndPrimaryCheck() {
        val scheme = darkColorScheme(
            primary = Color(0xFF9BC5FF),
            onPrimary = Color(0xFF003258),
            onSurface = Color(0xFFE2E2E6),
            inversePrimary = Color(0xFF2E5E8A),
        )
        val p = dshSwitchPalette(dark = true, scheme = scheme)
        assertTrue(dshContrastRatio(scheme.onSurface, scheme.primary) < 1.6f)
        assertEquals(scheme.onPrimary, p.checkedThumb)
        assertEquals(scheme.primary, p.check)
    }
}
