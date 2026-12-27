package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference as Mode

/** appearance_page.dart's three live previews. The system tile clips two complete paintings. */
@Composable
internal fun AppearanceModes(s: L10n, selected: Mode, enabled: Boolean, accent: DshAccent, pack: ThemePack?,
                            select: (Mode) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 10.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((mode, label) in listOf(Mode.LIGHT to s.commonLight, Mode.DARK to s.commonDark, Mode.SYSTEM to s.commonFollowSystem)) {
            val chosen = mode == selected
            Column(Modifier.weight(1f).testTag("appearance-mode-" + mode.wireValue)
                .selectable(selected = chosen, enabled = enabled, role = Role.RadioButton,
                    onClick = { if (!chosen) select(mode) }), horizontalAlignment = Alignment.CenterHorizontally) {
                val ring = if (chosen) MaterialTheme.colorScheme.primary else Color.Transparent
                Box(Modifier.fillMaxWidth().aspectRatio(.8f).border(2.dp, ring, RoundedCornerShape(21.dp))
                    .padding(5.dp).clip(RoundedCornerShape(16.dp))
                    .border(.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))) {
                    if (mode != Mode.DARK) ModePainting(false, false, accent, pack)
                    if (mode != Mode.LIGHT) ModePainting(true, mode == Mode.SYSTEM, accent, pack)
                }
                Text(label, color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

@Composable
private fun ModePainting(dark: Boolean, half: Boolean, accent: DshAccent, pack: ThemePack?) {
    DshTheme(darkTheme = dark, accent = accent, themePack = pack) {
        val surfaces = DshThemeTokens.surfaces
        val scheme = MaterialTheme.colorScheme
        val ink = scheme.onSurface.copy(alpha = if (dark) .26f else .2f)
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val unit = w / 100f
            clipRect(left = if (half) w / 2 else 0f) {
                drawRect(Brush.verticalGradient(listOf(surfaces.backdropTop, surfaces.backdropBottom)))
                fun glow(c: Color, center: Offset, r: Float) {
                    drawRect(Brush.radialGradient(listOf(c, c.copy(alpha = 0f)), center, r))
                }
                glow(surfaces.glowPrimary, Offset(w * .92f, 0f), h * .7f)
                glow(surfaces.glowSecondary, Offset(0f, h), h * .62f)
                fun capsule(pos: Offset, size: Size) {
                    val radius = CornerRadius(size.height / 2)
                    drawRoundRect(surfaces.chrome.fallbackFill, pos, size, radius)
                    drawRoundRect(surfaces.chrome.hairline, pos, size, radius, style = Stroke(.5f))
                }
                fun bar(x: Float, y: Float, width: Float, height: Float) {
                    drawRoundRect(ink, Offset(x * unit, y * unit), Size(width * unit, height * unit),
                        CornerRadius(height * unit / 2))
                }
                capsule(Offset(28 * unit, 7.5f * unit), Size(44 * unit, 9 * unit))
                drawRoundRect(surfaces.userBubble, Offset(42 * unit, 30 * unit),
                    Size(46 * unit, 15 * unit), CornerRadius(6 * unit))
                bar(50f, 35.5f, 30f, 4f)
                bar(12f, 54f, 66f, 4.5f)
                bar(12f, 63f, 76f, 4.5f)
                bar(12f, 72f, 48f, 4.5f)
                capsule(Offset(8 * unit, h - 23 * unit), Size(84 * unit, 15 * unit))
                drawCircle(scheme.primary, 5 * unit, Offset(84.5f * unit, h - 15.5f * unit))
            }
        }
    }
}
