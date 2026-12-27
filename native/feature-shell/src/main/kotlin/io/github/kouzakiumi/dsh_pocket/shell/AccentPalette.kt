package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*

/** Selecting an accent leaves an active theme pack, without removing it from the library.
 *  Leaving wallpaper resumes the last preset, not a new default. */
internal fun AppearancePrefs.chooseAccent(source: AccentSourcePreference, preset: String?, color: Long?): Boolean {
    val previous = snapshot()
    if (preset != null && DshAccent.PRESETS.none { it.id == preset }) return false
    if (color != null && color !in 0xff000000L..0xffffffffL) return false
    val ok = runCatching {
        (preset == null || setAccentPreset(preset)) && (color == null || setAccentCustomColor(color)) &&
            setAccentSource(source) && (previous.themePackId == null || setThemePack(null)) &&
            snapshot().let {
                it.themePackId == null && it.accentSource == source &&
                    it.accentPresetId == (preset ?: previous.accentPresetId) &&
                    it.accentCustomColor == (color ?: previous.accentCustomColor)
            }
    }.getOrDefault(false)
    if (!ok) {
        if (preset != null) runCatching { setAccentPreset(previous.accentPresetId) }
        if (color != null) runCatching { setAccentCustomColor(previous.accentCustomColor) }
        runCatching { setAccentSource(previous.accentSource) }
        runCatching { setThemePack(previous.themePackId) }
    }
    return ok
}

internal fun paletteHue(hue: Double, chroma: Double = .11) =
    Oklch(DshAccent.LIGHT_SEED_L, chroma, hue % 360.0).toArgb().toLong() and 0xffffffffL

@Composable
internal fun AccentPalette(
    s: L10n, appearance: AppearanceSnapshot, wallpaper: Int?, saving: Boolean,
    showHeader: Boolean = true,
    select: (AccentSourcePreference, String?, Long?) -> Unit,
) {
    val dark = DshThemeTokens.isDark
    val wheel = remember(dark) { (0..360 step 15).map { DshAccent.derive(paletteHue(it.toDouble()).toInt()).seedFor(dark) } }
    val custom = appearance.accentSource == AccentSourcePreference.CUSTOM
    val swatches = accentPresets(s) + (DshAccent.CUSTOM_ID to s.pluginsCustomColor)
    Column(settingFocus("shellAccentColor").fillMaxWidth().testTag("choice-accent")) {
        if (showHeader) Text(s.pluginsColors, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            val count = if (maxWidth < 42.dp * swatches.size) 4 else swatches.size
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                for (group in swatches.entries.chunked(count)) Row(Modifier.fillMaxWidth()) {
                    for ((id, label) in group) {
                        val rainbow = id == DshAccent.CUSTOM_ID
                        val selected = if (rainbow) custom else appearance.accentSource == AccentSourcePreference.PRESET &&
                            appearance.accentPresetId == id
                        val seed = if (rainbow) DshAccent.derive(appearance.accentCustomColor.toInt()).seedFor(dark)
                            else DshAccent.preset(id).seedFor(dark)
                        Column(Modifier.weight(1f).heightIn(min = 56.dp).testTag("accent-$id")
                            .semantics { contentDescription = s.pluginsColorLabel(label) }
                            .selectable(selected, enabled = !saving, role = Role.RadioButton) {
                                if (rainbow) select(AccentSourcePreference.CUSTOM, null, null)
                                else select(AccentSourcePreference.PRESET, id, null)
                            }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(39.dp).then(
                                if (selected) Modifier.border(2.dp, seed, CircleShape) else Modifier
                            ).padding(4.5.dp).then(
                                if (rainbow) Modifier.background(Brush.sweepGradient(wheel), CircleShape)
                                else Modifier.background(seed, CircleShape)
                            ), contentAlignment = Alignment.Center) {
                                if (rainbow) Box(Modifier.size(17.dp).background(
                                    if (custom) seed else MaterialTheme.colorScheme.surface, CircleShape))
                            }
                            Text(label, style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (custom) CustomAccent(s, appearance.accentCustomColor, wheel, dark, saving) {
            select(AccentSourcePreference.CUSTOM, null, it)
        }
        if (wallpaper != null) {
            val source = if (appearance.accentSource == AccentSourcePreference.WALLPAPER)
                AccentSourcePreference.PRESET else AccentSourcePreference.WALLPAPER
            DshSettingsSwitchRow(s.pluginsFollowWallpaper, appearance.accentSource == AccentSourcePreference.WALLPAPER,
                { select(source, null, null) }, Modifier.testTag("accent-wallpaper"), enabled = !saving,
                leading = { Box(Modifier.size(22.dp).background(DshAccent.derive(wallpaper).seedFor(dark), CircleShape)) })
        }
    }
}

@Composable
private fun CustomAccent(s: L10n, color: Long, wheel: List<Color>, dark: Boolean, saving: Boolean, choose: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val hue = dragging ?: Oklch.fromArgb(color.toInt()).h.toFloat()
    val options = listOf(
        s.pluginsCoral to paletteHue(22.0, .10), s.pluginsRouge to paletteHue(355.0, .10),
        s.pluginsOchre to paletteHue(52.0, .075), s.pluginsMoss to paletteHue(135.0, .075),
        s.pluginsLake to paletteHue(215.0, .09), s.pluginsIndigo to paletteHue(282.0, .12),
    )
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Spacer(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(18.dp)
            .background(Brush.horizontalGradient(wheel), CircleShape))
        Slider(hue, { dragging = it }, valueRange = 0f..360f, enabled = !saving,
            modifier = Modifier.testTag("accent-hue").semantics { contentDescription = s.pluginsHue },
            colors = SliderDefaults.colors(
                thumbColor = DshAccent.derive(paletteHue(hue.toDouble()).toInt()).seedFor(dark),
                activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
            ),
            onValueChangeFinished = {
                dragging?.let { choose(paletteHue(it.toDouble())) }
                dragging = null
            })
    }
    Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 12.dp)) {
        options.forEachIndexed { index, option ->
            val (label, rgb) = option
            val tint = DshAccent.derive(rgb.toInt()).seedFor(dark)
            Box(Modifier.weight(1f).height(48.dp).testTag("accent-suggestion-$index")
                .semantics { contentDescription = label }
                .selectable(color == rgb, enabled = !saving, role = Role.RadioButton) { choose(rgb) },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(34.dp).then(if (color == rgb) Modifier.border(2.dp, tint, CircleShape) else Modifier)
                    .padding(5.dp).background(tint, CircleShape))
            }
        }
    }
}
