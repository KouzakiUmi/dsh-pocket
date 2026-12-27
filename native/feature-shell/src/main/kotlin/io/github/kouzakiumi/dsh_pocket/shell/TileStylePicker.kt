package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal fun featureKind(id: String): FeatureKind? = when (id) {
    "files" -> FeatureKind.files
    "terminal" -> FeatureKind.terminal
    "subagents" -> FeatureKind.subagents
    "schedules" -> FeatureKind.automation
    "plugins" -> FeatureKind.plugins
    "community" -> FeatureKind.community
    "workspaces" -> FeatureKind.workspace
    "models" -> FeatureKind.models
    "phone" -> FeatureKind.phone
    else -> null
}

@Composable
internal fun TileStylePicker(
    s: L10n, selected: TileStyle, enabled: Boolean, showHeader: Boolean = true, choose: (TileStyle) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = DshThemeTokens.isDark
    val shape = MaterialTheme.shapes.medium
    Column(Modifier.padding(16.dp)) {
        if (showHeader) {
            Text(s.pluginsFeatureIcons, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (style in TileStyle.entries) {
                val picked = selected == style
                Column(Modifier.weight(1f).testTag("tile-style-" + style.name)
                    .selectable(picked, enabled = enabled, role = Role.RadioButton, onClick = { choose(style) }),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f)
                        .background(if (dark) Color.White.copy(alpha = .05f) else colors.onSurface.copy(alpha = .04f), shape)
                        .border(if (picked) 2.dp else 1.dp,
                            if (picked) colors.primary else colors.outlineVariant.copy(alpha = if (dark) .5f else .7f), shape),
                        contentAlignment = Alignment.Center) {
                        val side = maxWidth * .28f
                        val gap = maxWidth * .1f
                        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                FeatureTile(FeatureKind.terminal, side, style)
                                FeatureTile(FeatureKind.automation, side, style)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                FeatureTile(FeatureKind.models, side, style)
                                FeatureTile(FeatureKind.community, side, style)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(when (style) {
                        TileStyle.duotone -> s.stateTileDuotone
                        TileStyle.geometric -> s.stateTileGeometric
                        TileStyle.glassy -> s.stateTileGlassy
                    }, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (picked) colors.primary else colors.onSurfaceVariant,
                        fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
