package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Horizontal gutter shared by sheet headers and [DshSheetGroup] cards (`kSheetGutter`). */
val DshSheetGutter = DshSpace.xl

/** Centered pill drag handle displayed at the top of draggable DSH bottom sheets. */
@Composable
fun DshSheetDragHandle(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f),
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = DshSpace.sm, bottom = DshSpace.xs),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .clip(CircleShape)
                .background(color),
        )
    }
}

/** Sheet title bar aligned to [DshSheetGutter] with optional subtitle and close button. */
@Composable
fun DshSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    closeContentDescription: String? = null,
    onClose: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DshSheetGutter, vertical = DshSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = DshThemeTokens.colors.textTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onClose != null) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = DshIcons.Close,
                    contentDescription = closeContentDescription,
                    tint = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Grouped card section inside a bottom sheet aligned to [DshSheetGutter]. */
@Composable
fun DshSheetGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DshSheetGutter),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = DshThemeTokens.colors.textTertiary,
                modifier = Modifier.padding(start = DshSpace.xs, bottom = DshSpace.sm),
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = style.groupShape(),
            color = surfaces.card.effectiveFill(surfaces.blurEnabled),
            border = BorderStroke(style.borderWidth, surfaces.card.hairline),
            tonalElevation = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

/**
 * Shared themed Material 3 modal bottom sheet using DSH surface tokens and corner scale.
 * All user-visible copy is supplied by the caller.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DshBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    closeContentDescription: String? = null,
    showDragHandle: Boolean = true,
    skipPartiallyExpanded: Boolean = true,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded),
    content: @Composable ColumnScope.() -> Unit,
) {
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    val topRadius = style.scaleRadius(28f).dp
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = DshShapeTokens.cornerShape(
            topStart = topRadius.value,
            topEnd = topRadius.value,
            bottomEnd = 0f,
            bottomStart = 0f,
            style = DshThemeTokens.style.shapes.cornerStyle,
        ),
        // Modal windows have no recorded backdrop. Use the pack's precomposited tint.
        containerColor = surfaces.sheet.fallbackFill,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = surfaces.scrim,
        dragHandle = if (showDragHandle) {
            { DshSheetDragHandle() }
        } else {
            null
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (!title.isNullOrBlank()) {
                DshSheetHeader(
                    title = title,
                    subtitle = subtitle,
                    closeContentDescription = closeContentDescription,
                    onClose = if (!showDragHandle) onDismissRequest else null,
                )
            }
            content()
            Spacer(modifier = Modifier.height(DshSpace.xl))
        }
    }
}
