package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

/** Immutable colour set for the Flutter `app_theme.dart` SwitchThemeData parity switch. */
data class DshSwitchPalette(
    val checkedThumb: Color,
    val uncheckedThumb: Color,
    val disabledCheckedThumb: Color,
    val disabledUncheckedThumb: Color,
    val checkedTrack: Color,
    val uncheckedTrack: Color,
    val disabledCheckedTrack: Color,
    val disabledUncheckedTrack: Color,
    val check: Color,
    val disabledCheck: Color,
)

/** WCAG relative luminance contrast ratio between two colours. */
fun dshContrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    val hi = maxOf(la, lb)
    val lo = minOf(la, lb)
    return (hi + 0.05f) / (lo + 0.05f)
}

/**
 * Pure colour resolution matching `app/lib/ui/theme/app_theme.dart` switchTheme:
 * both states draw one light knob (same expanded thumb size), the track outline is transparent,
 * and the on-state check switches to a darker tint when the primary is too close to the knob.
 */
fun dshSwitchPalette(dark: Boolean, scheme: ColorScheme): DshSwitchPalette {
    val lightKnob = if (dark) scheme.onSurface else Color.White
    val knobBlends = dshContrastRatio(lightKnob, scheme.primary) < 1.6f
    val onKnob = if (knobBlends) scheme.onPrimary else lightKnob
    val checkOn = if (knobBlends) scheme.primary else if (dark) scheme.inversePrimary else scheme.primary
    val disabledKnobAlpha = if (dark) 0.5f else 0.8f
    return DshSwitchPalette(
        checkedThumb = onKnob,
        uncheckedThumb = lightKnob,
        disabledCheckedThumb = onKnob.copy(alpha = disabledKnobAlpha),
        disabledUncheckedThumb = lightKnob.copy(alpha = disabledKnobAlpha),
        checkedTrack = scheme.primary,
        uncheckedTrack = scheme.onSurface.copy(alpha = 0.22f),
        disabledCheckedTrack = scheme.primary.copy(alpha = 0.38f),
        disabledUncheckedTrack = scheme.onSurface.copy(alpha = 0.09f),
        check = checkOn,
        disabledCheck = checkOn.copy(alpha = 0.5f),
    )
}

@Composable
fun rememberDshSwitchColors(scheme: ColorScheme = MaterialTheme.colorScheme, dark: Boolean = DshThemeTokens.isDark): SwitchColors {
    val palette = remember(scheme, dark) { dshSwitchPalette(dark, scheme) }
    return SwitchDefaults.colors(
        checkedThumbColor = palette.checkedThumb,
        checkedTrackColor = palette.checkedTrack,
        checkedBorderColor = Color.Transparent,
        checkedIconColor = Color.Transparent,
        uncheckedThumbColor = palette.uncheckedThumb,
        uncheckedTrackColor = palette.uncheckedTrack,
        uncheckedBorderColor = Color.Transparent,
        uncheckedIconColor = Color.Transparent,
        disabledCheckedThumbColor = palette.disabledCheckedThumb,
        disabledCheckedTrackColor = palette.disabledCheckedTrack,
        disabledCheckedBorderColor = Color.Transparent,
        disabledCheckedIconColor = Color.Transparent,
        disabledUncheckedThumbColor = palette.disabledUncheckedThumb,
        disabledUncheckedTrackColor = palette.disabledUncheckedTrack,
        disabledUncheckedBorderColor = Color.Transparent,
        disabledUncheckedIconColor = Color.Transparent,
    )
}

/**
 * Settings Switch styled after Flutter's `switchTheme` (light knob, transparent border, primary track,
 * tinted 14dp check icon). When [mergeWithRowSemantics] is true the switch draws visually while leaving
 * toggle semantics to its enclosing switch row, avoiding duplicate accessibility toggle nodes.
 */
@Composable
fun DshSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    mergeWithRowSemantics: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = DshThemeTokens.isDark
    val palette = remember(scheme, dark) {
        dshSwitchPalette(dark, scheme)
    }
    val colors = rememberDshSwitchColors()
    val checkTint = if (!enabled) palette.disabledCheck else palette.check
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = if (mergeWithRowSemantics) modifier.clearAndSetSemantics {} else modifier,
        enabled = enabled,
        colors = colors,
        thumbContent = {
            Box(
                modifier = Modifier.size(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Non-null thumbContent in both states keeps the knob at the same expanded size.
                // AppIcons.selected = DshGlyphs.check (0xe02f), size 14 in app_theme.dart.
                if (checked) DshGlyph(0xe02f, size = 14, color = checkTint)
            }
        },
    )
}
