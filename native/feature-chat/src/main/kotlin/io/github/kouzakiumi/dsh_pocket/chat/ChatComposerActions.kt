package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface

/** Keep the permission control in view while the composer actions scroll together. */
@Composable
fun ChatComposerActions(
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {},
    actions: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = DshSpace.floatInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        leading()
        Row(
            Modifier.weight(1f).preferHorizontalChild().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
        ) { actions() }
    }
}

@Composable
fun ChatComposerAction(
    label: String,
    icon: Int?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    alert: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = DshThemeTokens.style.pillShape(34f)
    Box(
        modifier.widthIn(max = 248.dp).minimumInteractiveComponentSize()
            .dshGlassSurface(shape, DshThemeTokens.surfaces.chrome, blurEnabled = false)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .heightIn(min = 34.dp).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Preserve the label's width during plugin calls, including in a scrolled row.
        Row(
            Modifier.alpha(if (busy) 0f else if (enabled) 1f else 0.38f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) ChatGlyph(icon, size = 16, color = if (alert) colors.error else colors.onSurfaceVariant)
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
                color = if (alert) colors.error else colors.onSurface)
        }
        if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp, color = colors.onSurfaceVariant)
    }
}
